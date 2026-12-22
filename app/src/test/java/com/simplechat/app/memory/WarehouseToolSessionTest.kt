package com.simplechat.app.memory

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class WarehouseToolSessionTest {
    private val archivedAt = 1_800_000_000_000L
    private var now = archivedAt + 1L
    private val brief = WarehouseEntry(
        entry = MemoryEntry(id = "brief", content = "周末去画室", category = "daily"),
        archivedAt = archivedAt,
        keywords = listOf("水彩"),
    )
    private val cluster = CompressedCluster(
        id = "summary", topic = "兴趣", category = "preference", summary = "喜欢水彩",
        keywords = listOf("画画"), compressedAt = archivedAt,
    )
    private var warehouse = MemoryWarehouseState(
        entries = listOf(brief), clusters = listOf(cluster),
        pending = listOf(WarehouseEntry(MemoryEntry(id = "pending", content = "水彩待提炼原文"), archivedAt)),
    )
    private var reads = 0
    private val restores = mutableListOf<String>()
    private fun tools(readOnly: Boolean = false, backendStatus: String = "promoted") = MemoryToolSession(
        conversationId = "c", messageId = "m", userText = "聊聊水彩",
        read = { MemoryState(entries = listOf(MemoryEntry(id = "active", content = "今天画水彩"))) },
        save = { _, _ -> error("unexpected save") }, reportError = { error(it) },
        nowMs = { now }, readOnly = readOnly, aliasOf = { "M-" + it.id },
        readWarehouse = { reads++; warehouse },
        restore = { id ->
            restores += id
            PromoteResult(backendStatus, entry = brief.entry.takeIf { backendStatus == "promoted" })
        },
    )

    private suspend fun MemoryToolSession.lookup(args: String) =
        Json.parseToJsonElement(execute("read_memories", args)).jsonObject

    private suspend fun MemoryToolSession.restoreStatus(id: String): String =
        Json.parseToJsonElement(execute("restore_memory", """{"memory_id":"$id"}"""))
            .jsonObject.getValue("status").jsonPrimitive.content

    @Test fun `keyword searches include the archive but empty and opted out searches never read it`() = runBlocking {
        val tools = tools()
        assertEquals(0, reads)
        for (args in listOf("{}", """{"query":"水彩","include_archive":false}""")) {
            val result = tools.lookup(args)
            assertEquals(1, result.getValue("entries").jsonArray.size)
            assertFalse("warehouse_entries" in result)
        }
        assertEquals(0, reads)
        val result = tools.lookup("""{"query":"水彩"}""")
        assertEquals(1, reads)
        val hit = result.getValue("warehouse_entries").jsonArray.single().jsonObject
        assertEquals("水彩", hit.getValue("keywords").jsonArray.single().jsonPrimitive.content)
        assertTrue(hit.getValue("can_restore").jsonPrimitive.boolean)
        val summary = result.getValue("compressed_matches").jsonArray.single().jsonObject
        assertEquals("喜欢水彩", summary.getValue("summary").jsonPrimitive.content)
        assertFalse("matched_raw_entries" in summary || "raw_count" in summary)
        assertFalse(result.toString().contains("待提炼原文"))
        for (id in listOf("summary", "pending", "active")) assertEquals("read_required", tools.restoreStatus(id))
        assertTrue(restores.isEmpty())
    }

    @Test fun `daily filters only briefs and a visible alias can return only after the read batch`() = runBlocking {
        val tools = tools()
        tools.onToolBatchStart()
        val result = tools.lookup("""{"category":"daily"}""")
        assertTrue(result.getValue("entries").jsonArray.isEmpty())
        assertTrue(result.getValue("compressed_matches").jsonArray.isEmpty())
        val alias = result.getValue("warehouse_entries").jsonArray.single().jsonObject.getValue("ref_id").jsonPrimitive.content
        assertEquals("read_required", tools.restoreStatus(alias))
        tools.onToolBatchEnd()
        now = brief.restoreUntilMs - 1
        assertEquals("restored", tools.restoreStatus(alias))
        assertEquals(listOf("brief"), restores)
        val save = tools.definitions.single { it.function["name"]?.jsonPrimitive?.content == "save_memory" }
        assertFalse("daily" in save.function.toString())
    }

    @Test fun `restore rechecks the seven day boundary even after a successful lookup`() = runBlocking {
        val tools = tools()
        tools.lookup("""{"include_archive":true}""")
        now = brief.restoreUntilMs
        assertEquals("expired", tools.restoreStatus("brief"))
        val result = tools.lookup("""{"query":"水彩"}""")
        val hit = result.getValue("warehouse_entries").jsonArray.single().jsonObject
        assertFalse(hit.getValue("can_restore").jsonPrimitive.boolean)
        assertTrue(restores.isEmpty())
    }

    @Test fun `concurrent expiry or compression invalidates the previously visible brief`() = runBlocking {
        for (status in listOf("expired", "not_found")) {
            val tools = tools(backendStatus = status)
            tools.lookup("""{"include_archive":true}""")
            assertEquals(status, tools.restoreStatus("brief"))
            assertEquals("read_required", tools.restoreStatus("brief"))
        }
        assertEquals(listOf("brief", "brief"), restores)
    }

    @Test fun `a subsequent lookup drops stale ids and read only mode cannot promote`() = runBlocking {
        val readOnly = tools(readOnly = true)
        val result = readOnly.lookup("""{"include_archive":true}""")
        assertFalse(result.getValue("warehouse_entries").jsonArray.single().jsonObject.getValue("can_restore").jsonPrimitive.boolean)
        assertEquals("unavailable", readOnly.restoreStatus("brief"))
        val tools = tools()
        tools.lookup("""{"include_archive":true}""")
        warehouse = warehouse.copy(entries = emptyList())
        tools.lookup("""{"query":"水彩"}""")
        assertEquals("read_required", tools.restoreStatus("brief"))
        assertTrue(restores.isEmpty())
    }
}
