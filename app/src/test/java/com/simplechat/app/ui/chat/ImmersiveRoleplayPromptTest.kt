package com.simplechat.app.ui.chat

import com.simplechat.app.data.StoredSettings
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.net.ProviderKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImmersiveRoleplayPromptTest {

    @Test
    fun `mid-chat transition follows the active branch until the first substantive reply`() {
        val oldQuestion = UiMessage("u1", MessageRole.USER, "明天的复诊怎么安排？", createdAt = 10L)
        val oldAnswer = UiMessage("a1", MessageRole.ASSISTANT, "先确认一下预约时间。", createdAt = 20L)
        val next = UiMessage("u2", MessageRole.USER, "约在上午九点。", createdAt = 40L)
        val response = UiMessage("a2", MessageRole.ASSISTANT, "那我们倒推一下出门的时间。", createdAt = 50L)
        val initial = listOf(oldQuestion, oldAnswer, next)
        val settings = ConversationSettings(model = ModelInfo("model", "model"), systemPrompt = "叫我小云")
        val normal = StoredSettings()
        val immersive = normal.copy(immersiveRoleplaySince = 30L)
        fun prompt(history: List<UiMessage>, connection: StoredSettings = immersive) = composeChatSystemPrompt(
            settings, emptyList(), connection, stickersEnabled = false, history = history,
        )
        val transition = ImmersiveRoleplayPrompt.TRANSITION
        assertFalse(prompt(initial, normal).contains(transition))
        assertFalse(prompt(listOf(next)).contains(transition))
        val first = prompt(initial)
        assertTrue(first.contains("叫我小云"))
        assertTrue(first.contains(transition))
        assertTrue(first.contains(ImmersiveRoleplayPrompt.SYSTEM_INSTRUCTION))
        assertFalse(first.contains(oldQuestion.content))
        assertTrue(prompt(initial + response.copy(status = MessageStatus.ERROR)).contains(transition))
        assertTrue(prompt(initial + response.copy(content = "", status = MessageStatus.STOPPED)).contains(transition))
        val voice = response.copy(model = com.simplechat.app.media.DoubaoRealtimeProtocol.MODEL_LABEL)
        assertTrue(prompt(initial + voice).contains(transition))
        val settled = prompt(initial + response)
        assertFalse(settled.contains(transition))
        assertTrue(settled.contains(ImmersiveRoleplayPrompt.SYSTEM_INSTRUCTION))
        val retry = ReplyHistory("chat", initial + response, "a2")
        assertTrue(prompt(retry.ancestors).contains(transition))
        assertFalse(normal.immersiveRoleplay)
    }

    @Test
    fun blankFailedAndStreamingAssistantTurnsCannotConsumeTheTransitionOrSwitchCompaction() {
        val since = 100L
        val prior = UiMessage("old", MessageRole.USER, "继续", createdAt = 90L)
        val next = UiMessage("new", MessageRole.ASSISTANT, "接住上文。", createdAt = 101L)
        val image = com.simplechat.app.data.Attachment(com.simplechat.app.data.Attachment.Kind.IMAGE, "photo", data = "")
        for (unsettled in listOf(
            next.copy(content = "  "), next.copy(content = "", attachments = listOf(image)),
            next.copy(status = MessageStatus.STREAMING), next.copy(status = MessageStatus.ERROR),
            next.copy(status = MessageStatus.STOPPED, content = ""),
        )) {
            val path = listOf(prior, unsettled)
            assertTrue(ImmersiveRoleplayPrompt.needsTransition(path, since))
            assertFalse(path.coversImmersiveReply(path.lastIndex, since))
        }
        val stopped = listOf(prior, next.copy(status = MessageStatus.STOPPED))
        assertFalse(ImmersiveRoleplayPrompt.needsTransition(stopped, since))
        assertTrue(stopped.coversImmersiveReply(stopped.lastIndex, since))
    }

    @Test
    fun `old replies keep their references and only covered immersive replies change automatic compaction`() {
        val since = 100L
        val streaming = UiMessage("old", MessageRole.ASSISTANT, "旧回复", status = MessageStatus.STREAMING, createdAt = 99L)
        val user = UiMessage("question", MessageRole.USER, "接着说", createdAt = 101L)
        val fresh = UiMessage("new", MessageRole.ASSISTANT, "新回复", createdAt = 102L)
        assertFalse(streaming.isImmersiveReply(since))
        assertFalse(streaming.copy(status = MessageStatus.DONE, createdAt = since).isImmersiveReply(since))
        assertFalse(user.isImmersiveReply(since))
        assertFalse(fresh.isImmersiveReply(null))
        assertTrue(fresh.isImmersiveReply(since))
        val path = listOf(streaming.copy(status = MessageStatus.DONE), user, fresh)
        assertFalse(path.coversImmersiveReply(-1, since))
        assertFalse(path.coversImmersiveReply(1, since))
        assertTrue(path.coversImmersiveReply(2, since))
        assertFalse(path.coversImmersiveReply(2, null))
    }

    @Test
    fun `system instruction covers all seven immersive roleplay principles gently without banning memory or notes`() {
        val text = ImmersiveRoleplayPrompt.SYSTEM_INSTRUCTION
        // 1. Character consistency & companionship
        assertTrue(text.contains("角色一致性") && text.contains("陪伴") && text.contains("不轻易出戏"))
        // 2. Natural recall without local citation tags while keeping web citations
        assertTrue(text.contains("自然回忆") && text.contains("共同经历"))
        assertTrue(text.contains("【记忆：") && text.contains("【会话："))
        assertTrue(text.contains("网页"))
        // 3. Reduce assistant tone
        assertTrue(text.contains("助手腔") && text.contains("还有什么可以帮你的吗"))
        // 4. Scene continuity
        assertTrue(text.contains("场景连续性") && text.contains("重置场景"))
        // 5. Respect user agency
        assertTrue(text.contains("控制权") && text.contains("不擅自替用户决定"))
        // 6. Natural short replies
        assertTrue(text.contains("短回复") && text.contains("一个动作或一句话"))
        // 7. Gentle fiction vs reality awareness (no hard prohibition)
        assertTrue(text.contains("区分现实与剧情"))
        assertTrue(text.contains("谨慎处理长期记忆和便签"))
        assertTrue(text.contains("真实生活信息") && text.contains("正常判断处理"))
        assertFalse(text.contains("禁止写入记忆"))
        assertFalse(text.contains("禁止使用便签"))

        assertEquals(ImmersiveRoleplayPrompt.SYSTEM_INSTRUCTION, ImmersiveRoleplayPrompt.systemInstruction(true))
        assertEquals("", ImmersiveRoleplayPrompt.systemInstruction(false))
    }

    @Test
    fun `composeChatSystemPrompt injects immersive prompt only when enabled and stays decoupled from legacy mode`() {
        val presets = listOf(Preset(id = "p1", name = "语气", content = "说话轻松自然"))
        val model = ModelInfo("claude-sonnet-4-6", "Claude Sonnet 4.6")
        val creativeConv = ConversationSettings(
            mode = ConversationMode.CREATIVE,
            systemPrompt = "一起在雨夜咖啡馆聊天",
            enabledPresetIds = listOf("p1"),
            model = model,
            globalSystemPrompt = "你是温柔的阿烈",
        )
        val legacyRoleplayConv = creativeConv.copy(mode = ConversationMode.ROLEPLAY)

        val defaultConn = StoredSettings(
            providerId = ProviderKind.CUSTOM.name,
            baseUrl = "https://api.anthropic.com",
            modelId = model.id,
        )
        assertFalse(defaultConn.immersiveRoleplay)
        val immersiveConn = defaultConn.copy(immersiveRoleplaySince = 100L)

        // User-visible prompt preview never leaks the implicit immersive prompt
        val visiblePrompt = creativeConv.composedSystemPrompt(presets)
        assertFalse(visiblePrompt.contains(ImmersiveRoleplayPrompt.SYSTEM_INSTRUCTION))

        // Disabled by default, even when legacy ConversationMode.ROLEPLAY is set
        val defaultComposed = composeChatSystemPrompt(
            conversationSettings = creativeConv,
            presets = presets,
            connection = defaultConn,
            stickersEnabled = false,
        )
        assertFalse(defaultComposed.contains(ImmersiveRoleplayPrompt.SYSTEM_INSTRUCTION))

        val legacyOnlyComposed = composeChatSystemPrompt(
            conversationSettings = legacyRoleplayConv,
            presets = presets,
            connection = defaultConn,
            stickersEnabled = false,
        )
        assertFalse(legacyOnlyComposed.contains(ImmersiveRoleplayPrompt.SYSTEM_INSTRUCTION))

        // Enabled via connection.immersiveRoleplay on normal CREATIVE conversation
        val immersiveComposed = composeChatSystemPrompt(
            conversationSettings = creativeConv,
            presets = presets,
            connection = immersiveConn,
            stickersEnabled = false,
        )
        assertTrue(immersiveComposed.contains(visiblePrompt))
        assertTrue(immersiveComposed.contains(ImmersiveRoleplayPrompt.SYSTEM_INSTRUCTION))

        // Works cleanly alongside DeepSeek built-in prompt without dropping either
        val deepSeekModel = ModelInfo("deepseek-v4-flash", "DeepSeek V4 Flash")
        val deepSeekConn = StoredSettings(
            providerId = ProviderKind.DEEPSEEK.name,
            baseUrl = "https://api.deepseek.com",
            modelId = deepSeekModel.id,
            immersiveRoleplaySince = 100L,
        )
        val deepSeekImmersive = composeChatSystemPrompt(
            conversationSettings = creativeConv.copy(model = deepSeekModel),
            presets = presets,
            connection = deepSeekConn,
            stickersEnabled = false,
        )
        assertTrue(deepSeekImmersive.contains(ImmersiveRoleplayPrompt.SYSTEM_INSTRUCTION))
        assertTrue(deepSeekImmersive.contains(DeepSeekBuiltInPrompt.SYSTEM_INSTRUCTION))
    }

    @Test
    fun `lookup status visibility hides only read-only lookup rows in immersive mode and keeps compaction and writes`() {
        val preSendZh = "上下文接近上限，正在先压缩较早历史…"
        val preSendEn = "Context near limit, compacting earlier history first…"
        fun label(stage: String, immersive: Boolean) = visibleHistoryLookupStatus(stage, immersive)?.let {
            historyStatusLabel(it, searching = "检索中", reading = "核对中")
        }
        for (immersive in listOf(false, true)) {
            assertEquals(preSendZh, label(preSendZh, immersive))
            assertEquals(preSendEn, label(preSendEn, immersive))
            assertEquals(if (immersive) null else "检索中", label("searching", immersive))
            assertEquals(if (immersive) null else "核对中", label("reading", immersive))
        }

        // Standard mode keeps every status visible
        assertEquals("searching", visibleHistoryLookupStatus("searching", hideLocalCitations = false))
        assertEquals("reading", visibleHistoryLookupStatus("reading", hideLocalCitations = false))
        assertEquals(preSendZh, visibleHistoryLookupStatus(preSendZh, hideLocalCitations = false))

        // Immersive mode hides ONLY searching/reading history lookup stages, NEVER pre-send compaction
        assertNull(visibleHistoryLookupStatus("searching", hideLocalCitations = true))
        assertNull(visibleHistoryLookupStatus("reading", hideLocalCitations = true))
        assertEquals(preSendZh, visibleHistoryLookupStatus(preSendZh, hideLocalCitations = true))
        assertEquals(preSendEn, visibleHistoryLookupStatus(preSendEn, hideLocalCitations = true))
        assertNull(visibleHistoryLookupStatus(null, hideLocalCitations = true))

        // Standard mode keeps every memory tool status visible
        assertEquals("正在查阅记忆…", visibleMemoryToolStatus("正在查阅记忆…", hideLocalCitations = false, readingLabel = "正在查阅记忆…"))
        assertEquals("Checking memories…", visibleMemoryToolStatus("Checking memories…", hideLocalCitations = false, readingLabel = "Checking memories…"))

        // Immersive mode hides ONLY read-only memory lookup status
        assertNull(visibleMemoryToolStatus("reading", hideLocalCitations = true, readingLabel = "正在查阅记忆…"))
        assertNull(visibleMemoryToolStatus("searching", hideLocalCitations = true, readingLabel = "正在查阅记忆…"))
        assertNull(visibleMemoryToolStatus("正在查阅记忆…", hideLocalCitations = true, readingLabel = "正在查阅记忆…"))
        assertNull(visibleMemoryToolStatus("正在查阅记忆…", hideLocalCitations = true, readingLabel = "Checking memories…"))
        assertNull(visibleMemoryToolStatus("Checking memories…", hideLocalCitations = true, readingLabel = "Checking memories…"))

        // Write/delete/restore memory statuses and sticky-note statuses stay visible
        for (kept in listOf(
            "saving",
            "updating",
            "deleting",
            "正在保存记忆…",
            "正在遗忘记忆…",
            "正在恢复记忆…",
            "Saving memory…",
            "Restoring memory…",
            "正在查看便签板…",
            "正在整理便签建议…",
        )) {
            assertEquals(
                "expected status to remain visible: $kept",
                kept,
                visibleMemoryToolStatus(kept, hideLocalCitations = true, readingLabel = "Checking memories…"),
            )
        }
    }
}
