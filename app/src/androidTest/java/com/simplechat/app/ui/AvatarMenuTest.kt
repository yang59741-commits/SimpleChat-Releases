package com.simplechat.app.ui

import android.content.Intent
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.MainActivity
import com.simplechat.app.R
import com.simplechat.app.ui.chat.ChatTopBar
import com.simplechat.app.ui.common.AssistantProfile
import com.simplechat.app.ui.common.LocalMotionEnabled
import com.simplechat.app.ui.theme.SimpleChatTheme
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AvatarMenuTest {
    private val device = InstrumentationRegistry.getInstrumentation()

    @Test fun backRestoresFoldedHeaderWithoutSelectingAnAction() = exerciseMenu(motion = true)

    @Test fun eachButtonWorksOnFirstClickWithMotionDisabled() = exerciseMenu(motion = false)

    @Test fun immersiveMenuOpensAdventureOnFirstClick() = exerciseMenu(motion = false, adventure = true)

    private fun exerciseMenu(motion: Boolean, adventure: Boolean = false) {
        val activity = device.startActivitySync(
            Intent(device.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val profile = AssistantProfile("Test avatar", null, bundledAvatar = true)
        val actions = if (adventure) listOf(R.string.adventure_ui_label)
            else listOf(R.string.journal_profile, R.string.journal_button, R.string.journal_draw)
        val calls = CopyOnWriteArrayList<Int>()
        val height = AtomicInteger()
        try {
            device.runOnMainSync {
                activity.setContent {
                    SimpleChatTheme {
                        CompositionLocalProvider(LocalMotionEnabled provides motion) {
                            Box(Modifier.fillMaxSize()) {
                                ChatTopBar(
                                    profile = profile, hasMessages = true, readingHistory = true,
                                    modifier = Modifier.onSizeChanged { height.set(it.height) },
                                    onMenu = {}, onVoiceChat = {}, onNewChat = {},
                                    onOpenCard = { calls.add(R.string.journal_profile) },
                                    onOpenJournal = { calls.add(R.string.journal_button) },
                                    onGenerateImage = { calls.add(R.string.journal_draw) },
                                    onOpenAdventure = if (adventure) ({ calls.add(R.string.adventure_ui_label) }) else null,
                                )
                            }
                        }
                    }
                }
            }
            await("folded avatar") { height.get() > 0 && button(profile.name) != null }
            val folded = height.get()
            fun openAndDismiss(action: Int, dismiss: (String) -> Unit) {
                click(profile.name)
                val label = activity.getString(action)
                await("expanded menu with $label") { height.get() > folded && button(label) != null }
                dismiss(label)
                await("folded avatar after dismissal") {
                    height.get() == folded && button(profile.name) != null && button(label) == null
                }
            }
            if (motion) {
                openAndDismiss(R.string.journal_button) { device.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK) }
                assertTrue(calls.isEmpty())
            } else {
                actions.forEachIndexed { index, action ->
                    openAndDismiss(action, ::click)
                    assertEquals(actions.take(index + 1), calls)
                }
            }
        } finally {
            device.runOnMainSync { activity.finish() }
        }
    }

    private fun click(label: String) {
        assertTrue("Cannot click $label", button(label)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true)
    }

    private fun button(label: String): AccessibilityNodeInfo? {
        fun find(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.isVisibleToUser && node.contentDescription?.toString() == label) {
                return generateSequence(node) { it.parent }.firstOrNull { it.isClickable }
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let { find(it) }?.let { return it }
            return null
        }
        return device.uiAutomation.rootInActiveWindow?.let(::find)
    }

    private fun await(label: String, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 8_000
        do {
            device.waitForIdleSync()
            if (condition()) return
            SystemClock.sleep(25)
        } while (SystemClock.uptimeMillis() < deadline)
        throw AssertionError("Timed out waiting for $label")
    }
}
