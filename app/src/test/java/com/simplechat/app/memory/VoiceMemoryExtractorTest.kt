package com.simplechat.app.memory

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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

    @Test
    fun `VoiceMemoryExtractor excludes visual role from signal and labels visual turns distinctly`() {
        val visualOnly = listOf(
            VoiceMemoryExtractor.Turn("visual", "画面里有一张写着收件人张三和长段说明文字的快递单照片"),
            VoiceMemoryExtractor.Turn("visual", "第二张照片里显示了一份完整的项目进度表"),
            VoiceMemoryExtractor.Turn("assistant", "我看到了这张快递单"),
        )
        assertFalse(VoiceMemoryExtractor.hasEnoughSignal(visualOnly))

        // Short user turn + long visual turns still below 24-char user threshold -> visual chars are ignored.
        val shortUserWithVisual = visualOnly + VoiceMemoryExtractor.Turn("user", "我平时习惯早起跑步")
        assertFalse(VoiceMemoryExtractor.hasEnoughSignal(shortUserWithVisual))

        val mixed = visualOnly + VoiceMemoryExtractor.Turn("user", "我平时习惯每天早上七点起床去公园跑步半小时，雷打不动")
        assertTrue(VoiceMemoryExtractor.hasEnoughSignal(mixed))

        val prompt = VoiceMemoryExtractor.buildPrompt(mixed, emptyList())
        val transcript = Json.parseToJsonElement(prompt).jsonObject["transcript"]!!.jsonPrimitive.content
        assertTrue(transcript.contains("画面描述（非用户原话）：画面里有一张"))
        assertTrue(transcript.contains("用户：我平时习惯每天早上七点起床去公园跑步半小时"))
        assertFalse(transcript.contains("用户：画面里有一张"))
    }

    @Test
    fun `VoiceMemoryExtractor head-plus-tail truncation keeps final correction and includes over 60 existing entries`() {
        val turns = buildList {
            add(VoiceMemoryExtractor.Turn("user", "开头背景：我今年刚开始学习 Rust 和 Android 底层开发"))
            repeat(80) { i ->
                add(VoiceMemoryExtractor.Turn("user", "中间第 $i 轮闲聊内容：" + "聊".repeat(45)))
                add(VoiceMemoryExtractor.Turn("assistant", "助手第 $i 轮回应：" + "回".repeat(45)))
            }
            add(VoiceMemoryExtractor.Turn("user", "最后更正：刚才说错了，我下个月确定搬去成都而不是上海"))
        }
        val existing = (1..75).map { i ->
            MemoryEntry(id = "e-$i", topic = "话题$i", content = "记忆内容 $i", category = "profile")
        }

        val promptJson = Json.parseToJsonElement(VoiceMemoryExtractor.buildPrompt(turns, existing)).jsonObject
        val existingArr = promptJson["existing_memories"]!!.jsonArray
        assertEquals(75, existingArr.size)
        assertEquals("e-75", existingArr.last().jsonObject["id"]!!.jsonPrimitive.content)

        val transcript = promptJson["transcript"]!!.jsonPrimitive.content
        assertTrue(transcript.contains("开头背景：我今年刚开始学习 Rust"))
        assertTrue(transcript.contains("…（中间略）…"))
        assertTrue(transcript.contains("最后更正：刚才说错了，我下个月确定搬去成都而不是上海"))
    }
}
