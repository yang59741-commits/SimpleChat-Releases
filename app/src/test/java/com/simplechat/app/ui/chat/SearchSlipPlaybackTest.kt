package com.simplechat.app.ui.chat

import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.WebSource
import java.util.PriorityQueue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 网页搜索来源小纸条四类漏播场景的可控回放回归测试。
 *
 * 直接驱动生产代码同源的 [buildTimelineView]、[nextStreamMessage]、[SearchPlaybackMemory]
 * 与 [SearchStepPlayback]，配合虚拟时钟逐帧回放事件序列，并记录实际弹出的站点纸条及顺序。
 */
class SearchSlipPlaybackTest {

    private class VirtualPlaybackClock {
        private data class Scheduled(
            val wakeAtMs: Long,
            val seq: Long,
            val signal: CompletableDeferred<Unit>,
        ) : Comparable<Scheduled> {
            override fun compareTo(other: Scheduled): Int {
                val byTime = wakeAtMs.compareTo(other.wakeAtMs)
                return if (byTime != 0) byTime else seq.compareTo(other.seq)
            }
        }

        private val timers = PriorityQueue<Scheduled>()
        private var seq = 0L
        var nowMs: Long = 0L
            private set

        suspend fun delay(millis: Long) {
            if (millis <= 0L) {
                yield()
                return
            }
            val signal = CompletableDeferred<Unit>()
            val item = Scheduled(nowMs + millis, seq++, signal)
            timers.add(item)
            try {
                signal.await()
            } finally {
                timers.remove(item)
            }
        }

        suspend fun drain() {
            repeat(12) { yield() }
        }

        suspend fun advanceBy(millis: Long) {
            require(millis >= 0L)
            val target = nowMs + millis
            drain()
            while (true) {
                val next = timers.peek() ?: break
                if (next.wakeAtMs > target) break
                timers.poll()
                if (next.signal.isCancelled) continue
                nowMs = next.wakeAtMs
                next.signal.complete(Unit)
                drain()
            }
            nowMs = target
            drain()
        }
    }

    private fun webSource(site: String, page: Int = 1): WebSource = WebSource(
        url = "https://${site.lowercase()}.example.test/page-$page",
        title = "$site Page $page",
        siteName = site,
    )

    private fun searchStepOf(blocks: List<ReplyBlock>, streaming: Boolean): Pair<TimelineView, TimelineStep.Search> {
        val view = buildTimelineView(blocks, streaming = streaming)
        val step = view.steps.filterIsInstance<TimelineStep.Search>().single()
        return view to step
    }

    private fun frameOf(
        blocks: List<ReplyBlock>,
        streaming: Boolean,
        motion: Boolean = true,
    ): Pair<TimelineView, SearchPlaybackFrame> {
        val (view, step) = searchStepOf(blocks, streaming)
        return view to SearchPlaybackFrame(
            step = step,
            streaming = streaming,
            hasAnswer = view.hasAnswer,
            motion = motion,
        )
    }

    // ── ① 来源和首段正文同帧到达 ─────────────────────────────

