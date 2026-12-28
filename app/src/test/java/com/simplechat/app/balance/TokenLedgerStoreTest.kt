package com.simplechat.app.balance

import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TokenLedgerStoreTest {
    @get:Rule val folder = TemporaryFolder()

    private fun token(n: Int) = TokenLedgerEntry("m$n", "c", "model", 10, 5, createdAt = n.toLong())
    private fun image(n: Int, model: String = "model") = ImageUsageEntry("i$n", model, createdAt = n.toLong())

    @Test
    fun restoreDeduplicatesBothLedgersAndOnlyCountsRetainedEntries() = runBlocking {
        val store = TokenLedgerStore(folder.root)
        assertEquals(2, store.restore(listOf(token(8002)), listOf(image(1))))
        val tokens = (1..8002).map(::token) + token(20) + token(8003).copy(messageId = "")
        assertEquals(8000, store.restore(tokens, listOf(image(1), image(2), image(2))))
        assertEquals((3..8002).map(::token), store.readSince(0))
        assertEquals(listOf(image(1), image(2)), store.readImagesSince(0))
        assertEquals(0, store.restore(tokens, listOf(image(2))))
        val file = File(folder.root, "token_ledger.jsonl")
        assertTrue(file.length() < 2 * 1024 * 1024)
        assertEquals(8000, file.useLines { it.count() })
    }

    @Test
    fun appendCountsNewlinesAndUtf8AndSkipsAnOversizedRecord() = runBlocking {
        val store = TokenLedgerStore(folder.root)
        val file = File(folder.root, "image_ledger.jsonl")
        val limit = 2 * 1024 * 1024
        val first = image(1, "语言模型")
        store.appendImage(first)
        val overhead = Json.encodeToString(ImageUsageEntry.serializer(), image(2, "")).encodeToByteArray().size + 1
        val exact = image(2, "x".repeat(limit - file.length().toInt() - overhead))
        store.appendImage(exact)
        assertEquals(limit.toLong(), file.length())
        assertEquals(listOf(first, exact), store.readImagesSince(0))
        store.appendImage(image(3, "图".repeat(700_000)))
        assertEquals(listOf(first, exact), store.readImagesSince(0))
        store.appendImage(image(4, "双字更长的图像模型"))
        assertEquals(listOf(image(4, "双字更长的图像模型")), store.readImagesSince(0))
        assertEquals(listOf(file.name), folder.root.list().orEmpty().toList())
    }

    @Test
    fun oldHugePrefixIsSkippedAndLastUnterminatedRecordIsPreserved() = runBlocking {
        val file = File(folder.root, "image_ledger.jsonl")
        RandomAccessFile(file, "rw").use {
            it.seek(16L * 1024 * 1024)
            it.writeBytes("\n")
            it.write(Json.encodeToString(ImageUsageEntry.serializer(), image(1)).encodeToByteArray())
        }
        val store = TokenLedgerStore(folder.root)
        assertEquals(listOf(image(1)), store.readImagesSince(0))
        store.appendImage(image(2))
        assertEquals(listOf(image(1), image(2)), store.readImagesSince(0))
        assertTrue(file.length() < 1024)
    }

    @Test
    fun concurrentAppendsKeepNewestEightThousandRowsBelowByteLimit() = runBlocking {
        val store = TokenLedgerStore(folder.root)
        store.restore(emptyList(), (1..8000).map { image(it) })
        (8001..8010).map { async { store.appendImage(image(it)) } }.awaitAll()
        val entries = store.readImagesSince(0)
        assertEquals(8000, entries.size)
        assertEquals((11..8010).toSet(), entries.map { it.createdAt.toInt() }.toSet())
    }
}
