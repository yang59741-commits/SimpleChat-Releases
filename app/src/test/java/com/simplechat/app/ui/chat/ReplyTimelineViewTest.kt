package com.simplechat.app.ui.chat

import com.simplechat.app.net.GatewaySourceOrder
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.ReplyBlocks
import com.simplechat.app.net.WebSource
import com.simplechat.app.ui.chat.ReplyTimelineFixtures.searchResult
import com.simplechat.app.ui.chat.ReplyTimelineFixtures.searchUse
import com.simplechat.app.ui.chat.ReplyTimelineFixtures.text
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 内容块 → 界面视图的推导。
 *
 * 这些用例钉住的是**界面上看起来"就是不对"但很难定位**的东西：
 * 角标编号错位、过程性说明被当成正文、搜索步骤顺序颠倒、读链接结束后仍占一行。
 */
class ReplyTimelineViewTest {

    @Test
    fun `folding search reasoning retains pending search and returned sources`() {
        val thinking = TimelineStep.Thinking("thinking", "reasoning", active = true)
        val preamble = TimelineStep.Preamble("preamble", "Searching now")
        val source = SourceRef(1, "https://example.com", "Example", "example.com", null, null, null)
        for (status in listOf(ToolStatus.WIP, ToolStatus.DONE, ToolStatus.FAILED)) {
            val search = TimelineStep.Search("search", "web_search", listOf("news"), listOf(source), status)
            val view = TimelineView(listOf(thinking, preamble, search), "", listOf(source))
            assertEquals(listOf(search), visibleTimelineSteps(view, expanded = false, collapseThinkingOnly = true))
            assertEquals(view.steps, visibleTimelineSteps(view, expanded = true, collapseThinkingOnly = true))
            assertEquals(view.steps, visibleTimelineSteps(view, expanded = false, collapseThinkingOnly = false))
        }
    }

    @Test
    fun `client tavily results followed by thinking preserve streamed and final answer`() {
        val tool = ReplyBlock.ToolUse("tavily-reply", "tavily_search", "web_search", "search", listOf("最新消息"))
        val sources = listOf(WebSource("https://example.com/news", "新闻", snippet = "网页摘要"))
        val result = ReplyBlock.SearchResult(tool.id, "web_search", sources)
        listOf(true, false).forEach { streaming ->
            val answer = "检索到的结论 [1]。"
            val view = buildTimelineView(listOf(tool, result, thinking("比较网页资料"), text(answer)), streaming)
            assertEquals(answer, view.answer)
            assertEquals(listOf("比较网页资料"), view.steps.filterIsInstance<TimelineStep.Thinking>().map { it.text })
            val search = view.steps.filterIsInstance<TimelineStep.Search>().single()
            assertEquals(ToolStatus.DONE, search.status)
            assertEquals("web_search", search.kind)
            assertEquals(listOf("最新消息"), search.queries)
            assertEquals(sources.single().url, view.sources.single().url)
            assertEquals(1, view.sources.single().index)
            assertTrue(view.steps.none { it is TimelineStep.Preamble })
        }
    }

    private fun thinking(value: String, started: Long? = 0, ended: Long? = 1000) =
        ReplyBlock.Thinking(value, startedAt = started, endedAt = ended)

    // ── 正文 ──────────────────────────────────────────────

    @Test
    fun `只有正文时没有过程步骤`() {
        val view = buildTimelineView(listOf(text("雨是从傍晚开始下的")), streaming = false)
        assertEquals("雨是从傍晚开始下的", view.answer)
        assertTrue(view.steps.isEmpty())
        assertFalse(view.hasSteps)
    }

    @Test
    fun `思考进过程区，不进正文`() {
        val view = buildTimelineView(
            listOf(thinking("先定视角"), text("雨是从傍晚开始下的")),
            streaming = false,
        )
        assertEquals("雨是从傍晚开始下的", view.answer)
        val step = view.steps.single() as TimelineStep.Thinking
        assertEquals("先定视角", step.text)
        assertEquals("先定视角", view.steps.filterIsInstance<TimelineStep.Thinking>().joinToString("") { it.text })
    }

