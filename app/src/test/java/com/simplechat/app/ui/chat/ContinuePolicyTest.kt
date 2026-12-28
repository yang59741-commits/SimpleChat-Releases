package com.simplechat.app.ui.chat

import com.simplechat.app.chat.localReferences
import com.simplechat.app.chat.memoryMutations
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.ApiStyle
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.anthropic.anthropicMessagesUrl
import com.simplechat.app.net.OutMessageDto
import com.simplechat.app.net.prefixCompletionBaseUrl
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 续写的准入规则。
 *
 * 放行错了 → 服务端拒绝，或者接出一段风马牛不相及的内容；
 * 拦错了 → 用户明明看到回复被截断，却没有按钮可点。两头都是可见的坏体验。
 */
class ContinuePolicyTest {

    private fun reply(
        status: MessageStatus = MessageStatus.STOPPED,
        stopReason: String? = null,
        timeline: List<ReplyBlock> = listOf(ReplyBlock.Text("写到一半")),
        role: MessageRole = MessageRole.ASSISTANT,
    ) = UiMessage(
        id = "a1",
        role = role,
        content = "写到一半",
        model = "deepseek-flash",
        status = status,
        timeline = timeline,
        stopReason = stopReason,
    )

    @Test
    fun `被用户停止的最后一条可以续`() {
        assertTrue(canContinueReply(reply(status = MessageStatus.STOPPED), isLastOnPath = true))
    }

    @Test
    fun `被输出上限截断的最后一条可以续`() {
        assertTrue(
            canContinueReply(
                reply(status = MessageStatus.DONE, stopReason = ReplyMaxTokens),
                isLastOnPath = true,
            ),
        )
    }

    @Test
    fun `正常结束的回复不可续（没什么好接的）`() {
        assertFalse(
            canContinueReply(
                reply(status = MessageStatus.DONE, stopReason = "end_turn"),
                isLastOnPath = true,
            ),
        )
    }

    @Test
    fun `不在最后一条时不可续`() {
        assertFalse(canContinueReply(reply(), isLastOnPath = false))
    }

    @Test
    fun `历史回复只要保留正文就能续写`() {
        assertTrue(
            canContinueReply(reply(timeline = emptyList()), isLastOnPath = true),
        )
    }

    @Test fun `beta route stays on the configured server and ordinary gateways do not opt in`() {
        val beta = "https://api.deepseek.com/beta"
        for (path in listOf("", "/v1/", "/v1/chat/completions", "/beta/chat/completions")) {
            assertEquals(beta, prefixCompletionBaseUrl("https://api.deepseek.com" + path))
        }
        assertEquals("https://gateway.test/team/beta",
            prefixCompletionBaseUrl("https://gateway.test/team/beta/chat/completions"))
        assertNull(prefixCompletionBaseUrl("https://gateway.test/v1"))
        assertNull(prefixCompletionBaseUrl("https://api.deepseek.com.gateway.test/v1"))
        assertNull(prefixCompletionBaseUrl("https://gateway.test/api.deepseek.com"))
    }

    @Test fun `auto chooses the protocol for the actual official path`() {
        fun auto(url: String) = ApiStyle.resolve(ProviderKind.DEEPSEEK, null, url)
        assertEquals(ApiStyle.OPENAI, auto("https://api.deepseek.com/beta"))
        assertEquals(ApiStyle.OPENAI, auto("https://api.deepseek.com.gateway.test/"))
        assertEquals(ApiStyle.ANTHROPIC, auto("https://api.deepseek.com/v1/"))
        assertEquals("https://api.deepseek.com/anthropic/v1/messages", anthropicMessagesUrl("https://api.deepseek.com/v1/"))
    }

