package com.simplechat.app.ui.markdown

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Point
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.platform.app.InstrumentationRegistry
import com.hrm.latex.renderer.Latex
import com.hrm.latex.renderer.measure.rememberLatexMeasurer
import com.simplechat.app.MainActivity
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

private val referenceHorizontalPadding = 8.dp
private val referenceVerticalPadding = 4.dp

@Composable
private fun NativeFormulaReference(tex: String, visible: Boolean, viewport: AtomicReference<Rect>) {
    val scheme = MaterialTheme.colorScheme
    val darkTheme = LocalIsDarkTheme.current
    val systemDark = isSystemInDarkTheme()
    val density = LocalDensity.current
    val config = remember(scheme.onSurface, darkTheme) {
        buildFormulaConfig(DisplayFormulaFontSize, scheme.onSurface, darkTheme)
    }
    val measurer = rememberLatexMeasurer(config)
    val metrics = remember(tex, config, systemDark, density, measurer) {
        val dims = measurer.measure(tex, config, systemDark) ?: return@remember null
        val fontSizePx = with(density) { DisplayFormulaFontSize.toPx() }
        computeFormulaBoxMetrics(dims, fontSizePx, display = true, slantedRightRisk = hasSlantedRightRisk(tex))
    }
    Box(Modifier.fillMaxWidth().padding(horizontal = referenceHorizontalPadding, vertical = referenceVerticalPadding)) {
        Box(
            Modifier.fillMaxWidth().onGloballyPositioned { viewport.set(it.boundsInWindow()) }
                .drawWithContent { if (visible) drawContent() },
            contentAlignment = Alignment.Center,
        ) {
            val bleed = if (metrics == null) Modifier else with(density) {
                Modifier.absolutePadding(
                    left = metrics.extraLeftPx.toDp(), top = metrics.extraTopPx.toDp(),
                    right = metrics.extraRightPx.toDp(), bottom = metrics.extraBottomPx.toDp(),
                )
            }
            Box(bleed) { Latex(tex, config = config) }
        }
    }
}

private fun Bitmap.pixelsIn(bounds: Rect): IntArray {
    val width = bounds.width.roundToInt()
    val height = bounds.height.roundToInt()
    return IntArray(width * height).also {
        getPixels(it, 0, width, bounds.left.roundToInt(), bounds.top.roundToInt(), width, height)
    }
}

