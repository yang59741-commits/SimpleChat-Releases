package com.simplechat.app.balance

import com.simplechat.app.db.TokenUsageRow
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.anthropic.AnthropicMessageParam
import com.simplechat.app.net.anthropic.AnthropicPromptCaching
import com.simplechat.app.net.anthropic.AnthropicRequest
import com.simplechat.app.net.anthropic.AnthropicThinking
import com.simplechat.app.net.anthropic.AnthropicTool
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TokenLedgerAndCachingTest {

    private val json: Json = ChatApi.defaultJson()

    @Test
    fun `prompt caching enables for claude endpoints and keeps deepseek wire format untouched`() {
        assertFalse(AnthropicPromptCaching.shouldEnable("https://api.deepseek.com", "deepseek-chat"))
        assertTrue(AnthropicPromptCaching.shouldEnable("https://api.anthropic.com", "claude-sonnet-4-6"))
        assertTrue(AnthropicPromptCaching.shouldEnable("https://relay.example.com/v1", "claude-3-7-sonnet"))

        val longSystem = "你是一个长期陪伴用户的手账助手。".repeat(120)
        val messages = listOf(
            AnthropicMessageParam("user", JsonPrimitive("第一轮提问")),
            AnthropicMessageParam("assistant", JsonPrimitive("第一轮回复")),
            AnthropicMessageParam("user", JsonPrimitive("第二轮新提问")),
        )

        val deepseekReq = AnthropicRequest(
            model = "deepseek-flash",
            system = longSystem,
            messages = messages,
            thinking = AnthropicThinking.Disabled,
            promptCaching = false,
        )
        val dsObj = json.parseToJsonElement(deepseekReq.toWireJson(json)).jsonObject
        assertTrue(dsObj["system"] is JsonPrimitive)
        assertFalse("max_tokens" in dsObj)

        val claudeReq = deepseekReq.copy(
            model = "claude-sonnet-4-6",
            promptCaching = true,
            tools = listOf(
                AnthropicTool(name = "tool_a", inputSchema = json.parseToJsonElement("""{"type":"object"}""")),
                AnthropicTool(name = "tool_b", inputSchema = json.parseToJsonElement("""{"type":"object"}""")),
            ),
        )
        val claudeObj = json.parseToJsonElement(claudeReq.toWireJson(json)).jsonObject
        assertEquals("8192", claudeObj["max_tokens"]!!.jsonPrimitive.content)
        val sysBlocks = claudeObj["system"] as JsonArray
        assertEquals("ephemeral", sysBlocks[0].jsonObject["cache_control"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        val toolArray = claudeObj["tools"]!!.jsonArray
        assertFalse("cache_control" in toolArray[0].jsonObject)
        assertEquals("ephemeral", toolArray[1].jsonObject["cache_control"]!!.jsonObject["type"]!!.jsonPrimitive.content)

        // 第三方 Claude 网关开启思考时自动补默认 16384 max_tokens
        val thinkingClaudeObj = json.parseToJsonElement(
            claudeReq.copy(thinking = AnthropicThinking.Enabled).toWireJson(json),
        ).jsonObject
        assertEquals("16384", thinkingClaudeObj["max_tokens"]!!.jsonPrimitive.content)

        // 倒数第二条（稳定历史 assistant 回复）也被打上 ephemeral 断点
        val msgArray = claudeObj["messages"]!!.jsonArray
        val historyAssistant = msgArray[1].jsonObject["content"]!!.jsonArray[0].jsonObject
        assertEquals("ephemeral", historyAssistant["cache_control"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        // 当前轮用户提问不打断点
        assertTrue(msgArray[2].jsonObject["content"] is JsonPrimitive)
    }

    @Test
    fun `history cache breakpoint skips latest_reminder and never marks final user`() {
        val withReminder = AnthropicRequest(
            model = "claude-sonnet-4-6",
            system = "short",
            messages = listOf(
                AnthropicMessageParam(AnthropicMessageParam.RoleUser, JsonPrimitive("q1")),
                AnthropicMessageParam(AnthropicMessageParam.RoleAssistant, JsonPrimitive("a1")),
                AnthropicMessageParam(AnthropicMessageParam.RoleReminder, JsonPrimitive("now")),
                AnthropicMessageParam(AnthropicMessageParam.RoleUser, JsonPrimitive("q2")),
            ),
            thinking = AnthropicThinking.Disabled,
            promptCaching = true,
        )
        val wire = json.parseToJsonElement(withReminder.toWireJson(json)).jsonObject
        val msgs = wire["messages"]!!.jsonArray
        val assistantBlock = msgs[1].jsonObject["content"]!!.jsonArray.single().jsonObject
        assertEquals("ephemeral", assistantBlock["cache_control"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertTrue(msgs[2].jsonObject["content"] is JsonPrimitive)
        assertTrue(msgs[3].jsonObject["content"] is JsonPrimitive)

        // 单轮带 reminder 不产生任何历史断点
        val singleTurn = withReminder.copy(
            messages = listOf(
                AnthropicMessageParam(AnthropicMessageParam.RoleReminder, JsonPrimitive("now")),
                AnthropicMessageParam(AnthropicMessageParam.RoleUser, JsonPrimitive("q1")),
            ),
        )
        val singleMsgs = json.parseToJsonElement(singleTurn.toWireJson(json)).jsonObject["messages"]!!.jsonArray
        assertTrue(singleMsgs[0].jsonObject["content"] is JsonPrimitive)
        assertTrue(singleMsgs[1].jsonObject["content"] is JsonPrimitive)
    }

    @Test
    fun continuationKeepsBothRequestsAndZeroHitsCountTowardsTheRate() {
        val first = TokenLedgerEntry("reply", "chat", "model", 100, 20, createdAt = 1, cacheMeasuredInputTokens = 100)
        val next = first.copy(promptTokens = 120, completionTokens = 10, createdAt = 2)
        val continued = TokenLedger.aggregate(listOf(first, next), emptyList(), emptyMap())
        assertEquals(220L, continued.totalInputTokens)
        assertEquals(30L, continued.totalOutputTokens)
        assertEquals(0f, continued.cacheHitRate!!, 0f)
        val hit = first.copy(messageId = "next", cacheReadTokens = 100)
        val unknown = first.copy(messageId = "unknown", cacheMeasuredInputTokens = null)
        val mixed = TokenLedger.aggregate(listOf(first, hit, unknown), emptyList(), emptyMap())
        assertEquals(0.5f, mixed.cacheHitRate!!, 0f)
    }

    @Test
    fun `token ledger deduplicates exact entries against db rows and computes cache savings`() {
        val entries = listOf(
            TokenLedgerEntry(
                messageId = "m1",
                conversationId = "c1",
                model = "claude-sonnet-4-6",
                promptTokens = 10_000,
                completionTokens = 1_000,
                cacheReadTokens = 8_000,
                cacheWriteTokens = 500,
                createdAt = 1000L,
            ),
            TokenLedgerEntry(
                messageId = "m2",
                conversationId = "c2",
                model = "deepseek-chat",
                promptTokens = 4_000,
                completionTokens = 500,
                cacheReadTokens = 2_000,
                cacheWriteTokens = 0,
                createdAt = 2000L,
            ),
        )
        val dbRows = listOf(
            // m1 重复出现在 dbRows 中，应由 exact entry 接管不重复计数
            TokenUsageRow("m1", "c1", "assistant", "claude-sonnet-4-6", 10_000, 1_000, 1600, 1000L),
            // m3 是升级前历史回复（无精确计数），按字符数粗估
            TokenUsageRow("m3", "c1", "assistant", "deepseek-chat", null, null, 1600, 1500L),
            // user 行忽略
            TokenUsageRow("u1", "c1", "user", null, null, null, 500, 900L),
        )
        val titles = mapOf("c1" to "小说大纲讨论", "c2" to "架构设计")

        val report = TokenLedger.aggregate(entries, dbRows, titles)
        assertEquals(3, report.turnCount)
        assertEquals(2, report.exactTurnCount)
        assertEquals(14_000L, report.totalInputTokens)
        assertEquals(10_000L, report.totalCacheReadTokens)
        assertEquals(9_000L, report.estimatedSavedTokens)
        assertNotNull(report.cacheHitRate)
        assertEquals(10_000f / 14_000f, report.cacheHitRate!!, 1e-4f)
        assertEquals("claude-sonnet-4-6", report.byModel.first().model)
        assertEquals("小说大纲讨论", report.topConversations.first().title)
    }
}
