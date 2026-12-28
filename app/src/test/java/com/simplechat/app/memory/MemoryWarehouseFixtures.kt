package com.simplechat.app.memory

import java.io.File
import java.nio.file.Files
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Before

abstract class MemoryWarehouseFixtures {
    protected lateinit var tempDir: File
        private set

    protected val baseNowMs = 1_800_000_000_000L
    protected val oldEnoughMs = baseNowMs - MemoryTiering.MIN_STALE_AGE_MS - 10_000L

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("memory-warehouse-test").toFile()
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    protected fun coldEntries(count: Int = 201) = List(count) { i ->
        WarehouseEntry(
            MemoryEntry(id = "cold-$i", content = "Test item $i:".padEnd(500, '文'), updatedAt = oldEnoughMs),
            archivedAt = oldEnoughMs + i,
        )
    }

    protected fun grouping(prompt: String): String {
        val sources = Json.parseToJsonElement(prompt).jsonArray.take(2)
        val ids = sources.joinToString(",") { it.jsonObject.getValue("id").toString() }
        return """{"clusters":[{"source_ids":[$ids],"topic":"Test","summary":"Test pair"}]}"""
    }
}
