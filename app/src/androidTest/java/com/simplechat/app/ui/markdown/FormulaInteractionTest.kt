package com.simplechat.app.ui.markdown

import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.MainActivity
import com.simplechat.app.ui.chat.HorizontalScrollRegions
import com.simplechat.app.ui.chat.MessageIndexDragState
import com.simplechat.app.ui.chat.messageIndexDrag
import com.simplechat.app.ui.chat.rememberMessageIndexDragState
import com.simplechat.app.ui.theme.AccentColor
import com.simplechat.app.ui.theme.SimpleChatTheme
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FormulaInteractionTest {
    private val instrument = InstrumentationRegistry.getInstrumentation()
    private lateinit var activity: MainActivity
    private val frame = AtomicReference<Rect>()
    private val longTex = "\\textcolor{blue}{AA}+" + "x+".repeat(30) + "\\textcolor{red}{ZZZZ}"

    @Before fun launch() {
        activity = instrument.startActivitySync(
            Intent(instrument.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
    }

    @After fun finish() = instrument.runOnMainSync { activity.finish() }

    private fun render(content: @Composable () -> Unit) = instrument.runOnMainSync {
        activity.setContent {
            // The default boxed-answer ink (#A34723) also matches the red endpoint detector.
            SimpleChatTheme(accent = AccentColor.MOSS) {
                ProvideFormulaRendering { Column(Modifier.statusBarsPadding()) { content() } }
            }
        }
    }

    @Test fun overflowingFormulasReachTheirEndInBlocksParagraphsAndTableCells() {
        var markdown by mutableStateOf("")
        render {
            Box(Modifier.width(240.dp).onGloballyPositioned { frame.set(it.boundsInWindow()) }) {
                key(markdown) { MarkdownWithMath(markdown, Modifier.fillMaxWidth()) }
            }
        }
        val cases = mapOf(
            "block" to "\\[$longTex\\]",
            "paragraph" to "A \\($longTex\\) B",
            "highlighted answer" to "答案是\\(\\boxed{$longTex}\\)。",
            "table cell" to "| Head |\n| --- |\n| \\($longTex\\) |",
        )
        for ((name, source) in cases) {
            instrument.runOnMainSync { markdown = source }
            swipeToEnd(name)
        }
    }

    @Test fun bareFormulasInTableWithoutOuterPipesKeepTheirRowsAndColumns() {
        val markdown = "Name | Term\n--- | ---\nFirst | x²\nNext | y²"
        render { MarkdownWithMath(markdown, Modifier.fillMaxWidth()) }

        val labels = setOf("Name", "Term", "First", "Next")
        val cells = mutableMapOf<String, android.graphics.Rect>()
        fun collect(node: AccessibilityNodeInfo?) {
            if (node == null) return
            val text = node.text?.toString()?.trim()
            if (text != null && text in labels) {
                val bounds = android.graphics.Rect().also(node::getBoundsInScreen)
                if (!bounds.isEmpty) cells[text] = bounds
            }
            for (index in 0 until node.childCount) collect(node.getChild(index))
        }
        await("Markdown table exposes two separate headers and two body rows") {
            cells.clear()
            collect(instrument.uiAutomation.rootInActiveWindow)
            cells.keys == labels
        }
        val name = cells.getValue("Name")
        val term = cells.getValue("Term")
        val first = cells.getValue("First")
        val next = cells.getValue("Next")
        assertTrue("headers occupy separate columns: $cells", name.right <= term.left)
        assertTrue("headers share a row: $cells", name.centerY() in term.top until term.bottom)
        assertTrue("both body rows are below the headers: $cells", first.top >= name.bottom && next.top >= first.bottom)
        assertTrue("body labels are in the first column: $cells", first.right <= term.left && next.right <= term.left)
    }

    @Test fun plainTextAndFittingBlockFormulaBothOpenTheMessageIndex() {
        val plain = AtomicReference<Rect>()
        val index = AtomicReference<MessageIndexDragState>()
        render {
            val state = rememberMessageIndexDragState()
            SideEffect { state.panelWidthPx = 280f; index.set(state) }
            Column(Modifier.fillMaxWidth().messageIndexDrag(state)) {
                Text("Plain text", Modifier.fillMaxWidth().height(48.dp).onGloballyPositioned { plain.set(it.boundsInWindow()) })
                DisplayFormula("\\textcolor{blue}{x+1}", Modifier.fillMaxWidth().onGloballyPositioned { frame.set(it.boundsInWindow()) })
            }
        }
        await("short formula is drawn") { marker(blue = true) != null }
        for ((label, bounds) in listOf("plain text" to plain.get(), "short formula" to frame.get())) {
            instrument.runOnMainSync { index.get().collapse() }
            await("index closed before dragging $label") { index.get().revealed == 0f }
            swipe(bounds, bounds.center.y)
            await("a drag starting on $label opens the index") { index.get().isOpen }
        }
    }

    @Test fun restoredBlockKeepsItsReadingPositionAcrossColdMeasurementAndResetsForNewTex() {
        val activeRenderer = AtomicReference<FormulaRenderer>()
        var replacement by mutableStateOf<FormulaRenderer?>(null)
        var visible by mutableStateOf(true)
        var tex by mutableStateOf(longTex)
        render {
            val original = requireNotNull(LocalFormulaRenderer.current)
            SideEffect { activeRenderer.set(original) }
            val saved = rememberSaveableStateHolder()
            if (visible) saved.SaveableStateProvider("message") {
                CompositionLocalProvider(LocalFormulaRenderer provides (replacement ?: original)) {
                    DisplayFormula(tex, Modifier.width(240.dp).onGloballyPositioned { frame.set(it.boundsInWindow()) })
                }
            }
        }
        swipeToEnd("original block")
        val next = longTex.replace("x+", "y+")
        val original = activeRenderer.get()
        runBlocking { original.prepare(longTex, true); original.prepare(next, true) }

        val stopped = Mutex(locked = true)
        try {
            instrument.runOnMainSync { visible = false }
            await("formula leaves composition") { marker(blue = false) == null }
            instrument.runOnMainSync {
                frame.set(null)
                replacement = FormulaRenderer(stopped) { source, display -> requireNotNull(original.cached(source, display)).inline }
                visible = true
            }
            await("cold placeholder receives layout before measurement completes") { frame.get() != null }
        } finally {
            stopped.unlock()
        }
        await("restored formula keeps its red endpoint visible") { marker(blue = false) != null }
        instrument.runOnMainSync { tex = next }
        await("a different formula shows its blue beginning") { marker(blue = true) != null }
        assertFalse("new formula incorrectly retained the old endpoint", marker(blue = false) != null)
    }

    private fun swipeToEnd(label: String) {
        await("$label shows its blue beginning") { marker(blue = true) != null }
        assertFalse("$label already shows its red endpoint before a drag", marker(blue = false) != null)
        val start = requireNotNull(marker(blue = true))
        // A table and its formula can both scroll. Target the innermost viewport enclosing the ink.
        val viewport = AtomicReference<Rect>()
        instrument.runOnMainSync {
            viewport.set(HorizontalScrollRegions.filter { it.contains(start) }
                .minByOrNull { it.bounds.width * it.bounds.height }?.bounds ?: frame.get())
        }
        repeat(14) {
            swipe(viewport.get(), start.y)
            instrument.waitForIdleSync()
            if (marker(blue = false) != null) return
        }
        throw AssertionError("red endpoint of $label stayed outside the viewport after dragging")
    }

    private fun swipe(bounds: Rect, y: Float) {
        // Dispatch to this activity's window so Android's system Back gesture cannot take the drag.
        val start = SystemClock.uptimeMillis()
        for (step in 0..12) {
            if (step > 0) SystemClock.sleep(16)
            instrument.runOnMainSync {
                val action = when (step) {
                    0 -> MotionEvent.ACTION_DOWN
                    12 -> MotionEvent.ACTION_UP
                    else -> MotionEvent.ACTION_MOVE
                }
                val x = bounds.left + bounds.width * (0.85f - 0.7f * step / 12)
                val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x, y, 0)
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                activity.window.decorView.dispatchTouchEvent(event)
                event.recycle()
            }
        }
    }

    private fun marker(blue: Boolean): Offset? {
        val bounds = frame.get() ?: return null
        val capture = instrument.uiAutomation.takeScreenshot() ?: return null
        val image = if (capture.config == Bitmap.Config.HARDWARE) capture.copy(Bitmap.Config.ARGB_8888, false) else capture
        try {
            val left = bounds.left.roundToInt().coerceIn(0, image.width)
            val top = bounds.top.roundToInt().coerceIn(0, image.height)
            val width = bounds.right.roundToInt().coerceIn(left, image.width) - left
            val height = bounds.bottom.roundToInt().coerceIn(top, image.height) - top
            if (width == 0 || height == 0) return null
            val pixels = IntArray(width * height)
            image.getPixels(pixels, 0, width, left, top, width, height)
            val index = pixels.indexOfFirst { rgb ->
                val red = rgb ushr 16 and 255
                val green = rgb ushr 8 and 255
                val b = rgb and 255
                green < 80 && if (blue) b > 160 && red < 80 else red > 160 && b < 80
            }
            return if (index < 0) null else Offset((left + index % width).toFloat(), (top + index / width).toFloat())
        } finally {
            if (image !== capture) image.recycle()
            capture.recycle()
        }
    }

    private fun await(description: String, ready: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) {
            instrument.waitForIdleSync()
            if (ready()) return
            SystemClock.sleep(40)
        }
        throw AssertionError(description)
    }
}
