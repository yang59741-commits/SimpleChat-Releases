package com.simplechat.app.data

import com.simplechat.app.db.LinkedConversationRow
import com.simplechat.app.db.LinkedMessageRow
import com.simplechat.app.db.MessageDigestEntity
import com.simplechat.app.net.HistoryReadQuery
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImmersiveConversationLookupTest {

    private fun linkedRow(id: String, parentId: String, role: String, content: String) = LinkedMessageRow(
        id = id,
        parentId = parentId,
        active = true,
        excluded = false,
        status = "DONE",
        role = role,
        content = content,
        createdAt = 1L,
    )

    @Test
    fun `evidenceJson suppresses session citation instruction in both full and digest views when immersive is true`() {
        val conv = LinkedConversationRow("conv-1", "旧日闲聊", 100L)
        val reply = "这是详细回复内容。".repeat(40)
        val rows = listOf(
            linkedRow("u1", "", "user", "我们上次去海边聊了什么？"),
            linkedRow("a1", "u1", "assistant", reply),
        )
        val digests = mapOf(
            "a1" to MessageDigestEntity(
                messageId = "a1",
                conversationId = "conv-1",
                contentHash = MessageDigests.contentHash(reply),
                spokenSummary = "上次约定一起看日出。",
                updatedAt = 10L,
            ),
        )

        // Full view: standard vs immersive.
        val stdFull = Json.parseToJsonElement(
            ConversationLookup.evidenceJson(conv, rows, emptyList(), aliasOf = { "C1" }, view = HistoryReadQuery.VIEW_FULL, immersive = false),
        ).jsonObject
        val stdFullInstruction = stdFull["instruction"]!!.jsonPrimitive.content
        assertTrue("引用请优先用【会话：ref_id】" in stdFullInstruction)

        val immFull = Json.parseToJsonElement(
            ConversationLookup.evidenceJson(conv, rows, emptyList(), aliasOf = { "C1" }, view = HistoryReadQuery.VIEW_FULL, immersive = true),
        ).jsonObject
        val immFullInstruction = immFull["instruction"]!!.jsonPrimitive.content
        assertFalse("【会话：ref_id】" in immFullInstruction)
        assertFalse("【会话：标题；消息：message_id】" in immFullInstruction)
        assertTrue("沉浸式角色扮演" in immFullInstruction)
        assertTrue("共同经历" in immFullInstruction)
        assertTrue("before_message_id" in immFullInstruction)
        // Internal ref_id and message_id remain intact for tool positioning.
        assertEquals("C1", immFull["messages"]!!.jsonArray.first().jsonObject["ref_id"]!!.jsonPrimitive.content)

        // Digest view: standard vs immersive.
        val stdDigest = Json.parseToJsonElement(
            ConversationLookup.evidenceJson(conv, rows, emptyList(), view = HistoryReadQuery.VIEW_DIGEST, digests = digests, immersive = false),
        ).jsonObject
        assertTrue("引用请优先用【会话：ref_id】" in stdDigest["instruction"]!!.jsonPrimitive.content)

        val immDigest = Json.parseToJsonElement(
            ConversationLookup.evidenceJson(conv, rows, emptyList(), view = HistoryReadQuery.VIEW_DIGEST, digests = digests, immersive = true),
        ).jsonObject
        val immDigestInstruction = immDigest["instruction"]!!.jsonPrimitive.content
        assertEquals("digest", immDigest["view"]!!.jsonPrimitive.content)
        assertFalse("【会话：ref_id】" in immDigestInstruction)
        assertFalse("【会话：标题；消息：message_id】" in immDigestInstruction)
        assertTrue("around_message_id" in immDigestInstruction)
        assertTrue("view=\"full\"" in immDigestInstruction)
        assertTrue("沉浸式角色扮演" in immDigestInstruction)
        assertTrue("共同经历" in immDigestInstruction)

        // Null conversation fallback also honors immersive = true.
        val nullConv = Json.parseToJsonElement(
            ConversationLookup.evidenceJson(null, emptyList(), emptyList(), immersive = true),
        ).jsonObject
        assertFalse("【会话：ref_id】" in nullConv["instruction"]!!.jsonPrimitive.content)
    }
}
