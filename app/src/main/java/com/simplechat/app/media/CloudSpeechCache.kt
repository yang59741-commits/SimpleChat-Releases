package com.simplechat.app.media

import android.content.Context
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 普通聊天朗读（云端单向 TTS）的本地磁盘缓存。
 *
 * - 缓存键按服务、实际使用的合成参数和分段文本计算 SHA-256，
 *   绝不把密钥写进文件名或落盘元数据；
 * - 默认保留 **7 天**（[DEFAULT_TTL_MS]），另设总容量上限（[DEFAULT_MAX_BYTES]）按最旧优先淘汰；
 * - 写入采用同目录临时文件原子替换，避免协程取消或进程中断留下半截损坏的 MP3。
 */
class CloudSpeechCache(
    private val directory: File,
    private val ttlMillis: Long = DEFAULT_TTL_MS,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()

    suspend fun contains(config: MediaConfig, text: String): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val file = entryFile(keyFor(config, text))
            file.isFile && file.length() in 1L..MediaApi.MAX_AUDIO.toLong() && !isExpired(file.lastModified(), clock())
        }
    }

    suspend fun get(config: MediaConfig, text: String): ByteArray? = withContext(Dispatchers.IO) {
        val key = keyFor(config, text)
        mutex.withLock {
            val file = entryFile(key)
            if (!file.isFile) return@withLock null
            val now = clock()
            val length = file.length()
            if (length <= 0L || length > MediaApi.MAX_AUDIO || isExpired(file.lastModified(), now)) {
                file.delete()
                return@withLock null
            }
            runCatching { file.readBytes() }
                .onFailure { file.delete() }
                .getOrNull()
                ?.takeIf { it.isNotEmpty() }
        }
    }

    suspend fun put(config: MediaConfig, text: String, audio: ByteArray) = withContext(Dispatchers.IO) {
        if (audio.isEmpty() || audio.size > MediaApi.MAX_AUDIO) return@withContext
        val key = keyFor(config, text)
        mutex.withLock {
            if (!directory.exists() && !directory.mkdirs()) return@withLock
            val target = entryFile(key)
            val staging = File(directory, "$key.${UUID.randomUUID().toString().replace("-", "")}.tmp")
            try {
                staging.writeBytes(audio)
                staging.setLastModified(clock())
                moveAtomically(staging, target)
                target.setLastModified(clock())
            } catch (_: Exception) {
                staging.delete()
                return@withLock
            }
            pruneLocked(clock())
        }
    }

    suspend fun invalidate(config: MediaConfig, text: String) = withContext(Dispatchers.IO) {
        val key = keyFor(config, text)
        mutex.withLock {
            entryFile(key).delete()
        }
    }

    /** 清理过期缓存、残留临时文件及超出容量上限的旧条目。 */
    suspend fun prune() = withContext(Dispatchers.IO) {
        mutex.withLock {
            pruneLocked(clock())
        }
    }

    /** 清空全部朗读音频缓存（如执行「删除所有数据」时调用）。 */
    suspend fun clear() = withContext(Dispatchers.IO) {
        mutex.withLock {
            directory.listFiles()?.forEach { it.deleteRecursively() }
        }
    }

    private fun entryFile(key: String): File = File(directory, "$key.mp3")

    private fun isExpired(lastModified: Long, now: Long): Boolean =
        lastModified <= 0L || now - lastModified > ttlMillis

    private fun pruneLocked(now: Long) {
        val files = directory.listFiles() ?: return
        val valid = mutableListOf<Pair<File, Long>>()
        var totalBytes = 0L
        for (file in files) {
            if (!file.isFile) {
                file.deleteRecursively()
                continue
            }
            if (file.name.endsWith(".tmp") || !file.name.endsWith(".mp3")) {
                file.delete()
                continue
            }
            val size = file.length()
            val modified = file.lastModified()
            if (size <= 0L || size > MediaApi.MAX_AUDIO || isExpired(modified, now)) {
                file.delete()
                continue
            }
            valid += file to modified
            totalBytes += size
        }
        if (totalBytes <= maxBytes) return
        valid.sortBy { it.second }
        for ((file, _) in valid) {
            if (totalBytes <= maxBytes) break
            val size = file.length()
            if (file.delete()) {
                totalBytes -= size
            }
        }
    }

    private fun moveAtomically(source: File, target: File) {
        try {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: Exception) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        /** 默认缓存有效期：7 天。 */
        const val DEFAULT_TTL_MS: Long = 7L * 24 * 60 * 60 * 1_000L

        /** 默认最大缓存占用：128 MB（约可容纳数小时的 24kHz MP3 语音）。 */
        const val DEFAULT_MAX_BYTES: Long = 128L * 1024 * 1024

        private const val CACHE_DIR_NAME = "tts-cache"
        private const val CACHE_SCHEMA = "v2"

        fun directory(context: Context): File = File(context.applicationContext.cacheDir, CACHE_DIR_NAME)

        fun default(context: Context): CloudSpeechCache = CloudSpeechCache(directory(context))

        internal fun keyFor(config: MediaConfig, text: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
            fun feed(field: String) {
                val bytes = field.toByteArray(Charsets.UTF_8)
                digest.update("${bytes.size}:".toByteArray(Charsets.US_ASCII))
                digest.update(bytes)
                digest.update('|'.code.toByte())
            }
            if (config.useCompatibleTts) {
                feed("$CACHE_SCHEMA/audio/speech")
                feed(serviceBase(config.ttsBaseUrl, "tts"))
                feed(config.ttsVoice.trim())
                feed(config.ttsCompatibleModel.trim())
                feed(config.compatibleSpeechSpeed.toString())
            } else {
                // 保持火山朗读原有的磁盘缓存键。
                feed(CACHE_SCHEMA)
                feed(config.speakerId.trim())
                feed(config.ttsModel.trim())
                feed(config.speechRate.toString())
                feed(config.ttsLoudnessRate.coerceIn(-50, 100).toString())
                feed((config.effectiveTtsTone ?: SpeechToneMode.OFF).name)
            }
            feed(text)
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
