package com.simplechat.app.ui.common

import android.content.Intent
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.MainActivity
import com.simplechat.app.ui.theme.SimpleChatTheme
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SegmentedSwitchInteractionTest {
    private val instrument = InstrumentationRegistry.getInstrumentation()

    @Test fun dragFollowsLayoutDirectionAndRespectsTheOwnersSelection() {
        val activity = instrument.startActivitySync(
            Intent(instrument.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val tracks = Array(3) { Rect.Zero }
        val events = CopyOnWriteArrayList<Pair<Int, Int>>()
        try {
            val decor = activity.window.decorView
            fun settle() {
                // 首次测量和拖动结束后，等下一轮布局与选中态同步完成。
                val ready = CountDownLatch(1)
                decor.postOnAnimation { decor.postOnAnimation { ready.countDown() } }
                assertTrue("No frame after input", ready.await(5, TimeUnit.SECONDS))
                instrument.waitForIdleSync()
            }
            instrument.runOnMainSync {
                activity.setContent {
                    SimpleChatTheme {
                        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
                            for (row in tracks.indices) {
                                val direction = if (row == 1) LayoutDirection.Rtl else LayoutDirection.Ltr
                                CompositionLocalProvider(LocalLayoutDirection provides direction, LocalMotionEnabled provides false) {
                                    var selected by remember { mutableIntStateOf(1) }
                                    SegmentedSwitch(
                                        options = listOf(0, 1, 2),
                                        selected = selected,
                                        enabled = row != 2,
                                        label = { it.toString() },
                                        onSelect = {
                                            events.add(row to it)
                                            if (row != 0 || it != 2) selected = it
                                        },
                                        modifier = Modifier.onGloballyPositioned { tracks[row] = it.boundsInWindow() },
                                    )
                                }
                            }
                        }
                    }
                }
            }
            settle()
            assertTrue("Switches not laid out", tracks.all { !it.isEmpty })
            val offset = IntArray(2)
            instrument.runOnMainSync { decor.getLocationOnScreen(offset) }
            fun drag(row: Int, right: Boolean) {
                val track = tracks[row]
                val distance = track.width / 3f * (if (right) 1 else -1)
                val down = SystemClock.uptimeMillis()
                fun send(action: Int, fraction: Float) {
                    val x = offset[0] + track.center.x + distance * fraction
                    val y = offset[1] + track.center.y
                    val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
                    try { instrument.sendPointerSync(event) } finally { event.recycle() }
                }
                send(MotionEvent.ACTION_DOWN, 0f)
                for (step in 1..5) send(MotionEvent.ACTION_MOVE, step / 5f)
                send(MotionEvent.ACTION_UP, 1f)
                settle()
            }

            // 首行拒绝选中右项。再次向左拖一格应从中项到左项，不能从右项回到中项。
            drag(0, right = true)
            assertEquals(listOf(0 to 2), events)
            drag(0, right = false)
            assertEquals(listOf(0 to 2, 0 to 0), events)
            drag(1, right = false)
            assertEquals(listOf(0 to 2, 0 to 0, 1 to 2), events)
            drag(2, right = true)
            assertEquals("Disabled switch dispatched a selection", 3, events.size)
        } finally {
            instrument.runOnMainSync { activity.finish() }
            instrument.waitForIdleSync()
        }
    }
}
