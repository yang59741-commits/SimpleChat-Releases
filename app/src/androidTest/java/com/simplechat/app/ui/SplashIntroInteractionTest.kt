package com.simplechat.app.ui

import android.content.Intent
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.MainActivity
import com.simplechat.app.R
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SplashIntroInteractionTest {
    private val instrument = InstrumentationRegistry.getInstrumentation()

    @Test
    fun keyboardAndAccessibilitySkipWithoutActivatingTheUnderlyingButton() {
        val ui = instrument.uiAutomation
        val activity = instrument.startActivitySync(
            Intent(instrument.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val skipLabel = activity.getString(R.string.skip_splash_intro)
        val buttonLabel = "Background action"
        val skips = AtomicInteger()
        val clicks = AtomicInteger()
        val showing = mutableStateOf(false)
        val backgroundFocus = FocusRequester()
        fun node(label: String) = find(ui.rootInActiveWindow, label)
        fun accessibilityClick(label: String) {
            val action = generateSequence(node(label)) { it.parent }.first { it.isClickable }
            assertTrue(action.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        }
        try {
            instrument.runOnMainSync {
                activity.setContent {
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.splashBackgroundInput(showing.value)) {
                            Button(
                                onClick = { clicks.incrementAndGet() },
                                modifier = Modifier.focusRequester(backgroundFocus),
                            ) { Text(buttonLabel) }
                        }
                        if (showing.value) {
                            Box(Modifier.fillMaxSize().splashSkipInput {
                                skips.incrementAndGet()
                                showing.value = false
                            })
                        }
                    }
                }
            }
            await("background action before splash") { node(buttonLabel) != null }
            instrument.runOnMainSync { showing.value = true }
            await("isolated skip action") { node(skipLabel) != null && node(buttonLabel) == null }
            instrument.sendKeyDownUpSync(KeyEvent.KEYCODE_TAB)
            instrument.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER)
            await("keyboard dismissal and restored background") { skips.get() == 1 && node(buttonLabel) != null }
            assertEquals(0, clicks.get())

            instrument.runOnMainSync { showing.value = true }
            await("accessible splash action") { node(skipLabel) != null && node(buttonLabel) == null }
            accessibilityClick(skipLabel)
            await("accessibility dismissal and restored background") { skips.get() == 2 && node(buttonLabel) != null }
            assertEquals(0, clicks.get())
            accessibilityClick(buttonLabel)
            await("background accessibility activation") { clicks.get() == 1 }
            instrument.runOnMainSync { backgroundFocus.requestFocus() }
            instrument.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER)
            await("background keyboard activation") { clicks.get() == 2 }
        } finally {
            instrument.runOnMainSync { activity.finish() }
        }
    }

    private fun find(node: AccessibilityNodeInfo?, label: String): AccessibilityNodeInfo? {
        if (node == null) return null
        val labelled = node.contentDescription?.toString() == label || node.text?.toString() == label ||
            node.actionList.any { it.label?.toString() == label }
        if (node.isVisibleToUser && labelled) return node
        for (index in 0 until node.childCount) {
            find(node.getChild(index), label)?.let { return it }
        }
        return null
    }

    private fun await(description: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 8_000
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return
            SystemClock.sleep(30)
        }
        fail("Timed out waiting for $description")
    }
}
