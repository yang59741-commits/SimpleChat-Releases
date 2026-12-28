package com.simplechat.app.ui.chat

import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.ui.chat.SearchPlaybackFixtures.VirtualPlaybackClock
import com.simplechat.app.ui.chat.SearchPlaybackFixtures.frameOf
import com.simplechat.app.ui.chat.SearchPlaybackFixtures.webSource
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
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
