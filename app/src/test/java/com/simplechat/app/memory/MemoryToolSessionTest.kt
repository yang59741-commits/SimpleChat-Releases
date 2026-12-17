package com.simplechat.app.memory

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class MemoryToolSessionTest {
    private val old = MemoryEntry(id = "language", content = "默认中文", updatedAt = 1, topic = "回答语言")
    private fun write(content: String = "默认中文，技术名词保留英文", id: String? = "language") =
        MemoryWrite(content, "回答语言", "preference", "技术名词保留英文", "conversation", "user-message", id)

    @Test fun `legacy entries deserialize without losing identity or content`() {
        val entry = Json.decodeFromString<MemoryEntry>("""{"id":"legacy","content":"中文","updatedAt":3,"sourceConversationId":"source"}""")
        assertEquals("legacy", entry.id)
        assertEquals("中文", entry.content)
        assertEquals("", entry.topic)
        assertEquals("", entry.sourceMessageId)
    }

    @Test fun `same topic updates original identity and preserves other entries`() {
        val unrelated = MemoryEntry(content = "喜欢猫")
        val state = MemoryState(entries = listOf(old, unrelated))
        val (next, result) = MemoryRules.saveFromTool(state, write(), state.entries)
        assertEquals("updated", result.status)
        assertEquals(2, next.entries.size)
        assertEquals(old.id, next.entries.first().id)
        assertEquals("user-message", next.entries.first().sourceMessageId)
        assertEquals("conversation", next.entries.first().sourceConversationId)
        assertEquals("技术名词保留英文", next.entries.first().evidence)
        assertSame(unrelated, next.entries.last())
        val (same, duplicate) = MemoryRules.saveFromTool(next, write(" 默认中文，技术名词保留英文 "), next.entries)
        assertEquals("existing", duplicate.status)
        assertSame(next, same)
    }

    @Test fun `same topic creation requires original id instead of appending`() {
        val state = MemoryState(entries = listOf(old))
        val (next, result) = MemoryRules.saveFromTool(state, write(id = null), state.entries)
        assertSame(state, next)
        assertEquals("update_required", result.status)
        assertEquals(old.id, result.entry?.id)
    }

    @Test fun `manual edits deletions and concurrent creations require reread`() {
        val snapshot = listOf(old)
        listOf(
            MemoryState(entries = listOf(old.copy(content = "手动编辑"))),
            MemoryState(),
        ).forEach { state ->
            val (next, result) = MemoryRules.saveFromTool(state, write(), snapshot)
            assertSame(state, next)
            assertEquals("conflict", result.status)
        }
        val current = MemoryState(entries = snapshot + MemoryEntry(content = "新加入"))
        val (next, result) = MemoryRules.saveFromTool(current, write(id = null), snapshot)
        assertSame(current, next)
        assertEquals("conflict", result.status)
    }

    @Test fun `full pinned library allows updates, unpinned full library evicts, and disabled library never writes`() {
        val fullPinned = MemoryState(
            entries = listOf(old.copy(pinned = true)) + (1 until MemoryRules.MAX_ENTRIES).map {
                MemoryEntry(content = "条目$it", pinned = true)
            },
        )
        assertEquals("updated", MemoryRules.saveFromTool(fullPinned, write(), fullPinned.entries).second.status)
        val newTopic = write(id = null).copy(topic = "其他话题")
        assertEquals("full", MemoryRules.saveFromTool(fullPinned, newTopic, fullPinned.entries).second.status)
        val disabled = fullPinned.copy(enabled = false)
        assertSame(disabled, MemoryRules.saveFromTool(disabled, write(), fullPinned.entries).first)
        assertEquals("disabled", MemoryRules.saveFromTool(disabled, write(), fullPinned.entries).second.status)

        val fullUnpinned = MemoryState(
            entries = listOf(old) + (1 until MemoryRules.MAX_ENTRIES).map {
                MemoryEntry(id = "e-$it", content = "条目$it", updatedAt = it.toLong(), category = "goal")
            },
        )
        val (afterEvict, evictResult) = MemoryRules.saveFromTool(fullUnpinned, newTopic, fullUnpinned.entries)
        assertEquals("saved", evictResult.status)
        assertNotNull(evictResult.evictedEntry)
        assertEquals(MemoryRules.MAX_ENTRIES, afterEvict.entries.size)
    }

    @Test fun `session requires full read and grounded evidence before writes`() = runBlocking {
        var state = MemoryState(entries = listOf(old))
        var writes = 0
        val session = MemoryToolSession("conversation", "message", "以后技术名词保留英文，另外我喜欢简洁排版", { state }, { request, snapshot ->
            writes++
            val (next, result) = MemoryRules.saveFromTool(state, request, snapshot)
            state = next
            result
        }, { error("No error expected") })
        fun status(raw: String) = Json.parseToJsonElement(raw).jsonObject["status"]!!.jsonPrimitive.content
        val args = """{"content":"默认中文，技术名词保留英文","topic":"回答语言","category":"preference","evidence":"技术名词保留英文","memory_id":"language"}"""
        val secondSave = """{"content":"喜欢简洁排版","topic":"输出格式","category":"preference","evidence":"我喜欢简洁排版"}"""
        val thirdSave = """{"content":"回复重点先给结论","topic":"表达顺序","category":"preference","evidence":"我喜欢简洁排版"}"""
        assertEquals("read_required", status(session.execute("save_memory", args)))
        val read = Json.parseToJsonElement(session.execute("read_memories", "{}")).jsonObject
        val instruction = read["instruction"]!!.jsonPrimitive.content
        assertTrue("【记忆：ref_id】" in instruction)
        assertTrue("按照约定" in instruction)
        assertTrue("按照约定" in session.policy)
        assertEquals("language", read["entries"]!!.jsonArray.single().jsonObject["memory_id"]!!.jsonPrimitive.content)
        val ungrounded = Json.parseToJsonElement(args).jsonObject.toMutableMap().apply { put("evidence", JsonPrimitive("伪造证据")) }
        assertEquals("rejected", status(session.execute("save_memory", JsonObject(ungrounded).toString())))
        assertEquals(0, writes)
        // First actual mutation succeeds; repeated identical save returns "existing" without consuming the 2-mutation quota.
        assertEquals("updated", status(session.execute("save_memory", args)))
        assertEquals("existing", status(session.execute("save_memory", args)))
        // Second actual mutation still succeeds even after the no-op "existing" call.
        assertEquals("saved", status(session.execute("save_memory", secondSave)))
        // Third actual mutation hits the 2-mutation cap.
        assertEquals("limit", status(session.execute("save_memory", thirdSave)))
        assertEquals(3, writes)
        // MAX_READS is 3 (1st read happened earlier, so 2nd and 3rd succeed, 4th hits limit).
        assertEquals("ok", status(session.execute("read_memories", "{}")))
        assertEquals("ok", status(session.execute("read_memories", "{}")))
        assertEquals("limit", status(session.execute("read_memories", "{}")))

        // Repeated non-mutating attempts still stop at the 4-attempt cap even with 0 mutations.
        var noOpWrites = 0
        val noOpSession = MemoryToolSession("conversation", "message", "以后技术名词保留英文", { state }, { request, snapshot ->
            noOpWrites++
            MemoryRules.saveFromTool(state, request, snapshot).second
        }, { error("No error expected") })
        assertEquals("ok", status(noOpSession.execute("read_memories", "{}")))
        repeat(4) {
            assertEquals("existing", status(noOpSession.execute("save_memory", args)))
        }
        assertEquals("limit", status(noOpSession.execute("save_memory", args)))
        assertEquals(4, noOpWrites)
    }

    @Test fun `session reports failed writes and checks enabled at read time`() = runBlocking {
        var state = MemoryState()
        val errors = mutableListOf<String>()
        val session = MemoryToolSession("c", "m", "以后中文回答", { state }, { _, _ -> error("disk") }, { errors += it })
        fun status(raw: String) = Json.parseToJsonElement(raw).jsonObject["status"]!!.jsonPrimitive.content
        assertEquals("ok", status(session.execute("read_memories", "{}")))
        assertEquals("error", status(session.execute("save_memory", """{"content":"默认中文回答","topic":"回答语言","category":"preference","evidence":"以后中文回答"}""")))
        assertEquals(listOf(MemoryErrors.LEARN_FAILED), errors)
        state = state.copy(enabled = false)
        assertEquals("disabled", status(session.execute("read_memories", "{}")))
    }

    @Test fun `tool reads every entry beyond automatic context limit and invalidates stale snapshots`() = runBlocking {
        var state = MemoryState(entries = listOf(old) + (1..79).map { MemoryEntry(id = "id-$it", content = "话题$it") })
        val session = MemoryToolSession("c", "m", "技术名词保留英文", { state }, { request, snapshot ->
            MemoryRules.saveFromTool(state, request, snapshot).second
        }, { error("No error expected") })
        fun status(raw: String) = Json.parseToJsonElement(raw).jsonObject["status"]!!.jsonPrimitive.content
        val library = Json.parseToJsonElement(session.execute("read_memories", "{}")).jsonObject
        assertEquals(80, library["entries"]!!.jsonArray.size)
        state = state.copy(entries = state.entries.map { if (it.id == old.id) it.copy(content = "手动修改") else it })
        val args = """{"content":"默认中文，技术名词保留英文","topic":"回答语言","category":"preference","evidence":"技术名词保留英文","memory_id":"language"}"""
        assertEquals("conflict", status(session.execute("save_memory", args)))
        assertEquals("read_required", status(session.execute("save_memory", args)))
    }

    @Test fun `cancellation from memory save propagates without error receipt`() = runBlocking {
        val session = MemoryToolSession("c", "m", "以后中文回答", { MemoryState() }, { _, _ ->
            throw CancellationException("Stopped")
        }, { error("Cancellation must not be recorded as a storage failure") })
        session.execute("read_memories", "{}")
        try {
            session.execute("save_memory", """{"content":"默认中文回答","topic":"回答语言","category":"preference","evidence":"以后中文回答"}""")
            fail("Expected cancellation")
        } catch (_: CancellationException) {
            // Stopping a turn must remain cancellation, not a successful or failed write receipt.
        }
    }

    @Test fun `delete tool requires read, grounded evidence, optimistic concurrency, and bounded calls`() = runBlocking {
        val second = MemoryEntry(id = "coffee", content = "喜欢喝美式", updatedAt = 2, topic = "饮品偏好")
        val third = MemoryEntry(id = "sleep", content = "十一点睡觉", updatedAt = 3, topic = "作息")
        var state = MemoryState(entries = listOf(old, second, third))
        val receipts = mutableListOf<com.simplechat.app.net.MemoryMutation>()
        val session = MemoryToolSession(
            conversationId = "c",
            messageId = "m",
            userText = "我戒咖啡了，把饮品偏好和回答语言都忘掉吧",
            read = { state },
            save = { req, snap ->
                val (next, res) = MemoryRules.saveFromTool(state, req, snap)
                state = next
                res
            },
            reportError = { error("No error expected") },
            delete = { id, snap ->
                val (next, res) = MemoryRules.deleteFromTool(state, id, snap)
                state = next
                res
            },
            onMutation = { receipts += it },
        )
        fun status(raw: String) = Json.parseToJsonElement(raw).jsonObject["status"]!!.jsonPrimitive.content
        val delCoffee = """{"memory_id":"coffee","evidence":"我戒咖啡了，把饮品偏好和回答语言都忘掉吧"}"""
        assertEquals("read_required", status(session.execute("delete_memory", delCoffee)))
        assertEquals("ok", status(session.execute("read_memories", "{}")))
        // Ungrounded evidence is rejected.
        assertEquals("rejected", status(session.execute("delete_memory", """{"memory_id":"coffee","evidence":"模型自己编的"}""")))
        val result = session.execute("delete_memory", delCoffee)
        assertEquals("deleted", status(result))
        assertEquals(second, receipts.single().previousEntry)
        assertFalse(result.contains(receipts.single().operationId))
        assertEquals(2, state.entries.size)
        // Second delete uses updated snapshot seamlessly.
        assertEquals("deleted", status(session.execute("delete_memory", """{"memory_id":"language","evidence":"把饮品偏好和回答语言都忘掉吧"}""")))
        assertEquals(listOf("sleep"), state.entries.map { it.id })
        // Third delete hits per-turn budget limit.
        assertEquals("limit", status(session.execute("delete_memory", """{"memory_id":"sleep","evidence":"忘掉吧"}""")))
    }
}
