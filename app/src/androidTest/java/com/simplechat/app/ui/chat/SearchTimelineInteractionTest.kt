@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.simplechat.app.ui.chat

import android.content.Intent
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.MainActivity
import com.simplechat.app.ui.theme.SimpleChatTheme
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchTimelineInteractionTest {
    private val instrument = InstrumentationRegistry.getInstrumentation()

    @Test fun horizontalRowsExposeLatePatternsAndDispatchTheSelectedPage() {
        withRows { _, _, _, showPages, opened ->
            scrollToText("Search term 8")
            showPages()
            var target: AccessibilityNodeInfo? = scrollToText("Reading page 8")
            while (target != null && !target.isClickable) target = target.parent
            assertTrue("page 8 must be clickable", target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true)
            instrument.waitForIdleSync()
            assertEquals("https://example.invalid/page/8", opened.get())
        }
    }

    @Test fun dragsBothRowsAndTapsPageEightWithTheMessageIndexEnabled() {
        withRows { activity, root, index, showPages, opened ->
            dragToEighth(activity, root, index, "Search term")
            showPages()
            val point = dragToEighth(activity, root, index, "Reading page")
            val down = SystemClock.uptimeMillis()
            sendTouch(activity, down, MotionEvent.ACTION_DOWN, point)
            sendTouch(activity, down, MotionEvent.ACTION_UP, point)
            instrument.waitForIdleSync()
            assertEquals("https://example.invalid/page/8", opened.get())
        }
    }

    private fun withRows(
        check: (MainActivity, RootForTest, MessageIndexDragState, () -> Unit, AtomicReference<String>) -> Unit,
    ) {
        val activity = instrument.startActivitySync(
            Intent(instrument.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val patterns = (1..9).map { PatternRef("Search term $it", failed = false) }
        val pages = (1..9).map { PageRef("https://example.invalid/page/$it", "Reading page $it", failed = false) }
        val step = mutableStateOf<TimelineStep>(TimelineStep.Find("find", patterns))
        val opened = AtomicReference<String>()
        lateinit var root: RootForTest
        lateinit var index: MessageIndexDragState
        val mounted = CountDownLatch(1)
        val handler = object : UriHandler {
            override fun openUri(uri: String) { opened.set(uri) }
        }
        try {
            instrument.runOnMainSync {
                activity.setContent {
                    SimpleChatTheme {
                        val composeRoot = LocalView.current as RootForTest
                        val dragState = rememberMessageIndexDragState()
                        SideEffect {
                            root = composeRoot
                            index = dragState
                            mounted.countDown()
                        }
                        CompositionLocalProvider(LocalUriHandler provides handler) {
                            Column(
                                Modifier.statusBarsPadding().width(280.dp)
                                    .onSizeChanged { dragState.panelWidthPx = it.width * 0.36f }
                                    .messageIndexDrag(dragState),
                            ) {
                                TimelinePanel(
                                    state = TimelineStepsState(listOf(step.value), hasAnswer = false),
                                    streaming = true, expanded = true, onToggleExpand = {}, onOpenSources = {},
                                )
                            }
                        }
                    }
                }
            }
            assertTrue("Timeline did not mount", mounted.await(5, TimeUnit.SECONDS))
            instrument.waitForIdleSync()
            check(activity, root, index, {
                instrument.runOnMainSync { step.value = TimelineStep.ReadLink("read", pages) }
            }, opened)
        } finally {
            instrument.runOnMainSync { activity.finish() }
        }
    }

    private data class VisibleLabel(val bounds: Rect, val fullyVisible: Boolean)
    private data class RowFrame(val bounds: Rect, val labels: Map<String, VisibleLabel>)

    @Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")
    private fun rowFrame(root: RootForTest, prefix: String): RowFrame? {
        var result: RowFrame? = null
        instrument.runOnMainSync {
            fun findRow(node: SemanticsNode) {
                if (node.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange) != null) {
                    val bounds = node.boundsInWindow
                    val labels = mutableMapOf<String, VisibleLabel>()
                    fun readLabels(child: SemanticsNode) {
                        val area = child.boundsInWindow.intersect(bounds)
                        if (child.layoutInfo.isPlaced && !child.isTransparent && !area.isEmpty) {
                            child.config.getOrNull(SemanticsProperties.Text)?.forEach {
                                if (it.text.startsWith("$prefix ")) {
                                    val size = child.size
                                    labels[it.text] = VisibleLabel(
                                        area, area.width >= size.width - 1 && area.height >= size.height - 1,
                                    )
                                }
                            }
                        }
                        child.children.forEach(::readLabels)
                    }
                    readLabels(node)
                    if (labels.isNotEmpty()) result = RowFrame(bounds, labels)
                } else {
                    node.children.forEach(::findRow)
                }
            }
            findRow(root.semanticsOwner.unmergedRootSemanticsNode)
        }
        return result
    }

    private fun dragToEighth(
        activity: MainActivity, root: RootForTest, index: MessageIndexDragState, prefix: String,
    ): Offset {
        val deadline = SystemClock.uptimeMillis() + 5_000
        var first = rowFrame(root, prefix)
        while (first == null && SystemClock.uptimeMillis() < deadline) {
            SystemClock.sleep(16)
            first = rowFrame(root, prefix)
        }
        val start = requireNotNull(first) { "$prefix row never appeared" }
        val target = "$prefix 8"
        assertTrue("Initial $prefix visibility: ${start.labels.keys}", "$prefix 1" in start.labels && target !in start.labels)
        val bounds = start.bounds
        var latest = start
        repeat(12) {
            val visible = latest.labels[target]
            val delta = when {
                visible != null -> (bounds.center.x - visible.bounds.center.x).coerceIn(-bounds.width * 0.45f, bounds.width * 0.45f)
                latest.labels.keys.all { it.substringAfterLast(' ').toInt() > 8 } -> bounds.width * 0.45f
                else -> -bounds.width * 0.45f
            }
            val startX = bounds.center.x - delta / 2
            val down = SystemClock.uptimeMillis()
            for (step in 0..12) {
                val point = Offset(startX + delta * step / 12, bounds.center.y)
                sendTouch(activity, down, if (step == 0) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_MOVE, point)
                SystemClock.sleep(16)
            }
            // Pause before releasing so the tap below targets a stationary chip.
            SystemClock.sleep(100)
            sendTouch(activity, down, MotionEvent.ACTION_UP, Offset(startX + delta, bounds.center.y))
            instrument.waitForIdleSync()
            instrument.runOnMainSync {
                assertTrue("Index stole drag in $prefix", index.panelWidthPx > 0f && index.revealed == 0f && !index.isOpen)
            }
            latest = requireNotNull(rowFrame(root, prefix))
            latest.labels[target]?.takeIf { it.fullyVisible }?.let { return it.bounds.center }
        }
        throw AssertionError("$target stayed offscreen in $bounds; last visible labels: ${latest.labels}")
    }

    private fun sendTouch(activity: MainActivity, down: Long, action: Int, point: Offset) {
        instrument.runOnMainSync {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, point.x, point.y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try { activity.window.decorView.dispatchTouchEvent(event) } finally { event.recycle() }
        }
    }

    private fun scrollToText(label: String): AccessibilityNodeInfo {
        val prefix = label.substringBeforeLast(' ') + " "
        val deadline = SystemClock.uptimeMillis() + 8_000
        var lastPage: Set<String> = emptySet()
        var lastScrolledPage: Set<String> = emptySet()
        var pageChangedAt = SystemClock.uptimeMillis()
        while (SystemClock.uptimeMillis() < deadline) {
            val root = instrument.uiAutomation.rootInActiveWindow
            var row = find(root) { it.isVisibleToUser && it.text?.startsWith(prefix) == true }
            while (row != null && !row.isScrollable) row = row.parent
            if (row != null) {
                val visible = mutableSetOf<String>()
                find(row) { node ->
                    val text = node.text?.toString()
                    if (node.isVisibleToUser && text != null && text.startsWith(prefix)) visible.add(text)
                    node.isVisibleToUser && text == label
                }?.let { return it }
                val now = SystemClock.uptimeMillis()
                if (visible != lastPage) {
                    lastPage = visible
                    pageChangedAt = now
                }
                // One action per settled, newly visible page. Accessibility caches can lag layout.
                if (visible.isNotEmpty() && visible != lastScrolledPage && now - pageChangedAt >= 150) {
                    assertTrue("Forward scroll rejected on $visible while looking for $label",
                        row.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD))
                    lastScrolledPage = visible
                }
            }
            SystemClock.sleep(24)
        }
        throw AssertionError("Unable to scroll to $label; visible labels: $lastPage; last scrolled page: $lastScrolledPage")
    }

    private fun find(node: AccessibilityNodeInfo?, matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (node == null || matches(node)) return node
        for (index in 0 until node.childCount) {
            find(node.getChild(index), matches)?.let { return it }
        }
        return null
    }
}
