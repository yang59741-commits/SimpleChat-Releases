package com.simplechat.app.ui.chat

import com.simplechat.app.data.Attachment
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.data.TokenEstimate
import com.simplechat.app.net.ApiStyle
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.TokenizerFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 校验压缩协议解析、续写前缀 token 估算与发前单轮/续写硬拦截护栏辅助函数。
 */
class CompactionFlowHelpersTest {

    @Test
    fun `resolveCompactionProtocol honors explicit ANTHROPIC on custom proxy`() {
        val proxy = StoredSettings(
            providerId = ProviderKind.CUSTOM.name,
            baseUrl = "https://claude-proxy.example.com",
            apiStyleId = " anthropic ",
        )
        assertEquals(ApiStyle.ANTHROPIC, resolveCompactionProtocol(proxy, ProviderKind.CUSTOM))
    }

    @Test
    fun `resolveCompactionProtocol honors explicit OPENAI even on native Claude endpoint`() {
        val explicitOpenAi = StoredSettings(
            providerId = ProviderKind.CUSTOM.name,
            baseUrl = "https://api.anthropic.com",
            apiStyleId = "OPENAI",
        )
        assertEquals(ApiStyle.OPENAI, resolveCompactionProtocol(explicitOpenAi, ProviderKind.CUSTOM))
    }

    @Test
    fun `resolveCompactionProtocol uses ANTHROPIC on native Claude endpoint with AUTO`() {
        val nativeClaude = StoredSettings(
            providerId = ProviderKind.CUSTOM.name,
            baseUrl = "https://api.anthropic.com",
            apiStyleId = "AUTO",
        )
        assertEquals(ApiStyle.ANTHROPIC, resolveCompactionProtocol(nativeClaude, ProviderKind.CUSTOM))
    }

    @Test
    fun `resolveCompactionProtocol keeps DeepSeek AUTO on OPENAI chat completions`() {
        val deepSeek = StoredSettings(
            providerId = ProviderKind.DEEPSEEK.name,
            baseUrl = "https://api.deepseek.com",
            apiStyleId = "AUTO",
        )
        assertEquals(ApiStyle.ANTHROPIC, deepSeek.resolvedApiStyle)
        assertEquals(ApiStyle.OPENAI, resolveCompactionProtocol(deepSeek, ProviderKind.DEEPSEEK))
    }

    @Test
    fun `resolveCompactionProtocol uses OPENAI for generic proxy and OpenCode Go on AUTO`() {
        val openAiProxy = StoredSettings(
            providerId = ProviderKind.CUSTOM.name,
            baseUrl = "https://openrouter.ai/api",
            apiStyleId = "AUTO",
        )
        assertEquals(ApiStyle.OPENAI, resolveCompactionProtocol(openAiProxy, ProviderKind.CUSTOM))

        val openCode = StoredSettings(
            providerId = ProviderKind.OPENCODE_GO.name,
            baseUrl = ProviderKind.OPENCODE_GO.defaultBaseUrl,
            apiStyleId = "AUTO",
        )
        assertEquals(ApiStyle.OPENAI, resolveCompactionProtocol(openCode, ProviderKind.OPENCODE_GO))
    }

    @Test
    fun `estimatePrefixRawTokens returns zero when prefix is null`() {
        assertEquals(0, estimatePrefixRawTokens(null, thinkingEnabled = false, family = TokenizerFamily.DEEPSEEK))
        assertEquals(0, estimatePrefixRawTokens(null, thinkingEnabled = true, family = TokenizerFamily.CLAUDE))
    }

    @Test
    fun `estimatePrefixRawTokens excludes reasoning when thinking is OFF and includes it when ON`() {
        val content = "这是一段已经输出到一半的正文内容"
        val reasoning = "这是一段较长的续写思维链，用于推导后续剧情与设定细节"
        val prefix = UiMessage(
            id = "a-prefix",
            role = MessageRole.ASSISTANT,
            content = content,
            reasoning = reasoning,
            status = MessageStatus.STOPPED,
        )

        val family = TokenizerFamily.CLAUDE
        val expectedText = TokenEstimate.of(content, family)
        val expectedReasoning = TokenEstimate.of(reasoning, family)

        val offTokens = estimatePrefixRawTokens(prefix, thinkingEnabled = false, family = family)
        val onTokens = estimatePrefixRawTokens(prefix, thinkingEnabled = true, family = family)

        assertEquals(expectedText + TokenEstimate.MESSAGE_FRAMING_TOKENS, offTokens)
        assertEquals(expectedText + expectedReasoning + TokenEstimate.MESSAGE_FRAMING_TOKENS, onTokens)
        assertTrue(onTokens > offTokens)
        assertEquals(expectedReasoning, onTokens - offTokens)
    }