    @Test
    fun `相邻思考块合并成一步`() {
        val view = buildTimelineView(
            listOf(thinking("甲"), thinking("乙"), text("正文")),
            streaming = false,
        )
        assertEquals(1, view.steps.count { it is TimelineStep.Thinking })
        assertEquals("甲乙", (view.steps.single() as TimelineStep.Thinking).text)
    }

    @Test
    fun `工具调用之前的文字成为过程说明`() {
        val view = buildTimelineView(
            listOf(text("我先查一下。"), searchUse(), searchResult(), text("查到了。")),
            streaming = false,
        )
        assertTrue(view.steps.any { it is TimelineStep.Preamble })
        assertEquals("查到了。", view.answer)
    }

    @Test
    fun `preamble sticker filtering preserves code indentation and unrelated whitespace`() {
        val code = "    rows[[1]]\n    rows[[2]]  \n"
        val cases = listOf(code to code, "$code\n开始查询 [[sticker:alie_hug]]" to "$code\n开始查询")
        for ((input, expected) in cases) {
            for (streaming in listOf(false, true)) {
                val view = buildTimelineView(listOf(text(input), searchUse()), streaming)
                assertEquals(expected, view.steps.filterIsInstance<TimelineStep.Preamble>().single().markdown)
            }
        }
    }

    @Test
    fun `工具在最后时正文为空`() {
        val view = buildTimelineView(listOf(searchUse(), searchResult()), streaming = true)
        assertFalse(view.hasAnswer)
        assertTrue(view.hasSteps)
    }

    // ── 搜索 ──────────────────────────────────────────────

    @Test
    fun `搜索结果成为步骤并带来源`() {
        val view = buildTimelineView(
            listOf(searchUse(), searchResult(urls = listOf("https://a/1", "https://b/2")), text("答案")),
            streaming = false,
        )
        val step = view.steps.filterIsInstance<TimelineStep.Search>().single()
        assertEquals(ToolStatus.DONE, step.status)
        assertEquals(listOf("天气"), step.queries)
        assertEquals(listOf(1, 2), step.sources.map { it.index })
        assertEquals("答案", view.answer)
    }

    @Test
    fun `流未结束时无结果的搜索算进行中`() {
        val view = buildTimelineView(listOf(searchUse()), streaming = true)
        assertEquals(ToolStatus.WIP, view.steps.filterIsInstance<TimelineStep.Search>().single().status)
    }

    @Test
    fun `流已结束时无结果的搜索算失败`() {
        val view = buildTimelineView(listOf(searchUse()), streaming = false)
        assertEquals(
            ToolStatus.FAILED,
            view.steps.filterIsInstance<TimelineStep.Search>().single().status,
        )
    }

    @Test
    fun `搜索失败时标记 failed`() {
        val view = buildTimelineView(
            listOf(searchUse(), searchResult(failed = true), text("没查到")),
            streaming = false,
        )
        val step = view.steps.filterIsInstance<TimelineStep.Search>().single()
        assertEquals(ToolStatus.FAILED, step.status)
        assertTrue(step.sources.isEmpty())
    }

    @Test
    fun `普通搜索按种类聚合到首次出现的位置`() {
        val view = buildTimelineView(
            listOf(
                searchUse("t1", listOf("第一次")),
                text("中间说明"),
                searchUse("t2", listOf("第二次")),
                searchResult("t1", listOf("https://a/1")),
                searchResult("t2", listOf("https://b/2")),
                text("答案"),
            ),
            streaming = false,
        )
        val search = view.steps.filterIsInstance<TimelineStep.Search>().single()
        assertEquals(listOf("第一次", "第二次"), search.queries)
        assertEquals(2, search.sources.size)
    }

