package com.simplechat.app.ui.markdown

import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.hrm.latex.renderer.Latex
import com.hrm.latex.renderer.model.LatexConfig
import com.hrm.latex.renderer.model.LatexTheme
import com.simplechat.app.MainActivity
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class FormulaRenderingTest {
    @Test
    fun warmedInlineContentIsReusedAndDisplayMatchesNativeCanvasInBothThemes() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val activity = instrument.startActivitySync(
            Intent(instrument.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val tex = "\\sqrt{\\frac{x^2}{y}}"
        val label = "\\label{eq:invisible}"
        // Hold a separate measurer so the pending frame is observable without timing assumptions.
        val held = FormulaRenderer(Mutex(locked = true)) { _, _ -> error("pending measurement should stay suspended") }
        val current = AtomicReference<FormulaRenderer>()
        val inlineResult = AtomicReference<InlineTextContent>()
        val nativeBounds = AtomicReference<Rect>()
        val cachedBounds = AtomicReference<Rect>()
        val emptyNative = AtomicReference<Rect>()
        val emptyPrepared = AtomicReference<Rect>()
        val pendingNative = AtomicReference<Rect>()
        val pendingPrepared = AtomicReference<Rect>()
        val markerBounds = AtomicReference<Rect>()
        var nativeVisible by mutableStateOf(false)
        var show by mutableStateOf(false)
        var dark by mutableStateOf(false)

        fun await(label: String, done: () -> Boolean) {
            val end = SystemClock.uptimeMillis() + 12_000
            while (SystemClock.uptimeMillis() < end) {
                instrument.waitForIdleSync()
                if (done()) return
                SystemClock.sleep(80)
            }
            throw AssertionError(label)
        }

        try {
            instrument.runOnMainSync {
                activity.setContent {
                    val scale = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(scale.density, if (dark) 1.2f else 1f)) {
                        MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                            ProvideFormulaRendering {
                                val engine = requireNotNull(LocalFormulaRenderer.current)
                                SideEffect { current.set(engine) }
                                if (show) {
                                    val item = rememberFormulaInlineContent(mapOf('a' to tex))["a"]
                                    SideEffect { inlineResult.set(item) }
                                    Column(Modifier.statusBarsPadding()) {
                                        // Draw both engines at identical device coordinates. Translating an
                                        // antialiased fraction rule can change the last bit of its edge pixels.
                                        Spacer(Modifier.fillMaxWidth().height(8.dp)
                                            .background(if (nativeVisible) Color.Blue else Color.Red)
                                            .onGloballyPositioned { markerBounds.set(it.boundsInWindow()) })
                                        Box {
                                            DisplayFormula(tex, Modifier.fillMaxWidth()
                                                .onGloballyPositioned { cachedBounds.set(it.boundsInWindow()) }
                                                .drawWithContent { if (!nativeVisible) drawContent() })
                                            Latex(tex, modifier = Modifier.fillMaxWidth()
                                                .onGloballyPositioned { nativeBounds.set(it.boundsInWindow()) }
                                                .drawWithContent { if (nativeVisible) drawContent() },
                                                config = LatexConfig(fontSize = LatexFontSize, theme = LatexTheme.material3()))
                                        }
                                        Box {
                                            DisplayFormula(label, Modifier.fillMaxWidth()
                                                .onGloballyPositioned { emptyPrepared.set(it.boundsInWindow()) }
                                                .drawWithContent { if (!nativeVisible) drawContent() })
                                            Latex(label, modifier = Modifier.fillMaxWidth()
                                                .onGloballyPositioned { emptyNative.set(it.boundsInWindow()) }
                                                .drawWithContent { if (nativeVisible) drawContent() },
                                                config = LatexConfig(fontSize = LatexFontSize, theme = LatexTheme.material3()))
                                        }
                                        Box {
                                            CompositionLocalProvider(LocalFormulaRenderer provides held) {
                                                DisplayFormula(tex, Modifier.fillMaxWidth()
                                                    .onGloballyPositioned { pendingPrepared.set(it.boundsInWindow()) }
                                                    .drawWithContent { if (!nativeVisible) drawContent() })
                                            }
                                            Latex("", modifier = Modifier.fillMaxWidth()
                                                .onGloballyPositioned { pendingNative.set(it.boundsInWindow()) }
                                                .drawWithContent { if (nativeVisible) drawContent() },
                                                config = LatexConfig(fontSize = LatexFontSize, theme = LatexTheme.material3()))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            var previous: FormulaRenderer? = null
            for (night in listOf(false, true)) {
                instrument.runOnMainSync { show = false; nativeVisible = false; dark = night }
                await("new font-scale/theme environment") { current.get() != null && current.get() !== previous }
                val renderer = current.get()
                assertNotSame(previous, renderer)
                runBlocking {
                    renderer.warm(MathPart.Display(tex))
                    assertNull(renderer.prepare(label, display = true).inline)
                    renderer.warm(MathPart.Prose("a", mapOf('a' to tex)))
                }
                instrument.runOnMainSync { show = true }
                await("visible native and prepared formulas") {
                    val engine = current.get() // KaTeX's asynchronous default font publication may replace the initial system-font environment.
                    val prepared = engine.cached(tex, false)?.inline
                    prepared != null && prepared === inlineResult.get() && (cachedBounds.get()?.height ?: 0f) > 10 &&
                        nativeBounds.get()?.height == cachedBounds.get()?.height
                }
                // The bundled font loader can finish during the first (light) pass.
                // On the second pass the environment is stable, including its warmed bytes.
                if (night) assertSame(renderer.cached(tex, false)?.inline, inlineResult.get())
                fun pixelsForFrame(markerColor: Color): IntArray {
                    var pixels = IntArray(0)
                    await("formula frame with marker ${markerColor.toArgb()}") {
                        val bounds = cachedBounds.get()
                        val empty = emptyPrepared.get() ?: return@await false
                        val pending = pendingPrepared.get() ?: return@await false
                        if (bounds != nativeBounds.get() || bounds.height < 10f ||
                            empty != emptyNative.get() || empty.height <= 0f ||
                            pending != pendingNative.get() || pending.height <= 0f) return@await false
                        val marker = markerBounds.get().center
                        val capture = instrument.uiAutomation.takeScreenshot() ?: return@await false
                        val shot = if (capture.config == Bitmap.Config.HARDWARE) {
                            requireNotNull(capture.copy(Bitmap.Config.ARGB_8888, false)).also { capture.recycle() }
                        } else capture
                        try {
                            if (shot.getPixel(marker.x.roundToInt(), marker.y.roundToInt()) != markerColor.toArgb()) return@await false
                            val width = bounds.width.roundToInt()
                            val height = (pending.bottom - bounds.top).roundToInt()
                            pixels = IntArray(width * height)
                            shot.getPixels(pixels, 0, width, bounds.left.roundToInt(), bounds.top.roundToInt(), width, height)
                            val background = (if (night) darkColorScheme() else lightColorScheme()).surface.toArgb()
                            val emptyStart = (empty.top - bounds.top).roundToInt() * width
                            pixels.take(emptyStart).toSet().size > 8 &&
                                (emptyStart until pixels.size).all { pixels[it] == background }
                        } finally {
                            shot.recycle()
                        }
                    }
                    return pixels
                }
                val preparedPixels = pixelsForFrame(Color.Red)
                instrument.runOnMainSync { nativeVisible = true }
                org.junit.Assert.assertArrayEquals("native formula at the same location (night=$night)",
                    pixelsForFrame(Color.Blue), preparedPixels)
                previous = current.get()
            }
        } finally {
            instrument.runOnMainSync { activity.finish() }
        }
    }
}
