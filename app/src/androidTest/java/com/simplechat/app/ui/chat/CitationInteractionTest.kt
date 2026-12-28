package com.simplechat.app.ui.chat

import com.simplechat.app.chat.localReferences
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.graphics.RectF
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.MainActivity
import com.simplechat.app.R
import com.simplechat.app.net.LocalReference
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.WebSource
import com.simplechat.app.ui.markdown.ProvideFormulaRendering
import com.simplechat.app.ui.theme.SimpleChatTheme
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CitationInteractionTest {
    private val instrument = InstrumentationRegistry.getInstrumentation()
    private val ui get() = instrument.uiAutomation

    @Test fun bodyBadgesAndSourceSheetDispatchOnlyTheSelectedVerifiedTarget() {
        val activity = instrument.startActivitySync(
            Intent(instrument.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val opened = CopyOnWriteArrayList<String>()
        val selected = CopyOnWriteArrayList<LocalReference>()
        val rawUrl = "https://EXAMPLE.invalid:443/a/../guide"
        val canonical = "https://example.invalid/guide"
        val valid = SourceRef(1, rawUrl, "Valid source fixture", "Site", null, null, null)
        val invalid = valid.copy(index = 2, title = "Invalid source fixture", url = "file:///fixture")
        val memory = LocalReference("memory", "intended", "Chosen entry", "Fixture", alias = "M2")
        val other = memory.copy(id = "other", title = "Other entry", alias = "M1")
        val body = "[M2] Memory fixture\n\n[1] Web fixture"
        val model = UiMessage("fixture", MessageRole.ASSISTANT, body, timeline = listOf(
            ReplyBlock.SearchResult("search", "web_search", listOf(WebSource(rawUrl, valid.title, "Site"))),
            ReplyBlock.Text(body, localReferences = listOf(other, memory)),
        ))
        val showSheet = mutableStateOf(false)
        val handler = object : UriHandler {
            override fun openUri(uri: String) { opened.add(uri) }
        }
        val externalViews = instrument.addMonitor(IntentFilter(Intent.ACTION_VIEW).apply {
            addDataScheme("https")
            addDataScheme("file")
        }, null, true)
        try {
            instrument.runOnMainSync {
                activity.setContent {
                    SimpleChatTheme {
                        CompositionLocalProvider(LocalUriHandler provides handler) {
                            ProvideFormulaRendering {
                                if (showSheet.value) SourceSheet(listOf(valid, invalid), onDismiss = {})
                                else Column(Modifier.statusBarsPadding()) {
                                    AssistantBlock(model, onOpenReference = { selected.add(it) })
                                }
                            }
                        }
                    }
                }
            }
            tapText("Memory fixture", "M1")
            await("the renumbered memory badge opens M2's original entry") { selected.toList() == listOf(memory) }
            assertTrue(opened.isEmpty())
            tapText("Web fixture", "1")
            await("web badge previews the selected source") {
                val root = ui.rootInActiveWindow
                findText(root, activity.getString(R.string.search_results)) != null && findText(root, valid.title) != null
            }
            assertTrue("Preview must wait for a second tap", opened.isEmpty())
            tapText(valid.title, valid.title)
            await("preview row opens the canonical URL") { opened.toList() == listOf(canonical) }

            instrument.runOnMainSync { showSheet.value = true }
            tapText(invalid.title, invalid.title)
            tapText(valid.title, valid.title)
            await("only the valid source row opens a second URL") { opened.size >= 2 }
            assertEquals(listOf(canonical, canonical), opened.toList())
            assertEquals(listOf(memory), selected.toList())
            assertEquals("No external activity should be launched", 0, externalViews.hits)
        } finally {
            instrument.removeMonitor(externalViews)
            instrument.runOnMainSync { activity.finish() }
        }
    }

    private fun tapText(label: String, target: String) {
        var found: AccessibilityNodeInfo? = null
        await("rendered $label") {
            found = findText(ui.rootInActiveWindow, label)
            found != null
        }
        ui.waitForIdle(140, 2_000)
        val node = findText(ui.rootInActiveWindow, label) ?: checkNotNull(found)
        val value = node.text.toString()
        val anchor = value.indexOf(label)
        val index = if (target == label) anchor else value.lastIndexOf(target, anchor)
        assertTrue("Badge $target missing from '$value'", index >= 0)
        val locations = AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY
        val args = Bundle().apply {
            putInt(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_START_INDEX, index)
            putInt(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_LENGTH, 1)
        }
        node.refreshWithExtraData(locations, args)
        @Suppress("DEPRECATION")
        val glyph = node.extras.getParcelableArray(locations)?.firstOrNull() as? RectF
        val bounds = Rect().also(node::getBoundsInScreen)
        val x: Float
        val y: Float
        if (glyph != null && !glyph.isEmpty) {
            x = glyph.centerX()
            y = glyph.centerY()
        } else if (target == label) {
            x = bounds.exactCenterX()
            y = bounds.exactCenterY()
        } else {
            // Each fixture paragraph puts its link at the leading edge of a single line.
            assertEquals("Expected an independent paragraph for $label", 1, value.lines().size)
            x = bounds.left + 6 * instrument.targetContext.resources.displayMetrics.density
            y = bounds.exactCenterY()
        }
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try { assertTrue(ui.injectInputEvent(event, true)) } finally { event.recycle() }
        }
        instrument.waitForIdleSync()
    }

    private fun findText(node: AccessibilityNodeInfo?, label: String): AccessibilityNodeInfo? {
        if (node == null) return null
        for (index in 0 until node.childCount) {
            findText(node.getChild(index), label)?.let { return it }
        }
        return node.takeIf { it.text?.contains(label) == true }
    }

    private fun await(label: String, condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 8_000
        while (SystemClock.uptimeMillis() < end) {
            if (condition()) return
            SystemClock.sleep(40)
        }
        assertTrue(label, condition())
    }
}
