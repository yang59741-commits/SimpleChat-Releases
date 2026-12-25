@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.simplechat.app.memory

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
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
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryFocusNavigationTest {
    private val instrument = InstrumentationRegistry.getInstrumentation()

    @Test
    fun focusingAnUnpinnedMemoryClearsThePinnedFilterAndExpandsTheTarget() {
        checkFocusFromPinned(listView = true)
    }

    @Test
    fun focusingAnUncategorizedMemorySwitchesFromPinnedToDailyAndExpandsTheTarget() {
        checkFocusFromPinned(listView = false)
    }

    @Test
    fun searchHidesBrainActionsAndKeepsQueryWhenSwitchingViews() {
        val activity = instrument.startActivitySync(
            Intent(instrument.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val container = (activity.application as App).container
        val store = container.memoryStore
        val target = MemoryEntry(content = "Apricot fixture")
        val other = MemoryEntry(content = "Pear fixture")
        val search = activity.getString(R.string.memory_leaf_search_cd)
        val close = activity.getString(R.string.memory_search_close)
        val tidy = activity.getString(R.string.memory_consolidate)
        val actions = activity.getString(R.string.memory_actions)
        val query = "Apricot"
        try {
            runBlocking { store.restore { it.copy(entries = it.entries + target + other) to Unit } }
            instrument.runOnMainSync {
                activity.setContent {
                    SimpleChatTheme { MemoryScreen(modifier = Modifier.statusBarsPadding()) }
                }
            }
            await("both action leaves") { label(search) != null && label(tidy) != null }
            click(search)
            await("focused search without underlying actions") {
                label(close) != null && label(tidy) == null && find { it.isEditable && it.isFocused } != null
            }
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, query)
            }
            assertTrue(find { it.isEditable }!!.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
            fun hasResult() = find { it.isEditable && it.text?.toString() == query } != null &&
                label(target.content) != null && label(other.content) == null
            await("filtered brain results") { hasResult() }
            click(activity.getString(R.string.memory_seg_zine, container.zineStore.read().issues.size))
            await("weekly shelf without the search field") {
                label(activity.getString(R.string.zine_settings_title)) != null &&
                    find { it.isEditable && it.text?.toString() == query } == null
            }
            val memoryCount = runBlocking {
                val active = store.read().entries
                val activeIds = active.mapTo(mutableSetOf()) { it.id }
                active.size + container.memoryWarehouseStore.readDeduplicated(activeIds).totalEntryCount
            }
            click(activity.getString(R.string.memory_seg_library, memoryCount))
            await("return from weekly shelf with query but no keyboard focus") {
                label(close) != null && hasResult() && find { it.isEditable && it.isFocused } == null
            }
            click(actions)
            click(activity.getString(R.string.memory_view_list))
            await("filtered list") { label(activity.getString(R.string.memory_category_filter)) != null && hasResult() }
            click(actions)
            click(activity.getString(R.string.memory_view_brain))
            await("return to filtered brain results") { label(close) != null && hasResult() }
            click(close)
            await("back to the puzzle") { label(search) != null && label(tidy) != null && label(close) == null }
        } finally {
            instrument.runOnMainSync { activity.finish() }
            runBlocking {
                store.restore { state ->
                    state.copy(entries = state.entries.filterNot { it.id == target.id || it.id == other.id }) to Unit
                }
            }
        }
    }

    @Test
    fun timelineKeepsThreeOrderedNodesAndNeverRestoresOnTheFirstTap() {
        val activity = instrument.startActivitySync(
            Intent(instrument.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val steps = (4 downTo 1).map { n ->
            MemoryUndoSnapshot(
                id = "step-$n", createdAt = n * 60_000L, kind = MemoryUndoSnapshot.KIND_DELETE,
                summary = "event-$n", entriesBefore = emptyList(),
            )
        }
        val restored = AtomicReference<String?>()
        var root: RootForTest? = null
        try {
            instrument.runOnMainSync {
                activity.setContent {
                    root = LocalView.current as RootForTest
                    SimpleChatTheme {
                        MemoryHistoryTimeline(steps, enabled = true, onUndo = { restored.set(it.id) },
                            modifier = Modifier.statusBarsPadding())
                    }
                }
            }
            fun node(n: Int) = root?.semanticsOwner?.rootSemanticsNode?.findNode {
                it.config.getOrNull(SemanticsProperties.ContentDescription)?.any { desc -> desc.contains("event-$n") } == true ||
                    it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text.contains("event-$n") } == true
            }
            await("three visible events") {
                var ready = false
                instrument.runOnMainSync {
                    ready = (2..4).all { node(it)?.boundsInWindow?.isEmpty == false }
                }
                ready
            }
            instrument.runOnMainSync {
                assertNull(node(1))
                val bounds = (2..4).map { node(it)!!.boundsInWindow }
                val centers = bounds.map { it.center.x }
                assertTrue(centers.zipWithNext().all { (a, b) -> a < b })
                val (left, middle, right) = bounds
                assertTrue("Middle leaf must sit above outer leaves", middle.bottom <= minOf(left.top, right.top))
                assertTrue("Lower leaves must not overlap", left.right <= right.left)
                assertTrue(node(4)!!.config[SemanticsActions.OnClick].action!!.invoke())
            }
            val single = activity.getString(R.string.memory_timeline_confirm_one)
            await("confirm latest event") { label(single) != null }
            assertNull(restored.get())
            click(activity.getString(R.string.action_cancel))
            await("dismiss confirmation") { label(single) == null }
            assertNull(restored.get())
            instrument.runOnMainSync {
                assertTrue(node(3)!!.config[SemanticsActions.OnClick].action!!.invoke())
            }
            await("confirm two events") { label(activity.getString(R.string.memory_timeline_confirm, 2)) != null }
            assertNull(restored.get())
            click(activity.getString(R.string.action_ok))
            await("restore the selected event") { restored.get() == "step-3" }
        } finally {
            instrument.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun historyIsVisibleBeforeScrollingToTheWarehouse() {
        val activity = instrument.startActivitySync(
            Intent(instrument.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val step = MemoryUndoSnapshot(summary = "sample-history", entriesBefore = emptyList())
        val warehouse = activity.getString(MemoryZone.WAREHOUSE.sheetTitleRes)
        var root: RootForTest? = null
        var selected: MemoryZone? = null
        fun node(label: String) = root?.semanticsOwner?.rootSemanticsNode?.findNode {
            it.config.getOrNull(SemanticsProperties.ContentDescription)?.any { text -> text.contains(label) } == true
        }
        try {
            instrument.runOnMainSync {
                activity.setContent {
                    root = LocalView.current as RootForTest
                    SimpleChatTheme {
                        MemoryBrainMap(
                            entries = emptyList(), warehouseState = MemoryWarehouseState(),
                            selectedZone = null, sheetExpanded = false, staleGoalCount = 0,
                            compressingWarehouse = false, capacityMessage = null,
                            history = listOf(step), canUndo = true, onUndo = {},
                            canConsolidate = false, consolidating = false, onConsolidate = {},
                            scrollState = rememberScrollState(), onSelectZone = { selected = it },
                            onClearSelection = {}, modifier = Modifier.statusBarsPadding(),
                        )
                    }
                }
            }
            await("visible history leaf") {
                var visible = false
                instrument.runOnMainSync { visible = node(step.summary)?.boundsInWindow?.isEmpty == false }
                visible
            }
            instrument.runOnMainSync {
                assertTrue("The warehouse must start below the viewport", node(warehouse)!!.boundsInWindow.isEmpty)
                val scroller = root!!.semanticsOwner.rootSemanticsNode.findNode {
                    it.config.getOrNull(SemanticsActions.ScrollBy) != null
                }!!
                assertTrue(scroller.config[SemanticsActions.ScrollBy].action!!.invoke(0f, scroller.boundsInWindow.height))
            }
            await("warehouse after scrolling") {
                var visible = false
                instrument.runOnMainSync { visible = node(warehouse)?.boundsInWindow?.isEmpty == false }
                visible
            }
            instrument.runOnMainSync {
                assertTrue(node(warehouse)!!.config[SemanticsActions.OnClick].action!!.invoke())
                assertTrue(selected == MemoryZone.WAREHOUSE)
            }
        } finally {
            instrument.runOnMainSync { activity.finish() }
        }
    }

    private fun checkFocusFromPinned(listView: Boolean) {
        val activity = instrument.startActivitySync(
            Intent(instrument.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val store = (activity.application as App).container.memoryStore
        val pinned = MemoryEntry(content = "Pinned navigation fixture", category = "goal", pinned = true)
        val target = MemoryEntry(content = (1..6).joinToString("\n") { "Memory focus line $it" })
        val focus = mutableStateOf<String?>(null)
        val consumed = CountDownLatch(1)
        var composeRoot: RootForTest? = null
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
            fun clickMemoryControl(label: String) {
                // Use merged semantics so the transient status banner cannot intercept a tap.
                await("clickable $label") {
                    var clicked = false
                    instrument.runOnMainSync {
                        val node = composeRoot?.semanticsOwner?.rootSemanticsNode?.findNode {
                            it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true ||
                                it.config.getOrNull(SemanticsProperties.Text)?.any { span -> span.text == label } == true
                        }
                        clicked = node?.config?.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true
                    }
                    clicked
                }
            }
            if (listView) {
                clickMemoryControl(activity.getString(R.string.memory_actions))
                click(activity.getString(R.string.memory_view_list))
                await("memory filter") {
                    if (label(filter) != null) return@await true
                    find { it.isScrollable }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                    false
                }
                click(filter)
                // "Pinned" is also the red pin icon's description in the underlying list.
                // Wait for the popup and click its text, never the memory row behind it.
                val manual = activity.getString(R.string.memory_filter_manual)
                await("pinned filter menu item") {
                    if (label(manual) == null) return@await false
                    val item = find { it.text?.toString() == pinnedLabel }
                    generateSequence(item) { it.parent }.firstOrNull { it.isClickable && it.isEnabled }
                        ?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
                }
            } else {
                clickMemoryControl(activity.getString(R.string.memory_zone_short_pinned))
            }
            await("only the pinned memory") {
                (!listView || label(filter) != null) && label(pinnedLabel) != null && label(pinned.content) != null &&
                    label(target.content) == null
            }
            if (!listView) {
                val zones = MemoryZone.entries.map { activity.getString(it.shortLabelRes) }
                var duplicateStrip: SemanticsNode? = null
                instrument.runOnMainSync {
                    duplicateStrip = composeRoot?.semanticsOwner?.unmergedRootSemanticsNode?.findNode { row ->
                        row.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange) != null &&
                            zones.any { row.findText(it) != null }
                    }
                }
                assertNull("The drawer should not repeat the brain zones", duplicateStrip)
            }
            instrument.runOnMainSync { focus.value = target.id }
            assertTrue("Focus request was never consumed", consumed.await(8, TimeUnit.SECONDS))
            if (!listView) {
                await("daily drawer") {
                    label(activity.getString(R.string.memory_category_daily)) != null && label(pinned.content) == null
                }
            }

            // A failed lookup also clears the filter, so visibility alone could pass for the wrong reason.
            await("visible, expanded memory body") {
                var expanded = false
                instrument.runOnMainSync {
                    val body = composeRoot?.semanticsOwner?.unmergedRootSemanticsNode?.findText(target.content)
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

    private fun SemanticsNode.findText(text: String) = findNode { node ->
        node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true
    }

    private fun SemanticsNode.findNode(matches: (SemanticsNode) -> Boolean): SemanticsNode? {
        if (matches(this)) return this
        return children.firstNotNullOfOrNull { it.findNode(matches) }
    }

    private fun find(matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        fun visit(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.isVisibleToUser && matches(node)) return node
            return (0 until node.childCount).firstNotNullOfOrNull { visit(node.getChild(it)) }
        }
        // 抽屉切换分区会复用同一标题节点，读取新标题和列表前刷新无障碍缓存。
        val automation = instrument.uiAutomation
        if (Build.VERSION.SDK_INT >= 34) automation.clearCache()
        return visit(automation.rootInActiveWindow)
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
