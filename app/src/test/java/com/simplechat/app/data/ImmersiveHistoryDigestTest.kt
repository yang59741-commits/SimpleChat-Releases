package com.simplechat.app.data

import com.simplechat.app.db.LinkedConversationRow
import com.simplechat.app.db.LinkedMessageRow
import com.simplechat.app.db.MessageDigestEntity
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImmersiveHistoryDigestTest {
    @Test fun receiptNumbersAreNotFactsAndDoNotReplaceTheSpokenSummary() {
        val raw = "（轻轻点头）原文过长" + "略".repeat(420) + "【记忆：M12】"
        val digest = ImmersiveHistoryDigest.render(raw, "咱们说好了。", emptyList(), 180)
        assertTrue("咱们说好了。" in digest)
        assertFalse("M12" in digest)
    }

    @Test
    fun overviewAndDigestUseOneOriginalGestureWithoutChangingSpeechOrStandardHistory() {
        val raw = "（微笑）好呀。（轻轻握住你的手）明天 9:30 在咖啡馆见。"
        val spoken = "明天 9:30 在咖啡馆见。"
        val assistant = LinkedMessageRow("a", "", true, false, "DONE", "assistant", raw, 1L)
        val chat = LinkedConversationRow("chat", "聊天", 1L)
        val digest = MessageDigestEntity("a", "chat", MessageDigests.contentHash(raw), spoken, 2L)
        val candidate = ConversationLookup.Candidate(chat, listOf(assistant), 0)
        fun overview(immersive: Boolean): String {
            val json = ConversationLookup.fullOverviewJson(
                listOf(candidate), "", mapOf(chat.id to mapOf(assistant.id to digest)), immersive = immersive,
            )
            val conversation = Json.parseToJsonElement(json).jsonObject.getValue("candidates").jsonArray.single().jsonObject
            return conversation.getValue("messages").jsonArray.single().jsonObject.getValue("text").jsonPrimitive.content
        }
        fun read(immersive: Boolean, view: String): String {
            val json = ConversationLookup.evidenceJson(
                chat, listOf(assistant), listOf("咖啡馆"), view = view,
                digests = mapOf(assistant.id to digest), immersive = immersive,
            )
            return Json.parseToJsonElement(json).jsonObject.getValue("messages").jsonArray.single()
                .jsonObject.getValue("text").jsonPrimitive.content
        }
        for (rendered in listOf(overview(true), read(true, "digest"))) {
            assertTrue(rendered.contains(spoken))
            assertTrue(rendered.contains("（轻轻握住你的手）"))
            assertFalse(rendered.contains("微笑"))
        }
        assertEquals(raw, read(true, "full"))
        assertEquals(spoken, read(false, "digest"))
        assertEquals(spoken, overview(false))
        assertEquals(spoken, MessageDigests.validSummary(raw, digest))
        assertEquals(spoken, MessageDigests.branchPreview(true, raw, digest.spokenSummary))
    }

    @Test
    fun omittedKeywordsAndNumbersStayVisibleAtTheEndOfLongSourceWindows() {
        val raw = "说明。".repeat(240) + "（点头）约在 18:45，地点为南门"
        for (limit in listOf(180, 320)) {
            val result = ImmersiveHistoryDigest.render(raw, "约在傍晚。", listOf("南门"), limit)
            assertTrue(result.length <= limit)
            assertTrue(result.contains("18:45"))
            assertTrue(result.endsWith("南门"))
            assertTrue(ImmersiveHistoryDigest.render(raw, "约在傍晚。", emptyList(), limit).contains("18:45"))
            val split = ImmersiveHistoryDigest.render("南门" + "等".repeat(400) + "18:45", "去南门", listOf("南门"), limit)
            assertTrue(split.length <= limit && split.startsWith("南门") && split.endsWith("18:45"))
            val exact = "字".repeat(limit - 5) + "18:45"
            assertEquals(exact, ImmersiveHistoryDigest.render("（点头）$exact", exact, emptyList(), limit))
        }
    }

    @Test
    fun longDigestsReserveRoomForOneCompleteSourceActionOnlyWhenFactsFit() {
        val summary = "约在夜市的东门，时间定在 19:40。" + "先沿着河堤走，到了路口再往右拐。".repeat(25)
        for (cue in listOf("（两只耳朵一下子竖了起来）", "（毛茸茸的尾巴悄悄晃了晃）", "（下意识把尾巴藏到身后）", "（嘴角微微扬起）")) {
            for (limit in listOf(180, 320)) {
                val result = ImmersiveHistoryDigest.render(cue + summary, summary, listOf("夜市"), limit)
                assertTrue(result, result.length <= limit)
                assertTrue(result, result.startsWith(cue))
                assertTrue(result.contains("夜市") && result.contains("19:40"))
                assertTrue(result.endsWith("…"))
            }
        }
    }

    @Test
    fun losingNegationCorrectionOrAnotherMatchedTermDropsTheGesture() {
        for (fact in listOf("不能带伞", "改为下周", "取票凭证")) {
            for (limit in listOf(180, 320)) {
                val summary = "约在南门" + "字".repeat(limit - 15) + fact + "字".repeat(100)
                val result = ImmersiveHistoryDigest.render("（毛茸茸的尾巴悄悄晃了晃）" + summary, summary, listOf("南门", "取票凭证"), limit)
                assertTrue(result, fact in result)
                assertFalse(result, "尾巴" in result)
                assertTrue(result.length <= limit)
            }
        }
    }

    @Test
    fun restoringAnActionCannotReplaceTheSecondAmountOrItsUnit() {
        val summary = "先走1公里，" + "字".repeat(161) + "后面3.75公里。" + "字".repeat(200)
        val text = ImmersiveHistoryDigest.render("（下意识把尾巴藏到身后）" + summary, summary, emptyList(), 180)
        assertTrue("1公里" in text && "3.75公里" in text)
        assertFalse("尾巴" in text)
    }

    @Test
    fun technicalMaterialUnrelatedAsidesAndIncompleteGesturesAreNotAdded() {
        val summary = "可以。"
        for (raw in listOf(
            "（点头）以下是代码", "（微笑）合同条款规定", "（点头）```js\nx()\n```",
            "（仅供参考）可以。", "（耳朵）可以。", "（握住你的手", "（轻声\n笑）可以。", "call(smiles)",
        )) {
            assertEquals(raw, summary, ImmersiveHistoryDigest.render(raw, summary, emptyList(), 180))
        }
        assertEquals("(smiles) Yes.", ImmersiveHistoryDigest.render("(smiles) Yes.", "Yes.", emptyList(), 180))
    }

    @Test
    fun staleAndUserDigestsNeverSupplyAssistantText() {
        val row = LinkedMessageRow("a", "", true, false, "DONE", "assistant", "（低头）原文。", 1L)
        val digest = MessageDigestEntity("a", "chat", MessageDigests.contentHash("旧回复"), "不能回放", 2L)
        val stale = MessageDigests.renderHistoryRow(row, digest, emptyList(), immersive = true)
        assertEquals(row.content, stale.text)
        assertFalse(stale.isDigest)
        val user = row.copy(role = "user")
        val fake = digest.copy(contentHash = MessageDigests.contentHash(user.content))
        assertEquals(user.content, MessageDigests.renderHistoryRow(user, fake, emptyList(), immersive = true).text)
    }
}
