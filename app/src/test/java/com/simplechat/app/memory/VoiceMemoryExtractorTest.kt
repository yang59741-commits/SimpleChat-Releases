package com.simplechat.app.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceMemoryExtractorTest {
    @Test fun `signal check skips trivial single utterance and accepts multi-turn or substantive speech`() {
        assertFalse(VoiceMemoryExtractor.hasEnoughSignal(listOf(VoiceMemoryExtractor.Turn("user", "喂你好"))))
        assertTrue(VoiceMemoryExtractor.hasEnoughSignal(listOf(
            VoiceMemoryExtractor.Turn("user", "你好"),
            VoiceMemoryExtractor.Turn("assistant", "你好呀"),
            VoiceMemoryExtractor.Turn("user", "我最近在备考日语 N2"),
        )))
        assertTrue(VoiceMemoryExtractor.hasEnoughSignal(listOf(
            VoiceMemoryExtractor.Turn("user", "我下个月准备搬到深圳工作，平时习惯每天晚上十一点前睡觉"),
        )))
    }

    @Test fun `parse filters duplicates credentials and links same-topic existing entry`() {
        val existing = listOf(
            MemoryEntry(id = "m-lang", topic = "学习目标", content = "在学英语", category = "goal"),
            MemoryEntry(id = "m-dup", topic = "饮品", content = "喜欢喝乌龙茶", category = "preference"),
        )
        val raw = """{"candidates":[
            {"topic":"学习目标","category":"goal","content":"在学英语，同时开始备考日语 N2"},
            {"topic":"饮品","category":"preference","content":"喜欢喝乌龙茶"},
            {"topic":"密码","category":"profile","content":"密码是: abc123456"},
            {"topic":"作息","category":"preference","content":"平时晚上十一点前睡觉"}
        ]}"""
        val parsed = VoiceMemoryExtractor.parseCandidates(raw, existing, "conv-1", "msg-9")
        assertEquals(2, parsed.size)
        assertEquals("m-lang", parsed[0].existingId)
        assertEquals("作息", parsed[1].topic)
        assertEquals("conv-1", parsed[1].sourceConversationId)
        assertEquals("msg-9", parsed[1].sourceMessageId)
    }
}