    @Test fun `openai length and manual stop can resume text and only the prefix carries the flag`() {
        val last = reply(MessageStatus.DONE, "length", emptyList()).copy(reasoning = "thought")
        assertTrue(canContinueReply(last, true, openAiPrefix = true))
        assertTrue(canContinueReply(last.copy(status = MessageStatus.STOPPED), true, openAiPrefix = true))
        assertFalse(canContinueReply(last.copy(stopReason = "stop"), true, openAiPrefix = true))
        assertFalse(canContinueReply(last.copy(content = ""), true, openAiPrefix = true))
        assertFalse(canContinueReply(last, false, openAiPrefix = true))
        val json = ChatApi.defaultJson()
        val prefix = last.asOpenAiPrefix(thinking = false)
        val fields = json.parseToJsonElement(json.encodeToString(prefix)).jsonObject
        assertEquals("true", fields["prefix"].toString())
        assertFalse("reasoning_content" in fields)
        assertEquals("thought", last.asOpenAiPrefix(thinking = true).reasoningContent)
        val ordinary = OutMessageDto("assistant", prefix.content)
        assertFalse("prefix" in json.parseToJsonElement(json.encodeToString(ordinary)).jsonObject)
    }

    @Test
    fun `服务端的结束原因不参与续写判断`() {
        // 拒绝、审核之类都不该影响"能不能接着写" —— 客户端不替服务端做内容裁量
        assertTrue(
            canContinueReply(
                reply(status = MessageStatus.STOPPED, stopReason = "refusal"),
                isLastOnPath = true,
            ),
        )
    }

    @Test
    fun `流式中的回复不可续`() {
        assertFalse(
            canContinueReply(reply(status = MessageStatus.STREAMING), isLastOnPath = true),
        )
    }

    @Test
    fun `出错前已有正文时可续写`() {
        assertTrue(
            canContinueReply(reply(status = MessageStatus.ERROR), isLastOnPath = true),
        )
        assertFalse(canContinueReply(reply(status = MessageStatus.ERROR).copy(content = ""), true))
    }

    @Test
    fun `搜索后已写出正文的回复可续`() {
        val withSearch = listOf(
            ReplyBlock.ToolUse("t", "deepseek_web_search", "search", "search", listOf("q")),
            ReplyBlock.SearchResult("t", "search"),
            ReplyBlock.Text("正文"),
        )
        assertTrue(
            canContinueReply(reply(timeline = withSearch), isLastOnPath = true),
        )
    }

    @Test
    fun `读过链接且有正文的回复可续`() {
        val withFetch = listOf(
            ReplyBlock.FetchResult("r", ReadLinkKind, "https://e.com", "页面"),
            ReplyBlock.Text("正文"),
        )
        assertTrue(canContinueReply(reply(timeline = withFetch), isLastOnPath = true))
    }

    @Test
    fun `用户消息永远不可续`() {
        assertFalse(
            canContinueReply(reply(role = MessageRole.USER), isLastOnPath = true),
        )
    }

    @Test
    fun `仅有回执载体块或空白块的中断回复不可续`() {
        val ref = com.simplechat.app.net.LocalReference("memory", "m1", "偏好", "喜欢冰美式")
        val mutation = com.simplechat.app.net.MemoryMutation("saved", "m1", "偏好", "喜欢冰美式", operationId = "op-1")
        val receiptOnly = listOf(
            ReplyBlock.Text("", localReferences = listOf(ref), memoryMutations = listOf(mutation)),
        )
        assertFalse(
            canContinueReply(
                reply(status = MessageStatus.STOPPED, timeline = receiptOnly).copy(content = ""),
                isLastOnPath = true,
                openAiPrefix = false,
            ),
        )

        val blankThinkingAndCarrier = listOf(
            ReplyBlock.Thinking("   "),
            ReplyBlock.Text("   "),
            ReplyBlock.Text("", memoryMutations = listOf(mutation)),
        )
        assertFalse(
            canContinueReply(
                reply(status = MessageStatus.STOPPED, timeline = blankThinkingAndCarrier).copy(content = ""),
                isLastOnPath = true,
                openAiPrefix = false,
            ),
        )

        // When actual visible text exists alongside the receipt carrier, continuation remains allowed.
        val withRealText = listOf(
            ReplyBlock.Text("写到一半"),
            ReplyBlock.Text("", memoryMutations = listOf(mutation)),
        )
        assertTrue(
            canContinueReply(
                reply(status = MessageStatus.STOPPED, timeline = withRealText),
                isLastOnPath = true,
                openAiPrefix = false,
            ),
        )
    }
}