class FormulaRenderingTest {
    @Test
    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
    fun boxedAnswersStandAloneCenteredAndLargerThanOrdinaryInlineMath() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val activity = instrument.startActivitySync(
            Intent(instrument.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val prefix = "由此可得面积等于"
        val suffix = "接下来核对单位"
        val fraction = "\\dfrac{12\\pi}{\\textcolor{red}{5}}"
        val inputs = listOf("\\boxed{$fraction}" to "。", "\\fbox{$fraction}" to ".")
        val paragraphs = inputs.map { AtomicReference<Rect>() }
        val ordinary = AtomicReference<Rect>()
        lateinit var composeRoot: RootForTest
        try {
            instrument.runOnMainSync {
                activity.setContent {
                    val root = LocalView.current as RootForTest
                    SideEffect { composeRoot = root }
                    MaterialTheme(colorScheme = lightColorScheme(
                        primary = Color.Black, onBackground = Color.Black, onSurface = Color.Black,
                    )) {
                        CompositionLocalProvider(
                            LocalChatColors provides LocalChatColors.current.copy(sayText = Color.Blue),
                            LocalStreamPresentation provides true,
                        ) {
                            ProvideFormulaRendering {
                                Column(Modifier.statusBarsPadding().background(Color.White).fillMaxWidth()) {
                                    inputs.forEachIndexed { i, (tex, stop) ->
                                        MarkdownWithMath("$prefix\\($tex\\)$stop\n\n$suffix",
                                            Modifier.fillMaxWidth().onGloballyPositioned { paragraphs[i].set(it.boundsInWindow()) },
                                            streaming = i == 1)
                                    }
                                    MarkdownWithMath("起\\(\\textcolor{blue}{$fraction}\\)止",
                                        Modifier.fillMaxWidth().onGloballyPositioned { ordinary.set(it.boundsInWindow()) })
                                }
                            }
                        }
                    }
                }
            }
            val deadline = SystemClock.uptimeMillis() + 12_000
            var details = "waiting for paragraph and formula pixels"
            while (SystemClock.uptimeMillis() < deadline) {
                SystemClock.sleep(70)
                val areas = paragraphs.mapNotNull { it.get() }
                val refArea = ordinary.get() ?: continue
                if (areas.size != inputs.size || (areas + refArea).any { it.width < 1 || it.height < 1 }) continue
                val capture = instrument.uiAutomation.takeScreenshot() ?: continue
                val shot = if (capture.config == Bitmap.Config.HARDWARE) {
                    requireNotNull(capture.copy(Bitmap.Config.ARGB_8888, false)).also { capture.recycle() }
                } else capture
                try {
                    fun ink(area: Rect, match: (Int, Int, Int) -> Boolean): List<Point> {
                        val width = area.width.roundToInt()
                        return buildList {
                            shot.pixelsIn(area).forEachIndexed { i, c ->
                                if (match(c shr 16 and 255, c shr 8 and 255, c and 255)) add(Point(i % width, i / width))
                            }
                        }
                    }
                    val blue: (Int, Int, Int) -> Boolean = { r, g, b -> b - maxOf(r, g) > 32 }
                    val red: (Int, Int, Int) -> Boolean = { r, g, b -> r - maxOf(g, b) > 32 }
                    val dark: (Int, Int, Int) -> Boolean = { r, g, b -> maxOf(r, g, b) < 128 && maxOf(r, g, b) - minOf(r, g, b) < 24 }
                    fun width(ink: List<Point>) = ink.maxOf { it.x } - ink.minOf { it.x } + 1
                    fun height(ink: List<Point>) = ink.maxOf { it.y } - ink.minOf { it.y } + 1
                    val ref = ink(refArea, blue)
                    val refFive = ink(refArea, red)
                    if (ref.isEmpty() || refFive.isEmpty()) continue
                    val inline = ink(refArea, dark).any { it.y in ref.minOf { p -> p.y }..refFive.maxOf { p -> p.y } }
                    val pass = areas.all { area ->
                        val numerator = ink(area, blue)
                        val five = ink(area, red)
                        if (numerator.isEmpty() || five.isEmpty()) return@all false
                        val prose = ink(area, dark)
                        val top = numerator.minOf { it.y }
                        val bottom = five.maxOf { it.y }
                        val ownLine = prose.any { it.y < top } && prose.any { it.y > bottom } &&
                            prose.none { it.y in top..bottom }
                        val center = (numerator.minOf { it.x } + numerator.maxOf { it.x }) / 2f
                        val centered = kotlin.math.abs(center - area.width / 2) <= maxOf(2f, width(numerator) * 0.08f)
                        val scale = width(numerator).toFloat() / width(ref)
                        val completeFive = five.minOf { it.y } > numerator.maxOf { it.y } &&
                            kotlin.math.abs(height(five) - height(refFive) * scale) <= maxOf(2f, height(refFive) * scale * 0.15f) &&
                            five.size >= refFive.size * scale * scale * 0.72f
                        details = "center=$center/${area.width / 2}, scale=$scale, own line=$ownLine, complete 5=$completeFive"
                        ownLine && centered && scale > 1.1f && completeFive
                    }
                    if (pass && inline) {
                        // Also catch a removed stop being left in a new, separate paragraph.
                        val labels = mutableListOf<String>()
                        instrument.runOnMainSync {
                            fun read(node: SemanticsNode) {
                                node.config.getOrNull(SemanticsProperties.Text)?.forEach { labels += it.text }
                                node.children.forEach(::read)
                            }
                            read(composeRoot.semanticsOwner.unmergedRootSemanticsNode)
                        }
                        assertTrue("Both passages retain the prefix and following text: $labels",
                            labels.count { prefix in it } >= 2 && labels.count { suffix in it } >= 2)
                        assertTrue("Unexpected trailing punctuation: $labels", labels.none { '。' in it || '.' in it })
                        return
                    }
                } finally {
                    shot.recycle()
                }
            }
            throw AssertionError("Final and streaming results should both show a larger centered fraction: $details")
        } finally {
            instrument.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun warmingBetweenInlineSnapshotAndRegistrationStillPublishesContent() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val activity = instrument.startActivitySync(
            Intent(instrument.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val placeholder = androidx.compose.ui.text.Placeholder(
            16.sp,
            16.sp,
            androidx.compose.ui.text.PlaceholderVerticalAlign.TextCenter,
        )
        val item = InlineTextContent(placeholder) {}
        val engine = FormulaRenderer { _, _ -> item }
        val source = mapOf('a' to "x^2")
        var warmed = false
        // Complete a real background preparation immediately after the first cache snapshot.
        val formulas = object : Map<Char, String> by source {
            override val entries: Set<Map.Entry<Char, String>>
                get() = object : Set<Map.Entry<Char, String>> by source.entries {
                    override fun iterator(): Iterator<Map.Entry<Char, String>> {
                        val iterator = source.entries.iterator()
                        return object : Iterator<Map.Entry<Char, String>> by iterator {
                            override fun hasNext(): Boolean = iterator.hasNext().also { more ->
                                if (!more && !warmed) {
                                    warmed = true
                                    runBlocking { engine.prepare("x^2", display = false) }
                                }
                            }
                        }
                    }
                }
        }
        val published = java.util.concurrent.CountDownLatch(1)
        try {
            instrument.runOnMainSync {
                activity.setContent {
                    CompositionLocalProvider(LocalFormulaRenderer provides engine) {
                        val visible = rememberFormulaInlineContent(formulas)
                        SideEffect { if (visible["a"] === item) published.countDown() }
                    }
                }
            }
            assertTrue("cached formula never reached its paragraph", published.await(8, java.util.concurrent.TimeUnit.SECONDS))
        } finally {
            instrument.runOnMainSync { activity.finish() }
        }
    }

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
        val pendingReference = AtomicReference<Rect>()
        val pendingPrepared = AtomicReference<Rect>()
        val markerBounds = AtomicReference<Rect>()
        val density = activity.resources.displayMetrics.density
        val horizontalPadding = (referenceHorizontalPadding.value * density).roundToInt()
        val verticalPadding = (referenceVerticalPadding.value * density).roundToInt()
        fun viewportOf(shell: Rect) = Rect(
            shell.left + horizontalPadding, shell.top + verticalPadding,
            shell.right - horizontalPadding, shell.bottom - verticalPadding,
        )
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
                    CompositionLocalProvider(
                        LocalDensity provides Density(scale.density, if (dark) 1.2f else 1f),
                        LocalIsDarkTheme provides dark,
                    ) {
                        MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                            ProvideFormulaRendering {
                                val engine = requireNotNull(LocalFormulaRenderer.current)
                                SideEffect { current.set(engine) }
                                if (show) {
                                    val item = rememberFormulaInlineContent(mapOf('a' to tex))["a"]
                                    SideEffect { inlineResult.set(item) }
                                    Column(Modifier.statusBarsPadding().background(MaterialTheme.colorScheme.surface)) {
                                        // Draw both engines at identical device coordinates. Translating an
                                        // antialiased fraction rule can change the last bit of its edge pixels.
                                        Spacer(Modifier.fillMaxWidth().height(8.dp)
                                            .background(if (nativeVisible) Color.Blue else Color.Red)
                                            .onGloballyPositioned { markerBounds.set(it.boundsInWindow()) })
                                        Box {
                                            DisplayFormula(tex, Modifier.fillMaxWidth()
                                                .onGloballyPositioned { cachedBounds.set(it.boundsInWindow()) }
                                                .drawWithContent { if (!nativeVisible) drawContent() })
                                            NativeFormulaReference(tex, nativeVisible, nativeBounds)
                                        }
                                        Box {
                                            DisplayFormula(label, Modifier.fillMaxWidth()
                                                .onGloballyPositioned { emptyPrepared.set(it.boundsInWindow()) }
                                                .drawWithContent { if (!nativeVisible) drawContent() })
                                            NativeFormulaReference(label, nativeVisible, emptyNative)
                                        }
                                        Box {
                                            CompositionLocalProvider(LocalFormulaRenderer provides held) {
                                                DisplayFormula(tex, Modifier.fillMaxWidth()
                                                    .onGloballyPositioned { pendingPrepared.set(it.boundsInWindow()) }
                                                    .drawWithContent { if (!nativeVisible) drawContent() })
                                            }
                                            // A fraction reserves a blank 72 dp viewport while measurement is
                                            // suspended. Its size is independent of the native empty TeX canvas.
                                            Box(Modifier.fillMaxWidth().padding(
                                                horizontal = referenceHorizontalPadding, vertical = referenceVerticalPadding,
                                            )) {
                                                Spacer(Modifier.fillMaxWidth().height(72.dp)
                                                    .onGloballyPositioned { pendingReference.set(it.boundsInWindow()) })
                                            }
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
                    val shell = cachedBounds.get() ?: return@await false
                    prepared != null && prepared === inlineResult.get() && shell.height > 10 &&
                        nativeBounds.get() == viewportOf(shell)
                }
                // The bundled font loader can finish during the first (light) pass.
                // On the second pass the environment is stable, including its warmed bytes.
                if (night) assertSame(renderer.cached(tex, false)?.inline, inlineResult.get())
                val inlineItem = requireNotNull(inlineResult.get())
                val displayItem = requireNotNull(current.get().cached(tex, true)?.inline)
                assertTrue(
                    "inline TEXT style should stay more compact than DISPLAY style for $tex",
                    inlineItem.placeholder.height.value < displayItem.placeholder.height.value,
                )
                fun pixelsForFrame(markerColor: Color): IntArray {
                    var pixels = IntArray(0)
                    await("formula frame with marker ${markerColor.toArgb()}") {
                        val shell = cachedBounds.get() ?: return@await false
                        val emptyShell = emptyPrepared.get() ?: return@await false
                        val pendingShell = pendingPrepared.get() ?: return@await false
                        val bounds = viewportOf(shell)
                        val empty = viewportOf(emptyShell)
                        val pending = viewportOf(pendingShell)
                        if (bounds != nativeBounds.get() || bounds.height < 10f ||
                            empty != emptyNative.get() || empty.height <= 0f ||
                            pending != pendingReference.get() || pending.height <= 0f) return@await false
                        val marker = markerBounds.get().center
                        val capture = instrument.uiAutomation.takeScreenshot() ?: return@await false
                        val shot = if (capture.config == Bitmap.Config.HARDWARE) {
                            requireNotNull(capture.copy(Bitmap.Config.ARGB_8888, false)).also { capture.recycle() }
                        } else capture
                        try {
                            if (shot.getPixel(marker.x.roundToInt(), marker.y.roundToInt()) != markerColor.toArgb()) return@await false
                            val background = (if (night) darkColorScheme() else lightColorScheme()).surface.toArgb()
                            val margins = listOf(
                                Rect(shell.left, shell.top, shell.right, bounds.top),
                                Rect(shell.left, bounds.bottom, shell.right, shell.bottom),
                                Rect(shell.left, bounds.top, bounds.left, bounds.bottom),
                                Rect(bounds.right, bounds.top, shell.right, bounds.bottom),
                            )
                            pixels = shot.pixelsIn(bounds)
                            pixels.toSet().size > 8 && (margins + listOf(emptyShell, pendingShell)).all { area ->
                                shot.pixelsIn(area).all { it == background }
                            }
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
