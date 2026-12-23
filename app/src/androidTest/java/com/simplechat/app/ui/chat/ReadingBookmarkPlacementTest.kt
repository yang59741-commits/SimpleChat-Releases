package com.simplechat.app.ui.chat

import android.content.Intent
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.MainActivity
import com.simplechat.app.ui.common.LocalMotionEnabled
import com.simplechat.app.ui.theme.SimpleChatTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingBookmarkPlacementTest {
    private val instrument = InstrumentationRegistry.getInstrumentation()

    @Test fun bookmarkTracksRealChipInBothDirectionsAndReleasesItsHitBounds() {
        val activity = instrument.startActivitySync(
            Intent(instrument.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        var direction by mutableStateOf(LayoutDirection.Ltr)
        var mode by mutableStateOf(ReadingBookmarkMode.HIDDEN)
        var width by mutableIntStateOf(0)
        var chip by mutableStateOf(Rect.Zero)
        var hit = Rect.Zero
        val origin = IntArray(2)
        val taps = mutableListOf<String>()
        val stats = ContextStats(24, 24, 100, 78, 2, 24, 0, null, null, null, false)
        try {
            instrument.runOnMainSync {
                activity.setContent {
                    SimpleChatTheme {
                        CompositionLocalProvider(LocalLayoutDirection provides direction, LocalMotionEnabled provides false) {
                            val view = LocalView.current
                            Box(Modifier.fillMaxSize().onSizeChanged { width = it.width }) {
                                ReadingPositionBookmark(
                                    mode = mode, statsChipRectInHost = chip, hostWidthPx = width,
                                    onResume = { taps.add("resume") },
                                    onHitBoundsPositioned = {
                                        hit = it.boundsInRoot()
                                        view.getLocationOnScreen(origin)
                                    },
                                    onHitBoundsCleared = { hit = Rect.Zero },
                                )
                                InputBar(
                                    text = "", onTextChange = {}, reasoningLevel = ReasoningLevel.OFF,
                                    supportsThinking = true, thinkingPanelOpen = false, onOpenThinkingPanel = {},
                                    streaming = false, onSend = {}, onStop = {}, onAttachClick = {},
                                    contextStats = stats, statsPanelOpen = false, onOpenStatsPanel = { taps.add("stats") },
                                    onStatsChipPositioned = { chip = it },
                                    compact = mode == ReadingBookmarkMode.HIDDEN,
                                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp),
                                )
                            }
                        }
                    }
                }
            }
            fun awaitLayout(visible: Boolean) {
                val deadline = SystemClock.uptimeMillis() + 5000
                while (SystemClock.uptimeMillis() < deadline) {
                    var ready = false
                    instrument.runOnMainSync { ready = !hit.isEmpty == visible && !chip.isEmpty == visible }
                    if (ready) return
                    SystemClock.sleep(25)
                }
                throw AssertionError("Expected visible=$visible, chip=$chip, hit=$hit")
            }
            fun tap(point: Offset) {
                val down = SystemClock.uptimeMillis()
                for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                    val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                        point.x + origin[0], point.y + origin[1], 0)
                    try { instrument.sendPointerSync(event) } finally { event.recycle() }
                }
                instrument.waitForIdleSync()
            }
            for (layout in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
                for (shape in listOf(ReadingBookmarkMode.FULL, ReadingBookmarkMode.COMPACT)) {
                    instrument.runOnMainSync {
                        taps.clear()
                        direction = layout
                        mode = shape
                    }
                    awaitLayout(visible = true)
                    assertTrue("$layout $shape: $hit not above $chip", hit.center.x in chip.left..chip.right)
                    assertEquals(chip.top, hit.bottom, 1f)
                    tap(hit.center)
                    tap(chip.center)
                    instrument.runOnMainSync {
                        assertEquals(listOf("resume", "stats"), taps)
                        mode = ReadingBookmarkMode.HIDDEN
                    }
                    awaitLayout(visible = false)
                }
            }
        } finally {
            instrument.runOnMainSync { activity.finish() }
        }
    }
}