    @Test
    fun `边想边搜只合并相邻的同种调用`() {
        val view = buildTimelineView(
            listOf(
                searchUse("t1", listOf("甲"), kind = "deep_search"),
                searchUse("t2", listOf("乙"), kind = "deep_search"),
                thinking("想一想"),
                searchUse("t3", listOf("丙"), kind = "deep_search"),
                text("答案"),
            ),
            streaming = false,
        )
        val searches = view.steps.filterIsInstance<TimelineStep.Search>()
        assertEquals(2, searches.size)
        assertEquals(listOf("甲", "乙"), searches[0].queries)
        assertEquals(listOf("丙"), searches[1].queries)
    }

    // ── 读链接 / 打开网页 / 页内查找 ───────────────────────

    @Test
    fun `读链接进行中时展示，结束后隐藏`() {
        val use = ReplyBlock.ToolUse(
            id = "rl1",
            name = "deepseek_read_url",
            kind = "read_link",
            action = "read_link",
            url = "https://e.com",
        )
        val running = buildTimelineView(listOf(use), streaming = true)
        assertEquals(1, running.steps.filterIsInstance<TimelineStep.ReadLink>().size)

        val done = buildTimelineView(
            listOf(
                use,
                ReplyBlock.FetchResult("rl1", "read_link", "https://e.com", "页面", signature = "s"),
                text("读完了"),
            ),
            streaming = false,
        )
        assertTrue(done.steps.none { it is TimelineStep.ReadLink })
        assertEquals("读完了", done.answer)
    }

    @Test
    fun `边想边搜打开的网页归到一步`() {
        val view = buildTimelineView(
            listOf(
                ReplyBlock.ToolUse("o1", "deepseek_web_search", "deep_search", "open_page", url = "https://a/1"),
                ReplyBlock.ToolUse("o2", "deepseek_web_search", "deep_search", "open_page", url = "https://b/2"),
                ReplyBlock.FetchResult("o1", "deep_search", "https://a/1", "甲页"),
                ReplyBlock.FetchResult("o2", "deep_search", "https://b/2", "乙页"),
                text("答案"),
            ),
            streaming = false,
        )
        val step = view.steps.filterIsInstance<TimelineStep.Open>().single()
        assertEquals(listOf("甲页", "乙页"), step.pages.map { it.title })
    }

    @Test
    fun `页内查找归到一步`() {
        val view = buildTimelineView(
            listOf(
                ReplyBlock.ToolUse("f1", "deepseek_web_search", "deep_search", "find_in_page", url = "https://a/1", pattern = "结局"),
                ReplyBlock.ToolUse("f2", "deepseek_web_search", "deep_search", "find_in_page", url = "https://a/1", pattern = "番外"),
                text("答案"),
            ),
            streaming = true,
        )
        val step = view.steps.filterIsInstance<TimelineStep.Find>().single()
        assertEquals(listOf("结局", "番外"), step.patterns.map { it.pattern })
    }

    // ── 思考用时 ──────────────────────────────────────────

    @Test
    fun `思考用时按块累加`() {
        val view = buildTimelineView(
            listOf(thinking("甲", 0, 1000), thinking("乙", 2000, 3500), text("正文")),
            streaming = false,
        )
        assertEquals(2500L, view.thinkingMillis)
        assertEquals(3L, view.thinkingSeconds())
    }

    @Test
    fun `缺少起止时刻时不给用时`() {
        val view = buildTimelineView(
            listOf(ReplyBlock.Thinking("甲", startedAt = null), text("正文")),
            streaming = false,
        )
        assertNull(view.thinkingMillis)
        assertNull(view.thinkingSeconds())
    }

    @Test
    fun `不足一秒的思考按一秒算`() {
        val view = buildTimelineView(listOf(thinking("甲", 0, 300), text("正文")), streaming = false)
        assertEquals(1L, view.thinkingSeconds())
    }

    // ── 稳定键、不可变过程态与缓存复用 ─────────────────────

