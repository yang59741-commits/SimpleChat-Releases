package com.simplechat.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 搜索动画状态机、纸条去重/有界节奏、收拢几何、标题去重、来源条门槛与网页抓取胶囊持久化的纯 JVM 单测。
 */
class SearchAnimationStateTest {

    private fun source(index: Int, url: String, siteName: String = "") = SourceRef(
        index = index,
        url = url,
        title = "Title $index",
        siteName = siteName,
        snippet = null,
        siteIcon = null,
        pageAge = null,
    )

    // ── distinctSearchSlips & distinctSiteDots ───────────────

    @Test
    fun `distinctSearchSlips handles empty small and 48-page burst with site dedup`() {
        assertTrue(distinctSearchSlips(emptyList()).isEmpty())

        val three = listOf(
            source(1, "https://a.example.com/1", "Alpha"),
            source(2, "https://b.example.com/2", "Beta"),
            source(3, "https://c.example.com/3", "Gamma"),
        )
        assertEquals(three, distinctSearchSlips(three))

        // 同站点（忽略大小写或由 host 兜底）合并为一张纸条
        val sameDomain = listOf(
            source(1, "https://zh.wikipedia.org/wiki/A", "Wikipedia"),
            source(2, "https://zh.wikipedia.org/wiki/B", "wikipedia"),
            source(3, "https://www.docs.example.com/1", ""),
            source(4, "https://docs.example.com/2", "docs.example.com"),
            source(5, "https://news.example.org/story", ""),
        )
        val deduped = distinctSearchSlips(sameDomain)
        assertEquals(listOf(1, 3, 5), deduped.map { it.index })

        // N = 48 爆发：严格限制在 MaxSearchSlips = 4 张不同站点纸条
        val burst48 = (1..48).map { i ->
            val siteIndex = ((i - 1) / 2) + 1
            source(i, "https://site$siteIndex.example.com/page/$i", "site$siteIndex.example.com")
        }
        val slips = distinctSearchSlips(burst48)
        assertEquals(MaxSearchSlips, slips.size)
        assertEquals(listOf(1, 3, 5, 7), slips.map { it.index })

        // SiteDots 同样去重并最多 5 个
        val dots = distinctSiteDots(burst48)
        assertEquals(MaxSiteDots, dots.size)
        assertEquals(listOf(1, 3, 5, 7, 9), dots.map { it.index })
    }

    // ── selectRoundSearchSlips（多轮搜索优先新站点 + 兜底）─────

    @Test
    fun `selectRoundSearchSlips prioritizes new round domains and falls back cleanly on duplicates`() {
        val round1 = listOf(
            source(1, "https://a.example.com/1", "Alpha"),
            source(2, "https://b.example.com/1", "Beta"),
            source(3, "https://c.example.com/1", "Gamma"),
            source(4, "https://d.example.com/1", "Delta"),
        )
        val round1Urls = round1.map { it.url }.toSet()

        // 首轮（无历史基线）等同于 distinctSearchSlips
        assertEquals(round1, selectRoundSearchSlips(round1, emptySet()))

        // 第 2 轮尚在 WIP 且未返回新页面时（fallbackToAll = false）返回空，触发骨架占位而非重弹旧纸条
        assertTrue(selectRoundSearchSlips(round1, round1Urls, fallbackToAll = false).isEmpty())

        // 第 2 轮返回新域名后，优先选出本轮新增站点，而不是卡在首轮的 4 个旧站点
        val round2New = listOf(
            source(5, "https://e.example.com/1", "Epsilon"),
            source(6, "https://f.example.com/1", "Zeta"),
            source(7, "https://f.example.com/2", "zeta"), // 同站点去重
            source(8, "https://g.example.com/1", "Eta"),
        )
        val round2Slips = selectRoundSearchSlips(round1 + round2New, round1Urls)
        assertEquals(listOf(5, 6, 8), round2Slips.map { it.index })

        // 第 2 轮全部命中旧 URL（无新页面）且已收口（fallbackToAll = true）时，平滑回退全量去重
        val dupFallback = selectRoundSearchSlips(round1, round1Urls, fallbackToAll = true)
        assertEquals(round1, dupFallback)

        // 场景④：旧站点新页不得挤掉首次出现的新站点 E，剩余名额由旧站点新页补足
        val round1Sites = round1.map(::siteDedupKey).toSet()
        val round2Mixed = listOf(
            source(5, "https://a.example.com/2", "Alpha"),
            source(6, "https://b.example.com/2", "Beta"),
            source(7, "https://c.example.com/2", "Gamma"),
            source(8, "https://d.example.com/2", "Delta"),
            source(9, "https://e.example.com/1", "Epsilon"),
        )
        // WIP 期间仅旧站点新页到达时不占用名额（includeOldSiteBackfill = false）
        assertTrue(
            selectRoundSearchSlips(
                sources = round1 + round2Mixed.take(4),
                previousRoundUrls = round1Urls,
                previousRoundSiteKeys = round1Sites,
                includeOldSiteBackfill = false,
                fallbackToAll = false,
            ).isEmpty(),
        )
        // 全新站点 E 到达后严格排首位，再用旧站点新页 A/B/C 补齐 4 张
        val prioritized = selectRoundSearchSlips(
            sources = round1 + round2Mixed,
            previousRoundUrls = round1Urls,
            previousRoundSiteKeys = round1Sites,
            includeOldSiteBackfill = true,
            fallbackToAll = true,
        )
        assertEquals(listOf("Epsilon", "Alpha", "Beta", "Gamma"), prioritized.map(::resolvedSiteLabel))
        assertEquals(listOf(9, 5, 6, 7), prioritized.map { it.index })
    }

