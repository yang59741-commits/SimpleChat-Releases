@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.simplechat.app.memory

import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.App
import com.simplechat.app.MainActivity
import com.simplechat.app.R
import com.simplechat.app.ui.theme.SimpleChatTheme
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryFocusNavigationTest {
    private val instrument = InstrumentationRegistry.getInstrumentation()

    @Test
    fun focusingAnUnpinnedMemoryClearsThePinnedFilterAndExpandsTheTarget() {
        val activity = instrument.startActivitySync(
            Intent(instrument.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val store = (activity.application as App).container.memoryStore
        val pinned = MemoryEntry(content = "Pinned navigation fixture", pinned = true)
        val target = MemoryEntry(content = (1..6).joinToString("\n") { "Memory focus line $it" })
        val focus = mutableStateOf<String?>(null)
        val consumed = CountDownLatch(1)
        lateinit var composeRoot: RootForTest
        try {
            runBlocking {
                store.restore { it.copy(entries = it.entries + pinned + target) to Unit }
            }
            instrument.runOnMainSync {
                activity.setContent {
                    composeRoot = LocalView.current as RootForTest
                    SimpleChatTheme {
                        MemoryScreen(
                            modifier = Modifier.statusBarsPadding(),
                            focusMemoryId = focus.value,
                            onFocusMemoryConsumed = {
                                focus.value = null
                                consumed.countDown()
                            },
                        )
                    }
                }
            }
            val filter = activity.getString(R.string.memory_category_filter)
            val pinnedLabel = activity.getString(R.string.memory_category_pinned)
            await("memory filter") {
                if (label(filter) != null) return@await true
                find { it.isScrollable }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                false
            }
            click(filter)
            click(pinnedLabel)
            await("only the pinned memory") {
                label(filter) != null && label(pinnedLabel) != null && label(pinned.content) != null &&
                    label(target.content) == null
            }
            instrument.runOnMainSync { focus.value = target.id }
            assertTrue("Focus request was never consumed", consumed.await(8, TimeUnit.SECONDS))

            // A failed lookup also clears the filter, so visibility alone could pass for the wrong reason.
            await("visible, expanded memory body") {
                var expanded = false
                instrument.runOnMainSync {
                    val body = composeRoot.semanticsOwner.unmergedRootSemanticsNode.findText(target.content)
                    if (body != null && !body.boundsInWindow.isEmpty) {
                        val layouts = mutableListOf<TextLayoutResult>()
                        body.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
                        expanded = layouts.any { it.lineCount > 3 }
                    }
                }
                expanded
            }
            assertNull(label(activity.getString(R.string.zine_memory_not_found)))
        } finally {
            instrument.runOnMainSync { activity.finish() }
            runBlocking {
                store.restore { state ->
                    state.copy(entries = state.entries.filterNot { it.id == pinned.id || it.id == target.id }) to Unit
                }
            }
        }
    }

    private fun SemanticsNode.findText(text: String): SemanticsNode? {
        if (config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true) return this
        return children.firstNotNullOfOrNull { it.findText(text) }
    }

    private fun find(matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        fun visit(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.isVisibleToUser && matches(node)) return node
            return (0 until node.childCount).firstNotNullOfOrNull { visit(node.getChild(it)) }
        }
        return visit(instrument.uiAutomation.rootInActiveWindow)
    }

    private fun label(text: String) = find { it.text?.toString() == text || it.contentDescription?.toString() == text }

    private fun click(text: String) {
        await("clickable $text") {
            generateSequence(label(text)) { it.parent }.firstOrNull { it.isClickable }
                ?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        }
    }

    private fun await(description: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 8_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return
            SystemClock.sleep(50)
        }
        throw AssertionError("Timed out waiting for $description")
    }
}