    @Test
    fun `scenario 1 same-frame sources and first answer shows answer immediately and reveals A B C D`() = runBlocking {
        val clock = VirtualPlaybackClock()
        val memory = SearchPlaybackMemory()
        val poppedSites = mutableListOf<String>()

        val tool1 = ReplyBlock.ToolUse("call-1", "web_search", "web_search", "search", listOf("deepseek search"))
        val res1 = ReplyBlock.SearchResult(
            toolUseId = "call-1",
            kind = "web_search",
            results = listOf(webSource("A"), webSource("B"), webSource("C"), webSource("D")),
        )
        val firstAnswer = ReplyBlock.Text("第一段正文内容立刻到达。")
        val blocks = listOf(tool1, res1, firstAnswer)

        // 验证流式展示门控在同帧就会把首段正文放出来，不阻塞正文
        val emptyMsg = UiMessage(id = "msg-1", role = MessageRole.ASSISTANT, content = "", status = MessageStatus.STREAMING)
        val targetMsg = emptyMsg.copy(content = firstAnswer.text, timeline = blocks)
        val shownMsg = requireNotNull(nextStreamMessage(emptyMsg, targetMsg))
        val shownView = buildTimelineView(shownMsg.timeline, streaming = true)
        assertTrue("First answer chunk must display immediately on frame 0", shownView.hasAnswer)
        assertTrue(shownView.answer.isNotBlank())

        val firstStep = shownView.steps.filterIsInstance<TimelineStep.Search>().single()
        val scopeKey = "msg-1:${firstStep.key}"
        val playback = SearchStepPlayback(
            initialFrame = SearchPlaybackFrame(
                step = firstStep,
                streaming = true,
                hasAnswer = shownView.hasAnswer,
                motion = true,
            ),
            initialPlayed = memory.get(scopeKey),
            onPersistPlayed = { memory.record(scopeKey, it) },
            onSlipRevealed = { poppedSites += resolvedSiteLabel(it) },
        )

        assertEquals("Initial phase must start in REVEALING, not SUMMARY", SearchAnimPhase.REVEALING, playback.phase)
        val job = launch { playback.run(clock::delay) }
        try {
            clock.drain()
            assertEquals(emptyList<String>(), poppedSites)

            clock.advanceBy(SlipFirstRevealDelayMs)
            assertEquals(listOf("A"), poppedSites)
            assertEquals(listOf("A"), playback.visibleSlips().map(::resolvedSiteLabel))

            clock.advanceBy(SlipRevealStaggerMs)
            assertEquals(listOf("A", "B"), poppedSites)

            clock.advanceBy(SlipRevealStaggerMs)
            assertEquals(listOf("A", "B", "C"), poppedSites)

            clock.advanceBy(SlipRevealStaggerMs)
            assertEquals(listOf("A", "B", "C", "D"), poppedSites)
            assertEquals(4, playback.targetFoundCount())

            clock.advanceBy(SearchHoldBeforeGatherMs)
            assertEquals(SearchAnimPhase.GATHERING, playback.phase)

            clock.advanceBy(gatherPhaseDurationMs(4))
            assertEquals(SearchAnimPhase.SUMMARY, playback.phase)
            assertEquals(listOf("A", "B", "C", "D"), poppedSites)
        } finally {
            job.cancel()
        }
    }

    // ── ②a 搜索成功和回复结束同帧到达 ────────────────────────

    @Test
    fun `scenario 2a same-frame search success and stream end still reveals A B C D after searching`() = runBlocking {
        val clock = VirtualPlaybackClock()
        val poppedSites = mutableListOf<String>()

        val tool1 = ReplyBlock.ToolUse("call-1", "web_search", "web_search", "search", listOf("fast query"))
        val res1 = ReplyBlock.SearchResult(
            toolUseId = "call-1",
            kind = "web_search",
            results = listOf(webSource("A"), webSource("B"), webSource("C"), webSource("D")),
        )
        val (_, frame0) = frameOf(listOf(tool1), streaming = true)
        val playback = SearchStepPlayback(
            initialFrame = frame0,
            onSlipRevealed = { poppedSites += resolvedSiteLabel(it) },
        )
        assertEquals(SearchAnimPhase.SEARCHING, playback.phase)

        val job = launch { playback.run(clock::delay) }
        try {
            // 先展示“正在搜索”并等一帧（16ms）
            clock.advanceBy(16L)
            assertEquals(SearchAnimPhase.SEARCHING, playback.phase)
            assertTrue(playback.visibleSlips().isEmpty())

            // 同一帧提交四个站点成功结果 + 回复结束（streaming = false）
            val (endedView, frame1) = frameOf(listOf(tool1, res1, ReplyBlock.Text("简短回答。")), streaming = false)
            assertFalse(frame1.streaming)
            assertEquals(4, endedView.sources.size)
            playback.onFrame(frame1)
            clock.drain()

            assertEquals("Must transition SEARCHING -> REVEALING instead of jumping to SUMMARY", SearchAnimPhase.REVEALING, playback.phase)

            clock.advanceBy(SlipFirstRevealDelayMs)
            assertEquals(listOf("A"), poppedSites)
            clock.advanceBy(SlipRevealStaggerMs)
            assertEquals(listOf("A", "B"), poppedSites)
            clock.advanceBy(SlipRevealStaggerMs)
            assertEquals(listOf("A", "B", "C"), poppedSites)
            clock.advanceBy(SlipRevealStaggerMs)
            assertEquals(listOf("A", "B", "C", "D"), poppedSites)

            clock.advanceBy(SearchHoldBeforeGatherMs)
            assertEquals(SearchAnimPhase.GATHERING, playback.phase)
            clock.advanceBy(gatherPhaseDurationMs(4))
            assertEquals(SearchAnimPhase.SUMMARY, playback.phase)
        } finally {
            job.cancel()
        }
    }

