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
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * 语音口语精简结果的本地磁盘缓存。
 *
 * 按 `(messageId, contentHash)` 落盘保存精简后的分段口语列表（JSON 数组），
 * 采用原子临时文件写入、互斥锁、有效期与容量上限淘汰，且绝不把任何密钥写进缓存键或磁盘内容。
 */
class SpeechCondenseCache(
    private val directory: File,
    private val ttlMillis: Long = DEFAULT_TTL_MS,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
    private val clock: () -> Long = System::currentTimeMillis,
    internal val ownerExists: suspend (String) -> Boolean = { true },
) {
    private val mutex = Mutex()

    fun contentHash(raw: String): String = Companion.contentHash(raw)

    suspend fun get(messageId: String, contentHash: String): List<String>? = withContext(Dispatchers.IO) {
        if (messageId.isBlank() || contentHash.isBlank()) return@withContext null
        val key = entryKey(messageId, contentHash)
        mutex.withLock {
            val file = entryFile(key)
            if (!file.isFile) return@withLock null
            val now = clock()
            val length = file.length()
            if (length <= 0L || length > MAX_ENTRY_BYTES || isExpired(file.lastModified(), now)) {
                file.delete()
                return@withLock null
            }
            val decoded = runCatching {
                json.decodeFromString(segmentsSerializer, file.readText(Charsets.UTF_8))
            }.onFailure { file.delete() }.getOrNull() ?: return@withLock null
            decoded.map(String::trim).filter(String::isNotEmpty).takeIf { it.isNotEmpty() }
                ?: run {
                    file.delete()
                    null
                }
        }
    }

    suspend fun put(messageId: String, contentHash: String, segments: List<String>) = withContext(Dispatchers.IO) {
        if (messageId.isBlank() || contentHash.isBlank()) return@withContext
        val cleaned = segments.map(String::trim).filter(String::isNotEmpty)
        if (cleaned.isEmpty()) return@withContext
        val bytes = json.encodeToString(segmentsSerializer, cleaned).toByteArray(Charsets.UTF_8)
        if (bytes.isEmpty() || bytes.size > MAX_ENTRY_BYTES) return@withContext
        val key = entryKey(messageId, contentHash)
        mutex.withLock {
            // 删除事务先提交，再取同一把锁清缓存；晚到的生成结果不能重建已删除消息的缓存。
            if (!ownerExists(messageId)) return@withLock
            if (!directory.exists() && !directory.mkdirs()) return@withLock
            val target = entryFile(key)
            val staging = File(directory, "$key.${UUID.randomUUID().toString().replace("-", "")}.tmp")
            try {
                staging.writeBytes(bytes)
                val now = clock()
                staging.setLastModified(now)
                moveAtomically(staging, target)
                target.setLastModified(now)
            } catch (_: Exception) {
                staging.delete()
                return@withLock
            }
            pruneLocked(clock())
        }
    }

    suspend fun removeMessages(ids: Set<String>) = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext
        mutex.withLock {
            val files = directory.listFiles()
            if (files.isNullOrEmpty()) return@withLock
            val owners = ids.mapTo(hashSetOf(), ::ownerKey)
            files.forEach { file ->
                if (file.name.substringBefore('-') in owners) file.delete()
            }
        }
    }

    suspend fun prune() = withContext(Dispatchers.IO) {
        mutex.withLock {
            pruneLocked(clock())
        }
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        mutex.withLock {
            directory.listFiles()?.forEach { it.deleteRecursively() }
        }
    }

    private fun entryFile(key: String): File = File(directory, "$key.json")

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
            if ('-' !in file.name || !file.name.endsWith(".json")) {
                file.delete()
                continue
            }
            val size = file.length()
            val modified = file.lastModified()
            if (size <= 0L || size > MAX_ENTRY_BYTES || isExpired(modified, now)) {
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
        const val DEFAULT_TTL_MS: Long = 7L * 24 * 60 * 60 * 1_000L
        const val DEFAULT_MAX_BYTES: Long = 8L * 1024 * 1024
        private const val MAX_ENTRY_BYTES: Int = 64 * 1024
        private const val CACHE_DIR_NAME = "tts-condense-cache"
        private const val CACHE_SCHEMA = "v1"
        private const val PROMPT_VERSION = "v1"

        private val json = Json { ignoreUnknownKeys = true }
        private val segmentsSerializer = ListSerializer(String.serializer())
        private val hexSha256Regex = Regex("^[0-9a-f]{64}$")

        fun directory(context: Context): File = File(context.applicationContext.cacheDir, CACHE_DIR_NAME)

        fun default(context: Context, ownerExists: suspend (String) -> Boolean): SpeechCondenseCache =
            SpeechCondenseCache(directory(context), ownerExists = ownerExists)

        fun contentHash(raw: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
            fun feed(field: String) {
                val bytes = field.toByteArray(Charsets.UTF_8)
                digest.update("${bytes.size}:".toByteArray(Charsets.US_ASCII))
                digest.update(bytes)
                digest.update('|'.code.toByte())
            }
            feed(CACHE_SCHEMA)
            feed(PROMPT_VERSION)
            feed(raw)
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        private fun sha256Hex(value: String): String = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

        private fun ownerKey(id: String): String = sha256Hex(id)

        private fun entryKey(messageId: String, contentHash: String): String {
            val safeHash = if (hexSha256Regex.matches(contentHash)) contentHash else sha256Hex(contentHash)
            return "${ownerKey(messageId)}-$safeHash"
        }
    }
}
