package com.simplechat.app.ui.chat

import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.WebSource
import java.util.PriorityQueue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.yield

internal object SearchPlaybackFixtures {
    class VirtualPlaybackClock {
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

    fun webSource(site: String, page: Int = 1): WebSource = WebSource(
        url = "https://${site.lowercase()}.example.test/page-$page",
        title = "$site Page $page",
        siteName = site,
    )

    private fun searchStepOf(blocks: List<ReplyBlock>, streaming: Boolean): Pair<TimelineView, TimelineStep.Search> {
        val view = buildTimelineView(blocks, streaming = streaming)
        val step = view.steps.filterIsInstance<TimelineStep.Search>().single()
        return view to step
    }

    fun frameOf(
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
}
