package com.simplechat.app.ui.chat

import com.simplechat.app.net.LocalReference
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.ReplyBlocks
import org.junit.Assert.*
import org.junit.Test

class LocalReferencesTest {
    @Test fun `cards require actual matching retrieval receipts`() {
        val memory = LocalReference("memory", "m1", "", "偏好中文")
        val chat = LocalReference("conversation", "c1", "旧对话", "原始证据", "chat1")
        val text = "回答【记忆：m1】【会话：旧对话；消息：c1】【记忆：invented】【会话：伪造标题；消息：c1】"
        assertEquals(listOf(memory, chat), referencedLocalSources(text, listOf(memory, chat)))
        assertEquals("回答", withoutLocalCitationMarkers(text))
    }

    @Test fun `candidate snippets and errors cannot become source cards`() {
        assertTrue(referencesFromEvidence("""{"candidates":[{"conversation_id":"chat1","title":"标题"}]}""").isEmpty())
        assertTrue(referencesFromEvidence("""{"error":"not found"}""").isEmpty())
        val sources = referencesFromEvidence("""{"conversation_id":"chat1","title":"标题","messages":[{"message_id":"m1","text":"证据"}]}""")
        assertEquals(listOf(LocalReference("conversation", "m1", "标题", "证据", "chat1")), sources)
    }

    @Test fun `reference receipts survive reply storage without changing text`() {
        val mutation = com.simplechat.app.net.MemoryMutation("saved", "m1", "语言", "偏好中文")
        val later = mutation.copy(operationId = "new-operation")
        val blocks = listOf(ReplyBlock.Text("正文"), ReplyBlock.Text("", localReferences = listOf(
            LocalReference("memory", "m1", "语言", "记忆内容", "conv-1", sourceMessageId = "msg-9", alias = "M1"),
        ), memoryMutations = listOf(mutation, later, later.copy())))
        val decoded = ReplyBlocks.decode(ReplyBlocks.encode(blocks))
        assertEquals(blocks, decoded)
        assertEquals("m1", localReferences(decoded).single().id)
        assertEquals("msg-9", localReferences(decoded).single().sourceMessageId)
        assertEquals(listOf(mutation, later), memoryMutations(decoded))
        assertTrue(isReceiptCarrierBlock(decoded.last()))
        assertEquals("正文", buildTimelineView(decoded, false).answer)
    }

    @Test fun `short aliases and minor title formatting variations resolve to authentic receipts`() {
        val aliases = LocalRefAliases()
        val memAlias = aliases.memoryAlias("mem-uuid-1")
        val msgAlias = aliases.messageAlias("msg-uuid-2")
        assertEquals("M1", memAlias)
        assertEquals("C1", msgAlias)
        assertEquals("M1", aliases.memoryAlias("mem-uuid-1"))

        val memory = LocalReference("memory", "mem-uuid-1", "回答语言", "偏好中文", alias = memAlias)
        val chat = LocalReference("conversation", "msg-uuid-2", "关于“东京自由行”预算规划", "酒店每晚一万日元", "chat-1", alias = msgAlias)
        val compact = referencedLocalSources("好的【记忆：M1】，上次说过【会话：C1】", listOf(memory, chat))
        assertEquals(listOf(memory, chat), compact)

        val fuzzyTitle = referencedLocalSources("上次【会话：东京自由行；消息：msg-uuid-2】", listOf(chat))
        assertEquals(listOf(chat), fuzzyTitle)

        val fabricated = referencedLocalSources("假引用【会话：完全无关的假标题；消息：msg-uuid-2】", listOf(chat))
        assertTrue(fabricated.isEmpty())
    }

    @Test fun `streaming hides unclosed local citation tail without eating ordinary chinese brackets`() {
        assertEquals("好的", withoutLocalCitationMarkers("好的【记忆：M1", streaming = true))
        assertEquals("好的", withoutLocalCitationMarkers("好的【会话：旧对话；消息：abc", streaming = true))
        assertEquals("好的【注意】事项", withoutLocalCitationMarkers("好的【注意】事项", streaming = true))
        assertEquals("好的【第一点", withoutLocalCitationMarkers("好的【第一点", streaming = true))
    }

    @Test fun `history stripping preserves literal markers in code and incomplete fences`() {
        val code = "双引号 ``a`【记忆：例子】``\n\n~~~~\n```\n【会话：示例】\n```\n~~~~\n\n    【记忆：缩进】"
        assertEquals(code, withoutLocalCitationMarkers("【会话：C1】" + code))
        assertEquals(code, resolveLocalCitationLinks(code, emptyList()))
        val unfinished = "```kt\nval text = \"【记忆：M1"
        assertEquals(unfinished, withoutLocalCitationMarkers(unfinished, streaming = true))
    }

    @Test fun `resolveLocalCitationLinks turns verified markers into clickable badges and protects code`() {
        val memory = LocalReference("memory", "mem-uuid-1", "语言", "偏好中文", alias = "M1")
        val chat = LocalReference("conversation", "msg-uuid-2", "旧对话", "上次内容", "chat-1", alias = "C1")
        val text = "根据偏好【记忆：M1】，上次提到【会话：C1】【记忆：fake】，示例 `【记忆：M1】`\n```\n【会话：C1】\n```"
        val cited = referencedLocalSources(text, listOf(memory, chat))
        assertEquals(listOf(memory, chat), cited)
        assertEquals(
            "根据偏好[\u202FM1\u202F](simplechat-local://memory/0)，上次提到[\u202FC1\u202F](simplechat-local://conversation/1)，示例 `【记忆：M1】`\n```\n【会话：C1】\n```",
            resolveLocalCitationLinks(text, cited, streaming = false),
        )
        assertEquals(0, parseLocalCitationIndex("simplechat-local://memory/0"))
        assertEquals(1, parseLocalCitationIndex("simplechat-local://conversation/1"))
        assertNull(parseLocalCitationIndex("https://example.com/1"))
        assertEquals("回答", resolveLocalCitationLinks("回答【记忆：M1", cited, streaming = true))
        assertTrue(referencedLocalSources("示例 `【记忆：M1】`", listOf(memory)).isEmpty())
    }
}
