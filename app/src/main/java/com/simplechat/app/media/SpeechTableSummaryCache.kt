package com.simplechat.app.media

import android.content.Context
import com.simplechat.app.ui.chat.SpeechBlock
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
 * 表格口语摘要的本地磁盘缓存。
 *
 * 与 [CloudSpeechCache] 分目录存放（避免混入 MP3 缓存目录），同样遵循 7 天有效期、
 * 原子临时文件写入、最旧优先淘汰，且绝不把任何密钥写进缓存键或磁盘内容。
 */
class SpeechTableSummaryCache(
    private val directory: File,
    private val ttlMillis: Long = DEFAULT_TTL_MS,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
    private val clock: () -> Long = System::currentTimeMillis,
    private val ownerExists: suspend (String) -> Boolean = { true },
) {
    private val mutex = Mutex()

    internal suspend fun get(block: SpeechBlock.Table): String? = withContext(Dispatchers.IO) {
        val key = keyFor(block)
        mutex.withLock {
            val file = entryFile(key)
            if (!file.isFile) return@withLock null
            val now = clock()
            val length = file.length()
            if (length <= 0L || length > MAX_ENTRY_BYTES || isExpired(file.lastModified(), now)) {
                file.delete()
                return@withLock null
            }
            runCatching { file.readText(Charsets.UTF_8) }
                .onFailure { file.delete() }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
        }
    }

    internal suspend fun put(block: SpeechBlock.Table, summary: String) = withContext(Dispatchers.IO) {
        val bytes = summary.toByteArray(Charsets.UTF_8)
        if (bytes.isEmpty() || bytes.size > MAX_ENTRY_BYTES) return@withContext
        val key = keyFor(block)
        mutex.withLock {
            // 删除事务先提交，再取同一把锁清缓存。晚到的生成结果不能重建已删除的文件。
            if (block.messageId?.let { !ownerExists(it) } == true) return@withLock
            if (!directory.exists() && !directory.mkdirs()) return@withLock
            val target = entryFile(key)
            val staging = File(directory, "$key.${UUID.randomUUID().toString().replace("-", "")}.tmp")
            try {
                staging.writeBytes(bytes)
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

    internal suspend fun removeMessages(ids: Set<String>) = withContext(Dispatchers.IO) {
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

    private fun entryFile(key: String): File = File(directory, "$key.txt")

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
            if ('-' !in file.name || !file.name.endsWith(".txt")) {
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
        private const val MAX_ENTRY_BYTES: Int = 16 * 1024
        private const val CACHE_DIR_NAME = "tts-table-cache"
        private const val CACHE_SCHEMA = "v1"

        fun directory(context: Context): File = File(context.applicationContext.cacheDir, CACHE_DIR_NAME)

        fun default(context: Context, ownerExists: suspend (String) -> Boolean): SpeechTableSummaryCache =
            SpeechTableSummaryCache(directory(context), ownerExists = ownerExists)

        private fun ownerKey(id: String): String = MessageDigest.getInstance("SHA-256")
            .digest(id.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

        internal fun keyFor(block: SpeechBlock.Table): String {
            val digest = MessageDigest.getInstance("SHA-256")
            fun feed(field: String) {
                val bytes = field.toByteArray(Charsets.UTF_8)
                digest.update("${bytes.size}:".toByteArray(Charsets.US_ASCII))
                digest.update(bytes)
                digest.update('|'.code.toByte())
            }
            feed(CACHE_SCHEMA)
            feed(PROMPT_VERSION)
            feed(block.table.rawMarkdown)
            feed(block.contextBefore)
            feed(block.contextAfter)
            val contentKey = digest.digest().joinToString("") { "%02x".format(it) }
            return "${block.messageId?.let(::ownerKey) ?: "unowned"}-$contentKey"
        }
    }
}

private const val PROMPT_VERSION = "v1"
