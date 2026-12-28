package com.simplechat.app.data

import com.simplechat.app.db.LinkedConversationRow
import com.simplechat.app.db.LinkedMessageRow
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ConversationLookupTest {
    private fun row(id: String, parent: String = "", active: Boolean = true, text: String = "项目发布方案", excluded: Boolean = false, status: String = "DONE") =
        LinkedMessageRow(id, parent, active, excluded, status, "user", text, 1)

    @Test fun `fiction stays out of the directory and every cross-chat evidence view`() {
        val home = LinkedConversationRow("home", "今晚的列车", 10)
        val story = LinkedConversationRow("story", "云端列车", 20, fictionalChat = true)
        val entries = listOf(
            story to listOf(row("s", text = "云端列车")),
            home to listOf(row("h", text = "今晚的列车")),
        )
        val terms = listOf("列车")
        assertEquals(listOf(home), ConversationLookup.rank("other", terms, entries).map { it.conversation })
        assertEquals(listOf(home), ConversationLookup.recent("other", entries, 1).map { it.conversation })
        assertEquals(ConversationDirectory.block(listOf(home)), ConversationDirectory.block(listOf(story, home)))

        val candidates = entries.map { (header, messages) -> ConversationLookup.Candidate(header, messages, 1) }
        for (result in listOf(
            ConversationLookup.fullOverviewJson(candidates, ""),
            ConversationLookup.recentCandidatesJson(candidates, ""),
            ConversationLookup.candidatesJson(candidates, terms),
        )) {
            val visible = Json.parseToJsonElement(result).jsonObject.getValue("candidates").jsonArray
            assertEquals(home.id, visible.single().jsonObject.getValue("conversation_id").jsonPrimitive.content)
        }
        val direct = ConversationLookup.evidenceJson(story, entries.first().second, terms)
        assertEquals(ConversationLookup.evidenceJson(null, emptyList(), terms), direct)
    }

    @Test fun `keywords are bounded and Chinese phrases provide partial recall`() {
        val terms = ConversationLookup.terms("项目发布方案 Kotlin API 搜索 测试 预算 酒店 攻略 额外")
        assertEquals(8, terms.size)
        assertTrue("攻略" in terms)
        assertTrue(ConversationLookup.terms("项目发布方案").size > 1)
        assertTrue(ConversationLookup.terms("?!").isEmpty())
    }

    @Test fun `inactive ancestor hides descendants and excluded or streaming content never enters evidence`() {
        val rows = listOf(row("a"), row("old", "a", active = false), row("hidden", "old"),
            row("b", "a", excluded = true), row("c", "b", status = "STREAMING"), row("d", "c"))
        assertEquals(listOf("a", "d"), ConversationLookup.activeEvidence(rows).map { it.id })
    }

    @Test fun `ranking includes body-only matches excludes current conversation and ignores hidden branches`() {
        val terms = listOf("发布")
        val entries = listOf(
            LinkedConversationRow("current", "发布", 4) to listOf(row("a")),
            LinkedConversationRow("body", "随便聊聊", 3) to listOf(row("b")),
            LinkedConversationRow("hidden", "随便聊聊", 2) to listOf(row("c", active = false)),
            LinkedConversationRow("title", "发布方案", 1) to listOf(row("d", text = "背景")),
        )
        val ranked = ConversationLookup.rank("current", terms, entries)
        assertEquals(listOf("title", "body"), ranked.map { it.conversation.id })
    }

    @Test fun `excerpts retain distant match and evidence contains neighbor context with bounded output`() {
        val text = "前".repeat(3000) + "发布" + "后".repeat(3000)
        val excerpt = ConversationLookup.excerpt(text, listOf("发布"), 400)
        assertTrue(excerpt.contains("发布"))
        assertTrue(excerpt.length <= 402)
        val rows = listOf(row("a", text = "前文"), row("b", "a", text = text), row("c", "b", text = "后文"))
        val json = Json.parseToJsonElement(ConversationLookup.evidenceJson(LinkedConversationRow("x", "项目", 1), rows, listOf("发布"))).jsonObject
        assertEquals(listOf("a", "b", "c"), json["messages"]!!.jsonArray.map { it.jsonObject["message_id"]!!.jsonPrimitive.content })
        assertTrue(json.toString().length < 12000)
    }

    @Test fun `encoded evidence remains bounded with control characters and very long imported identifiers`() {
        val rows = (0..20).map { index -> row("$index" + "x".repeat(1000), if (index == 0) "" else "${index - 1}" + "x".repeat(1000), text = "发布" + "\u0001".repeat(4000)) }
        val result = ConversationLookup.evidenceJson(LinkedConversationRow("x".repeat(10000), "\u0001".repeat(10000), 1), rows, listOf("发布"))
        assertTrue(result.length < 12000)
    }

    private fun rowAs(id: String, parent: String, role: String, text: String) =
        LinkedMessageRow(id, parent, true, false, "DONE", role, text, 1)

    @Test fun `recent overview lists newest conversations first with their latest user statements`() {
        val entries = listOf(
            LinkedConversationRow("current", "当前", 9) to listOf(row("x")),
            LinkedConversationRow("old", "旧的", 1) to listOf(rowAs("o1", "", "user", "旧话题")),
            LinkedConversationRow("new", "饮食", 5) to listOf(
                rowAs("n1", "", "user", "我最近在控糖"), rowAs("n2", "n1", "assistant", "好的"), rowAs("n3", "n2", "user", "晚饭吃什么")),
            LinkedConversationRow("empty", "空", 7) to emptyList(),
        )
        val recent = ConversationLookup.recent("current", entries)
        assertEquals(listOf("new", "old"), recent.map { it.conversation.id })
        val json = Json.parseToJsonElement(ConversationLookup.recentCandidatesJson(recent, "未提供关键词。")).jsonObject
        assertEquals("recent", json["mode"]!!.jsonPrimitive.content)
        val snippets = json["candidates"]!!.jsonArray[0].jsonObject["snippets"]!!.jsonArray
        assertEquals(listOf("n1", "n3"), snippets.map { it.jsonObject["message_id"]!!.jsonPrimitive.content })
    }

    @Test fun `reading without keywords returns the whole conversation in order`() {
        val rows = (1..9).map { rowAs("m$it", if (it == 1) "" else "m${it - 1}", "user", "内容$it") }
        val json = Json.parseToJsonElement(ConversationLookup.evidenceJson(LinkedConversationRow("x", "项目", 1), rows, emptyList())).jsonObject
        assertEquals((1..9).map { "m$it" }, json["messages"]!!.jsonArray.map { it.jsonObject["message_id"]!!.jsonPrimitive.content })
        assertEquals(0, json["omitted_earlier"]!!.jsonPrimitive.int)
    }

    @Test fun `reading a long conversation without keywords keeps the newest part within the budget`() {
        val rows = (1..100).map { rowAs("m$it", if (it == 1) "" else "m${it - 1}", "user", "长".repeat(2000)) }
        val raw = ConversationLookup.evidenceJson(LinkedConversationRow("x", "项目", 1), rows, emptyList())
        val json = Json.parseToJsonElement(raw).jsonObject
        assertTrue(raw.length < 12000)
        assertTrue(json["omitted_earlier"]!!.jsonPrimitive.int > 40)
        assertEquals("m100", json["messages"]!!.jsonArray.last().jsonObject["message_id"]!!.jsonPrimitive.content)
    }

    @Test fun `full overview lists every conversation newest first with messages in order within a bounded size`() {
        val entries = listOf(
            LinkedConversationRow("current", "当前", 9) to listOf(row("x")),
            LinkedConversationRow("old", "旧的", 1) to listOf(rowAs("o1", "", "user", "旧话题")),
            LinkedConversationRow("new", "饮食", 5) to listOf(
                rowAs("n1", "", "user", "我最近在控糖"), rowAs("n2", "n1", "assistant", "好的"), rowAs("n3", "n2", "user", "晚饭吃什么")),
        ) + (1..50).map { LinkedConversationRow("c$it", "会话$it", 100L + it) to (1..30).map { m -> rowAs("c$it-$m", if (m == 1) "" else "c$it-${m - 1}", "user", "话".repeat(1000)) } }
        val all = ConversationLookup.recent("current", entries, 60)
        val raw = ConversationLookup.fullOverviewJson(all, "未提供关键词。")
        val json = Json.parseToJsonElement(raw).jsonObject
        assertEquals("full", json["mode"]!!.jsonPrimitive.content)
        val ids = json["candidates"]!!.jsonArray.map { it.jsonObject["conversation_id"]!!.jsonPrimitive.content }
        assertEquals(52, ids.size)
        assertEquals("c50", ids.first())
        assertEquals(listOf("new", "old"), ids.takeLast(2))
        assertTrue(raw.length < 30000)
        val small = ConversationLookup.fullOverviewJson(ConversationLookup.recent("current", entries.take(3), 60), "").let { Json.parseToJsonElement(it).jsonObject }
        assertEquals(listOf("n1", "n2", "n3"), small["candidates"]!!.jsonArray[0].jsonObject["messages"]!!.jsonArray.map { it.jsonObject["message_id"]!!.jsonPrimitive.content })
    }

    @Test fun `around_message_id centers context window and before_message_id pages backward`() {
        val rows = (1..30).map { rowAs("m$it", if (it == 1) "" else "m${it - 1}", if (it % 2 == 1) "user" else "assistant", "第 $it 轮内容") }
        val around = Json.parseToJsonElement(
            ConversationLookup.evidenceJson(LinkedConversationRow("x", "长对话", 1), rows, emptyList(), aroundMessageId = "m15"),
        ).jsonObject
        val aroundIds = around["messages"]!!.jsonArray.map { it.jsonObject["message_id"]!!.jsonPrimitive.content }
        assertEquals((11..19).map { "m$it" }, aroundIds)
        assertEquals(10, around["omitted_earlier"]!!.jsonPrimitive.int)
        assertTrue(around["messages"]!!.jsonArray.first { it.jsonObject["message_id"]!!.jsonPrimitive.content == "m15" }.jsonObject["matched"]!!.jsonPrimitive.boolean)

        val before = Json.parseToJsonElement(
            ConversationLookup.evidenceJson(LinkedConversationRow("x", "长对话", 1), rows, emptyList(), beforeMessageId = "m11"),
        ).jsonObject
        val beforeIds = before["messages"]!!.jsonArray.map { it.jsonObject["message_id"]!!.jsonPrimitive.content }
        assertEquals((1..10).map { "m$it" }, beforeIds)
        assertEquals(0, before["omitted_earlier"]!!.jsonPrimitive.int)
    }
}