    // ── syncedFoundCount（计数与已揭晓纸条严格同步）────────────

    @Test
    fun `syncedFoundCount stays strictly monotonic and locks to revealed slips`() {
        assertEquals(0, syncedFoundCount(revealedSlips = 0, slipCount = 4, totalSources = 10))
        assertEquals(0, syncedFoundCount(revealedSlips = 2, slipCount = 4, totalSources = 0))

        // N = 10, 4 张纸条：从第 1 张起单调递增到 10
        val seq10 = (0..4).map { syncedFoundCount(it, slipCount = 4, totalSources = 10) }
        assertEquals(0, seq10.first())
        assertEquals(10, seq10.last())
        for (i in 1 until seq10.size) {
            assertTrue("Expected strictly increasing count at $i: $seq10", seq10[i] > seq10[i - 1])
        }

        // N = 4, 4 张纸条：逐张 1, 2, 3, 4
        assertEquals(listOf(0, 1, 2, 3, 4), (0..4).map { syncedFoundCount(it, 4, 4) })

        // 单站点多页（N = 12, 1 张纸条）：首张即到 12
        assertEquals(0, syncedFoundCount(0, slipCount = 1, totalSources = 12))
        assertEquals(12, syncedFoundCount(1, slipCount = 1, totalSources = 12))

        // 防御性场景：N = 48 爆发同样严格单调且终值精确等于 48
        val seq48 = (1..MaxSearchSlips).map { syncedFoundCount(it, MaxSearchSlips, 48) }
        assertEquals(48, seq48.last())
        for (i in 1 until seq48.size) {
            assertTrue("Expected monotonic sequence for 48 sources: $seq48", seq48[i] >= seq48[i - 1])
        }
    }

    // ── 有界时长（与 N 解耦且每张纸条完整入场）────────────────

    @Test
    fun `reveal and gather durations stay compact bounded and allow full slip enter`() {
        assertEquals(0L, totalRevealDurationMs(0))
        assertEquals(SlipFirstRevealDelayMs, slipRevealDelayMs(0))
        assertEquals(SlipRevealStaggerMs, slipRevealDelayMs(1))

        val maxReveal = totalRevealDurationMs(MaxSearchSlips)
        assertEquals(SlipFirstRevealDelayMs + SlipRevealStaggerMs * (MaxSearchSlips - 1), maxReveal)
        assertEquals(maxReveal, totalRevealDurationMs(48))

        // 最后一张纸条入场完成后才开始收拢（SearchHoldBeforeGatherMs >= SlipEnterAnimMs）
        assertTrue(
            "Hold ($SearchHoldBeforeGatherMs) must allow full enter ($SlipEnterAnimMs)",
            SearchHoldBeforeGatherMs >= SlipEnterAnimMs.toLong(),
        )

        val gather = gatherPhaseDurationMs(MaxSearchSlips)
        assertEquals(GatherAnimMs.toLong() + GatherStaggerMs * (MaxSearchSlips - 1), gather)
        assertEquals(0L, gatherPhaseDurationMs(0))

        // 整体揭晓 + 停留 + 收拢约 0.8s，紧凑不阻塞
        val fullAnimMs = maxReveal + SearchHoldBeforeGatherMs + gather
        assertTrue("Expected compact total animation <= 900ms, got $fullAnimMs", fullAnimMs <= 900L)
    }

    // ── 收拢几何：换行纸条绝不飞出左边界 ─────────────────────

