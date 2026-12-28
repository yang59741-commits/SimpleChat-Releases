package com.simplechat.app.ui.common

import android.content.Intent
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.MainActivity
import com.simplechat.app.ui.theme.SimpleChatTheme
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchTargetTest {
    private val instrument = InstrumentationRegistry.getInstrumentation()

    @Test fun adjacentButtonsReserve48DpAndRouteTouchesOnBothSidesOfTheSeam() {
        val activity = instrument.startActivitySync(
            Intent(instrument.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        try {
            val frames = mutableMapOf<String, Rect>()
            val laidOut = CountDownLatch(2)
            val clicks = mutableListOf<String>()
            var minimumPx = 0
            // Measure each button's entire layout slot without imposing a size on it.
            fun measure(name: String) = Modifier.onGloballyPositioned {
                if (frames.put(name, it.boundsInWindow()) == null) laidOut.countDown()
            }
            instrument.runOnMainSync {
                activity.setContent {
                    SimpleChatTheme {
                        minimumPx = with(LocalDensity.current) { 48.dp.roundToPx() }
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Row {
                                Box(measure("top")) {
                                    TopBarCircleButton(AppIcons.Close, "Close", { clicks.add("top") })
                                }
                                Box(measure("icon")) {
                                    IconCircleButton(AppIcons.Check, "Confirm", { clicks.add("icon") })
                                }
                            }
                        }
                    }
                }
            }
            assertTrue("Both buttons must be laid out", laidOut.await(10, TimeUnit.SECONDS))
            val presented = CountDownLatch(1)
            val decor = activity.window.decorView
            decor.postOnAnimation { decor.postOnAnimation { presented.countDown() } }
            assertTrue("No rendered frame", presented.await(5, TimeUnit.SECONDS))
            instrument.waitForIdleSync()
            val (left, right) = frames.entries.sortedBy { it.value.left }
            for ((name, rect) in frames) {
                assertTrue("$name measured $rect, expected at least $minimumPx px per side",
                    rect.width >= minimumPx && rect.height >= minimumPx)
            }
            assertEquals("Buttons should be adjacent", left.value.right, right.value.left, 0.01f)
            tap(activity, left.value.center.x, left.value.center.y)
            tap(activity, right.value.center.x, right.value.center.y)
            assertEquals("Centers", listOf(left.key, right.key), clicks)
            clicks.clear()
            // One pixel inside each slot is outside both visible circles.
            tap(activity, left.value.right - 1f, left.value.center.y)
            tap(activity, right.value.left + 1f, right.value.center.y)
            assertEquals(listOf(left.key, right.key), clicks)
        } finally {
            instrument.runOnMainSync { activity.finish() }
        }
    }

    private fun tap(activity: MainActivity, x: Float, y: Float) {
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            instrument.runOnMainSync {
                val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
                try {
                    event.source = InputDevice.SOURCE_TOUCHSCREEN
                    activity.window.decorView.dispatchTouchEvent(event)
                } finally {
                    event.recycle()
                }
            }
        }
        instrument.waitForIdleSync()
    }
}
