package com.simplechat.app.ui.chat

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Bundle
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

/** Uses the same offline conversation as ChatStickerConfirmationTest, with the production chat composer. */
internal class StickerConfirmationBarUiTest {
    private val device = InstrumentationRegistry.getInstrumentation()

    private fun launchActivity() = device.startActivitySync(
        Intent(device.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    ) as MainActivity

    private fun showChat(activity: MainActivity, vm: ChatViewModel) {
        device.runOnMainSync {
            activity.setContent {
                SimpleChatTheme {
                    ChatScreen(vm, conversations = emptyList(), onOpenDrawer = {}, onNewConversation = {})
                }
            }
        }
        await("chat composer") { activity.hasWindowFocus() && editor()?.isEnabled == true }
    }

    fun exerciseWithKeyboardHidden(vm: ChatViewModel) {
        val activity = launchActivity()
        try {
            showChat(activity, vm)
            fun keyboardHidden(): Boolean {
                var hidden = false
                device.runOnMainSync {
                    val insets = ViewCompat.getRootWindowInsets(activity.window.decorView)
                    hidden = activity.hasWindowFocus() && insets?.isVisible(WindowInsetsCompat.Type.ime()) == false
                }
                return hidden && editor()?.isFocused == false
            }
            await("initially hidden chat keyboard", ::keyboardHidden)
            device.runOnMainSync { vm.send("要是有张笑着挥挥手的就好了") }
            val tune = activity.getString(R.string.sticker_tune)
            val apply = activity.getString(R.string.sticker_tune_apply)
            for (exit in listOf(activity.getString(R.string.action_cancel), apply)) {
                await("tuning action") { action(tune) != null }
                click(tune)
                await("tuning dialog") { action(apply) != null }
                click(exit)
                await("chat after tuning") { activity.hasWindowFocus() && action(tune) != null }
                device.uiAutomation.waitForIdle(350, 5_000)
                assertTrue("Tuning unexpectedly focused the composer or opened the keyboard", keyboardHidden())
            }
            click(activity.getString(R.string.chat_sticker_cancel))
        } finally {
            device.runOnMainSync { activity.finish() }
        }
    }

    fun exercise(vm: ChatViewModel, conversation: String) {
        val activity = launchActivity()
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
            showChat(activity, vm)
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
                if (button == confirm) {
                    val tune = activity.getString(R.string.sticker_tune)
                    val apply = activity.getString(R.string.sticker_tune_apply)
                    val pose = "两手捧脸，靠画面左侧"
                    val watercolor = activity.getString(R.string.sticker_design_watercolor_prompt)
                    fun awaitPose() {
                        await("tuning dialog") { action(apply) != null }
                        awaitInDialog("retained pose") { editor()?.text?.toString()?.contains(pose) == true }
                    }
                    fun applyDrawing() {
                        click(apply)
                        await("updated offer") {
                            text(activity.getString(R.string.sticker_tune_changed)) != null && action(confirm) != null
                        }
                        await("chat keyboard restored after applying tuning", ::keyboardReady)
                    }
                    click(tune)
                    await("tuning dialog") { action(apply) != null }
                    click(activity.getString(R.string.action_cancel))
                    await("chat keyboard restored after cancelling tuning", ::keyboardReady)
                    click(tune)
                    await("tuning dialog") { action(apply) != null }
                    awaitInDialog("pose field") { editor() != null }
                    val args = Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, pose)
                    }
                    assertTrue(checkNotNull(editor()).performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
                    await("pose change") { editor()?.text?.toString()?.contains(pose) == true }
                    click(activity.getString(R.string.sticker_tune_create_template))
                    // The launcher and the editor title can share a translation. Check the editor-only action too.
                    await("new template editor") {
                        text(activity.getString(R.string.sticker_templates_new)) != null &&
                            text(activity.getString(R.string.sticker_tune_save_pick)) != null
                    }
                    click(activity.getString(R.string.action_cancel))
                    awaitPose()

                    click(activity.getString(R.string.sticker_tune_customize))
                    val ok = activity.getString(R.string.action_ok)
                    await("temporary style dialog") { action(ok) != null }
                    awaitInDialog("pixel preset") { action(activity.getString(R.string.sticker_design_pixel)) != null }
                    click(activity.getString(R.string.sticker_design_watercolor))
                    awaitInDialog("watercolor description") {
                        text(activity.getString(R.string.sticker_design_description)) != null &&
                            editor()?.text?.toString()?.contains(watercolor) == true
                    }
                    click(ok)
                    awaitPose()
                    applyDrawing()
                    device.runOnMainSync {
                        val prompt = requireNotNull(vm.pendingSticker).prompt
                        assertTrue(prompt.contains(pose))
                        assertTrue(prompt.contains(watercolor))
                        assertEquals("27", vm.composerFor(conversation).input.value)
                    }

                    click(tune)
                    awaitPose()
                    click(activity.getString(R.string.sticker_templates_default))
                    applyDrawing()
                    device.runOnMainSync {
                        val restored = requireNotNull(vm.pendingSticker)
                        assertTrue(restored.prompt.contains(pose))
                        assertFalse(restored.prompt.contains(watercolor))
                        assertEquals(
                            listOf("alie_confused.webp", "alie_happy.webp", "alie_cheer.webp", "alie_ok.webp", "alie_hug.webp"),
                            restored.references.map { it.name },
                        )
                        assertEquals("27", vm.composerFor(conversation).input.value)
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

    private fun click(label: String) {
        awaitInDialog(label) { action(label) != null }
        assertTrue("Click $label", checkNotNull(action(label)).performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    // Scroll the form when the IME limits its height, without focusing fields that need no typing.
    private fun awaitInDialog(label: String, condition: () -> Boolean) = await(label) {
        if (condition()) return@await true
        find { it.isScrollable }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        false
    }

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
