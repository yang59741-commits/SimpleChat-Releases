package com.simplechat.app.balance

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

/** 两个 JSONL 账本的读、改、替换都在同一串行 IO 调度器上完成，中间没有挂起点。 */
@OptIn(ExperimentalCoroutinesApi::class)
class TokenLedgerStore internal constructor(dir: File) {
    constructor(context: Context) : this(context.applicationContext.filesDir)

    private val tokens = LedgerFile(
        File(dir, "token_ledger.jsonl"), TokenLedgerEntry.serializer(),
        TokenLedgerEntry::messageId, TokenLedgerEntry::createdAt,
    )
    private val images = LedgerFile(
        File(dir, "image_ledger.jsonl"), ImageUsageEntry.serializer(),
        ImageUsageEntry::id, ImageUsageEntry::createdAt,
    )
    private val ioDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val ioScope = CoroutineScope(SupervisorJob() + ioDispatcher)

    fun append(entry: TokenLedgerEntry) {
        if (entry.promptTokens <= 0 && entry.completionTokens <= 0) return
        ioScope.launch { tokens.append(entry) }
    }

    suspend fun appendImage(entry: ImageUsageEntry): Unit = withContext(ioDispatcher) {
        images.append(entry)
    }

    suspend fun readSince(sinceEpochMs: Long): List<TokenLedgerEntry> =
        withContext(ioDispatcher) { tokens.readSince(sinceEpochMs) }

    suspend fun readBetween(sinceEpochMs: Long, untilEpochMs: Long): List<TokenLedgerEntry> =
        readSince(sinceEpochMs).filter { it.createdAt <= untilEpochMs }

    suspend fun readImagesSince(sinceEpochMs: Long): List<ImageUsageEntry> =
        withContext(ioDispatcher) { images.readSince(sinceEpochMs) }

    suspend fun readImagesBetween(sinceEpochMs: Long, untilEpochMs: Long): List<ImageUsageEntry> =
        readImagesSince(sinceEpochMs).filter { it.createdAt <= untilEpochMs }

    internal suspend fun restore(tokens: List<TokenLedgerEntry>, images: List<ImageUsageEntry>): Int =
        withContext(ioDispatcher) { this@TokenLedgerStore.tokens.merge(tokens) + this@TokenLedgerStore.images.merge(images) }
}

private const val MAX_BYTES = 2 * 1024 * 1024
private const val MAX_LINES = 8_000
private const val LF: Byte = 10
private val json = Json { ignoreUnknownKeys = true }

private class LedgerFile<T : Any>(
    private val file: File,
    private val serializer: KSerializer<T>,
    private val id: (T) -> String,
    private val createdAt: (T) -> Long,
) {
    fun append(entry: T) {
        val bytes = encode(entry)
        if (bytes.size > MAX_BYTES) return
        try {
            val previous = tail(MAX_BYTES - bytes.size, MAX_LINES - 1)
            replace(listOf(previous, bytes))
        } catch (error: IOException) {
            Log.w("TokenLedger", "账本写入失败，保留旧文件", error)
        }
    }

    fun readSince(since: Long): List<T> = try {
        entries().filter { createdAt(it) >= since }
    } catch (error: IOException) {
        Log.w("TokenLedger", "账本读取失败", error)
        emptyList()
    }

    private fun entries(): List<T> = tail(MAX_BYTES, MAX_LINES).decodeToString().lineSequence().mapNotNull { line ->
        if (line.isBlank()) return@mapNotNull null
        try {
            json.decodeFromString(serializer, line)
        } catch (_: IllegalArgumentException) {
            null // 兼容旧版追加写被中断时留下的残行。
        }
    }.toList()

    fun merge(incoming: List<T>): Int {
        if (incoming.isEmpty()) return 0
        val current = entries()
        val localIds = current.mapTo(HashSet(), id)
        val seen = HashSet<String>()
        val fresh = incoming.filter { id(it).let { key -> key.isNotBlank() && key !in localIds && seen.add(key) } }
        if (fresh.isEmpty()) return 0

        // 老备份不能挤掉本机更新的记录。先选中最新的完整行，再按正序写回。
        val kept = ArrayDeque<ByteArray>()
        var remaining = MAX_BYTES
        var restored = 0
        for (entry in (current + fresh).sortedBy(createdAt).asReversed()) {
            val bytes = encode(entry)
            if (bytes.size > MAX_BYTES) continue
            if (bytes.size > remaining) break
            kept.addFirst(bytes)
            remaining -= bytes.size
            if (id(entry) !in localIds) restored++
            if (kept.size == MAX_LINES) break
        }
        if (restored > 0) replace(kept)
        return restored
    }

    private fun encode(entry: T): ByteArray = (json.encodeToString(serializer, entry) + "\n").encodeToByteArray()

    /** 最多读取尾部配额加一个边界字节，避免旧文件的超长行被整行加载或从 UTF-8 中间截断。 */
    private fun tail(maxBytes: Int, maxLines: Int): ByteArray {
        if (maxBytes == 0 || !file.isFile) return byteArrayOf()
        return RandomAccessFile(file, "r").use { input ->
            val length = input.length()
            var end = minOf(length, maxBytes + 1L).toInt()
            if (end == 0) return@use byteArrayOf()
            val offset = length - end
            val data = ByteArray(end + 1)
            input.seek(offset)
            input.readFully(data, 0, end)
            if (data[end - 1] != LF) data[end++] = LF

            var start = end
            for (i in 1..maxLines) {
                var boundary = start - 2
                while (boundary >= 0 && data[boundary] != LF) boundary--
                if (boundary < 0 && offset > 0) break
                if (end - (boundary + 1) > maxBytes) break
                start = boundary + 1
                if (start == 0) break
            }
            data.copyOfRange(start, end)
        }
    }

    private fun replace(lines: Iterable<ByteArray>) {
        file.parentFile?.mkdirs()
        val temp = File.createTempFile(file.name, ".tmp", file.parentFile)
        try {
            temp.outputStream().buffered().use { output -> lines.forEach { output.write(it) } }
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }
}