    @Test
    fun `slipGatherOffset converges wrapped rows to top-left anchor without negative x`() {
        val placements = listOf(
            0f to 0f,       // 第 1 行第 1 张
            120f to 0f,     // 第 1 行第 2 张
            0f to 72f,      // 第 2 行行首（旧算法会往左飞 -124dp！）
            115f to 72f,    // 第 2 行第 2 张
            0f to 144f,     // 第 3 行行首
        )
        for ((posX, posY) in placements) {
            for (g in listOf(0f, 0.25f, 0.5f, 0.75f, 1f)) {
                val (tx, ty) = slipGatherOffset(posX, posY, g)
                val visualX = posX + tx
                val visualY = posY + ty
                assertTrue("visualX=$visualX must never cross left edge", visualX >= -1e-4f)
                assertTrue("visualY=$visualY must never cross top edge", visualY >= -1e-4f)
            }
            val (endTx, endTy) = slipGatherOffset(posX, posY, 1f)
            assertEquals(0f, posX + endTx, 1e-4f)
            assertEquals(0f, posY + endTy, 1e-4f)
        }
    }

    // ── 首次挂载初态 + 状态机迁移（含同帧到达、正文不打断与短回复收口）──

    @Test
    fun `initialSearchAnimPhase plays live unplayed DONE even with answer and skips historical scrolled-back or reduced-motion`() {
        val doneNoAnswer = SearchAnimInput(ToolStatus.DONE, totalSources = 5, slipCount = 4, streaming = true, hasAnswer = false)
        val doneWithAnswer = doneNoAnswer.copy(hasAnswer = true)
        val wip = SearchAnimInput(ToolStatus.WIP, totalSources = 0, slipCount = 0, streaming = true, hasAnswer = false)

        // 场景①：实时流首次挂载即 DONE（无论首段正文是否同帧到达）且尚未播过 → 进入 REVEALING
        assertEquals(SearchAnimPhase.REVEALING, initialSearchAnimPhase(doneNoAnswer, playable = true, hasUnplayedBatch = true))
        assertEquals(SearchAnimPhase.REVEALING, initialSearchAnimPhase(doneWithAnswer, playable = true, hasUnplayedBatch = true))

        // 滚回已播步骤（hasUnplayedBatch = false）→ 直接 SUMMARY 不重播
        assertEquals(SearchAnimPhase.SUMMARY, initialSearchAnimPhase(doneNoAnswer, playable = true, hasUnplayedBatch = false))
        assertEquals(SearchAnimPhase.SUMMARY, initialSearchAnimPhase(doneWithAnswer, playable = true, hasUnplayedBatch = false))

        // 正常实时 WIP → SEARCHING
        assertEquals(SearchAnimPhase.SEARCHING, initialSearchAnimPhase(wip, playable = true))

        // 历史消息或关闭系统动画永不播放
        assertEquals(SearchAnimPhase.SUMMARY, initialSearchAnimPhase(doneNoAnswer.copy(streaming = false), playable = true))
        assertEquals(SearchAnimPhase.SUMMARY, initialSearchAnimPhase(doneNoAnswer, playable = false))
        assertEquals(SearchAnimPhase.SUMMARY, initialSearchAnimPhase(wip, playable = false))
    }

    @Test
    fun `hasAnswer flip never changes SearchPhaseTrigger or aborts active reveal and gather`() {
        val doneNoAnswer = SearchAnimInput(ToolStatus.DONE, totalSources = 5, slipCount = 4, streaming = true, hasAnswer = false)
        val doneWithAnswer = doneNoAnswer.copy(hasAnswer = true)

        // 正文开始吐字不改变 SearchPhaseTrigger，collectLatest 不会取消正在播的揭晓/收拢
        assertEquals(searchPhaseTrigger(doneNoAnswer), searchPhaseTrigger(doneWithAnswer))
        assertEquals(
            SearchAnimPhase.REVEALING,
            nextPhaseOnTrigger(SearchAnimPhase.REVEALING, doneWithAnswer, playable = true),
        )
        assertEquals(
            SearchAnimPhase.GATHERING,
            nextPhaseOnTrigger(SearchAnimPhase.GATHERING, doneWithAnswer, playable = true),
        )

        // WIP 期间局部结果先到（并行查询 #1 完成）也不改变 trigger，避免取消 SEARCHING
        val wipEmpty = SearchAnimInput(ToolStatus.WIP, totalSources = 0, slipCount = 0, streaming = true, hasAnswer = false)
        val wipPartial = SearchAnimInput(ToolStatus.WIP, totalSources = 3, slipCount = 3, streaming = true, hasAnswer = false)
        assertEquals(searchPhaseTrigger(wipEmpty), searchPhaseTrigger(wipPartial))
    }