    @Test
    fun `all timeline step types expose stable unique keys when read_link finishes`() {
        val readLinkUse = ReplyBlock.ToolUse("rl1", "deepseek_read_url", "read_link", "read_link", url = "https://r.test")
        val openUse = ReplyBlock.ToolUse("o1", "deepseek_web_search", "deep_search", "open_page", url = "https://o.test")
        val findUse = ReplyBlock.ToolUse("f1", "deepseek_web_search", "deep_search", "find_in_page", url = "https://o.test", pattern = "词")
        val deepSearchUse = searchUse("d1", listOf("深搜"), kind = "deep_search")
        val baseBlocks = listOf(
            readLinkUse,
            text("先查一下"),
            thinking("分析中", 0, 1000),
            searchUse("s1", listOf("天气"), kind = "web_search"),
            searchResult("s1", listOf("https://a.test/1"), kind = "web_search"),
            deepSearchUse,
            openUse,
            findUse,
        )
        val running = buildTimelineView(baseBlocks, streaming = true)
        val runningKeys = running.steps.map { it.key }
        assertTrue(runningKeys.all { it.isNotBlank() })
        assertEquals(runningKeys.size, runningKeys.toSet().size)
        assertTrue(running.steps.any { it is TimelineStep.ReadLink })
        assertTrue(running.steps.filterIsInstance<TimelineStep.Open>().single().active)
        assertTrue(running.steps.filterIsInstance<TimelineStep.Find>().single().active)

        val finishedBlocks = baseBlocks + listOf(
            ReplyBlock.FetchResult("rl1", "read_link", "https://r.test", "标题", signature = "sig"),
            ReplyBlock.FetchResult("o1", "deep_search", "https://o.test", "页面"),
            ReplyBlock.FetchResult("f1", "deep_search", "https://o.test", "页面"),
            text("最终正文"),
        )
        val settled = buildTimelineView(finishedBlocks, streaming = false)
        assertTrue(settled.steps.none { it is TimelineStep.ReadLink })
        assertFalse(settled.steps.filterIsInstance<TimelineStep.Open>().single().active)
        assertFalse(settled.steps.filterIsInstance<TimelineStep.Find>().single().active)
        assertEquals(
            running.steps.filterNot { it is TimelineStep.ReadLink }.map { it.key },
            settled.steps.map { it.key },
        )
    }

    @Test
    fun `TimelineStepsState stays equal while streaming answer text grows`() {
        val prefix = listOf(
            searchUse("t1", listOf("最新动态"), kind = "web_search"),
            searchResult("t1", listOf("https://a.test/1", "https://b.test/2"), kind = "web_search"),
            thinking("整理要点", 0, 1800),
        )
        val tick1 = buildTimelineView(prefix + text("结论"), streaming = true)
        val tick2 = buildTimelineView(prefix + text("结论：今天气温回升"), streaming = true)
        val tick3 = buildTimelineView(prefix + text("结论：今天气温回升，适合出门散步。"), streaming = true)

        assertEquals(tick1.toStepsState(), tick2.toStepsState())
        assertEquals(tick2.toStepsState(), tick3.toStepsState())
        assertTrue(tick1.toStepsState().hasAnswer)

        // 验证前缀拆分缓存与全量 buildTimelineView 输出完全一致
        val (splitPrefix, splitTail) = splitTimelineBlocks(prefix + text("结论：今天气温回升"))
        assertEquals(prefix, splitPrefix)
        val cached = buildTimelinePrefix(splitPrefix, streaming = true).withTailText(splitTail)
        assertEquals(tick2, cached)
    }