    @Test
    fun `estimatePrefixRawTokens ignores blank reasoning when thinking is ON`() {
        val prefix = UiMessage(
            id = "a-prefix-blank",
            role = MessageRole.ASSISTANT,
            content = "Partial output",
            reasoning = "   ",
            status = MessageStatus.STOPPED,
        )
        val family = TokenizerFamily.OPENAI
        assertEquals(
            TokenEstimate.of("Partial output", family) + TokenEstimate.MESSAGE_FRAMING_TOKENS,
            estimatePrefixRawTokens(prefix, thinkingEnabled = true, family = family),
        )
    }

    @Test
    fun `shouldBlockOversizedTurn blocks when calibrated tokens exceed ceiling or hard trim reports overflow`() {
        assertFalse(shouldBlockOversizedTurn(preSendCalibrated = 8_000, inputCeiling = 10_000, trimResult = null))
        assertFalse(shouldBlockOversizedTurn(preSendCalibrated = 10_000, inputCeiling = 10_000, trimResult = null))
        assertTrue(shouldBlockOversizedTurn(preSendCalibrated = 10_001, inputCeiling = 10_000, trimResult = null))

        val hugeSingleTurn = listOf(
            UiMessage(id = "u1", role = MessageRole.USER, content = "超".repeat(12_000)),
        )
        val trimOverflow = ContextCompactionPolicy.trimOutgoingToBudget(
            outgoing = hugeSingleTurn,
            historyBudgetTokens = 2_000,
        ) { 9_000 }
        assertTrue(trimOverflow.exceedsBudget)
        assertTrue(shouldBlockOversizedTurn(preSendCalibrated = 9_500, inputCeiling = 10_000, trimResult = trimOverflow))

        val prefixHeavyTurn = listOf(
            UiMessage(id = "u1", role = MessageRole.USER, content = "older turn"),
            UiMessage(id = "a1", role = MessageRole.ASSISTANT, content = "older reply"),
            UiMessage(id = "u2", role = MessageRole.USER, content = "latest turn"),
        )
        val prefixTrimOverflow = ContextCompactionPolicy.trimOutgoingToBudget(
            outgoing = prefixHeavyTurn,
            historyBudgetTokens = 0,
        ) { 500 }
        assertEquals(2, prefixTrimOverflow.droppedCount)
        assertTrue(prefixTrimOverflow.exceedsBudget)
        assertTrue(
            shouldBlockOversizedTurn(
                preSendCalibrated = 11_000,
                inputCeiling = 10_000,
                trimResult = prefixTrimOverflow,
            ),
        )
    }

    @Test
    fun nativeClaudeContinuationCountsOnlyTheBlocksItWillSend() {
        val thinking = "考".repeat(12_000)
        val prefix = UiMessage(
            "reply", MessageRole.ASSISTANT, "answer", reasoning = thinking,
            timeline = listOf(ReplyBlock.Thinking(thinking, "signature"), ReplyBlock.Text("answer")),
        )
        fun request(native: Boolean) = buildAnthropicRequest(
            "claude-test", "", listOf(UiMessage("turn", MessageRole.USER, "question")),
            searchEnabled = false, thinkingEnabled = true, requestTitle = false, latestReminder = null,
            prefix = prefix, nativeClaude = native, continuationInstruction = { "Continue the interrupted reply." },
        )
        val native = request(true)
        assertTrue(native.messages.last().content.toString().contains("Continue"))
        assertTrue(native.estimatedInputTokens(TokenizerFamily.CLAUDE) < 100)
        assertTrue(request(false).estimatedInputTokens(TokenizerFamily.CLAUDE) > 8_000)
    }

    @Test
    fun finalBudgetDropsWholeUserTurnsIncludingTheirGeneratedImageContext() {
        val generated = Attachment(Attachment.Kind.IMAGE, "image.png", "image/png", "A".repeat(24_000))
        val history = listOf(
            UiMessage("u1", MessageRole.USER, "old"),
            UiMessage("a1", MessageRole.ASSISTANT, "drawn", attachments = listOf(generated)),
            UiMessage("u2", MessageRole.USER, "keep this"),
            UiMessage("a2", MessageRole.ASSISTANT, "keep that"),
            UiMessage("u3", MessageRole.USER, "final"),
        )
        fun fit(ceiling: Int) = fitPreparedHistory(history, ceiling, null, { messages ->
            buildOpenAiRequestMessages(false, null, "", null, "", messages, null)
        }) { it.estimatedInputTokens(TokenizerFamily.OPENAI) }

        val full = fit(3_000)
        assertEquals(0, full.droppedMessages)
        assertTrue(full.rawTokens in ImageTokenUpperBound..2_000)
        val trimmed = fit(100)
        assertEquals(2, trimmed.droppedMessages)
        assertEquals(listOf("keep this", "keep that", "final"), trimmed.request.map { it.content.toString().trim('"') })
    }
}
