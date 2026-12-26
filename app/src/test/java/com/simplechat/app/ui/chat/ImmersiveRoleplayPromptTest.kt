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
        val immersiveConn = defaultConn.copy(immersiveRoleplay = true)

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
            immersiveRoleplay = true,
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