    @Test
    fun `buildTimelineView reuses pre-populated siteName and merges multi-round searches`() {
        val round1Use = searchUse("r1", listOf("第一问"), kind = "web_search")
        val round1Result = ReplyBlock.SearchResult(
            toolUseId = "r1",
            kind = "web_search",
            results = listOf(
                WebSource("https://www.example.com/a", "文章 A", siteName = "自定义站名"),
                WebSource("https://www.fallback.org/b", "文章 B", siteName = null),
            ),
        )
        val round2Use = searchUse("r2", listOf("第二问"), kind = "web_search")
        val round2Result = ReplyBlock.SearchResult(
            toolUseId = "r2",
            kind = "web_search",
            results = listOf(
                WebSource("https://www.fallback.org/b", "文章 B", siteName = "补全站名"),
                WebSource("https://news.example.net/c", "文章 C", siteName = "新闻网"),
            ),
        )

        val midRound = buildTimelineView(listOf(round1Use, round1Result, round2Use), streaming = true)
        val midSearch = midRound.steps.filterIsInstance<TimelineStep.Search>().single()
        assertEquals(ToolStatus.WIP, midSearch.status)
        assertEquals(listOf("自定义站名", "fallback.org"), midRound.sources.map { it.siteName })

        val doneRound = buildTimelineView(
            listOf(round1Use, round1Result, round2Use, round2Result, text("回答")),
            streaming = false,
        )
        val doneSearch = doneRound.steps.filterIsInstance<TimelineStep.Search>().single()
        assertEquals(midSearch.key, doneSearch.key)
        assertEquals(ToolStatus.DONE, doneSearch.status)
        assertEquals(listOf("第一问", "第二问"), doneSearch.queries)
        assertEquals(listOf("自定义站名", "补全站名", "新闻网"), doneRound.sources.map { it.siteName })
    }

    @Test
    fun `stableTimelineThinkingMillis suppresses millisecond churn during active thinking`() {
        val activeThinking = TimelineStep.Thinking("thinking-0", "分析中", active = true)
        val doneThinking = TimelineStep.Thinking("thinking-0", "分析完成", active = false)

        val tick1 = TimelineView(listOf(activeThinking), answer = "", sources = emptyList(), thinkingMillis = 1_234L)
        val tick2 = TimelineView(listOf(activeThinking), answer = "", sources = emptyList(), thinkingMillis = 1_267L)

        // When ThinkingHeader already drives a live clock via reasoningTimerStartedAt, avoid churning at all.
        assertNull(stableTimelineThinkingMillis(tick1, streaming = true, reasoningTimerStartedAt = 10_000L))
        assertNull(stableTimelineThinkingMillis(tick2, streaming = true, reasoningTimerStartedAt = 10_000L))

        // Without reasoningTimerStartedAt, quantize to rounded seconds so 32ms ticks stay equal.
        assertEquals(1_000L, stableTimelineThinkingMillis(tick1, streaming = true, reasoningTimerStartedAt = null))
        assertEquals(1_000L, stableTimelineThinkingMillis(tick2, streaming = true, reasoningTimerStartedAt = null))

        // Once thinking stops (paused for search or settled), preserve exact thinkingMillis.
        val paused = TimelineView(listOf(doneThinking), answer = "", sources = emptyList(), thinkingMillis = 2_450L)
        assertEquals(2_450L, stableTimelineThinkingMillis(paused, streaming = true, reasoningTimerStartedAt = null))
        assertEquals(2_450L, stableTimelineThinkingMillis(paused, streaming = false, reasoningTimerStartedAt = null))
        assertEquals(1_267L, stableTimelineThinkingMillis(tick2, streaming = false, reasoningTimerStartedAt = 10_000L))
    }