    // ── ②b 回归：第一张出正文、第二张结束回复，第三/四张继续出现 ─

    @Test
    fun `scenario 2b answer at slip 1 and reply end at slip 2 still reveals slips 3 and 4`() = runBlocking {
        val clock = VirtualPlaybackClock()
        val poppedSites = mutableListOf<String>()

        val tool1 = ReplyBlock.ToolUse("call-1", "web_search", "web_search", "search", listOf("streaming query"))
        val res1 = ReplyBlock.SearchResult(
            toolUseId = "call-1",
            kind = "web_search",
            results = listOf(webSource("A"), webSource("B"), webSource("C"), webSource("D")),
        )
        val (_, wipFrame) = frameOf(listOf(tool1), streaming = true)
        val playback = SearchStepPlayback(
            initialFrame = wipFrame,
            onSlipRevealed = { poppedSites += resolvedSiteLabel(it) },
        )

        val job = launch { playback.run(clock::delay) }
        try {
            clock.advanceBy(16L)
            assertEquals(SearchAnimPhase.SEARCHING, playback.phase)

            // 搜索完成，进入 REVEALING
            val (_, doneNoAnswer) = frameOf(listOf(tool1, res1), streaming = true)
            playback.onFrame(doneNoAnswer)
            clock.drain()
            assertEquals(SearchAnimPhase.REVEALING, playback.phase)

            // 第 1 张（A）出现时开始输出正文
            clock.advanceBy(SlipFirstRevealDelayMs)
            assertEquals(listOf("A"), poppedSites)
            val (answeringView, doneWithAnswer) = frameOf(listOf(tool1, res1, ReplyBlock.Text("开始回复")), streaming = true)
            assertTrue(answeringView.hasAnswer)
            playback.onFrame(doneWithAnswer)
            clock.drain()
            assertEquals(SearchAnimPhase.REVEALING, playback.phase)

            // 第 2 张（B）出现时结束回复（streaming = false）
            clock.advanceBy(SlipRevealStaggerMs)
            assertEquals(listOf("A", "B"), poppedSites)
            val (_, doneStreamEnded) = frameOf(listOf(tool1, res1, ReplyBlock.Text("开始回复，已完成。")), streaming = false)
            assertFalse(doneStreamEnded.streaming)
            playback.onFrame(doneStreamEnded)
            clock.drain()
            assertEquals(SearchAnimPhase.REVEALING, playback.phase)

            // 第 3 张（C）、第 4 张（D）继续按节奏弹出，最后收拢
            clock.advanceBy(SlipRevealStaggerMs)
            assertEquals(listOf("A", "B", "C"), poppedSites)
            clock.advanceBy(SlipRevealStaggerMs)
            assertEquals(listOf("A", "B", "C", "D"), poppedSites)

            clock.advanceBy(SearchHoldBeforeGatherMs)
            assertEquals(SearchAnimPhase.GATHERING, playback.phase)
            clock.advanceBy(gatherPhaseDurationMs(4))
            assertEquals(SearchAnimPhase.SUMMARY, playback.phase)
        } finally {
            job.cancel()
        }
    }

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