    @Test
    fun `state machine handles graceful short-reply finish failure and multi-round reset`() {
        val batchedDone = SearchAnimInput(ToolStatus.DONE, totalSources = 5, slipCount = 4, streaming = true, hasAnswer = false)

        // 历史消息（playable = false）永不播放
        assertEquals(
            SearchAnimPhase.SUMMARY,
            nextPhaseOnTrigger(SearchAnimPhase.SEARCHING, input = batchedDone.copy(streaming = false, hasAnswer = true), playable = false),
        )

        // 实时看到 WIP 完成 → 进入 REVEALING；已在 SUMMARY 且无新批次时不重播，有新批次（场景③）时补播
        assertEquals(
            SearchAnimPhase.REVEALING,
            nextPhaseOnTrigger(SearchAnimPhase.SEARCHING, input = batchedDone, playable = true, hasUnplayedBatch = true),
        )
        for (hasAnswer in listOf(false, true)) {
            assertEquals(
                SearchAnimPhase.SUMMARY,
                nextPhaseOnTrigger(SearchAnimPhase.SUMMARY, batchedDone.copy(hasAnswer = hasAnswer), playable = true, hasUnplayedBatch = false),
            )
            assertEquals(
                SearchAnimPhase.REVEALING,
                nextPhaseOnTrigger(SearchAnimPhase.SUMMARY, batchedDone.copy(hasAnswer = hasAnswer), playable = true, hasUnplayedBatch = true),
            )
        }

        // 场景②：搜索成功与回复结束同帧到达，或揭晓/收拢途中回复结束，都继续平滑播完
        val streamEnded = batchedDone.copy(streaming = false, hasAnswer = true)
        assertEquals(searchPhaseTrigger(batchedDone), searchPhaseTrigger(streamEnded))
        assertEquals(
            SearchAnimPhase.REVEALING,
            nextPhaseOnTrigger(SearchAnimPhase.SEARCHING, input = streamEnded, playable = true),
        )
        assertEquals(
            SearchAnimPhase.REVEALING,
            nextPhaseOnTrigger(SearchAnimPhase.REVEALING, input = streamEnded, playable = true),
        )
        assertEquals(
            SearchAnimPhase.GATHERING,
            nextPhaseOnTrigger(SearchAnimPhase.GATHERING, input = streamEnded, playable = true),
        )
        // 若搜索未成功（仍在 WIP 时流中断），立刻收口 SUMMARY
        val wipAborted = SearchAnimInput(ToolStatus.WIP, totalSources = 0, slipCount = 0, streaming = false, hasAnswer = false)
        assertEquals(ToolStatus.FAILED, searchPhaseTrigger(wipAborted).status)
        assertEquals(
            SearchAnimPhase.SUMMARY,
            nextPhaseOnTrigger(SearchAnimPhase.SEARCHING, input = wipAborted, playable = true),
        )

        // 失败或 0 结果立刻收口为 SUMMARY（即使原本在 REVEALING/GATHERING）
        val failed = SearchAnimInput(ToolStatus.FAILED, totalSources = 0, slipCount = 0, streaming = true, hasAnswer = false)
        assertEquals(
            SearchAnimPhase.SUMMARY,
            nextPhaseOnTrigger(SearchAnimPhase.REVEALING, input = failed, playable = true),
        )
        val emptyDone = SearchAnimInput(ToolStatus.DONE, totalSources = 0, slipCount = 0, streaming = true, hasAnswer = false)
        assertEquals(
            SearchAnimPhase.SUMMARY,
            nextPhaseOnTrigger(SearchAnimPhase.REVEALING, input = emptyDone, playable = true),
        )

        // 多轮复位：无论在 REVEALING、GATHERING 还是 SUMMARY，只要实时流回到 WIP 就干净切回 SEARCHING
        val round2Wip = SearchAnimInput(ToolStatus.WIP, totalSources = 5, slipCount = 0, streaming = true, hasAnswer = false)
        assertEquals(
            SearchAnimPhase.SEARCHING,
            nextPhaseOnTrigger(SearchAnimPhase.REVEALING, input = round2Wip, playable = true),
        )
        assertEquals(
            SearchAnimPhase.SEARCHING,
            nextPhaseOnTrigger(SearchAnimPhase.GATHERING, input = round2Wip, playable = true),
        )
        assertEquals(
            SearchAnimPhase.SEARCHING,
            nextPhaseOnTrigger(SearchAnimPhase.SUMMARY, input = round2Wip, playable = true),
        )
    }

