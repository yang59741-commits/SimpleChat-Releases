package com.simplechat.app.memory

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UserDescriptionTest {
    private val description = "我叫小林，住在杭州。\n我平时喜欢喝冰美式。I like green tea."
    private val suggestion = VoiceMemoryExtractor.Candidate(
        topic = "饮品", category = "preference", content = "用户喜欢喝冰美式！",
        sourceConversationId = "chat", sourceMessageId = "msg",
    )

    @Test fun onlyCompleteRepeatedFactsAreSuppressed() {
        val facts = DescribedFacts(description)
        assertTrue(facts.covers(suggestion))
        assertTrue(facts.covers(suggestion.copy(content = "用户叫小林，用户住在杭州。")))
        assertTrue(facts.covers(suggestion.copy(content = "用户的名字是小林，居住在杭州。")))
        assertTrue(DescribedFacts("我是一名教师").covers(suggestion.copy(content = "用户是教师")))
        assertTrue(facts.covers(suggestion.copy(content = "The user likes GREEN tea.")))
        assertFalse(facts.covers(suggestion.copy(content = "用户不喜欢喝冰美式")))
        assertFalse(facts.covers(suggestion.copy(content = "用户住在苏州")))
        assertFalse(facts.covers(suggestion.copy(content = "用户住在杭州，在上海工作")))
        assertFalse(facts.covers(suggestion.copy(remindAt = 1L)))
        assertFalse(DescribedFacts("我不喜欢喝冰美式").covers(suggestion))
        assertFalse(DescribedFacts("   \n").covers(suggestion))
    }

    @Test fun chatAndVoiceUseTheDescriptionOnlyAsComparisonDataWhenPresent() {
        fun prompts(value: String) = listOf(
            PostTurnMemoryExtractor.buildPrompt("我在学日语", "", emptyList(), userDescription = value),
            VoiceMemoryExtractor.buildPrompt(listOf(VoiceMemoryExtractor.Turn("user", "我在学日语")), emptyList(), value),
        )
        for (prompt in prompts(description)) {
            val payload = Json.parseToJsonElement(prompt).jsonObject
            assertEquals(description, payload.getValue("user_description").jsonPrimitive.content)
            assertEquals("[]", payload.getValue("existing_memories").toString())
        }
        assertEquals(prompts(""), prompts("  \n"))
        assertEquals(prompts(""), prompts("sk-synthetic-fixture-value"))
        assertTrue(prompts("").none { "user_description" in it || "description_rule" in it })
    }

    @Test fun explicitRequestsAndAutomaticWritesStillUseTheNormalSavePath() = runBlocking {
        for (mode in listOf(MemoryWriteMode.HYBRID, MemoryWriteMode.AUTO)) {
            val state = MemoryState(writeMode = mode)
            var writes = 0
            val text = if (mode == MemoryWriteMode.HYBRID) "请记住我住在杭州" else "我住在杭州"
            val session = MemoryToolSession(
                conversationId = "chat", messageId = "msg", userText = text, userDescription = description,
                read = { state }, preseededSnapshot = emptyList(), writeMode = mode,
                reportError = { error(it) }, onSuggestion = { error("unexpected confirmation") },
                save = { write, snapshot ->
                    writes++
                    MemoryRules.saveFromTool(state, write, snapshot).second
                },
            )
            val args = """{"topic":"居住地","category":"profile","content":"用户住在杭州","evidence":"我住在杭州"}"""
            val result = Json.parseToJsonElement(session.execute("save_memory", args)).jsonObject
            assertEquals("saved", result.getValue("status").jsonPrimitive.content)
            assertEquals(1, writes)
        }
    }
}
