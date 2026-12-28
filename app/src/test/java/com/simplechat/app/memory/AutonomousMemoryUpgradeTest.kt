package com.simplechat.app.memory

import com.simplechat.app.net.MemoryMutation
import com.simplechat.app.notes.StickyNoteToolSession
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutonomousMemoryUpgradeTest {
    private fun status(raw: String): String =
        Json.parseToJsonElement(raw).jsonObject["status"]!!.jsonPrimitive.content

    @Test
    fun `preseeded snapshot saves and deletes directly without read_memories and resolves M1 alias`() = runBlocking {
        val entry = MemoryEntry(id = "mem-uuid-1", topic = "饮品偏好", content = "喜欢喝热美式", category = "preference")
        var state = MemoryState(entries = listOf(entry))
        var reads = 0
        val aliasMap = mapOf("M1" to entry.id)

        val updateSession = MemoryToolSession(
            conversationId = "conv-1",
            messageId = "msg-1",
            userText = "记住我改成喜欢喝冰美式了",
            read = { reads++; state },
            save = { req, snap ->
                val (next, res) = MemoryRules.saveFromTool(state, req, snap)
                state = next
                res
            },
            reportError = { error("No error expected: $it") },
            delete = { id, snap ->
                val (next, res) = MemoryRules.deleteFromTool(state, id, snap)
                state = next
                res
            },
            preseededSnapshot = state.entries,
            aliasResolver = { alias -> aliasMap[alias.uppercase()] },
        )

        val saveResp = updateSession.execute(
            "save_memory",
            """{"memory_id":"M1","topic":"饮品偏好","category":"preference","content":"喜欢喝冰美式","evidence":"记住我改成喜欢喝冰美式了"}""",
        )
        assertEquals("updated", status(saveResp))
        assertEquals(0, reads)
        assertEquals("mem-uuid-1", state.entries.single().id)
        assertEquals("喜欢喝冰美式", state.entries.single().content)

        val deleteSession = MemoryToolSession(
            conversationId = "conv-1",
            messageId = "msg-2",
            userText = "把饮品偏好忘掉吧",
            read = { reads++; state },
            save = { _, _ -> error("Unexpected save") },
            reportError = { error("No error expected: $it") },
            delete = { id, snap ->
                val (next, res) = MemoryRules.deleteFromTool(state, id, snap)
                state = next
                res
            },
            preseededSnapshot = state.entries,
            aliasResolver = { alias -> aliasMap[alias.uppercase()] },
        )
        val delResp = deleteSession.execute(
            "delete_memory",
            """{"memory_id":"M1","evidence":"把饮品偏好忘掉吧"}""",
        )
        assertEquals("deleted", status(delResp))
        assertEquals(0, reads)
        assertTrue(state.entries.isEmpty())
    }

    @Test
    fun `same-batch read_memories and write or delete are rejected until next batch`() = runBlocking {
        val existing = MemoryEntry(id = "mem-1", topic = "饮品", content = "喜欢喝美式", category = "preference")
        var state = MemoryState(entries = listOf(existing))
        val session = MemoryToolSession(
            conversationId = "conv-1",
            messageId = "msg-1",
            userText = "我改喝乌龙茶了，顺便把旧的饮品偏好忘掉吧",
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
        )

        val saveArgs = """{"topic":"茶饮","category":"preference","content":"喜欢喝乌龙茶","evidence":"我改喝乌龙茶了"}"""
        val delArgs = """{"memory_id":"mem-1","evidence":"把旧的饮品偏好忘掉吧"}"""

        session.onToolBatchStart()
        assertEquals("ok", status(session.execute("read_memories", "")))
        assertEquals("read_required", status(session.execute("save_memory", saveArgs)))
        assertEquals("read_required", status(session.execute("delete_memory", delArgs)))
        session.onToolBatchEnd()
        assertEquals(listOf(existing), state.entries)

        session.onToolBatchStart()
        assertEquals("saved", status(session.execute("save_memory", saveArgs)))
        assertEquals("deleted", status(session.execute("delete_memory", delArgs)))
        session.onToolBatchEnd()
        assertEquals(1, state.entries.size)
        assertEquals("茶饮", state.entries.single().topic)
    }

    @Test
    fun `null and blank memory_id create new entries while unknown memory_id returns not_found without wiping snapshot`() = runBlocking {
        val existing = MemoryEntry(id = "mem-1", topic = "称呼", content = "叫我阿明", category = "profile")
        var state = MemoryState(entries = listOf(existing))
        val session = MemoryToolSession(
            conversationId = "conv-1",
            messageId = "msg-1",
            userText = "我平时喜欢喝冰美式，晚上习惯十一点睡觉",
            read = { state },
            save = { req, snap ->
                val (next, res) = MemoryRules.saveFromTool(state, req, snap)
                state = next
                res
            },
            reportError = { error("No error expected") },
            preseededSnapshot = state.entries,
        )

        val unknownResp = session.execute(
            "save_memory",
            """{"memory_id":"nonexistent-id","topic":"饮品","category":"preference","content":"喜欢喝冰美式","evidence":"我平时喜欢喝冰美式"}""",
        )
        assertEquals("not_found", status(unknownResp))
        assertEquals(1, state.entries.size)

        // Snapshot must still be intact after not_found: creating with null and "" works without re-reading.
        val nullIdResp = session.execute(
            "save_memory",
            """{"memory_id":null,"topic":"饮品","category":"preference","content":"喜欢喝冰美式","evidence":"我平时喜欢喝冰美式"}""",
        )
        assertEquals("saved", status(nullIdResp))

        val blankIdResp = session.execute(
            "save_memory",
            """{"memory_id":"","topic":"作息","category":"preference","content":"晚上习惯十一点睡觉","evidence":"晚上习惯十一点睡觉"}""",
        )
        assertEquals("saved", status(blankIdResp))
        assertEquals(3, state.entries.size)
    }

    @Test
    fun `remind_at validates future timestamp and type and clear_reminder or empty remind_at clears existing reminder`() = runBlocking {
        val now = MemoryReminderTime.parseIsoDateTime("2026-12-04 12:00")!!
        val initialRemind = MemoryReminderTime.parseIsoDateTime("2026-12-10 09:00")!!
        val nextRemind = MemoryReminderTime.parseIsoDateTime("2026-12-12 10:30")!!
        val entry = MemoryEntry(
            id = "goal-1",
            topic = "体检计划",
            content = "下周去体检",
            category = "goal",
            remindAt = initialRemind,
            remindedAt = initialRemind - 10_000L,
        )
        var state = MemoryState(entries = listOf(entry))
        val session = MemoryToolSession(
            conversationId = "conv-1",
            messageId = "msg-1",
            userText = "帮我调整体检提醒或者取消体检提醒",
            read = { state },
            save = { req, snap ->
                val (next, res) = MemoryRules.saveFromTool(state, req, snap)
                state = next
                res
            },
            reportError = { error("No error expected") },
            preseededSnapshot = state.entries,
            nowMs = { now },
        )

        // Past timestamp rejected
        val pastResp = session.execute(
            "save_memory",
            """{"memory_id":"goal-1","topic":"体检计划","category":"goal","content":"下周去体检","evidence":"帮我调整体检提醒","remind_at":"2026-12-04 11:00"}""",
        )
        assertEquals("invalid_arguments", status(pastResp))

        // Timestamp within 60s lead rejected
        val tooSoonResp = session.execute(
            "save_memory",
            """{"memory_id":"goal-1","topic":"体检计划","category":"goal","content":"下周去体检","evidence":"帮我调整体检提醒","remind_at":"2026-12-04 12:00"}""",
        )
        assertEquals("invalid_arguments", status(tooSoonResp))

        // Non-string remind_at rejected
        val nonStringResp = session.execute(
            "save_memory",
            """{"memory_id":"goal-1","topic":"体检计划","category":"goal","content":"下周去体检","evidence":"帮我调整体检提醒","remind_at":1796385600000}""",
        )
        assertEquals("invalid_arguments", status(nonStringResp))

        // Mutually exclusive clear_reminder=true + future remind_at rejected
        val conflictFlagsResp = session.execute(
            "save_memory",
            """{"memory_id":"goal-1","topic":"体检计划","category":"goal","content":"下周去体检","evidence":"帮我调整体检提醒","remind_at":"2026-12-12 10:30","clear_reminder":true}""",
        )
        assertEquals("invalid_arguments", status(conflictFlagsResp))

        // Clear via clear_reminder=true
        val clearedByFlag = session.execute(
            "save_memory",
            """{"memory_id":"goal-1","topic":"体检计划","category":"goal","content":"下周去体检","evidence":"取消体检提醒","clear_reminder":true}""",
        )
        assertEquals("updated", status(clearedByFlag))
        assertNull(state.entries.single().remindAt)
        assertNull(state.entries.single().remindedAt)

        // Set a valid future reminder, then clear it via remind_at: ""
        val setFuture = session.execute(
            "save_memory",
            """{"memory_id":"goal-1","topic":"体检计划","category":"goal","content":"下周去体检","evidence":"帮我调整体检提醒","remind_at":"2026-12-12 10:30"}""",
        )
        assertEquals("updated", status(setFuture))
        assertEquals(nextRemind, state.entries.single().remindAt)

        // New session to verify remind_at: "" clears reminder cleanly
        val session2 = MemoryToolSession(
            conversationId = "conv-1",
            messageId = "msg-2",
            userText = "不用提醒体检了，取消体检提醒",
            read = { state },
            save = { req, snap ->
                val (next, res) = MemoryRules.saveFromTool(state, req, snap)
                state = next
                res
            },
            reportError = { error("No error expected") },
            preseededSnapshot = state.entries,
            nowMs = { now },
        )
        val clearedByEmpty = session2.execute(
            "save_memory",
            """{"memory_id":"goal-1","topic":"体检计划","category":"goal","content":"下周去体检","evidence":"取消体检提醒","remind_at":""}""",
        )
        assertEquals("updated", status(clearedByEmpty))
        assertNull(state.entries.single().remindAt)
    }

    @Test
    fun `duplicate-topic legacy pair can be updated via saveFromTool without deadlock`() {
        val legacyA = MemoryEntry(id = "a", topic = "饮品偏好", content = "喜欢美式", category = "preference")
        val legacyB = MemoryEntry(id = "b", topic = "饮品偏好", content = "也喜欢乌龙茶", category = "preference")
        val state = MemoryState(entries = listOf(legacyA, legacyB))

        // Updating legacyA keeping its own topic succeeds even though legacyB shares the topic.
        val updateA = MemoryWrite(
            content = "喜欢冰美式不加糖",
            topic = "饮品偏好",
            category = "preference",
            evidence = "我喜欢冰美式不加糖",
            conversationId = "c",
            messageId = "m",
            memoryId = "a",
        )
        val (nextState, updateRes) = MemoryRules.saveFromTool(state, updateA, state.entries)
        assertEquals("updated", updateRes.status)
        assertEquals("喜欢冰美式不加糖", nextState.entries.first { it.id == "a" }.content)
        assertEquals(legacyB, nextState.entries.first { it.id == "b" })

        // Creating a brand-new entry with the same topic still requires updating an existing ID.
        val createDup = updateA.copy(content = "喜欢拿铁", memoryId = null)
        val (_, dupRes) = MemoryRules.saveFromTool(nextState, createDup, nextState.entries)
        assertEquals("update_required", dupRes.status)
    }

    @Test
    fun `rules reject memory refusal short single-char evidence and expanded credentials while accepting expanded confirmations and sticker noise`() {
        // Refusal guard
        assertTrue(MemoryRules.deniesMemorySave("不要记住我住在杭州"))
        assertTrue(MemoryRules.deniesMemorySave("别帮我记下来"))
        assertTrue(MemoryRules.deniesMemorySave("Please don't remember this"))
        assertNotNull(
            MemoryRules.requestRejection(
                userText = "不要记住我住在杭州",
                content = "住在杭州",
                evidence = "我住在杭州",
                category = "profile",
            ),
        )

        // 1-char evidence inside a longer message must be rejected
        assertFalse(MemoryRules.isEvidenceGrounded("我", "我喜欢喝冰美式"))
        assertNotNull(
            MemoryRules.requestRejection(
                userText = "我喜欢喝冰美式",
                content = "喜欢喝冰美式",
                evidence = "我",
                category = "preference",
            ),
        )

        // Expanded confirmation forms allow grounding on previous user turn
        val prev = "我下周开始备考日语 N2"
        for (reply in listOf("好呀", "记一下", "好的呀", "行吧", "记下来吧", "嗯嗯，帮我记一下")) {
            assertTrue("Expected confirmation: $reply", MemoryRules.isConfirmation(reply))
            assertTrue("Expected grounded for $reply", MemoryRules.isEvidenceGrounded("备考日语 N2", reply, prev))
            assertNull(MemoryRules.requestRejection(reply, "正在备考日语 N2", "备考日语 N2", "goal", previousUserText = prev))
        }

        // Sticker noise stripped before grounding
        val userWithStickers = "[[sticker:alie_happy]] 我平时喜欢喝冰美式 （发送了「开心」表情）"
        assertTrue(MemoryRules.isEvidenceGrounded("我平时喜欢喝冰美式", userWithStickers))
        assertNull(MemoryRules.requestRejection(userWithStickers, "喜欢喝冰美式", "我平时喜欢喝冰美式", "preference"))

        // Expanded credential blocking
        val credentials = listOf(
            "AIzaSyD-1234567890abcdefghijk",
            "AKIAIOSFODNN7EXAMPLE",
            "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.signature",
            "xoxb-1234567890-abcdefghij",
            "hf_abcdefghijklmnopqrstuvwxyz",
            "glpat-abcdef123456789",
            "Bearer eyJhbGciOiJIUzI1NiJ9abc",
            "-----BEGIN RSA PRIVATE KEY-----",
        )
        for (secret in credentials) {
            assertTrue("Expected credential blocked: $secret", MemoryRules.containsCredential(secret))
            assertNotNull(MemoryRules.requestRejection("我的凭证是 $secret", secret, secret, "profile"))
        }
    }

    @Test
    fun `hybrid mode saves explicit commands inline queues implicit writes as suggestions and blocks implicit delete`() = runBlocking {
        val existing = MemoryEntry(id = "drink-1", topic = "饮品偏好", content = "喜欢喝拿铁", category = "preference")
        var state = MemoryState(entries = listOf(existing), writeMode = MemoryWriteMode.HYBRID)
        val mutations = mutableListOf<MemoryMutation>()
        val suggestions = mutableListOf<VoiceMemoryExtractor.Candidate>()

        fun makeSession(userText: String) = MemoryToolSession(
            conversationId = "conv-1",
            messageId = "msg-1",
            userText = userText,
            read = { state },
            save = { req, snap ->
                val (next, res) = MemoryRules.saveFromTool(state, req, snap)
                state = next
                res
            },
            reportError = { error("No error expected: $it") },
            delete = { id, snap ->
                val (next, res) = MemoryRules.deleteFromTool(state, id, snap)
                state = next
                res
            },
            onMutation = { mutations += it },
            writeMode = MemoryWriteMode.HYBRID,
            preseededSnapshot = state.entries,
            onSuggestion = { suggestions += it },
        )

        // 1. Implicit statement -> queued_for_confirmation without mutating store
        val implicitSession = makeSession("我平时喜欢喝冰美式")
        val implicitResp = implicitSession.execute(
            "save_memory",
            """{"memory_id":"drink-1","topic":"饮品偏好","category":"preference","content":"平时喜欢喝冰美式","evidence":"我平时喜欢喝冰美式"}""",
        )
        assertEquals("queued_for_confirmation", status(implicitResp))
        assertEquals("喜欢喝拿铁", state.entries.single().content)
        assertTrue(mutations.isEmpty())
        assertEquals(1, suggestions.size)
        assertEquals("drink-1", suggestions.single().existingId)
        assertEquals("喜欢喝拿铁", suggestions.single().previousContent)
        assertEquals(MemoryOrigin.MODEL_SUGGEST, suggestions.single().origin)

        // 2. Implicit delete -> rejected without mutating store
        val implicitDelResp = implicitSession.execute(
            "delete_memory",
            """{"memory_id":"drink-1","evidence":"我平时喜欢喝冰美式"}""",
        )
        assertEquals("rejected", status(implicitDelResp))
        assertEquals(1, state.entries.size)

        // 3. Explicit command -> saves inline
        val explicitSession = makeSession("记住我喜欢喝冰美式")
        val explicitResp = explicitSession.execute(
            "save_memory",
            """{"topic":"咖啡习惯","category":"preference","content":"喜欢喝冰美式","evidence":"记住我喜欢喝冰美式"}""",
        )
        assertEquals("saved", status(explicitResp))
        assertEquals(2, state.entries.size)
        assertEquals(1, mutations.size)
        assertEquals(1, suggestions.size) // unchanged

        // 4. Explicit delete -> deletes inline
        val explicitDelSession = makeSession("把饮品偏好忘掉吧")
        val explicitDelResp = explicitDelSession.execute(
            "delete_memory",
            """{"memory_id":"drink-1","evidence":"把饮品偏好忘掉吧"}""",
        )
        assertEquals("deleted", status(explicitDelResp))
        assertEquals(1, state.entries.size)
    }

    @Test
    fun `sticky-note half-year boundaries and 90-day stale review are present in policies and extractors`() {
        val session = MemoryToolSession(
            conversationId = "c",
            messageId = "m",
            userText = "你好",
            read = { MemoryState() },
            save = { _, _ -> MemorySaveResult("existing") },
            reportError = {},
        )
        assertTrue(session.cacheablePolicy.contains("便签板"))
        assertTrue(session.cacheablePolicy.contains("大约半年以内"))
        assertTrue(session.cacheablePolicy.contains("超过半年左右"))
        assertTrue(session.cacheablePolicy.contains("并非硬性截止线"))
        assertTrue(session.cacheablePolicy.contains("超过 90 天未更新"))
        assertFalse(session.cacheablePolicy.contains("超过 30 天未更新"))
        assertTrue(session.cacheablePolicy.contains("include_archive=true"))
        assertTrue(session.cacheablePolicy.contains("restore_memory"))

        val saveCategoryDesc = session.definitions
            .first { it.function["name"]!!.jsonPrimitive.content == "save_memory" }
            .function["parameters"]!!.jsonObject["properties"]!!.jsonObject["category"]!!.jsonObject["description"]!!.jsonPrimitive.content
        assertTrue(saveCategoryDesc.contains("超过半年左右"))
        assertTrue(saveCategoryDesc.contains("half a year"))
        assertTrue(saveCategoryDesc.contains("便签板"))

        assertTrue(StickyNoteToolSession.POLICY.contains("大约半年以内"))
        assertTrue(StickyNoteToolSession.POLICY.contains("超过半年左右"))
        assertTrue(StickyNoteToolSession.POLICY.contains("非硬性日期限制"))
        assertTrue(StickyNoteToolSession.POLICY.contains("长期记忆（goal）"))
        assertFalse(StickyNoteToolSession.POLICY.contains("几天到数周"))

        assertTrue(PostTurnMemoryExtractor.SYSTEM_PROMPT.contains("大约半年以内"))
        assertTrue(PostTurnMemoryExtractor.SYSTEM_PROMPT.contains("超过半年左右"))
        assertTrue(PostTurnMemoryExtractor.SYSTEM_PROMPT.contains("并非硬性截止线"))
        assertTrue(PostTurnMemoryExtractor.SYSTEM_PROMPT.contains("便签板"))

        assertTrue(VoiceMemoryExtractor.SYSTEM_PROMPT.contains("大约半年以内"))
        assertTrue(VoiceMemoryExtractor.SYSTEM_PROMPT.contains("超过半年左右"))
        assertTrue(VoiceMemoryExtractor.SYSTEM_PROMPT.contains("并非硬性界限"))
        assertTrue(VoiceMemoryExtractor.SYSTEM_PROMPT.contains("便签板"))
    }
}
