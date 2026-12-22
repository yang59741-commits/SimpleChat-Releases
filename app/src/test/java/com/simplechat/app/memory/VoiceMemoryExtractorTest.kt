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
            {"topic":"学习目标","category":"goal","content":"在学英语，同时开始备考日语 N2","evidence":"我在备考日语 N2"},
            {"topic":"饮品","category":"preference","content":"喜欢喝乌龙茶","evidence":"喜欢喝乌龙茶"},
            {"topic":"密码","category":"profile","content":"密码是: abc123456","evidence":"我在备考日语 N2"},
            {"topic":"作息","category":"preference","content":"平时晚上十一点前睡觉","evidence":"平时晚上十一点前睡觉"}
        ]}"""
        val turns = listOf(
            VoiceMemoryExtractor.Turn("user", "我在备考日语 N2，也喜欢喝乌龙茶", "msg-1"),
            VoiceMemoryExtractor.Turn("user", "平时晚上十一点前睡觉", "msg-9"),
        )
        val parsed = VoiceMemoryExtractor.parseCandidates(raw, existing, "conv-1", turns)
        assertEquals(2, parsed.size)
        assertEquals("m-lang", parsed[0].existingId)
        assertEquals("msg-1", parsed[0].sourceMessageId)
        assertEquals("作息", parsed[1].topic)
        assertEquals("conv-1", parsed[1].sourceConversationId)
        assertEquals("msg-9", parsed[1].sourceMessageId)
    }

    @Test fun `extraction excludes relay and credential data and honors a subsequent refusal`() {
        val user = VoiceMemoryExtractor.Turn("user", "每天早起跑步", "user")
        val turns = listOf(user, VoiceMemoryExtractor.Turn("assistant", "平时喜欢喝咖啡"),
            VoiceMemoryExtractor.Turn("visual", "住在上海浦东"),
            VoiceMemoryExtractor.Turn("user", "我的密码是: fixture123"))
        val raw = """{"candidates":[{"topic":"饮品","category":"preference","content":"喜欢咖啡","evidence":"平时喜欢喝咖啡"},
            {"topic":"居住地","category":"profile","content":"家在上海","evidence":"住在上海浦东"},
            {"topic":"生活","category":"profile","content":"喜欢跑步","evidence":"编造的引文"}]}"""
        assertEquals(listOf(user, turns[1]), VoiceMemoryExtractor.extractionTurns(turns))
        assertTrue(VoiceMemoryExtractor.parseCandidates(raw, emptyList(), "c", turns).isEmpty())
        assertEquals(listOf(user, turns[1]), VoiceMemoryExtractor.extractionTurns(turns + VoiceMemoryExtractor.Turn("user", "刚才聊的不要记住")))
    }

    @Test fun adjacentUserFragmentsGroundOneCandidateWithoutAssistantEvidence() {
        val turns = listOf(VoiceMemoryExtractor.Turn("user", "我以后", "a"),
            VoiceMemoryExtractor.Turn("user", "打算每天跑步", "b"))
        val raw = """{"candidates":[{"topic":"运动","category":"goal","content":"每天跑步","evidence":"我以后打算每天跑步"}]}"""
        assertEquals("b", VoiceMemoryExtractor.parseCandidates(raw, emptyList(), "c", turns).single().sourceMessageId)
        assertTrue(VoiceMemoryExtractor.parseCandidates(raw, emptyList(), "c", turns + VoiceMemoryExtractor.Turn("user", "刚才聊的不要记住")).isEmpty())
    }

    @Test fun `system prompt routes roughly half-year plans to sticky notes instead of long-term goal`() {
        assertTrue(VoiceMemoryExtractor.SYSTEM_PROMPT.contains("大约半年以内"))
        assertTrue(VoiceMemoryExtractor.SYSTEM_PROMPT.contains("超过半年左右"))
        assertTrue(VoiceMemoryExtractor.SYSTEM_PROMPT.contains("便签板"))
        assertTrue(VoiceMemoryExtractor.SYSTEM_PROMPT.contains("并非硬性界限"))
    }
}
