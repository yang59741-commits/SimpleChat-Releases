package com.simplechat.app.ui.chat

import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.ui.chat.SearchPlaybackFixtures.VirtualPlaybackClock
import com.simplechat.app.ui.chat.SearchPlaybackFixtures.frameOf
import com.simplechat.app.ui.chat.SearchPlaybackFixtures.webSource
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchSlipRoundsTest {

    // ── ③ 第二轮搜索的开始和结果同帧到达 ─────────────────────

    @Test
    fun `scenario 3 same-frame round 2 start and results reveals E F and preserves all 6 sources and citations`() = runBlocking {
        val clock = VirtualPlaybackClock()
        val memory = SearchPlaybackMemory()
        val poppedSites = mutableListOf<String>()

        val tool1 = ReplyBlock.ToolUse("call-1", "web_search", "web_search", "search", listOf("round 1"))
        val res1 = ReplyBlock.SearchResult(
            toolUseId = "call-1",
            kind = "web_search",
            results = listOf(webSource("A"), webSource("B"), webSource("C"), webSource("D")),
        )
        val tool2 = ReplyBlock.ToolUse("call-2", "web_search", "web_search", "search", listOf("round 2"))
        val res2 = ReplyBlock.SearchResult(
            toolUseId = "call-2",
            kind = "web_search",
            results = listOf(webSource("E"), webSource("F")),
        )

        val (_, r1Wip) = frameOf(listOf(tool1), streaming = true)
        val scopeKey = "msg-3:${r1Wip.step.key}"
        val playback = SearchStepPlayback(
            initialFrame = r1Wip,
            initialPlayed = memory.get(scopeKey),
            onPersistPlayed = { memory.record(scopeKey, it) },
            onSlipRevealed = { poppedSites += resolvedSiteLabel(it) },
        )

        val job = launch { playback.run(clock::delay) }
        try {
            // 首轮搜索 A、B、C、D 并等收拢到 SUMMARY
            clock.advanceBy(16L)
            val (_, r1Done) = frameOf(listOf(tool1, res1), streaming = true)
            playback.onFrame(r1Done)
            clock.advanceBy(totalRevealDurationMs(4) + SearchHoldBeforeGatherMs + gatherPhaseDurationMs(4))
            assertEquals(SearchAnimPhase.SUMMARY, playback.phase)
            assertEquals(listOf("A", "B", "C", "D"), poppedSites)

            // 第二轮：新 toolUseId + 相同 kind，在同一帧同时提交 tool2 和 E、F（无中间 WIP 帧）
            val r2Blocks = listOf(tool1, res1, tool2, res2)
            val (r2View, r2DoneFrame) = frameOf(r2Blocks, streaming = true)
            assertEquals(ToolStatus.DONE, r2DoneFrame.step.status)
            assertEquals(listOf("call-1", "call-2"), r2DoneFrame.step.callIds)
            assertEquals(6, r2View.sources.size)
            assertEquals(listOf(1, 2, 3, 4, 5, 6), r2View.sources.map { it.index })
            assertEquals(listOf("A", "B", "C", "D", "E", "F"), r2View.sources.map(::resolvedSiteLabel))

            val round2Popped = mutableListOf<String>()
            val beforeCount = poppedSites.size
            playback.onFrame(r2DoneFrame)
            clock.drain()
            assertEquals("Round 2 coalesced DONE must re-enter REVEALING", SearchAnimPhase.REVEALING, playback.phase)

            clock.advanceBy(SlipFirstRevealDelayMs)
            assertEquals(listOf("E"), poppedSites.drop(beforeCount))
            assertEquals(5, playback.targetFoundCount())

            clock.advanceBy(SlipRevealStaggerMs)
            round2Popped += poppedSites.drop(beforeCount)
            assertEquals(listOf("E", "F"), round2Popped)
            assertEquals(6, playback.targetFoundCount())

            clock.advanceBy(SearchHoldBeforeGatherMs)
            assertEquals(SearchAnimPhase.GATHERING, playback.phase)
            clock.advanceBy(gatherPhaseDurationMs(2))
            assertEquals(SearchAnimPhase.SUMMARY, playback.phase)

            // 验证引用编号 [1]..[6] 全部保留原有编号
            val resolved = resolveCitationLinks("综合 [1][4][5][6]", r2View.sources)
            assertTrue(resolved.contains("[\u202F1\u202F](https://a.example.test/page-1)"))
            assertTrue(resolved.contains("[\u202F4\u202F](https://d.example.test/page-1)"))
            assertTrue(resolved.contains("[\u202F5\u202F](https://e.example.test/page-1)"))
            assertTrue(resolved.contains("[\u202F6\u202F](https://f.example.test/page-1)"))
        } finally {
            job.cancel()
        }
    }

    // ── ④ 旧站点的新页面不得挤掉全新站点 E（单批与逐页流式两种形态）─

    @Test
    fun `scenario 4a round 2 prioritizes brand new site E over old site new urls and keeps all 9 sources`() = runBlocking {
        val clock = VirtualPlaybackClock()
        val poppedSites = mutableListOf<String>()

        val tool1 = ReplyBlock.ToolUse("call-1", "web_search", "web_search", "search", listOf("round 1"))
        val res1 = ReplyBlock.SearchResult(
            toolUseId = "call-1",
            kind = "web_search",
            results = listOf(webSource("A", 1), webSource("B", 1), webSource("C", 1), webSource("D", 1)),
        )
        val tool2 = ReplyBlock.ToolUse("call-2", "web_search", "web_search", "search", listOf("round 2"))
        val res2 = ReplyBlock.SearchResult(
            toolUseId = "call-2",
            kind = "web_search",
            results = listOf(
                webSource("A", 2),
                webSource("B", 2),
                webSource("C", 2),
                webSource("D", 2),
                webSource("E", 1),
            ),
        )

        val (_, r1Wip) = frameOf(listOf(tool1), streaming = true)
        val playback = SearchStepPlayback(
            initialFrame = r1Wip,
            onSlipRevealed = { poppedSites += resolvedSiteLabel(it) },
        )
        val job = launch { playback.run(clock::delay) }
        try {
            // 首轮 A、B、C、D 播完并收拢
            clock.advanceBy(16L)
            playback.onFrame(frameOf(listOf(tool1, res1), streaming = true).second)
            clock.advanceBy(totalRevealDurationMs(4) + SearchHoldBeforeGatherMs + gatherPhaseDurationMs(4))
            assertEquals(SearchAnimPhase.SUMMARY, playback.phase)
            assertEquals(listOf("A", "B", "C", "D"), poppedSites)

            // 第二轮先单独显示“正在搜索”
            val (_, r2Wip) = frameOf(listOf(tool1, res1, tool2), streaming = true)
            playback.onFrame(r2Wip)
            clock.advanceBy(16L)
            assertEquals(SearchAnimPhase.SEARCHING, playback.phase)
            assertTrue("Round 2 WIP must show skeleton, not stale Round 1 slips", playback.visibleSlips().isEmpty())

            // 第二轮返回 A2, B2, C2, D2, E1
            val beforeR2 = poppedSites.size
            val (r2View, r2Done) = frameOf(listOf(tool1, res1, tool2, res2), streaming = true)
            assertEquals(9, r2View.sources.size)
            assertEquals(9, r2Done.step.sources.size)
            assertEquals((1..9).toList(), r2View.sources.map { it.index })

            playback.onFrame(r2Done)
            clock.drain()
            assertEquals(SearchAnimPhase.REVEALING, playback.phase)

            clock.advanceBy(SlipFirstRevealDelayMs)
            assertEquals("Brand-new site E must pop first", listOf("E"), poppedSites.drop(beforeR2))
            clock.advanceBy(SlipRevealStaggerMs)
            assertEquals(listOf("E", "A"), poppedSites.drop(beforeR2))
            clock.advanceBy(SlipRevealStaggerMs)
            assertEquals(listOf("E", "A", "B"), poppedSites.drop(beforeR2))
            clock.advanceBy(SlipRevealStaggerMs)
            assertEquals(listOf("E", "A", "B", "C"), poppedSites.drop(beforeR2))
            assertEquals(MaxSearchSlips, poppedSites.drop(beforeR2).size)
            assertEquals(9, playback.targetFoundCount())

            clock.advanceBy(SearchHoldBeforeGatherMs + gatherPhaseDurationMs(4))
            assertEquals(SearchAnimPhase.SUMMARY, playback.phase)
        } finally {
            job.cancel()
        }
    }

    @Test
    fun `scenario 4b round 2 sequential incremental returns A2 B2 C2 D2 then E still prioritizes E first`() = runBlocking {
        val clock = VirtualPlaybackClock()
        val poppedSites = mutableListOf<String>()

        val tool1 = ReplyBlock.ToolUse("call-1", "web_search", "web_search", "search", listOf("round 1"))
        val res1 = ReplyBlock.SearchResult(
            "call-1",
            "web_search",
            listOf(webSource("A", 1), webSource("B", 1), webSource("C", 1), webSource("D", 1)),
        )
        // 第二轮包含 5 个并发/增量工具调用，依次返回 A2、B2、C2、D2，最后返回首次出现的站点 E1
        val r2Tools = listOf(
            ReplyBlock.ToolUse("call-2a", "web_search", "web_search", "search", listOf("q2a")),
            ReplyBlock.ToolUse("call-2b", "web_search", "web_search", "search", listOf("q2b")),
            ReplyBlock.ToolUse("call-2c", "web_search", "web_search", "search", listOf("q2c")),
            ReplyBlock.ToolUse("call-2d", "web_search", "web_search", "search", listOf("q2d")),
            ReplyBlock.ToolUse("call-2e", "web_search", "web_search", "search", listOf("q2e")),
        )
        val r2Results = listOf(
            ReplyBlock.SearchResult("call-2a", "web_search", listOf(webSource("A", 2))),
            ReplyBlock.SearchResult("call-2b", "web_search", listOf(webSource("B", 2))),
            ReplyBlock.SearchResult("call-2c", "web_search", listOf(webSource("C", 2))),
            ReplyBlock.SearchResult("call-2d", "web_search", listOf(webSource("D", 2))),
            ReplyBlock.SearchResult("call-2e", "web_search", listOf(webSource("E", 1))),
        )

        val playback = SearchStepPlayback(
            initialFrame = frameOf(listOf(tool1), streaming = true).second,
            onSlipRevealed = { poppedSites += resolvedSiteLabel(it) },
        )
        val job = launch { playback.run(clock::delay) }
        try {
            // 首轮收拢
            clock.advanceBy(16L)
            playback.onFrame(frameOf(listOf(tool1, res1), streaming = true).second)
            clock.advanceBy(totalRevealDurationMs(4) + SearchHoldBeforeGatherMs + gatherPhaseDurationMs(4))
            assertEquals(SearchAnimPhase.SUMMARY, playback.phase)
            assertEquals(listOf("A", "B", "C", "D"), poppedSites)

            // 第二轮先单独显示“正在搜索”
            val baseBlocks = mutableListOf<ReplyBlock>(tool1, res1).apply { addAll(r2Tools) }
            playback.onFrame(frameOf(baseBlocks.toList(), streaming = true).second)
            clock.advanceBy(16L)
            assertEquals(SearchAnimPhase.SEARCHING, playback.phase)

            val beforeR2 = poppedSites.size
            // 依次返回 A2, B2, C2, D2（仍处于 WIP），不让旧站点占满名额挤掉 E
            for (i in 0..3) {
                baseBlocks += r2Results[i]
                playback.onFrame(frameOf(baseBlocks.toList(), streaming = true).second)
                clock.advanceBy(100L)
                assertEquals(SearchAnimPhase.SEARCHING, playback.phase)
                assertTrue("Old-site backfill must not crowd out upcoming new site during WIP", poppedSites.drop(beforeR2).isEmpty())
            }

            // 最后返回首次出现的站点 E1（第二轮完成），优先弹出 E，再用 A/B/C 补足到 4 张
            baseBlocks += r2Results[4]
            val (finalView, finalFrame) = frameOf(baseBlocks.toList(), streaming = true)
            assertEquals(9, finalView.sources.size)
            assertEquals(ToolStatus.DONE, finalFrame.step.status)

            playback.onFrame(finalFrame)
            clock.advanceBy(totalRevealDurationMs(4))
            assertEquals(listOf("E", "A", "B", "C"), poppedSites.drop(beforeR2))

            clock.advanceBy(SearchHoldBeforeGatherMs + gatherPhaseDurationMs(4))
            assertEquals(SearchAnimPhase.SUMMARY, playback.phase)
        } finally {
            job.cancel()
        }
    }

    private fun searchCall(id: String) =
        ReplyBlock.ToolUse(id, "web_search", "web_search", "search", listOf(id))

    private fun searchResult(id: String, vararg sites: String, failed: Boolean = false) =
        ReplyBlock.SearchResult(id, "web_search", sites.map { webSource(it) }, failed = failed)

    @Test
    fun `next call arriving during reveal hold or gather plays after all four current slips`() = runBlocking {
        val firstSites = listOf("A", "B", "C", "D")
        val firstBlocks = listOf(searchCall("first"), searchResult("first", "A", "B", "C", "D"))
        val startSecond = firstBlocks + searchCall("second")
        val doneSecond = startSecond + searchResult("second", "E", "F")
        val lastRevealAt = totalRevealDurationMs(4)
        val arrivals = listOf(
            Triple(SlipFirstRevealDelayMs, SearchAnimPhase.REVEALING, firstSites.take(1)),
            Triple(lastRevealAt + SearchHoldBeforeGatherMs / 2, SearchAnimPhase.REVEALING, firstSites),
            Triple(lastRevealAt + SearchHoldBeforeGatherMs + gatherPhaseDurationMs(4) / 2, SearchAnimPhase.GATHERING, firstSites),
        )

        for ((arrivalAt, expectedPhase, expectedSites) in arrivals) {
            for (separateStartFrame in listOf(false, true)) {
                val case = "second call at ${arrivalAt}ms, separate start frame = $separateStartFrame"
                val clock = VirtualPlaybackClock()
                val popped = mutableListOf<String>()
                val playback = SearchStepPlayback(
                    initialFrame = frameOf(firstBlocks, streaming = true).second,
                    onSlipRevealed = { popped += resolvedSiteLabel(it) },
                )
                val job = launch { playback.run(clock::delay) }
                try {
                    clock.advanceBy(arrivalAt)
                    assertEquals(case, expectedPhase, playback.phase)
                    assertEquals(case, expectedSites, popped)
                    if (separateStartFrame) {
                        playback.onFrame(frameOf(startSecond, streaming = true).second)
                        clock.advanceBy(16L)
                    }
                    playback.onFrame(frameOf(doneSecond, streaming = true).second)
                    clock.advanceBy(3_000L)
                    assertEquals(case, firstSites + listOf("E", "F"), popped)
                    assertEquals(case, SearchAnimPhase.SUMMARY, playback.phase)
                } finally {
                    job.cancel()
                }
            }
        }
    }

    @Test
    fun `empty and failed calls never replay settled sites or suppress a later successful call`() = runBlocking {
        val firstSites = listOf("A", "B", "C", "D")
        val firstBlocks = listOf(searchCall("first"), searchResult("first", "A", "B", "C", "D"))
        for (failed in listOf(false, true)) {
            val case = "empty second call, failed = $failed"
            val clock = VirtualPlaybackClock()
            val popped = mutableListOf<String>()
            val playback = SearchStepPlayback(
                initialFrame = frameOf(firstBlocks, streaming = true).second,
                onSlipRevealed = { popped += resolvedSiteLabel(it) },
            )
            val job = launch { playback.run(clock::delay) }
            try {
                clock.advanceBy(2_000L)
                assertEquals(case, SearchAnimPhase.SUMMARY, playback.phase)
                assertEquals(case, firstSites, popped)
                val emptySecond = firstBlocks + searchCall("second") + searchResult("second", failed = failed)
                playback.onFrame(frameOf(emptySecond, streaming = true).second)
                clock.advanceBy(2_000L)
                assertEquals(case, firstSites, popped)
                val doneThird = emptySecond + searchCall("third") + searchResult("third", "E", "F")
                playback.onFrame(frameOf(doneThird, streaming = true).second)
                clock.advanceBy(2_000L)
                assertEquals(case, firstSites + listOf("E", "F"), popped)
            } finally {
                job.cancel()
            }
        }
    }

    @Test
    fun `one call returning six sites displays four slips and retains all six sources`() = runBlocking {
        val clock = VirtualPlaybackClock()
        val popped = mutableListOf<String>()
        val blocks = listOf(searchCall("single"), searchResult("single", "A", "B", "C", "D", "E", "F"))
        val (view, frame) = frameOf(blocks, streaming = true)
        val playback = SearchStepPlayback(
            initialFrame = frame,
            onSlipRevealed = { popped += resolvedSiteLabel(it) },
        )
        val job = launch { playback.run(clock::delay) }
        try {
            clock.advanceBy(2_000L)
            assertEquals(SearchAnimPhase.SUMMARY, playback.phase)
            assertEquals(listOf("A", "B", "C", "D"), popped)
            assertEquals(listOf("A", "B", "C", "D", "E", "F"), view.sources.map(::resolvedSiteLabel))
        } finally {
            job.cancel()
        }
    }

    @Test
    fun `two calls arriving during the first reveal each retain their own slip allowance`() = runBlocking {
        val clock = VirtualPlaybackClock()
        val popped = mutableListOf<String>()
        val first = listOf(searchCall("first"), searchResult("first", "A", "B", "C", "D"))
        val second = first + searchCall("second") + searchResult("second", "E", "F", "G", "H")
        val third = second + searchCall("third") + searchResult("third", "I", "J")
        val playback = SearchStepPlayback(
            initialFrame = frameOf(first, streaming = true).second,
            onSlipRevealed = { popped += resolvedSiteLabel(it) },
        )
        val job = launch { playback.run(clock::delay) }
        try {
            clock.advanceBy(SlipFirstRevealDelayMs)
            assertEquals(listOf("A"), popped)
            playback.onFrame(frameOf(second, streaming = true).second)
            clock.advanceBy(16L)
            playback.onFrame(frameOf(third, streaming = true).second)
            clock.advanceBy(4_000L)
            assertEquals(listOf("A", "B", "C", "D", "E", "F", "G", "H", "I", "J"), popped)
            assertEquals(SearchAnimPhase.SUMMARY, playback.phase)
        } finally {
            job.cancel()
        }
    }

    @Test
    fun `a successful duplicate only call replays just the site it actually returned`() = runBlocking {
        val clock = VirtualPlaybackClock()
        val popped = mutableListOf<String>()
        val first = listOf(searchCall("first"), searchResult("first", "A", "B", "C", "D"))
        val playback = SearchStepPlayback(
            initialFrame = frameOf(first, streaming = true).second,
            onSlipRevealed = { popped += resolvedSiteLabel(it) },
        )
        val job = launch { playback.run(clock::delay) }
        try {
            clock.advanceBy(2_000L)
            assertEquals(SearchAnimPhase.SUMMARY, playback.phase)
            assertEquals(listOf("A", "B", "C", "D"), popped)
            val second = first + searchCall("second") + searchResult("second", "B")
            val (view, frame) = frameOf(second, streaming = true)
            playback.onFrame(frame)
            clock.advanceBy(2_000L)
            assertEquals(listOf("A", "B", "C", "D", "B"), popped)
            assertEquals(listOf("A", "B", "C", "D"), view.sources.map(::resolvedSiteLabel))
        } finally {
            job.cancel()
        }
    }

    @Test
    fun `coalesced calls use result block order to distinguish sequential rounds from parallel calls`() = runBlocking {
        val call1 = searchCall("first")
        val call2 = searchCall("second")
        val result1 = searchResult("first", "A", "B", "C", "D")
        val result2 = searchResult("second", "E", "F")
        val firstFour = listOf("A", "B", "C", "D")
        val allSix = firstFour + listOf("E", "F")
        val arrangements = listOf(
            listOf(call1, result1, call2, result2) to allSix,
            listOf(call1, call2, result1, result2) to firstFour,
        )

        for ((blocks, expectedSlips) in arrangements) {
            val (view, done) = frameOf(blocks, streaming = true)
            assertEquals(allSix, view.sources.map(::resolvedSiteLabel))
            for (startWithWip in listOf(false, true)) {
                val case = "expected $expectedSlips, initial WIP = $startWithWip"
                val clock = VirtualPlaybackClock()
                val popped = mutableListOf<String>()
                val playback = SearchStepPlayback(
                    initialFrame = if (startWithWip) frameOf(listOf(call1), streaming = true).second else done,
                    onSlipRevealed = { popped += resolvedSiteLabel(it) },
                )
                val job = launch { playback.run(clock::delay) }
                try {
                    if (startWithWip) {
                        clock.advanceBy(16L)
                        assertEquals(case, SearchAnimPhase.SEARCHING, playback.phase)
                        playback.onFrame(done)
                    }
                    clock.advanceBy(3_000L)
                    assertEquals(case, expectedSlips, popped)
                    assertEquals(case, SearchAnimPhase.SUMMARY, playback.phase)
                } finally {
                    job.cancel()
                }
            }
        }
    }
}
