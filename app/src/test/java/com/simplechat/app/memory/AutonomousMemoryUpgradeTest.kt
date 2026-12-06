package com.simplechat.app.memory

import com.simplechat.app.data.ContextBudget
import com.simplechat.app.data.TokenEstimate
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.net.MemoryMutation
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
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

    // ── Tool Session & Rules ─────────────────────────────────────────────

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
        val userWithStickers = "[[sticker:custom_happy]] 我平时喜欢喝冰美式 （发送了「开心」表情）"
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

    // ── PostTurnMemoryExtractor ──────────────────────────────────────────

    @Test fun extractionUsesTheFullLibraryWhenItFitsAndKeepsUserEvidenceInASmallWindow() {
        val user = "我每天晚上喜欢读书"
        val entries = (1..75).map { MemoryEntry(id = "m$it", topic = "话题$it", content = "书".repeat(190) + it) }
        val system = PostTurnMemoryExtractor.SYSTEM_PROMPT
        val large = ModelInfo("test", "Test", contextWindow = 100_000, isKnownWindow = true)
        val small = large.copy(contextWindow = 4096)
        fun build(items: List<MemoryEntry>) = PostTurnMemoryExtractor.buildPrompt(user, "", items)
        assertEquals(build(entries), fitMemoryExtractionPrompt(entries, user, large, ContextBudget.MODEL_MAX_CAP, system, ::build))
        val prompt = requireNotNull(fitMemoryExtractionPrompt(entries, user, small, ContextBudget.MODEL_MAX_CAP, system, ::build))
        val payload = Json.parseToJsonElement(prompt).jsonObject
        assertEquals(user, payload.getValue("user_message").jsonPrimitive.content)
        assertTrue(payload.getValue("existing_memories").jsonArray.size in 1 until entries.size)
        val budget = ContextBudget.plan(small, ContextBudget.MODEL_MAX_CAP, userMaxTokens = MEMORY_EXTRACTION_MAX_TOKENS)
        assertTrue(TokenEstimate.of(system) + TokenEstimate.of(prompt) <= budget.inputCeiling)
    }

    @Test fun postTurnExtractionOmitsPrivateOrUnrelatedContextBeforeTheRequest() {
        val current = "我平时喜欢不加糖的茶"
        val privateTurn = "不要记住我住在某个城市"
        val credential = "sk-synthetic-fixture-value"
        assertFalse(PostTurnMemoryExtractor.shouldConsider("$current $credential"))
        val entries = listOf(MemoryEntry(id = "private", content = credential))
        val prompt = PostTurnMemoryExtractor.buildPrompt(current, "echo $credential", entries, privateTurn)
        val payload = Json.parseToJsonElement(prompt).jsonObject
        assertTrue(payload.getValue("existing_memories").jsonArray.isEmpty())
        assertFalse("assistant_reply" in payload)
        assertFalse("previous_user_message" in payload)
        assertEquals(current, payload["user_message"]!!.jsonPrimitive.content)
        val confirmed = PostTurnMemoryExtractor.buildPrompt("好的", "", emptyList(), privateTurn)
        assertFalse("previous_user_message" in Json.parseToJsonElement(confirmed).jsonObject)
        val unrelated = PostTurnMemoryExtractor.buildPrompt(current, "", emptyList(), "我会说法语")
        assertFalse("previous_user_message" in Json.parseToJsonElement(unrelated).jsonObject)
    }

    @Test
    fun `PostTurnMemoryExtractor shouldConsider filters chatter questions and refusals while passing personal statements`() {
        assertFalse(PostTurnMemoryExtractor.shouldConsider("哈哈好"))
        assertFalse(PostTurnMemoryExtractor.shouldConsider("今天杭州天气怎么样？"))
        assertFalse(PostTurnMemoryExtractor.shouldConsider("不要记住我住在杭州，以后别提"))
        assertTrue(PostTurnMemoryExtractor.shouldConsider("我平时喜欢喝冰美式，不太喜欢加糖"))
        assertTrue(PostTurnMemoryExtractor.shouldConsider("I prefer concise Kotlin answers without boilerplate"))
    }

    @Test
    fun `PostTurnMemoryExtractor parseCandidates enforces grounding credentials dedup and populates previousContent and origin`() {
        val existing = listOf(
            MemoryEntry(id = "mem-coffee", topic = "饮品偏好", content = "喜欢喝热美式", category = "preference"),
            MemoryEntry(id = "mem-tea", topic = "茶饮", content = "喜欢喝乌龙茶", category = "preference"),
        )
        val userText = "我平时喜欢喝冰美式，晚上习惯十一点睡觉，我的测试 key 是 AIzaSyD-1234567890abcdefghijk，也喜欢喝乌龙茶"
        val raw = """
            说明：以下是候选 {not json}
            ```json
            {"candidates":[
              {"topic":"饮品偏好","category":"preference","content":"平时喜欢喝冰美式","evidence":"我平时喜欢喝冰美式","existing_id":"mem-coffee"},
              {"topic":"虚假事实","category":"profile","content":"住在火星","evidence":"用户没说过的话"},
              {"topic":"密钥","category":"profile","content":"key 是 AIzaSyD-1234567890abcdefghijk","evidence":"AIzaSyD-1234567890abcdefghijk"},
              {"topic":"茶饮","category":"preference","content":"喜欢喝乌龙茶","evidence":"也喜欢喝乌龙茶"},
              {"topic":"作息","category":"preference","content":"晚上习惯十一点睡觉","evidence":"晚上习惯十一点睡觉"},
              {"topic":"额外第三条","category":"preference","content":"会被 MAX_CANDIDATES 截断","evidence":"晚上习惯十一点睡觉"}
            ]}
            ```
        """.trimIndent()

        val parsed = PostTurnMemoryExtractor.parseCandidates(
            raw = raw,
            existing = existing,
            userText = userText,
            conversationId = "conv-9",
            sourceMessageId = "msg-42",
        )
        assertEquals(2, parsed.size)
        assertEquals("mem-coffee", parsed[0].existingId)
        assertEquals("喜欢喝热美式", parsed[0].previousContent)
        assertEquals(MemoryOrigin.MODEL_SUGGEST, parsed[0].origin)
        assertEquals("conv-9", parsed[0].sourceConversationId)
        assertEquals("msg-42", parsed[0].sourceMessageId)

        assertNull(parsed[1].existingId)
        assertEquals("", parsed[1].previousContent)
        assertEquals("作息", parsed[1].topic)
        assertEquals(MemoryOrigin.MODEL_SUGGEST, parsed[1].origin)

        // Explicit refusal wipes all candidates
        val refused = PostTurnMemoryExtractor.parseCandidates(
            raw = """{"candidates":[{"topic":"作息","category":"preference","content":"晚上十一点睡觉","evidence":"晚上习惯十一点睡觉"}]}""",
            existing = emptyList(),
            userText = "不要记住我晚上习惯十一点睡觉",
            conversationId = "conv-9",
            sourceMessageId = "msg-43",
        )
        assertTrue(refused.isEmpty())
    }

    // ── VoiceMemoryExtractor & MemoryConsolidation ───────────────────────

    @Test
    fun `VoiceMemoryExtractor excludes visual role from signal and labels visual turns distinctly`() {
        val visualOnly = listOf(
            VoiceMemoryExtractor.Turn("visual", "画面里有一张写着收件人张三和长段说明文字的快递单照片"),
            VoiceMemoryExtractor.Turn("visual", "第二张照片里显示了一份完整的项目进度表"),
            VoiceMemoryExtractor.Turn("assistant", "我看到了这张快递单"),
        )
        assertFalse(VoiceMemoryExtractor.hasEnoughSignal(visualOnly))

        // Short user turn + long visual turns still below 24-char user threshold -> visual chars are ignored.
        val shortUserWithVisual = visualOnly + VoiceMemoryExtractor.Turn("user", "我平时习惯早起跑步")
        assertFalse(VoiceMemoryExtractor.hasEnoughSignal(shortUserWithVisual))

        val mixed = visualOnly + VoiceMemoryExtractor.Turn("user", "我平时习惯每天早上七点起床去公园跑步半小时，雷打不动")
        assertTrue(VoiceMemoryExtractor.hasEnoughSignal(mixed))

        val prompt = VoiceMemoryExtractor.buildPrompt(mixed, emptyList())
        val transcript = Json.parseToJsonElement(prompt).jsonObject["transcript"]!!.jsonPrimitive.content
        assertTrue(transcript.contains("画面描述（非用户原话）：画面里有一张"))
        assertTrue(transcript.contains("用户：我平时习惯每天早上七点起床去公园跑步半小时"))
        assertFalse(transcript.contains("用户：画面里有一张"))
    }

    @Test
    fun `VoiceMemoryExtractor head-plus-tail truncation keeps final correction and includes over 60 existing entries`() {
        val turns = buildList {
            add(VoiceMemoryExtractor.Turn("user", "开头背景：我今年刚开始学习 Rust 和 Android 底层开发"))
            repeat(80) { i ->
                add(VoiceMemoryExtractor.Turn("user", "中间第 $i 轮闲聊内容：" + "聊".repeat(45)))
                add(VoiceMemoryExtractor.Turn("assistant", "助手第 $i 轮回应：" + "回".repeat(45)))
            }
            add(VoiceMemoryExtractor.Turn("user", "最后更正：刚才说错了，我下个月确定搬去成都而不是上海"))
        }
        val existing = (1..75).map { i ->
            MemoryEntry(id = "e-$i", topic = "话题$i", content = "记忆内容 $i", category = "profile")
        }

        val promptJson = Json.parseToJsonElement(VoiceMemoryExtractor.buildPrompt(turns, existing)).jsonObject
        val existingArr = promptJson["existing_memories"]!!.jsonArray
        assertEquals(75, existingArr.size)
        assertEquals("e-75", existingArr.last().jsonObject["id"]!!.jsonPrimitive.content)

        val transcript = promptJson["transcript"]!!.jsonPrimitive.content
        assertTrue(transcript.contains("开头背景：我今年刚开始学习 Rust"))
        assertTrue(transcript.contains("…（中间略）…"))
        assertTrue(transcript.contains("最后更正：刚才说错了，我下个月确定搬去成都而不是上海"))
    }

    @Test
    fun `MemoryConsolidation extractJsonObject ignores prose braces and merge preserves source links and earliest createdAt`() {
        val proseWithFenced = """
            好的，注意不要把 {example} 这种占位符当成结果，下面是严格整理方案：
            ```json
            {"ops":[{"op":"merge","keep_id":"m1","drop_ids":["m2"],"topic":"饮品偏好","category":"preference","content":"喜欢喝冰美式 {无糖}","reason":"合并同义"}]}
            ```
            如有需要可参考 {footer}。
        """.trimIndent()
        val extractedFenced = MemoryConsolidation.extractJsonObject(proseWithFenced)
        assertNotNull(extractedFenced)
        assertTrue("ops" in extractedFenced!!)

        val proseWithUnfencedBalanced = """
            前文说明 {placeholder} 与 {"note":"unrelated"} 都不含 ops，真实方案如下：
            {"ops":[{"op":"drop","id":"m2","reason":"包含 {花括号} 的理由"}]} 尾部说明 {end}
        """.trimIndent()
        val extractedBalanced = MemoryConsolidation.extractJsonObject(proseWithUnfencedBalanced)
        assertNotNull(extractedBalanced)
        assertEquals(1, extractedBalanced!!["ops"]!!.jsonArray.size)

        val keepWithoutSource = MemoryEntry(
            id = "m1",
            topic = "饮品偏好",
            content = "喜欢喝美式",
            category = "preference",
            sourceConversationId = "",
            sourceMessageId = "",
            createdAt = 2_000L,
            updatedAt = 3_000L,
        )
        val dropWithEarlierSource = MemoryEntry(
            id = "m2",
            topic = "咖啡",
            content = "不加糖",
            category = "preference",
            sourceConversationId = "conv-origin",
            sourceMessageId = "msg-origin",
            createdAt = 1_000L,
            updatedAt = 2_500L,
        )
        val plan = MemoryConsolidation.parseAndPlan(proseWithFenced, listOf(keepWithoutSource, dropWithEarlierSource))!!
        val merged = plan.resultingEntries.single()
        assertEquals("m1", merged.id)
        assertEquals("conv-origin", merged.sourceConversationId)
        assertEquals("msg-origin", merged.sourceMessageId)
        assertEquals(1_000L, merged.createdAt)
        assertEquals("喜欢喝冰美式 {无糖}", merged.content)
    }
}