    @Test
    fun `OpenAiSearchTimeline places pre-tool preamble before ToolUse so hasAnswer stays false until post-tool text`() {
        val tracker = OpenAiSearchTimeline()
        tracker.appendContent("我先帮你查一下。")

        val tool = ReplyBlock.ToolUse("c1", "web_search", "web_search", "search", listOf("天气"))
        tracker.recordSearchBlock(tool)
        val wipView = buildTimelineView(tracker.buildBlocks(reasoning = "先搜索", startedAt = 0L, endedAt = 500L), streaming = true)
        assertFalse("Turn-0 preamble must not flip hasAnswer during WIP", wipView.hasAnswer)
        assertEquals("", wipView.answer)
        assertEquals(listOf("我先帮你查一下。"), wipView.steps.filterIsInstance<TimelineStep.Preamble>().map { it.markdown })

        // Re-recording the same ToolUse id (e.g. gateway status/sources update) must not duplicate preamble.
        tracker.recordSearchBlock(tool.copy(queries = emptyList()))
        val result = ReplyBlock.SearchResult(
            "c1",
            "web_search",
            listOf(WebSource("https://example.test/weather", "今日天气", "example.test")),
        )
        assertEquals(1, tracker.recordSearchBlock(result))
        val doneSearchView = buildTimelineView(tracker.buildBlocks(reasoning = "先搜索", startedAt = 0L, endedAt = 500L), streaming = true)
        assertFalse("Turn-0 preamble must not flip hasAnswer right after SearchResult", doneSearchView.hasAnswer)
        assertEquals(listOf("我先帮你查一下。"), doneSearchView.steps.filterIsInstance<TimelineStep.Preamble>().map { it.markdown })

        // Post-tool text becomes the actual answer without duplicating the preamble.
        tracker.appendContent("今天晴 [1]。")
        val answeredView = buildTimelineView(tracker.buildBlocks(reasoning = "先搜索", startedAt = 0L, endedAt = 500L), streaming = false)
        assertTrue(answeredView.hasAnswer)
        assertEquals("今天晴 [1]。", answeredView.answer)
        assertEquals(listOf("我先帮你查一下。"), answeredView.steps.filterIsInstance<TimelineStep.Preamble>().map { it.markdown })
    }

    @Test
    fun `out-of-order parallel search results stay append-only in completion order on merged SearchStep`() {
        val orderId = "parallel-req-1"
        val c1 = ReplyBlock.ToolUse("c1", "web_search", "web_search", "search", listOf("slow"))
        val c2 = ReplyBlock.ToolUse("c2", "web_search", "web_search", "search", listOf("fast"))
        val fastSources = listOf(
            WebSource("https://fast1.test/a", "Fast 1", "fast1.test"),
            WebSource("https://fast2.test/b", "Fast 2", "fast2.test"),
        )
        val slowSources = listOf(
            WebSource("https://slow1.test/c", "Slow 1", "slow1.test"),
            WebSource("https://slow2.test/d", "Slow 2", "slow2.test"),
            WebSource("https://slow3.test/e", "Slow 3", "slow3.test"),
        )
        val fastResult = ReplyBlock.SearchResult("c2", "web_search", fastSources, gatewayOrder = GatewaySourceOrder(orderId, listOf(1, 2)))
        val slowResult = ReplyBlock.SearchResult("c1", "web_search", slowSources, gatewayOrder = GatewaySourceOrder(orderId, listOf(3, 4, 5)))

        val midFlight = buildTimelineView(listOf(c1, c2, fastResult), streaming = true)
        val midSearch = midFlight.steps.filterIsInstance<TimelineStep.Search>().single()
        assertEquals(ToolStatus.WIP, midSearch.status)
        assertEquals(listOf("https://fast1.test/a", "https://fast2.test/b"), midSearch.sources.map { it.url })
        assertEquals(listOf(1, 2), midSearch.sources.map { it.index })

        val expectedUrls = listOf(
            "https://fast1.test/a",
            "https://fast2.test/b",
            "https://slow1.test/c",
            "https://slow2.test/d",
            "https://slow3.test/e",
        )
        val liveComplete = listOf(c1, c2, fastResult, slowResult, text("结论 [1][3]"))
        for (blocks in listOf(liveComplete, ReplyBlocks.decode(ReplyBlocks.encode(liveComplete)))) {
            val view = buildTimelineView(blocks, streaming = blocks === liveComplete)
            val search = view.steps.filterIsInstance<TimelineStep.Search>().single()
            assertEquals(ToolStatus.DONE, search.status)
            assertEquals(expectedUrls, search.sources.map { it.url })
            assertEquals(listOf(1, 2, 3, 4, 5), search.sources.map { it.index })
            assertEquals(
                "结论 [\u202F1\u202F](https://fast1.test/a)[\u202F3\u202F](https://slow1.test/c)",
                resolveCitationLinks(view.answer, view.sources),
            )
        }
    }

