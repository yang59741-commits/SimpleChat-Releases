package com.simplechat.app.data

import com.simplechat.app.R
import com.simplechat.app.db.BranchTreeRow
import com.simplechat.app.db.LinkedConversationRow
import com.simplechat.app.db.LinkedMessageRow
import com.simplechat.app.db.MessageDigestEntity
import com.simplechat.app.db.MessageEntity
import com.simplechat.app.media.SilentSpeechCondenser
import com.simplechat.app.media.SpeechCondenseCache
import com.simplechat.app.net.HistoryReadQuery
import com.simplechat.app.net.HistoryToolRunner
import com.simplechat.app.net.ModelCatalog
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.StreamEvent
import com.simplechat.app.ui.chat.BranchTreeModel
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MessageDigestsTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun linkedRow(
        id: String,
        parentId: String,
        role: String,
        content: String,
        createdAt: Long = 1L,
    ) = LinkedMessageRow(
        id = id,
        parentId = parentId,
        active = true,
        excluded = false,
        status = "DONE",
        role = role,
        content = content,
        createdAt = createdAt,
    )

    private fun digestFor(
        messageId: String,
        conversationId: String,
        rawContent: String,
        summary: String,
        updatedAt: Long = 10L,
    ) = MessageDigestEntity(
        messageId = messageId,
        conversationId = conversationId,
        contentHash = MessageDigests.contentHash(rawContent),
        spokenSummary = summary,
        updatedAt = updatedAt,
    )

    // ── MessageDigests pure helpers ─────────────────────────

    @Test
    fun `contentHash is deterministic 64-hex and joinSegments trims filters and caps length`() {
        val h1 = MessageDigests.contentHash("hello world")
        val h2 = MessageDigests.contentHash("hello world")
        val h3 = MessageDigests.contentHash("hello  world")
        assertEquals(64, h1.length)
        assertTrue(h1.all { it in '0'..'9' || it in 'a'..'f' })
        assertEquals(h1, h2)
        assertNotEquals(h1, h3)

        assertEquals(
            "第一段。\n第二段。",
            MessageDigests.joinSegments(listOf("  第一段。 ", "", "  \n ", "第二段。")),
        )
        val huge = MessageDigests.joinSegments(listOf("长".repeat(2500)))
        assertEquals(MessageDigests.MAX_STORED_DIGEST_CHARS, huge.length)
    }

    @Test
    fun `renderForDigestView pairs user raw with valid assistant digest or safe fallbacks`() {
        // 1. User message: always raw (clipped at 240 chars) and ignores any digest.
        val longUser = "用户提问内容".repeat(60)
        val userRow = linkedRow("u1", "", "user", "  $longUser\n补充  ")
        val fakeUserDigest = digestFor("u1", "c1", userRow.content, "不该用于用户消息的摘要")
        val renderedUser = MessageDigests.renderForDigestView(userRow, fakeUserDigest)
        assertEquals("user_raw", renderedUser.source)
        assertFalse(renderedUser.isDigest)
        assertTrue(renderedUser.text.endsWith("…"))
        assertEquals(MessageDigests.USER_DIGEST_CHARS + 1, renderedUser.text.length)

        // 2. Assistant message with matching hash -> condensed digest (clipped at 320 chars).
        val longAssistant = "这是很长的助手技术回复，包含多段细节与代码说明。".repeat(20)
        val assistantRow = linkedRow("a1", "u1", "assistant", longAssistant)
        val validDigest = digestFor("a1", "c1", longAssistant, "核心结论是先做 Room 升级，再接配对精简浏览。\n\n具体代码仍按原文核对。")
        val renderedCondensed = MessageDigests.renderForDigestView(assistantRow, validDigest)
        assertEquals("condensed", renderedCondensed.source)
        assertTrue(renderedCondensed.isDigest)
        assertEquals("核心结论是先做 Room 升级，再接配对精简浏览。 具体代码仍按原文核对。", renderedCondensed.text)

        val oversizedDigest = digestFor("a1", "c1", longAssistant, "摘".repeat(400))
        val renderedClippedDigest = MessageDigests.renderForDigestView(assistantRow, oversizedDigest)
        assertEquals("condensed", renderedClippedDigest.source)
        assertTrue(renderedClippedDigest.isDigest)
        assertEquals(MessageDigests.ASSISTANT_DIGEST_CHARS + 1, renderedClippedDigest.text.length)
        assertTrue(renderedClippedDigest.text.endsWith("…"))

        // 3. Stale hash digest is rejected -> falls back to raw_clipped for >= 300 chars.
        val staleDigest = digestFor("a1", "c1", "被改写前的旧回复", "陈旧的口语摘要")
        val renderedStale = MessageDigests.renderForDigestView(assistantRow, staleDigest)
        assertEquals("raw_clipped", renderedStale.source)
        assertFalse(renderedStale.isDigest)
        assertFalse(renderedStale.text.contains("陈旧的口语摘要"))
        assertEquals(MessageDigests.ASSISTANT_RAW_FALLBACK_CHARS + 1, renderedStale.text.length)
        assertTrue(renderedStale.text.endsWith("…"))

        // 4. Short assistant message (< 300 chars) without digest -> raw_short verbatim.
        val shortRow = linkedRow("a2", "u1", "assistant", "简短回复：可以，周五前完成。")
        val renderedShort = MessageDigests.renderForDigestView(shortRow, null)
        assertEquals("raw_short", renderedShort.source)
        assertFalse(renderedShort.isDigest)
        assertEquals("简短回复：可以，周五前完成。", renderedShort.text)

        // 5. Blank spokenSummary -> falls back cleanly.
        val blankDigest = digestFor("a2", "c1", shortRow.content, "   \n  ")
        val renderedBlank = MessageDigests.renderForDigestView(shortRow, blankDigest)
        assertEquals("raw_short", renderedBlank.source)
        assertFalse(renderedBlank.isDigest)
    }

    @Test
    fun `digest search matches the database window version and focuses the raw fallback on the hit`() {
        val full = "z".repeat(1500) + "needle" + "q".repeat(100)
        val digest = digestFor("a", "c", full, "Summary with needle")
        val window = linkedRow("a", "", "assistant", full.drop(300)).copy(windowDigestHash = digest.contentHash)
        fun lookup(candidate: MessageDigestEntity?) = Json.parseToJsonElement(
            ConversationLookup.evidenceJson(
                LinkedConversationRow("c", "test", 1L), listOf(window), listOf("needle"),
                view = HistoryReadQuery.VIEW_DIGEST,
                digests = if (candidate == null) emptyMap() else mapOf("a" to candidate),
            ),
        ).jsonObject["messages"]!!.jsonArray.single().jsonObject
        assertEquals(digest.spokenSummary, lookup(digest)["text"]!!.jsonPrimitive.content)
        for (other in listOf(null, digestFor("a", "c", "edited", "Unrelated summary"))) {
            val message = lookup(other)
            assertFalse(message["is_digest"]!!.jsonPrimitive.boolean)
            assertTrue("needle" in message["text"]!!.jsonPrimitive.content)
        }
        val huge = "文".repeat(16001)
        val longDigest = digestFor("a", "c", huge, "Long reply summary")
        val start = window.copy(content = huge.take(16000), windowDigestHash = longDigest.contentHash)
        val overview = ConversationLookup.fullOverviewJson(
            listOf(ConversationLookup.Candidate(LinkedConversationRow("c", "test", 1L), listOf(start), 0)),
            "", mapOf("c" to mapOf("a" to longDigest)),
        )
        assertTrue(longDigest.spokenSummary in overview)
    }

    @Test
    fun `import only accepts a digest of the complete matching assistant message`() {
        val message = BackupMessage(id = "a", role = "assistant", content = "文".repeat(16001), createdAt = 1L)
        val digest = digestFor(message.id, "c", message.content, "Summary").toBackup()
        assertTrue(MessageDigests.validateImported(message, digest))
        assertFalse(MessageDigests.validateImported(message.copy(content = message.content.take(16000)), digest))
        assertFalse(MessageDigests.validateImported(message.copy(role = "user"), digest))
        assertFalse(MessageDigests.validateImported(message.copy(id = "other"), digest))
        assertFalse(MessageDigests.validateImported(message, digest.copy(spokenSummary = " ")))
    }

    // ── ConversationLookup digest view & fullOverview reuse ──

    @Test
    fun `evidenceJson digest view pairs user raw with assistant digests warns on exact verification and scales window`() {
        val longReply = "```kotlin\nval magic = 42\n```\n" + "详细解释与推导过程。".repeat(35)
        val staleReply = "修改后的长回复内容。".repeat(35)
        val rows = listOf(
            linkedRow("u1", "", "user", "我们要不要把缓存阈值改成 42？"),
            linkedRow("a1", "u1", "assistant", longReply),
            linkedRow("u2", "a1", "user", "那短回复怎么处理？"),
            linkedRow("a2", "u2", "assistant", "短回复直接保留原文即可。"),
            linkedRow("u3", "a2", "user", "如果回复被编辑过呢？"),
            linkedRow("a3", "u3", "assistant", staleReply),
        )
        val digests = mapOf(
            "a1" to digestFor("a1", "conv-1", longReply, "建议把缓存阈值定在 42，并附带了实现思路。"),
            "a3" to digestFor("a3", "conv-1", "旧内容", "不该出现的旧摘要"),
        )
        val raw = ConversationLookup.evidenceJson(
            conversation = LinkedConversationRow("conv-1", "架构讨论", 100L),
            rows = rows,
            terms = emptyList(),
            view = HistoryReadQuery.VIEW_DIGEST,
            digests = digests,
        )
        val root = Json.parseToJsonElement(raw).jsonObject
        assertEquals("digest", root["view"]!!.jsonPrimitive.content)
        val instruction = root["instruction"]!!.jsonPrimitive.content
        assertTrue(instruction.contains("around_message_id"))
        assertTrue(instruction.contains("view=\"full\""))

        val messages = root["messages"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("u1", "a1", "u2", "a2", "u3", "a3"), messages.map { it["message_id"]!!.jsonPrimitive.content })
        assertFalse(messages[0]["is_digest"]!!.jsonPrimitive.boolean)
        assertEquals("我们要不要把缓存阈值改成 42？", messages[0]["text"]!!.jsonPrimitive.content)
        assertTrue(messages[1]["is_digest"]!!.jsonPrimitive.boolean)
        assertEquals("建议把缓存阈值定在 42，并附带了实现思路。", messages[1]["text"]!!.jsonPrimitive.content)
        assertFalse(messages[3]["is_digest"]!!.jsonPrimitive.boolean)
        assertEquals("短回复直接保留原文即可。", messages[3]["text"]!!.jsonPrimitive.content)
        assertFalse(messages[5]["is_digest"]!!.jsonPrimitive.boolean)
        assertFalse(messages[5]["text"]!!.jsonPrimitive.content.contains("不该出现的旧摘要"))

        // Default full view keeps original shape without view="digest" or is_digest.
        val fullRoot = Json.parseToJsonElement(
            ConversationLookup.evidenceJson(LinkedConversationRow("conv-1", "架构讨论", 100L), rows, emptyList()),
        ).jsonObject
        assertNull(fullRoot["view"])
        assertNull(fullRoot["messages"]!!.jsonArray[1].jsonObject["is_digest"])
    }

    @Test
    fun `evidenceJson digest view covers more than 60 short turns within budget and supports backward pagination`() {
        val rows = (1..90).map { i ->
            linkedRow(
                id = "m$i",
                parentId = if (i == 1) "" else "m${i - 1}",
                role = if (i % 2 == 1) "user" else "assistant",
                content = if (i % 2 == 1) "问$i" else "答$i",
                createdAt = i.toLong(),
            )
        }
        val digestRaw = ConversationLookup.evidenceJson(
            conversation = LinkedConversationRow("c", "长对话", 90L),
            rows = rows,
            terms = emptyList(),
            view = HistoryReadQuery.VIEW_DIGEST,
        )
        val digestRoot = Json.parseToJsonElement(digestRaw).jsonObject
        val digestMessages = digestRoot["messages"]!!.jsonArray
        assertTrue("Expected digest view to cover > 60 short turns, got ${digestMessages.size}", digestMessages.size > 60)
        assertTrue(digestRaw.length < 12000)

        val fullRoot = Json.parseToJsonElement(
            ConversationLookup.evidenceJson(LinkedConversationRow("c", "长对话", 90L), rows, emptyList()),
        ).jsonObject
        assertEquals(60, fullRoot["messages"]!!.jsonArray.size)
        assertEquals(30, fullRoot["omitted_earlier"]!!.jsonPrimitive.int)

        // Backward pagination from m70 in digest view stays strictly earlier than m70.
        val pageRoot = Json.parseToJsonElement(
            ConversationLookup.evidenceJson(
                conversation = LinkedConversationRow("c", "长对话", 90L),
                rows = rows,
                terms = emptyList(),
                beforeMessageId = "m70",
                view = HistoryReadQuery.VIEW_DIGEST,
            ),
        ).jsonObject
        val pagedIds = pageRoot["messages"]!!.jsonArray.map { it.jsonObject["message_id"]!!.jsonPrimitive.content }
        assertEquals("m69", pagedIds.last())
        assertTrue(pagedIds.size > 40)
    }

    @Test
    fun `fullOverviewJson prefers valid assistant digest and ignores stale or user digests`() {
        val longAssistant = "原始长篇回复内容".repeat(40)
        val staleAssistant = "已更新后的助手回复".repeat(40)
        val conv = LinkedConversationRow("c1", "项目方案", 10L)
        val rows = listOf(
            linkedRow("u1", "", "user", "帮我梳理方案"),
            linkedRow("a1", "u1", "assistant", longAssistant),
            linkedRow("a2", "a1", "assistant", staleAssistant),
        )
        val candidate = ConversationLookup.Candidate(conv, rows, score = 0)
        val digests = mapOf(
            "c1" to mapOf(
                "u1" to digestFor("u1", "c1", "帮我梳理方案", "不应覆盖用户消息"),
                "a1" to digestFor("a1", "c1", longAssistant, "清晰的一句话口语版方案结论。"),
                "a2" to digestFor("a2", "c1", "旧内容", "过时的口语摘要"),
            ),
        )
        val root = Json.parseToJsonElement(
            ConversationLookup.fullOverviewJson(listOf(candidate), "", digests),
        ).jsonObject
        val msgs = root["candidates"]!!.jsonArray.single().jsonObject["messages"]!!.jsonArray.map { it.jsonObject }
        assertEquals("帮我梳理方案", msgs[0]["text"]!!.jsonPrimitive.content)
        assertEquals("清晰的一句话口语版方案结论。", msgs[1]["text"]!!.jsonPrimitive.content)
        assertFalse(msgs[2]["text"]!!.jsonPrimitive.content.contains("过时的口语摘要"))
        assertTrue(msgs[2]["text"]!!.jsonPrimitive.content.startsWith("已更新后的助手回复"))
    }

    // ── HistoryToolRunner view & policy contract ────────────

    @Test
    fun `HistoryToolRunner forwards view parameter declares enum and preserves LATENT_RULE`() = runBlocking {
        val requests = mutableListOf<HistoryReadQuery>()
        val runner = HistoryToolRunner(
            search = { """{"candidates":[{"conversation_id":"c1"}]}""" },
            read = { req -> requests += req; """{"conversation_id":"${req.conversationId}"}""" },
            extraReadable = { listOf("c1") },
            zone = ZoneOffset.UTC,
        )

        runner.execute(HistoryToolRunner.READ_NAME, """{"conversation_id":"c1","view":"digest"}""") {}
        runner.execute(HistoryToolRunner.READ_NAME, """{"conversation_id":"c1"}""") {}
        runner.execute(HistoryToolRunner.READ_NAME, """{"conversation_id":"c1","view":"unknown"}""") {}
        assertEquals(
            listOf(
                HistoryReadQuery("c1", view = HistoryReadQuery.VIEW_DIGEST),
                HistoryReadQuery("c1", view = HistoryReadQuery.VIEW_FULL),
                HistoryReadQuery("c1", view = HistoryReadQuery.VIEW_FULL),
            ),
            requests,
        )

        val readTool = runner.definitions(alwaysRead = true).single {
            it.function["name"]!!.jsonPrimitive.content == HistoryToolRunner.READ_NAME
        }
        val params = readTool.function["parameters"]!!.jsonObject
        val viewProp = params["properties"]!!.jsonObject["view"]!!.jsonObject
        assertEquals(
            listOf("full", "digest"),
            viewProp["enum"]!!.jsonArray.map { it.jsonPrimitive.content },
        )
        assertEquals(listOf("conversation_id"), params["required"]!!.jsonArray.map { it.jsonPrimitive.content })

        val policy = runner.policy()
        assertTrue(HistoryToolRunner.LATENT_RULE in policy)
        assertTrue("当近期会话目录里的摘要或关键词与当前讨论存在真实想法、方案或问题关联" in policy)
    }

    // ── BranchTreeModel assistant-only digest preview ───────

    @Test
    fun `BranchTreeModel uses digest preview only for assistant nodes and falls back when missing`() {
        val rows = listOf(
            BranchTreeRow("u1", MessageEntity.ROOT_PARENT, 0, true, "user", "用户的原始问题正文", null, 1L),
            BranchTreeRow("a1", "u1", 0, true, "assistant", "很长的助手原文".repeat(20), "claude", 2L),
            BranchTreeRow("a2", "u1", 1, false, "assistant", "没有摘要的备选回复", "deepseek", 3L),
        )
        val digests = mapOf(
            "u1" to "不应覆盖用户节点预览",
            "a1" to "精简后的分支树预览\n自动折叠换行",
            "a2" to "   ",
        )
        val snapshot = BranchTreeModel.build(rows, digests = digests)
        val byId = snapshot.nodes.associateBy { it.id }
        assertEquals("用户的原始问题正文", byId.getValue("u1").preview)
        assertEquals("精简后的分支树预览 自动折叠换行", byId.getValue("a1").preview)
        assertEquals("没有摘要的备选回复", byId.getValue("a2").preview)
    }

    // ── SilentSpeechCondenser optional mirror callbacks ─────

    @Test
    fun `SilentSpeechCondenser fires onCondensed on success and onInvalidated on invalidate without breaking errors`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val now = 1_800_000_000_000L
            val longReply = "这是一段用于测试持久化摘要镜像回调的长回复正文。".repeat(20)
            val stored = StoredSettings(
                providerId = ProviderKind.CUSTOM.name,
                baseUrl = "https://gateway.example.test/v1",
                apiKey = "test-key",
                modelId = "deepseek-flash",
                apiStyleId = "OPENAI",
            )
            val model = ModelCatalog.find(ProviderKind.DEEPSEEK, "deepseek-flash")
            val condensed = CopyOnWriteArrayList<Pair<String, List<String>>>()
            val invalidated = CopyOnWriteArrayList<String>()
            val cache = SpeechCondenseCache(temporaryFolder.newFolder(), clock = { now })

            val condenser = SilentSpeechCondenser(
                cache = cache,
                isSilentCondenseEnabled = { true },
                streamCondense = { _, _, _, _ ->
                    flow {
                        emit(StreamEvent.Content("第一段口语摘要。\n\n第二段口语摘要。"))
                        emit(StreamEvent.Done)
                    }
                },
                clock = { now },
                scope = scope,
                onCondensed = { id, segs ->
                    condensed += id to segs
                    // Callback errors must never break speech playback or cache write.
                    if (id == "m-throw") error("simulated db error")
                },
                onInvalidated = { id -> invalidated += id },
            )

            val segs = condenser.streamForPlayback("m-ok", longReply, now, stored, model).toList()
            assertEquals(listOf("第一段口语摘要。", "第二段口语摘要。"), segs)
            assertEquals(listOf("m-ok" to segs), condensed.toList())

            val segsThrow = condenser.streamForPlayback("m-throw", longReply, now, stored, model).toList()
            assertEquals(segs, segsThrow)
            assertEquals(segs, condenser.cachedSegments("m-throw", longReply))

            condenser.invalidate("m-ok")
            assertNull(condenser.cachedSegments("m-ok", longReply))
            assertEquals(listOf("m-ok"), invalidated.toList())

            // Failed stream must never invoke onCondensed.
            val failedCalls = CopyOnWriteArrayList<String>()
            val failingCondenser = SilentSpeechCondenser(
                cache = cache,
                isSilentCondenseEnabled = { true },
                streamCondense = { _, _, _, _ ->
                    flow {
                        emit(StreamEvent.Content("残缺输出"))
                        emit(StreamEvent.Error("upstream 500", 500))
                    }
                },
                clock = { now },
                scope = scope,
                onCondensed = { id, _ -> failedCalls += id },
            )
            try {
                failingCondenser.streamForPlayback("m-fail", longReply, now, stored, model).toList()
                fail("Expected tts_condense_failed")
            } catch (e: AppTextException) {
                assertEquals(R.string.tts_condense_failed, e.text.resId)
            }
            assertTrue(failedCalls.isEmpty())

            // Cancelled in-flight job via invalidate fires onInvalidated and never fires onCondensed.
            val started = CompletableDeferred<Unit>()
            val cancelled = CompletableDeferred<Unit>()
            val cancelCondenser = SilentSpeechCondenser(
                cache = cache,
                isSilentCondenseEnabled = { true },
                streamCondense = { _, _, _, _ ->
                    flow {
                        started.complete(Unit)
                        try {
                            awaitCancellation()
                        } finally {
                            cancelled.complete(Unit)
                        }
                    }
                },
                clock = { now },
                scope = scope,
                onCondensed = { id, _ -> failedCalls += id },
                onInvalidated = { id -> invalidated += id },
            )
            cancelCondenser.enqueueBackground("m-cancel", longReply, now, stored, model)
            withTimeout(3_000L) { started.await() }
            cancelCondenser.invalidate("m-cancel")
            withTimeout(3_000L) { cancelled.await() }
            assertNull(cancelCondenser.cachedSegments("m-cancel", longReply))
            assertTrue(failedCalls.isEmpty())
            assertTrue("m-cancel" in invalidated)
        } finally {
            scope.cancel()
        }
    }
}
