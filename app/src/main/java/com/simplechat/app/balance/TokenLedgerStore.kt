package com.simplechat.app.balance

import android.content.Context
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * 轻量本地 Token 消费流水账本（追加写 `filesDir/token_ledger.jsonl`，零 Room 迁移）。
 *
 * 所有落盘与裁剪操作串行调度在 `Dispatchers.IO.limitedParallelism(1)`，避免回复收尾阻塞主线程。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TokenLedgerStore(context: Context) {

    private val file = File(context.applicationContext.filesDir, "token_ledger.jsonl")
    private val imageFile = File(context.applicationContext.filesDir, "image_ledger.jsonl")
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()
    private val ioDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val ioScope = CoroutineScope(SupervisorJob() + ioDispatcher)

    fun append(entry: TokenLedgerEntry) {
        if (entry.promptTokens <= 0 && entry.completionTokens <= 0) return
        ioScope.launch {
            val line = json.encodeToString(TokenLedgerEntry.serializer(), entry)
            synchronized(lock) {
                runCatching {
                    file.parentFile?.mkdirs()
                    file.appendText(line + "\n", Charsets.UTF_8)
                    if (file.length() > MAX_FILE_BYTES) {
                        trimOldEntriesLocked(file)
                    }
                }
            }
        }
    }

    suspend fun appendImage(entry: ImageUsageEntry): Unit = withContext(ioDispatcher) {
        val line = json.encodeToString(ImageUsageEntry.serializer(), entry)
        synchronized(lock) {
            runCatching {
                imageFile.parentFile?.mkdirs()
                imageFile.appendText(line + "\n", Charsets.UTF_8)
                if (imageFile.length() > MAX_FILE_BYTES) {
                    trimOldEntriesLocked(imageFile)
                }
            }
        }
    }

    suspend fun readSince(sinceEpochMs: Long): List<TokenLedgerEntry> = withContext(ioDispatcher) {
        synchronized(lock) {
            if (!file.isFile) return@synchronized emptyList()
            runCatching {
                file.readLines(Charsets.UTF_8).mapNotNull { line ->
                    val trimmed = line.trim()
                    if (trimmed.isEmpty()) null
                    else runCatching { json.decodeFromString(TokenLedgerEntry.serializer(), trimmed) }.getOrNull()
                }.filter { it.createdAt >= sinceEpochMs }
            }.getOrDefault(emptyList())
        }
    }

    suspend fun readBetween(sinceEpochMs: Long, untilEpochMs: Long): List<TokenLedgerEntry> =
        readSince(sinceEpochMs).filter { it.createdAt <= untilEpochMs }

    suspend fun readImagesSince(sinceEpochMs: Long): List<ImageUsageEntry> = withContext(ioDispatcher) {
        synchronized(lock) {
            if (!imageFile.isFile) return@synchronized emptyList()
            runCatching {
                imageFile.readLines(Charsets.UTF_8).mapNotNull { line ->
                    val trimmed = line.trim()
                    if (trimmed.isEmpty()) null
                    else runCatching { json.decodeFromString(ImageUsageEntry.serializer(), trimmed) }.getOrNull()
                }.filter { it.createdAt >= sinceEpochMs }
            }.getOrDefault(emptyList())
        }
    }

    suspend fun readImagesBetween(sinceEpochMs: Long, untilEpochMs: Long): List<ImageUsageEntry> =
        readImagesSince(sinceEpochMs).filter { it.createdAt <= untilEpochMs }

    internal suspend fun restore(tokens: List<TokenLedgerEntry>, images: List<ImageUsageEntry>): Int = withContext(ioDispatcher) {
        synchronized(lock) {
            fun <T> merge(target: File, entries: List<T>, serializer: kotlinx.serialization.KSerializer<T>, id: (T) -> String): Int {
                if (entries.isEmpty()) return 0
                val seen = mutableSetOf<String>()
                if (target.isFile) target.forEachLine { line ->
                    runCatching { id(json.decodeFromString(serializer, line)) }.getOrNull()?.let(seen::add)
                }
                val missing = entries.filter { id(it).isNotBlank() && seen.add(id(it)) }
                if (missing.isNotEmpty()) {
                    target.appendText(missing.joinToString(separator = "\n", postfix = "\n") { json.encodeToString(serializer, it) })
                    if (target.length() > MAX_FILE_BYTES) trimOldEntriesLocked(target)
                }
                return missing.size
            }
            merge(file, tokens, TokenLedgerEntry.serializer()) { it.messageId } +
                merge(imageFile, images, ImageUsageEntry.serializer()) { it.id }
        }
    }

    private fun trimOldEntriesLocked(target: File) {
        val lines = runCatching { target.readLines(Charsets.UTF_8) }.getOrNull() ?: return
        if (lines.size <= MAX_KEPT_LINES) return
        val kept = lines.takeLast(MAX_KEPT_LINES)
        target.writeText(kept.joinToString("\n", postfix = "\n"), Charsets.UTF_8)
    }

    private companion object {
        const val MAX_FILE_BYTES = 2L * 1024 * 1024
        const val MAX_KEPT_LINES = 8_000
    }
}
