package com.simplechat.app.ui.chat

import com.simplechat.app.chat.referencedLocalSources
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.Citation
import com.simplechat.app.net.LocalReference
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.ReplyBlocks
import com.simplechat.app.net.SseLineParser
import com.simplechat.app.net.StreamEvent
import com.simplechat.app.ui.chat.ReplyTimelineFixtures.searchResult
import com.simplechat.app.ui.chat.ReplyTimelineFixtures.searchUse
import com.simplechat.app.ui.chat.ReplyTimelineFixtures.text
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyCitationTest {
    @Test
    fun `interleaved gateway results retain receipt order live and after persistence`() {
        val parser = SseLineParser(ChatApi.defaultJson())
        fun frame(reader: SseLineParser, event: String, data: String): List<ReplyBlock> =
            (reader.parseEvent(event, data) as SseLineParser.Result.Events).events
                .filterIsInstance<StreamEvent.BlockStart>().map { it.block }
        fun result(reader: SseLineParser, id: String, vararg rows: String): ReplyBlock =
            frame(reader, "sources", """{"tool_call_id":"$id","sources":[${rows.joinToString(",")}]}""").last()
        fun row(id: Int) = """{"url":"https://example.test/$id","gatewayOrder":-100}"""
        val starts = listOf("A", "B").flatMap { id ->
            frame(parser, "status", """{"tool_call_id":"$id","query":"$id","status":"searching"}""")
        }
        val b = result(parser, "B", row(1))
        val a = result(parser, "A", row(2))
        val bUpdated = result(parser, "B", row(3), """{"url":"https://example.test/1","siteName":"Publisher"}""")
        val next = SseLineParser(ChatApi.defaultJson())
        assertEquals(listOf("https://example.test/1"), buildTimelineView(starts + b, true).sources.map { it.url })
        assertEquals(listOf("https://example.test/1", "https://example.test/2"),
            buildTimelineView(starts + b + a, true).sources.map { it.url })
        val separate = frame(next, "sources", """{"tool_call_id":"A","sources":[${row(4)}]}""")
        val expected = (1..4).map { "https://example.test/$it" }
        // In the stored timeline a late B replaces the earlier B at the same position.
        val stored = starts + bUpdated + a + separate
        val live = starts + b + a + bUpdated + separate
        for (blocks in listOf(live, ReplyBlocks.decode(ReplyBlocks.encode(stored)))) {
            val view = buildTimelineView(blocks, streaming = blocks === live)
            assertEquals(expected, view.sources.map { it.url })
            assertEquals("Publisher", view.sources.first().siteName)
            assertEquals("[ 3 ](https://example.test/3)", resolveCitationLinks("[3]", view.sources))
        }
    }

    // ── 引用角标 ──────────────────────────────────────────

    @Test
    fun `two follow-ups inherit the original sixteen web sources across a memory receipt`() {
        val urls = (1..16).map { "https://example.test/page/$it" }
        val searched = UiMessage("search", MessageRole.ASSISTANT, "查到十六个网页", timeline = listOf(
            searchUse("a"), searchResult("a", urls.take(8)),
            searchUse("b"), searchResult("b", urls.drop(8)),
        ))
        val memory = LocalReference("memory", "note", "偏好", "中文", alias = "M1")
        val answer = "执行时 [12]。全局规则 [2][4][6]。未知 [17]。"
        val followUp = UiMessage("first", MessageRole.ASSISTANT, answer)
        val withMemory = followUp.copy(id = "second", timeline = listOf(ReplyBlock.Text("", localReferences = listOf(memory))))
        val path = listOf(searched, UiMessage("q1", MessageRole.USER, "怎么做？"), followUp,
            UiMessage("q2", MessageRole.USER, "总结一下"), withMemory)
        val expected = "执行时 [ 12 ](https://example.test/page/12)。全局规则 " +
            "[ 2 ](https://example.test/page/2)[ 4 ](https://example.test/page/4)[ 6 ](https://example.test/page/6)。未知 [17]。"
        for (index in listOf(2, 4)) {
            val message = path[index]
            assertTrue(needsPreviousWebSources(message.content, message.timeline, streaming = false))
            assertFalse(needsPreviousWebSources(message.content, message.timeline, streaming = true))
            val previous = buildTimelineView(previousWebSourceBlocks(path, index), streaming = false)
            assertEquals(expected, resolveCitationLinks(message.content, previous.sources))
        }
    }

    @Test
    fun `a fresh search owns its numbers even when it failed`() {
        val old = UiMessage("old", MessageRole.ASSISTANT, "旧结果", timeline = listOf(searchUse(), searchResult()))
        val fresh = UiMessage("new", MessageRole.ASSISTANT, "新结果 [1]", timeline = listOf(
            searchUse(), searchResult(urls = listOf("https://new.test/")), text("新结果 [1]"),
        ))
        val own = buildTimelineView(fresh.timeline, false)
        assertFalse(needsPreviousWebSources(fresh.content, fresh.timeline, streaming = false))
        assertEquals("新结果 [ 1 ](https://new.test/)", resolveCitationLinks(fresh.content, own.sources))

        val failed = fresh.copy(content = "没找到 [1]", timeline = listOf(searchResult(failed = true)))
        assertFalse(needsPreviousWebSources(failed.content, failed.timeline, streaming = false))
        val followUp = UiMessage("follow", MessageRole.ASSISTANT, "继续 [1]")
        val previous = previousWebSourceBlocks(listOf(old, failed, followUp), 2)
        assertEquals(followUp.content, resolveCitationLinks(followUp.content, buildTimelineView(previous, false).sources))
    }

    @Test
    fun `replaying each active branch resolves structured citations before the follow-up only`() {
        val root = UiMessage("root", MessageRole.USER, "查一下")
        val followUp = UiMessage("follow", MessageRole.ASSISTANT, "继续 [1]")
        val future = UiMessage("later", MessageRole.ASSISTANT, "后来的来源", timeline = listOf(searchUse(), searchResult()))
        for (variant in listOf("a", "b")) {
            val url = "https://branch.test/$variant"
            val cited = UiMessage(variant, MessageRole.ASSISTANT, "答案", parentId = root.id,
                timeline = listOf(text("答案", Citation(url, variant))))
            val question = UiMessage("question-$variant", MessageRole.USER, "继续", parentId = cited.id)
            val path = listOf(root, cited, question, followUp.copy(parentId = question.id), future)
            val sources = buildTimelineView(previousWebSourceBlocks(path, 3), false).sources
            assertEquals("继续 [ 1 ]($url)", resolveCitationLinks(followUp.content, sources))
        }
    }

    @Test
    fun `正文引用按首次出现编号并插角标`() {
        val view = buildTimelineView(
            listOf(
                text(
                    "第一句",
                    Citation("https://a/1", "甲"),
                    Citation("https://b/2", "乙"),
                ),
                text("第二句", Citation("https://a/1", "甲")),
            ),
            streaming = false,
        )
        assertEquals(
            "第一句[¹](#cite-1)[²](#cite-2)第二句[¹](#cite-1)",
            view.answer,
        )
        assertEquals(2, view.sources.size)
    }

    @Test
    fun `搜索结果先于正文引用编号`() {
        val view = buildTimelineView(
            listOf(
                searchUse(),
                searchResult(urls = listOf("https://a/1")),
                text("正文", Citation("https://c/3", "丙")),
            ),
            streaming = false,
        )
        assertEquals(
            listOf("https://a/1", "https://c/3"),
            view.sources.map { it.url },
        )
        assertEquals("[²](#cite-2)", view.answer.takeLast(12))
    }

    @Test
    fun `角标插在块尾换行之前`() {
        val view = buildTimelineView(
            listOf(text("正文\n\n", Citation("https://a/1", "甲"))),
            streaming = false,
        )
        assertEquals("正文[¹](#cite-1)\n\n", view.answer)
    }

    @Test
    fun `解析角标为真实链接`() {
        val sources = listOf(
            SourceRef(1, "https://a/1", "甲", "a", null, null, null),
            SourceRef(2, "https://b/2?x=(y)", "乙", "b", null, null, null),
        )
        val resolved = resolveCitationLinks("正文[¹](#cite-1)与[²](#cite-2)", sources)
        assertEquals("正文[ 1 ](https://a/1)与[ 2 ](https://b/2?x=%28y%29)", resolved)
    }

    @Test
    fun `only verified citations become badges while authored markdown remains intact`() {
        val sources = listOf(SourceRef(1, "https://a/1", "甲", "a", null, null, null))
        val original = "正文[1][2] `code [1]` [1](https://other) ![1](https://image) \\[1]\n```text\n[1]\n```"
        assertEquals(
            "正文[ 1 ](https://a/1)[2] `code [1]` [1](https://other) ![1](https://image) \\[1]\n```text\n[1]\n```",
            resolveCitationLinks(original, sources),
        )
        assertEquals("[1]\n\n[1]: https://authored", resolveCitationLinks("[1]\n\n[1]: https://authored", sources))
    }

    @Test
    fun `全角方括号和并列编号也解析成角标`() {
        val sources = listOf(
            SourceRef(1, "https://a/1", "甲", "a", null, null, null),
            SourceRef(3, "https://c/3", "丙", "c", null, null, null),
        )
        val a = "[ 1 ](https://a/1)"
        val c = "[ 3 ](https://c/3)"
        assertEquals("没有拿到官方"+a+c+"。", resolveCitationLinks("没有拿到官方【1】【3】。", sources))
        assertEquals("见"+a+c, resolveCitationLinks("见【1、3】", sources))
        assertEquals("见"+a+c, resolveCitationLinks("见[1, 3]", sources))
        assertEquals("见"+a+c, resolveCitationLinks("见【1，3】", sources))
        assertEquals("见"+a+c, resolveCitationLinks("见[1; 3]", sources))
        assertEquals("见"+a+c, resolveCitationLinks("见【1；3】", sources))
        assertEquals("见"+a, resolveCitationLinks("见[citation:1]", sources))
        assertEquals("见"+a+c, resolveCitationLinks("见[citation: 1, 3]", sources))
        assertEquals("见"+a, resolveCitationLinks("见[cite:1]", sources))
        assertEquals("见"+a, resolveCitationLinks("见[来源：1]", sources))
        assertEquals("见"+a, resolveCitationLinks("见【来源1】", sources))
        assertEquals("见"+a, resolveCitationLinks("见[[1]]", sources))
        assertEquals("见"+a, resolveCitationLinks("见【１】", sources))
    }

    @Test
    fun `only actual Markdown definitions reserve a citation number`() {
        val sources = listOf(SourceRef(1, "https://a/1", "A", "", null, null, null))
        val prose = "正文 [1]"
        val linked = "正文 [ 1 ](https://a/1)"
        for (example in listOf("```md\n[1]: https://example.test\n```", "    [1]: https://example.test",
            "\\[\n[1]: x + y\n\\]", "[1](https://example.test)")) {
            assertEquals("$example\n\n$linked", resolveCitationLinks("$example\n\n$prose", sources))
        }
        val real = "$prose\n\n[自定义链接][1]\n\n[1]: https://example.test"
        assertEquals(real, resolveCitationLinks(real, sources))
    }

    @Test
    fun `带特殊字符的合法网页链接仍可渲染角标并保持安全转义`() {
        val rawUrl = "https://example.com/search?q=a|b&tag=[1]&lang=中文"
        assertTrue(isWebSourceUrl(rawUrl))
        assertFalse(isWebSourceUrl("javascript:alert(1)"))
        assertFalse(isWebSourceUrl("https://user:pass@example.com/a"))
        val sources = listOf(SourceRef(1, rawUrl, "示例", siteNameOf(rawUrl), null, null, null))
        assertEquals("example.com", sources.single().siteName)
        assertEquals(
            "见[\u202F1\u202F](https://example.com/search?q=a%7Cb&tag=%5B1%5D&lang=%E4%B8%AD%E6%96%87)",
            resolveCitationLinks("见[1]", sources),
        )
    }

    @Test
    fun `表格行尾角标插入在末尾竖线之前`() {
        val view = buildTimelineView(
            listOf(text("| 项目 | 数值 |\n", Citation("https://a/1", "甲"))),
            streaming = false,
        )
        assertEquals("| 项目 | 数值 [¹](#cite-1)|\n", view.answer)
    }

    @Test
    fun citationsAfterBareEquationsStillResolveToTheirVerifiedSources() {
        val equation = "x² = y"
        val web = listOf(SourceRef(1, "https://example.test/proof", "Proof", "", null, null, null))
        assertEquals("$equation [\u202F1\u202F](https://example.test/proof)",
            resolveCitationLinks("$equation [1]", web))

        val local = listOf(LocalReference("conversation", "msg", "Proof", "Earlier reply", "chat", alias = "C1"))
        val cited = referencedLocalSources("$equation [C1]", local)
        assertEquals(local, cited)
        assertEquals("$equation [\u202FC1\u202F](simplechat-local://conversation/0)",
            resolveLocalCitationLinks("$equation [C1]", cited))
    }

    @Test
    fun wideSpacesInCitationsAreAcceptedWithoutJoiningParagraphs() {
        val sources = listOf(SourceRef(1, "https://example.test/a", "来源", "", null, null, null))
        val paragraph = "[\n\n1\n\n]"
        assertEquals("[ 1 ](https://example.test/a)\n$paragraph",
            resolveCitationLinks("【　来源　：　１　】\n$paragraph", sources))
    }

    @Test
    fun `formula subscripts stay unchanged while the citation following them resolves`() {
        val source = listOf(SourceRef(1, "https://[2001:db8::1]/report", "test", "", null, null, null))
        val formula = "\\[a[1]+b[1]\\] 与 \$x[1]\$"
        assertEquals("$formula [ 1 ](https://[2001:db8::1]/report): 说明",
            resolveCitationLinks("$formula [1]: 说明", source))
    }

    @Test
    fun `orphaned and repeated tool receipts keep their verified indices on replay`() {
        val blocks = listOf(searchResult(urls = listOf("https://a/1", "https://b/2")),
            searchResult(urls = emptyList()), text("正文 [2]", Citation("https://A:443/1", "甲")))
        for (streaming in listOf(true, false)) {
            val view = buildTimelineView(blocks, streaming)
            assertEquals(listOf("https://a/1", "https://b/2"), view.sources.map { it.url })
            assertEquals("正文 [2][¹](#cite-1)", view.answer)
        }
    }

    @Test
    fun `native citation on a table separator is attached to the preceding header cell`() {
        val view = buildTimelineView(listOf(text("| Head | Data |\n"),
            text("| :--- | ---: |\r\n", Citation("https://example.com", "source")), text("| A | B |")), false)
        assertEquals("| Head | Data [¹](#cite-1)|\n| :--- | ---: |\r\n| A | B |", view.answer)
    }

    @Test
    fun `含未知编号的并列引用整体保留原文`() {
        val sources = listOf(SourceRef(1, "https://a/1", "甲", "a", null, null, null))
        assertEquals("见【1、9】", resolveCitationLinks("见【1、9】", sources))
        assertEquals("见【9】", resolveCitationLinks("见【9】", sources))
    }

    @Test
    fun `全角编号不碰本地引用和代码`() {
        val sources = listOf(SourceRef(1, "https://a/1", "甲", "a", null, null, null))
        val original = "【记忆：memory-1】 `【1】` 【会话：标题；消息：1】"
        assertEquals(original, resolveCitationLinks(original, sources))
        val fenced = "```"+"\n【1】\n"+"```"
        assertEquals(fenced, resolveCitationLinks(fenced, sources))
    }

    @Test
    fun `未知编号的角标原样保留`() {
        val resolved = resolveCitationLinks("正文[³](#cite-3)", emptyList())
        assertEquals("正文[³](#cite-3)", resolved)
    }

    @Test
    fun `上标数字支持多位`() {
        assertEquals("¹", superscript(1))
        assertEquals("¹⁰", superscript(10))
        assertEquals("⁰", superscript(0))
    }
}
