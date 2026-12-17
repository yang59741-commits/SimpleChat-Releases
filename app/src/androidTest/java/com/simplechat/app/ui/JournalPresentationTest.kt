package com.simplechat.app.ui

import android.content.Intent
import android.content.res.Configuration
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.MainActivity
import com.simplechat.app.ui.chat.ChatTopBar
import com.simplechat.app.ui.chat.PortraitActivity
import com.simplechat.app.ui.common.AssistantProfile
import com.simplechat.app.ui.common.LocalMotionEnabled
import com.simplechat.app.ui.markdown.MarkdownWithMath
import com.simplechat.app.ui.markdown.ProvideFormulaRendering
import com.simplechat.app.ui.theme.SimpleChatTheme
import com.simplechat.app.ui.theme.ThemeMode
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class JournalPresentationTest {
    @Test fun headingsAndQuotesPreserveReadableTextAlongsideCodeAndMath() {
        val device = InstrumentationRegistry.getInstrumentation()
        val activity = device.startActivitySync(
            Intent(device.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        try {
            device.runOnMainSync {
                activity.setContent {
                    SimpleChatTheme(themeMode = ThemeMode.LIGHT) {
                        ProvideFormulaRendering {
                            Column(Modifier.fillMaxSize().background(Color.White).statusBarsPadding().padding(12.dp)) {
                                MarkdownWithMath(
                                    "# Daily notes\n\nThis is **important**.\n\n> Keep this quote.\n\nInline `code`",
                                    Modifier.fillMaxWidth(),
                                )
                                MarkdownWithMath(
                                    "# Formula \\(x^2\\)\n\n> Next step \\(x+1\\)",
                                    Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            }
            val labels = listOf("Daily notes", "important", "Keep this quote", "code", "Formula", "Next step")
            // Compose 文本属于虚拟子节点，逐个读取无障碍树，不依赖宿主 View 的文本搜索。
            fun collectText(node: AccessibilityNodeInfo, result: StringBuilder) {
                node.text?.let { result.appendLine(it) }
                for (index in 0 until node.childCount) node.getChild(index)?.let { collectText(it, result) }
            }
            val deadline = SystemClock.uptimeMillis() + 10_000
            var missing = labels
            while (SystemClock.uptimeMillis() < deadline && missing.isNotEmpty()) {
                SystemClock.sleep(120)
                val root = device.uiAutomation.rootInActiveWindow ?: continue
                val text = buildString { collectText(root, this) }
                missing = labels.filterNot { text.contains(it) }
            }
            assertTrue("Missing rendered text: $missing", missing.isEmpty())
        } finally {
            device.runOnMainSync { activity.finish() }
        }
    }

    @Test fun headerFoldsAndRestoresWithMotionDisabled() {
        val device = InstrumentationRegistry.getInstrumentation()
        assumeTrue(device.targetContext.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT)
        val activity = device.startActivitySync(
            Intent(device.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val sizes = LinkedBlockingQueue<Int>()
        val state = mutableStateOf(0)
        val profile = AssistantProfile("阿烈 · A very long display name", null, bundledAvatar = true)
        try {
            device.runOnMainSync {
                activity.setContent {
                    SimpleChatTheme(fontScale = 1.3f) {
                        CompositionLocalProvider(LocalMotionEnabled provides false) {
                            Column(Modifier.fillMaxSize()) {
                                ChatTopBar(
                                    profile = profile,
                                    onMenu = {}, onOpenCard = {}, onVoiceChat = {}, onNewChat = {}, onGenerateImage = {},
                                    modifier = Modifier.onSizeChanged { sizes.offer(it.height) },
                                    hasMessages = state.value > 0, readingHistory = state.value == 2,
                                    activity = PortraitActivity.Reading,
                                )
                            }
                        }
                    }
                }
            }
            fun height(mode: Int): Int {
                if (mode != 0) {
                    device.waitForIdleSync()
                    sizes.clear()
                    device.runOnMainSync { state.value = mode }
                }
                return requireNotNull(sizes.poll(8, TimeUnit.SECONDS)) { "No header for mode $mode" }
            }
            val empty = height(0)
            val chatting = height(1)
            val reading = height(2)
            assertTrue(empty > chatting)
            assertTrue(chatting > reading)
            assertEquals(chatting, height(1))
        } finally {
            device.runOnMainSync { activity.finish() }
        }
    }
}