    // ── 保留行为：历史消息 / 滚回不重播 / 关闭系统动画 ────────

    @Test
    fun `preserved behaviors historical scroll-back and reduced-motion stay directly in SUMMARY`() = runBlocking {
        val clock = VirtualPlaybackClock()
        val tool1 = ReplyBlock.ToolUse("call-1", "web_search", "web_search", "search", listOf("history"))
        val res1 = ReplyBlock.SearchResult(
            "call-1",
            "web_search",
            listOf(webSource("A"), webSource("B"), webSource("C"), webSource("D")),
        )
        val blocks = listOf(tool1, res1, ReplyBlock.Text("完整回复"))

        // 1. 历史消息直接显示摘要
        val historicalPopped = mutableListOf<String>()
        val historical = SearchStepPlayback(
            initialFrame = frameOf(blocks, streaming = false, motion = true).second,
            onSlipRevealed = { historicalPopped += resolvedSiteLabel(it) },
        )
        assertEquals(SearchAnimPhase.SUMMARY, historical.phase)
        val histJob = launch { historical.run(clock::delay) }
        try {
            clock.advanceBy(1000L)
            assertEquals(SearchAnimPhase.SUMMARY, historical.phase)
            assertTrue(historicalPopped.isEmpty())
        } finally {
            histJob.cancel()
        }

        // 2. 关闭系统动画时直接显示摘要
        val reducedPopped = mutableListOf<String>()
        val reduced = SearchStepPlayback(
            initialFrame = frameOf(blocks, streaming = true, motion = false).second,
            onSlipRevealed = { reducedPopped += resolvedSiteLabel(it) },
        )
        assertEquals(SearchAnimPhase.SUMMARY, reduced.phase)
        val reducedJob = launch { reduced.run(clock::delay) }
        try {
            clock.advanceBy(1000L)
            assertEquals(SearchAnimPhase.SUMMARY, reduced.phase)
            assertTrue(reducedPopped.isEmpty())
        } finally {
            reducedJob.cancel()
        }

        // 3. 滚回已播步骤不重播（即使回复仍在流式输出）
        val memory = SearchPlaybackMemory()
        val liveFrame = frameOf(blocks, streaming = true, motion = true).second
        val scopeKey = "msg-scroll:${liveFrame.step.key}"
        val firstMountPopped = mutableListOf<String>()
        val firstMount = SearchStepPlayback(
            initialFrame = liveFrame,
            initialPlayed = memory.get(scopeKey),
            onPersistPlayed = { memory.record(scopeKey, it) },
            onSlipRevealed = { firstMountPopped += resolvedSiteLabel(it) },
        )
        val firstJob = launch { firstMount.run(clock::delay) }
        try {
            clock.advanceBy(totalRevealDurationMs(4) + SearchHoldBeforeGatherMs + gatherPhaseDurationMs(4))
            assertEquals(SearchAnimPhase.SUMMARY, firstMount.phase)
            assertEquals(listOf("A", "B", "C", "D"), firstMountPopped)
        } finally {
            firstJob.cancel()
        }

        // 模拟滚出销毁后滚回重新挂载（仍在流式输出中）
        val remountPopped = mutableListOf<String>()
        val remounted = SearchStepPlayback(
            initialFrame = liveFrame,
            initialPlayed = memory.get(scopeKey),
            onPersistPlayed = { memory.record(scopeKey, it) },
            onSlipRevealed = { remountPopped += resolvedSiteLabel(it) },
        )
        assertEquals("Scrolled-back already-played step must mount directly in SUMMARY", SearchAnimPhase.SUMMARY, remounted.phase)
        val remountJob = launch { remounted.run(clock::delay) }
        try {
            clock.advanceBy(1000L)
            assertEquals(SearchAnimPhase.SUMMARY, remounted.phase)
            assertTrue("Scrolled-back step must not replay slips", remountPopped.isEmpty())
        } finally {
            remountJob.cancel()
        }
    }
}
