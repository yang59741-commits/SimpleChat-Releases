package com.simplechat.app.ui.markdown

import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.webkit.WebView
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.layout.LayoutBoundsHolder
import androidx.compose.ui.layout.layoutBounds
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.MainActivity
import com.simplechat.app.R
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test

class MermaidPreviewTest {
    private val instrument = InstrumentationRegistry.getInstrumentation()

    @Test
    fun previewWaitsForScrollingThenReusesPaintedPixelsAtMatchingSizeAndTheme() {
        val code = "graph TD\n A[Start] --> B[Finish ${SystemClock.elapsedRealtime()}]"
        val viewsCreated = AtomicInteger()
        val live = AtomicReference<WebView?>()
        val viewport = LayoutBoundsHolder()
        var offset by mutableStateOf(220.dp)
        var scrolling by mutableStateOf(false)
        var visible by mutableStateOf(true)
        var width by mutableStateOf(240.dp)
        var dark by mutableStateOf(false)
        var fullScreen by mutableStateOf(false)
        val ctx = instrument.targetContext
        val activity = instrument.startActivitySync(
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        fun previews() = MermaidSnapshots.snapshot().filterKeys { it.code == code }
        try {
            instrument.runOnMainSync {
                activity.setContent {
                    MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                        Box {
                            Spacer(Modifier.size(240.dp, 160.dp).layoutBounds(viewport))
                            CompositionLocalProvider(LocalIsListScrolling provides scrolling, LocalDiagramViewport provides viewport) {
                                Column(Modifier.offset(y = offset).width(width)) {
                                    if (visible) MermaidDiagram(code, fullScreen = fullScreen, onWebView = {
                                        live.set(it)
                                        if (it != null) viewsCreated.incrementAndGet()
                                    })
                                }
                            }
                        }
                    }
                }
            }
            instrument.waitForIdleSync()
            SystemClock.sleep(350)
            assertEquals("measured outside reading viewport", 0, viewsCreated.get())

            instrument.runOnMainSync { scrolling = true; offset = 0.dp }
            instrument.waitForIdleSync()
            SystemClock.sleep(350)
            assertEquals("visible while scrolling", 0, viewsCreated.get())

            instrument.runOnMainSync { scrolling = false }
            await("inline snapshot and WebView release") { previews().size == 1 && live.get() == null }
            val snapshot = previews().values.single()
            val bitmap = snapshot.bitmap.asAndroidBitmap()
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            assertTrue("diagram absent from transparent preview", pixels.any { it ushr 24 != 0 })
            assertTrue("transparent background lost", pixels.any { it == 0 })

            instrument.runOnMainSync { visible = false }
            instrument.waitForIdleSync()
            instrument.runOnMainSync { visible = true }
            instrument.waitForIdleSync()
            SystemClock.sleep(350)
            assertEquals(1, viewsCreated.get())

            instrument.runOnMainSync { width = 200.dp }
            await("different viewport snapshot") { previews().size == 2 && live.get() == null }
            instrument.runOnMainSync { dark = true }
            await("dark preview snapshot") { previews().keys.any { it.dark } && live.get() == null }
            assertEquals(3, viewsCreated.get())

            instrument.runOnMainSync { scrolling = true; fullScreen = true }
            await("interactive full-screen SVG") {
                live.get()?.let { js(it, "Boolean(document.querySelector('#c svg'))") == "true" } == true
            }
            val view = requireNotNull(live.get())
            val before = js(view, "document.getElementById('c').style.transform")
            val after = js(view, "diagramZoom(1.25);document.getElementById('c').style.transform")
            assertNotEquals(before, after)
            assertEquals(3, previews().size)
        } finally {
            instrument.runOnMainSync { activity.finish() }
            previews().keys.forEach { MermaidSnapshots.remove(it) }
        }
    }

    @Test
    fun renderedBlockExposesDiagramAsAnAccessibleFullscreenAction() {
        val ctx = instrument.targetContext
        val code = "graph TD\n A[Preview] --> B[Fullscreen]"
        val activity = instrument.startActivitySync(
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        fun find(node: AccessibilityNodeInfo?, matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
            if (node == null || matches(node)) return node
            return (0 until node.childCount).firstNotNullOfOrNull { find(node.getChild(it), matches) }
        }
        val ui = instrument.uiAutomation
        try {
            instrument.runOnMainSync { activity.setContent { MaterialTheme { MermaidBlock(code) } } }
            val label = activity.getString(R.string.mermaid_label)
            val fit = activity.getString(R.string.mermaid_fit)
            await("accessible diagram opens fullscreen") {
                val image = find(ui.rootInActiveWindow) { it.contentDescription?.toString() == label }
                // Android exposes the Compose Image and the enclosing click action as separate nodes.
                val action = generateSequence(image) { it.parent }.firstOrNull { it.isClickable }
                action?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            }
            await("fullscreen controls") {
                find(ui.rootInActiveWindow) { it.text?.toString() == fit } != null
            }
        } finally {
            instrument.runOnMainSync { activity.finish() }
        }
    }

    private fun js(view: WebView, script: String): String {
        val value = AtomicReference<String>()
        val done = CountDownLatch(1)
        instrument.runOnMainSync {
            view.evaluateJavascript(script) { value.set(it); done.countDown() }
        }
        assertTrue("JavaScript callback timed out", done.await(5, TimeUnit.SECONDS))
        return value.get()
    }

    private fun await(description: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 20_000
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return
            SystemClock.sleep(40)
        }
        fail("Timed out waiting for $description")
    }
}
