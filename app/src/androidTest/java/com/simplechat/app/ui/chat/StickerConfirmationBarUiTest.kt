package com.simplechat.app.ui.chat

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.MainActivity
import com.simplechat.app.R
import com.simplechat.app.ui.theme.SimpleChatTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/** Uses the same offline conversation as ChatStickerConfirmationTest, with the production chat composer. */
internal class StickerConfirmationBarUiTest {
    private val device = InstrumentationRegistry.getInstrumentation()

    fun exercise(vm: ChatViewModel, conversation: String) {
        val activity = device.startActivitySync(
            Intent(device.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val cancel = activity.getString(R.string.chat_sticker_cancel)
        val confirm = activity.getString(R.string.chat_sticker_confirm)
        val title = activity.getString(R.string.chat_sticker_confirm_title, "挥手")
        fun keyboardReady(): Boolean {
            var ready = false
            device.runOnMainSync {
                val insets = ViewCompat.getRootWindowInsets(activity.window.decorView)
                ready = activity.hasWindowFocus() && insets?.isVisible(WindowInsetsCompat.Type.ime()) == true
            }
            return ready && editor()?.isFocused == true
        }
        try {
            device.runOnMainSync {
                activity.setContent {
                    SimpleChatTheme {
                        ChatScreen(vm, conversations = emptyList(), onOpenDrawer = {}, onNewConversation = {})
                    }
                }
            }
            await("chat composer") { activity.hasWindowFocus() && editor()?.isEnabled == true }
            assertTrue(checkNotNull(editor()).performAction(AccessibilityNodeInfo.ACTION_CLICK))
            await("software keyboard before proposal", ::keyboardReady)
            for (button in listOf(cancel, confirm)) {
                device.runOnMainSync {
                    vm.send(if (button == cancel) "要是有张笑着挥挥手的就好了" else "帮我画一张挥手的表情包")
                }
                await("sticker proposal") { text(title) != null }
                await("both confirmation buttons") { action(cancel) != null && action(confirm) != null }
                assertTrue("Keyboard lost focus on proposal", keyboardReady())
                val barBottom = Rect().also { checkNotNull(action(confirm)).getBoundsInScreen(it) }.bottom
                val editorTop = Rect().also { checkNotNull(editor()).getBoundsInScreen(it) }.top
                assertTrue("Confirmation overlaps the editor", barBottom <= editorTop)
                if (button == cancel) {
                    // Digits commit immediately even when the current input method is composing Pinyin.
                    device.sendStringSync("27")
                    await("typing without refocusing") { editor()?.text?.toString() == "27" && keyboardReady() }
                    if (InstrumentationRegistry.getArguments().getString("stickerPreview") == "true") {
                        device.uiAutomation.waitForIdle(350, 5000)
                        val frame = checkNotNull(device.uiAutomation.takeScreenshot())
                        try {
                            File(activity.cacheDir, "sticker-preview.png").outputStream().use {
                                assertTrue(frame.compress(Bitmap.CompressFormat.PNG, 100, it))
                            }
                        } finally {
                            frame.recycle()
                        }
                    }
                }
                assertTrue(checkNotNull(action(button)).performAction(AccessibilityNodeInfo.ACTION_CLICK))
                await("bar dismissed and draft retained") { text(title) == null && keyboardReady() }
                device.runOnMainSync { assertEquals("27", vm.composerFor(conversation).input.value) }
            }
        } finally {
            device.runOnMainSync { activity.finish() }
        }
    }

    private fun editor() = find { it.isEditable }

    // 「画一张」也出现在标题里，按钮要精确匹配。
    private fun text(label: String) = find {
        it.text?.toString() == label || it.contentDescription?.toString() == label
    }

    private fun action(label: String) = generateSequence(text(label)) { it.parent }
        .firstOrNull { it.isClickable && it.isEnabled }

    private fun find(predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        fun visit(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.isVisibleToUser && predicate(node)) return node
            for (i in 0 until node.childCount) node.getChild(i)?.let(::visit)?.let { return it }
            return null
        }
        return device.uiAutomation.rootInActiveWindow?.let(::visit)
    }

    private fun await(label: String, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 10_000L
        do {
            device.waitForIdleSync()
            if (condition()) return
            SystemClock.sleep(45)
        } while (SystemClock.uptimeMillis() < deadline)
        throw AssertionError("Timed out waiting for $label")
    }
}
