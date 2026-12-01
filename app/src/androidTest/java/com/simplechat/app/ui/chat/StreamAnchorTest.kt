package com.simplechat.app.ui.chat

import android.content.Intent
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.MainActivity
import com.simplechat.app.ui.markdown.rememberStreamPresentation
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class StreamAnchorTest {
    private data class Draw(
        val tailHeight: Int,
        val viewport: Int,
        val gapAfterTail: Int,
        val canScrollForward: Boolean,
        val firstIndex: Int,
        val firstOffset: Int,
    )

    @Test
    fun firstDrawOfEachGrowingBatchIsPinnedUntilReaderDetaches() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val activity = instrument.startActivitySync(
            Intent(instrument.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val lastIndex = 5
        val initial = UiMessage("stream", MessageRole.ASSISTANT, "a".repeat(28), status = MessageStatus.STREAMING)
        val source = mutableStateOf<UiMessage?>(initial)
        val draws = LinkedBlockingQueue<Draw>()
        lateinit var list: LazyListState
        var pinned = true

        fun nextDraw(label: String, acceptable: (Draw) -> Boolean): Draw {
            val deadline = SystemClock.elapsedRealtime() + 20_000
            while (true) {
                val draw = draws.poll((deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0), TimeUnit.MILLISECONDS)
                    ?: throw AssertionError("Missing draw: $label")
                if (acceptable(draw)) return draw
            }
        }
        fun assertPinned(draw: Draw) {
            assertFalse("tail can still scroll forward on this draw: $draw", draw.canScrollForward)
            assertEquals("bottom padding missing on this draw: $draw", 0, draw.gapAfterTail)
        }

        try {
            instrument.runOnMainSync {
                activity.setContent {
                    list = rememberLazyListState(initialFirstVisibleItemIndex = Int.MAX_VALUE)
                    Box {
                        LazyColumn(
                            modifier = Modifier.size(240.dp, 160.dp).drawWithContent {
                                drawContent()
                                val info = list.layoutInfo
                                val tail = info.visibleItemsInfo.lastOrNull()
                                if (tail?.index == lastIndex) {
                                    draws.offer(Draw(tail.size, size.height.toInt(),
                                        info.viewportEndOffset - info.afterContentPadding - tail.offset - tail.size,
                                        list.canScrollForward, list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset))
                                }
                            },
                            state = list,
                            contentPadding = PaddingValues(top = 8.dp, bottom = 17.dp),
                        ) {
                            items(lastIndex) { Spacer(Modifier.height(52.dp)) }
                            item(key = "stream") {
                                val presented = rememberStreamPresentation(source, ::nextStreamMessage) {
                                    if (pinned) list.requestBottomForMeasure(lastIndex)
                                }
                                Spacer(Modifier.fillMaxWidth().height(requireNotNull(presented).content.length.dp))
                            }
                        }
                    }
                }
            }
            val baseline = nextDraw("initial pinned tail") { !it.canScrollForward && it.tailHeight > 0 }
            assertPinned(baseline)
            val target = initial.copy(content = "a".repeat(1400))
            instrument.runOnMainSync { source.value = target }
            val first = nextDraw("first presented batch") { it.tailHeight > baseline.tailHeight }
            assertTrue("fixture must grow by more than a viewport in one batch", first.tailHeight - baseline.tailHeight > first.viewport)
            assertPinned(first)
            val density = activity.resources.displayMetrics.density
            val finalHeight = (target.content.length * density + 0.5f).toInt()
            var draw = first
            while (draw.tailHeight < finalHeight) {
                val lastHeight = draw.tailHeight
                draw = nextDraw("next presented batch") { it.tailHeight > lastHeight }
                assertPinned(draw)
            }

            // Keep the same long tail composed, but put the reading position near its top.
            // No unconditional scroll correction is installed in this fixture.
            instrument.runOnMainSync {
                pinned = false
                list.requestScrollToItem(lastIndex, 37)
            }
            val reading = nextDraw("reader moved away") {
                it.canScrollForward && it.firstIndex == lastIndex && it.firstOffset == 37
            }
            val secondTarget = target.copy(content = target.content + "b".repeat(900))
            instrument.runOnMainSync { source.value = secondTarget }
            val lastHeight = (secondTarget.content.length * density + 0.5f).toInt()
            var detached = reading
            while (detached.tailHeight < lastHeight) {
                val previousHeight = detached.tailHeight
                detached = nextDraw("detached batch") { it.tailHeight > previousHeight }
                assertTrue(detached.canScrollForward)
                assertEquals(reading.firstIndex, detached.firstIndex)
                assertEquals(reading.firstOffset, detached.firstOffset)
            }
        } finally {
            instrument.runOnMainSync { activity.finish() }
        }
    }
}
