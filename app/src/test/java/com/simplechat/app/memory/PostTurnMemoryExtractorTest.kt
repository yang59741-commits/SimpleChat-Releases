package com.simplechat.app.memory

import com.simplechat.app.data.ContextBudget
import com.simplechat.app.data.TokenEstimate
import com.simplechat.app.net.ModelInfo
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PostTurnMemoryExtractorTest {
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
}