    // ── 标题去重（不重复叠「正在联网搜索…」）─────────────────

    @Test
    fun `header suppression hides duplicate search header only when pure search is active`() {
        val wipSearch = TimelineStep.Search("search-web", "web_search", listOf("天气"), emptyList(), ToolStatus.WIP)
        val doneSearch = TimelineStep.Search(
            "search-web",
            "web_search",
            listOf("天气"),
            listOf(source(1, "https://a.example.com", "a.example.com")),
            ToolStatus.DONE,
        )
        val failedSearch = wipSearch.copy(status = ToolStatus.FAILED)
        val thinking = TimelineStep.Thinking("thinking-0", "思考中", active = false)

        // 纯搜索进行中：隐藏重复标题
        assertTrue(
            shouldSuppressSearchHeader(
                TimelineStepsState(listOf(wipSearch), hasAnswer = false),
                streaming = true,
                motionEnabled = true,
            ),
        )
        // 纯搜索刚拿到结果、LiveSearch 正在播动画：隐藏冲突标题
        assertTrue(
            shouldSuppressSearchHeader(
                TimelineStepsState(listOf(doneSearch), hasAnswer = false),
                streaming = true,
                motionEnabled = true,
            ),
        )
        // 有思考步骤时保留思考标题
        assertFalse(
            shouldSuppressSearchHeader(
                TimelineStepsState(listOf(thinking, wipSearch), hasAnswer = false),
                streaming = true,
                motionEnabled = true,
            ),
        )
        // 搜索失败/空结果走降级时保留提示标题
        assertFalse(
            shouldSuppressSearchHeader(
                TimelineStepsState(listOf(failedSearch), hasAnswer = false),
                streaming = true,
                motionEnabled = true,
            ),
        )
        // 非流式（已停止）保留标题
        assertFalse(
            shouldSuppressSearchHeader(
                TimelineStepsState(listOf(doneSearch), hasAnswer = false),
                streaming = false,
                motionEnabled = true,
            ),
        )
    }

    // ── SourcesStrip 展示门槛 ────────────────────────────────

    @Test
    fun `sources strip stays hidden during pending search and pre-answer streaming`() {
        val sources = listOf(source(1, "https://example.com/1", "example.com"))
        val wipStep = TimelineStep.Search("search-web", "web_search", listOf("q"), sources, ToolStatus.WIP)
        val doneStep = wipStep.copy(status = ToolStatus.DONE)

        assertFalse(shouldShowSourcesStrip(null, streaming = false))
        assertFalse(shouldShowSourcesStrip(TimelineView(listOf(doneStep), "答案", emptyList()), streaming = false))

        // 搜索未完成时隐藏（无论是否已有正文）
        assertFalse(shouldShowSourcesStrip(TimelineView(listOf(wipStep), "", sources), streaming = true))
        assertFalse(shouldShowSourcesStrip(TimelineView(listOf(wipStep), "正文", sources), streaming = true))

        // 搜索刚完成但流式尚未开始吐正文时隐藏，避免剧透 LiveSearch
        assertFalse(shouldShowSourcesStrip(TimelineView(listOf(doneStep), "", sources), streaming = true))

        // 正文开始输出后展示
        assertTrue(shouldShowSourcesStrip(TimelineView(listOf(doneStep), "正文开始", sources), streaming = true))

        // 流结束后即使没有正文也展示已有来源
        assertTrue(shouldShowSourcesStrip(TimelineView(listOf(doneStep), "", sources), streaming = false))
    }

    // ── WebPageFetchBanner URL 持久化 ────────────────────────

    @Test
    fun `web fetch stays active when an earlier url is inserted into draft`() {
        val urlA = "https://first.example.com/a"
        val urlB = "https://second.example.com/b"

        assertTrue(shouldKeepFetchingWebUrl(urlB, listOf(urlA, urlB)))
        assertEquals(urlB, activeWebFetchBannerUrl(urlB, listOf(urlA, urlB), emptySet()))

        // 抓取完成并标记 dismissed 后，自动切到前面的 urlA
        assertEquals(urlA, activeWebFetchBannerUrl(null, listOf(urlA, urlB), setOf(urlB)))

        // 用户删掉正在抓取的 urlB 时停止
        assertFalse(shouldKeepFetchingWebUrl(urlB, listOf(urlA)))
        assertEquals(urlA, activeWebFetchBannerUrl(urlB, listOf(urlA), emptySet()))
    }
}