    @Test
    fun `merged non-deep search tracks all callIds and preserves original citation indices across rounds`() {
        val r1Tool = ReplyBlock.ToolUse("call-1", "web_search", "web_search", "search", listOf("round 1"))
        val r1Result = ReplyBlock.SearchResult(
            "call-1",
            "web_search",
            listOf(
                WebSource("https://a.example/1", "A1", "A"),
                WebSource("https://b.example/1", "B1", "B"),
                WebSource("https://c.example/1", "C1", "C"),
                WebSource("https://d.example/1", "D1", "D"),
            ),
        )
        val round1 = buildTimelineView(listOf(r1Tool, r1Result), streaming = true)
        val step1 = round1.steps.filterIsInstance<TimelineStep.Search>().single()
        assertEquals(listOf("call-1"), step1.callIds)
        assertEquals(listOf(1, 2, 3, 4), step1.sources.map { it.index })

        val r2Tool = ReplyBlock.ToolUse("call-2", "web_search", "web_search", "search", listOf("round 2"))
        val r2Result = ReplyBlock.SearchResult(
            "call-2",
            "web_search",
            listOf(
                WebSource("https://e.example/1", "E1", "E"),
                WebSource("https://f.example/1", "F1", "F"),
            ),
        )
        val round2 = buildTimelineView(listOf(r1Tool, r1Result, r2Tool, r2Result), streaming = true)
        val step2 = round2.steps.filterIsInstance<TimelineStep.Search>().single()
        assertEquals(step1.key, step2.key)
        assertEquals(listOf("call-1", "call-2"), step2.callIds)
        assertEquals(listOf("A", "B", "C", "D", "E", "F"), step2.sources.map(::resolvedSiteLabel))
        assertEquals(listOf(1, 2, 3, 4, 5, 6), step2.sources.map { it.index })
        assertEquals(6, round2.sources.size)
    }

    @Test
    fun `splitTimelineBlocks keeps answer visible on Anthropic thinking-only wrap-up after client tool`() {
        val mutation = com.simplechat.app.net.MemoryMutation("saved", "m1", "饮品", "喜欢冰美式", operationId = "op-1")
        val blocks = listOf(
            ReplyBlock.Thinking("先理解需求"),
            ReplyBlock.Text("好的，以后我会按这个习惯回复你。"),
            ReplyBlock.Thinking("确认记忆已写入，无需再重复发言"),
            ReplyBlock.Text("", memoryMutations = listOf(mutation)),
        )

        val (prefix, tail) = splitTimelineBlocks(blocks)
        assertEquals(listOf("好的，以后我会按这个习惯回复你。"), tail.map { it.text })
        assertEquals(3, prefix.size)

        val view = buildTimelineView(blocks, streaming = false)
        assertEquals("好的，以后我会按这个习惯回复你。", view.answer)
        assertTrue(view.steps.none { it is TimelineStep.Preamble })
        assertTrue(view.steps.any { it is TimelineStep.Thinking })

        // Pre-tool text followed by a real ToolUse still remains Preamble (not answer).
        val preToolBlocks = listOf(
            ReplyBlock.Text("我先查一下资料"),
            ReplyBlock.ToolUse("t1", "web_search", "web_search", "search", listOf("query")),
            ReplyBlock.SearchResult("t1", "web_search", listOf(WebSource("https://example.com", "Ex"))),
            ReplyBlock.Thinking("分析结果"),
        )
        val preToolView = buildTimelineView(preToolBlocks, streaming = true)
        assertEquals("", preToolView.answer)
        assertTrue(preToolView.steps.any { it is TimelineStep.Preamble && it.markdown == "我先查一下资料" })
    }
}
