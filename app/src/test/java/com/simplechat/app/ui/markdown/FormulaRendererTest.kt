package com.simplechat.app.ui.markdown

import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import com.hrm.latex.parser.LatexParser
import com.hrm.latex.parser.model.LatexNode
import com.hrm.latex.renderer.measure.LatexDimensions
import com.hrm.latex.renderer.model.systemLatexFontFamilies
import com.mikepenz.markdown.model.State
import com.mikepenz.markdown.model.parseMarkdown
import com.simplechat.app.ui.chat.HorizontalScrollRegion
import com.simplechat.app.ui.theme.SimpleChatTypography
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FormulaRendererTest {
    @Test
    fun visibleAndBackgroundRequestsShareTheSamePreparedResultIncludingFailures() = runBlocking {
        val calls = AtomicInteger()
        val reader = Thread.currentThread()
        val renderer = FormulaRenderer { _, _ ->
            assertTrue(Thread.currentThread() !== reader)
            calls.incrementAndGet()
            null
        }
        val requests = List(12) { async { renderer.prepare("x^2", display = false) } }.awaitAll()
        assertEquals(1, calls.get())
        requests.forEach { assertSame(renderer.cached("x^2", false), it) }

        renderer.warm(MathPart.Display("x^2"))
        assertEquals(2, calls.get())
        assertNotSame(requests.first(), renderer.cached("x^2", true))
        renderer.warm(MathPart.Prose("body", mapOf('a' to "x^2", 'b' to "y^2")))
        assertEquals(3, calls.get())
        assertNotNull(renderer.cached("y^2", false))
    }

    @Test
    fun rendererIsolatesCacheByDisplayModeAndInkColorAndPreservesFailureFlag() = runBlocking {
        val calls = AtomicInteger()
        val placeholder = Placeholder(40.sp, 20.sp, PlaceholderVerticalAlign.TextCenter)
        val renderer = FormulaRenderer.create(darkTheme = false) { tex, _, _ ->
            calls.incrementAndGet()
            if (tex == "\\broken") PreparedFormula(inline = null, failed = true)
            else PreparedFormula(inline = InlineTextContent(placeholder) {}, failed = false)
        }

        val inlineDefault = renderer.prepare("\\frac{a}{b}", display = false)
        val displayDefault = renderer.prepare("\\frac{a}{b}", display = true)
        val inlineBold = renderer.prepare("\\frac{a}{b}", display = false, inkColor = Color.Red)
        val inlineAlt = renderer.prepare("\\frac{a}{b}", display = false, inkColor = Color.Blue)

        assertEquals(4, calls.get())
        assertNotSame(inlineDefault, displayDefault)
        assertNotSame(inlineDefault, inlineBold)
        assertNotSame(inlineBold, inlineAlt)
        assertSame(inlineDefault, renderer.prepare("\\frac{a}{b}", display = false))
        assertSame(inlineBold, renderer.prepare("\\frac{a}{b}", display = false, inkColor = Color.Red))
        assertEquals(4, calls.get())

        val failed = renderer.prepare("\\broken", display = true)
        assertNull(failed.inline)
        assertTrue(failed.failed)
        assertSame(failed, renderer.cached("\\broken", display = true))
    }

    @Test
    fun styledLatexSourceRoutesInlineToInlineMathAstAndDisplayToTopLevelDisplay() {
        val parser = LatexParser()
        val expressions = listOf(
            "\\frac{a}{b}",
            "\\sum_{k=1}^{n} a_k(x)",
            "\\int_{x_0}^{x} g(t)\\,dt",
            "x^2 + b_{k+1}",
            "\\begin{aligned}a&=b\\\\c&=d\\end{aligned}",
            "\\begin{pmatrix}1&2\\\\3&4\\end{pmatrix}",
            "1.2345678901234567890987654",
            "\\text{\\$5} + \\frac{1}{2}",
        )

        for (expr in expressions) {
            val inlineSource = styledLatexSource(expr, display = false)
            val displaySource = styledLatexSource(expr, display = true)
            assertEquals(expr, displaySource)

            val inlineDoc = parser.parse(inlineSource)
            val single = inlineDoc.children.singleOrNull()
            assertTrue("Expected InlineMath root for `$expr`, got ${inlineDoc.children}", single is LatexNode.InlineMath)
            assertTrue("InlineMath children should be non-empty for `$expr`", (single as LatexNode.InlineMath).children.isNotEmpty())

            val displayDoc = parser.parse(displaySource)
            assertFalse("Display formula should not be wrapped in InlineMath", displayDoc.children.singleOrNull() is LatexNode.InlineMath)
        }

        // Unescaped dollar, comment `%`, or trailing odd backslash falls back cleanly to \textstyle.
        assertEquals("\\textstyle a \$ b", styledLatexSource("a \$ b", display = false))
        assertEquals("\\textstyle x + 1 % note", styledLatexSource("x + 1 % note", display = false))
        assertEquals("\$50\\% + x\$", styledLatexSource("50\\% + x", display = false))
        assertEquals("\\textstyle a\\", styledLatexSource("a\\", display = false))
        assertEquals("", styledLatexSource("   ", display = false))
    }

    @Test
    fun boxedResultsApplyAccentToTheirGroupsAndPreserveNestedMath() {
        val tex = """x+\boxed{\frac{a_{i+1}}{\fbox{b^2}}}=y"""
        val expected = """x+\textcolor{#09abc0}{\frac{a_{i+1}}{\textcolor{#09abc0}{b^2}}}=y"""
        val actual = emphasizeBoxedResults(tex, Color(0xFF09ABC0))

        assertEquals(expected, actual)
        assertFalse(LatexParser().parseWithDiagnostics(actual).hasDiagnostics)
    }

    @Test
    fun boxedResultMatchingRespectsControlWordsLineBreaksAndComments() {
        val tex = """
            \text{boxed result}+\verb|\boxed{x}|+\boxedsymbol{x}+\\boxed{y}% \boxed{ignored}
            50\%+\boxed{z}\\\boxed{w}
        """.trimIndent()
        val expected = """
            \text{boxed result}+\verb|\boxed{x}|+\boxedsymbol{x}+\\boxed{y}% \boxed{ignored}
            50\%+\textcolor{#a003be}{z}\\\textcolor{#a003be}{w}
        """.trimIndent()

        assertEquals(expected, emphasizeBoxedResults(tex, Color(0xFFA003BE)))
    }

    @Test
    fun answerFormulaClassificationUsesTheSameControlWordsAsAccent() {
        assertTrue(isAnswerFormula("""x=\fbox{y}"""))
        assertTrue(isAnswerFormula("""\\\boxed{x}"""))
        val literal = """\\boxed{x}+\boxedsymbol{a}+\verb|\fbox{b}| % \boxed{c}"""
        assertFalse(isAnswerFormula(literal))
        assertEquals(literal, emphasizeBoxedResults(literal, Color.Red))
    }

    @Test
    fun answerTexDropsOnlyAClosingSentencePeriod() {
        val pairs = listOf(
            """\boxed{3.14}.""" to """\boxed{3.14}""",
            """x=\boxed{\frac{12\pi}{5}。}""" to """x=\boxed{\frac{12\pi}{5}}""",
            """\boxed{\fbox{x.}}""" to """\boxed{\fbox{x}}""",
            """\boxed{\text{无解。}}""" to """\boxed{\text{无解}}""",
            """\boxed{x.}.""" to """\boxed{x}""",
            """\fbox{\text{无解。}}.""" to """\fbox{\text{无解}}""",
            """\boxed{\left|x\right.}.""" to """\boxed{\left|x\right.}""",
            """\boxed{x...}.""" to """\boxed{x...}""",
            "\\begin{aligned}x&=1.5\\\\\ny&=2.\\end{aligned}" to
                "\\begin{aligned}x&=1.5\\\\\ny&=2\\end{aligned}",
            "\\fbox{x.} % note." to "\\fbox{x} % note.",
        )
        for ((source, expected) in pairs) assertEquals(expected, withoutAnswerTexPeriod(source))
        for (source in listOf(
            """\boxed{3.14}""", """\fbox{x...}""", """\boxed{\left|x\right.}""",
            """\boxed{x}+\text{Dr.}""", """\boxed{x}+\verb|a.|""", """\boxed{x} % note.""",
            """\boxed{\text{无解……}}""", """\boxed{\verb|值。|}""",
        )) assertEquals(source, withoutAnswerTexPeriod(source))
    }

    @Test
    fun unmeasuredInputsKeepInvisibleLabelsAndReportDroppedSyntax() {
        assertTrue(unmeasuredDisplayHasDiagnostics("}"))
        assertTrue(unmeasuredDisplayHasDiagnostics("\\href{https://example.org/a($)}{x}"))
        assertFalse(unmeasuredDisplayHasDiagnostics("{\\label{eq:a}}\\quad\\label{eq:b}"))
        assertFalse(unmeasuredDisplayHasDiagnostics("% comment only"))
    }

    @Test
    fun buildFormulaConfigUsesDerivedFontSizesAndExplicitInkTheme() {
        val fonts = systemLatexFontFamilies()
        val lightInk = Color(0xFF2B211E)
        val darkInk = Color(0xFFECE6DF)

        val inlineCfg = buildFormulaConfig(
            fontSize = InlineFormulaFontSize,
            inkColor = lightInk,
            darkTheme = false,
            fontFamilies = fonts,
        )
        val displayCfg = buildFormulaConfig(
            fontSize = DisplayFormulaFontSize,
            inkColor = darkInk,
            darkTheme = true,
            fontFamilies = fonts,
        )

        assertEquals(SimpleChatTypography.bodyLarge.fontSize, inlineCfg.fontSize)
        assertTrue(displayCfg.fontSize.value > inlineCfg.fontSize.value)
        assertSame(fonts, inlineCfg.fontFamilies)
        assertSame(fonts, displayCfg.fontFamilies)
        assertNotSame(inlineCfg.theme, displayCfg.theme)
    }

    @Test
    fun katexFontReadinessRequiresMainMathAndSizeGlyphBytes() {
        val system = systemLatexFontFamilies()
        assertFalse(isKatexFontsReady(system))

        val partial = system.copy(mainBytes = byteArrayOf(1), mathBytes = byteArrayOf(2), size1Bytes = byteArrayOf(3))
        assertFalse(isKatexFontsReady(partial))

        val ready = partial.copy(size2Bytes = byteArrayOf(4))
        assertTrue(isKatexFontsReady(ready))
    }

    @Test
    fun inlineBoxMetricsAlignsMathAxisToVerticalCenterAcrossAsymmetricFormulas() {
        val fontSizePx = 48f
        val axisHeightPx = fontSizePx * MathAxisHeightRatio
        val libPadX = fontSizePx * 0.15f
        val libPadY = fontSizePx * 0.10f

        data class Sample(
            val tex: String,
            val contentWidth: Float,
            val contentHeight: Float,
            val contentBaseline: Float,
        )

        val samples = listOf(
            Sample("x^2", contentWidth = 30f, contentHeight = 36f, contentBaseline = 36f),
            Sample("x_k", contentWidth = 32f, contentHeight = 40f, contentBaseline = 26f),
            Sample("b_{k+1}", contentWidth = 56f, contentHeight = 42f, contentBaseline = 26f),
            Sample("\\frac{a}{b}", contentWidth = 26f, contentHeight = 56f, contentBaseline = 40f),
            Sample("\\sum_{k=1}^n", contentWidth = 58f, contentHeight = 58f, contentBaseline = 41f),
            Sample("\\int_{x_0}^x", contentWidth = 46f, contentHeight = 60f, contentBaseline = 42f),
        )

        for (sample in samples) {
            val dims = LatexDimensions(
                widthPx = sample.contentWidth + libPadX * 2f,
                heightPx = sample.contentHeight + libPadY * 2f,
                baselinePx = sample.contentBaseline + libPadY,
                contentWidthPx = sample.contentWidth,
                contentHeightPx = sample.contentHeight,
                contentBaselinePx = sample.contentBaseline,
            )
            val metrics = computeFormulaBoxMetrics(
                dimensions = dims,
                fontSizePx = fontSizePx,
                display = false,
                slantedRightRisk = hasSlantedRightRisk(sample.tex),
            )
            val axisInCanvas = metrics.baselinePx - axisHeightPx
            assertEquals("math axis centered for ${sample.tex}", metrics.canvasHeightPx / 2f, axisInCanvas, 0.01f)
            assertEquals("consistent baseline offset for ${sample.tex}", axisHeightPx, metrics.baselinePx - metrics.canvasHeightPx / 2f, 0.01f)
            assertTrue("non-negative top pad for ${sample.tex}", metrics.extraTopPx >= 0f)
            assertTrue("non-negative bottom pad for ${sample.tex}", metrics.extraBottomPx >= 0f)
            assertTrue("safe right bleed for ${sample.tex}", metrics.extraRightPx > 0f)
        }

        // Top-heavy superscript adds extra bottom padding; bottom-heavy subscript adds extra top padding.
        val supDims = LatexDimensions(30f + libPadX * 2, 36f + libPadY * 2, 36f + libPadY, 30f, 36f, 36f)
        val sup = computeFormulaBoxMetrics(supDims, fontSizePx, display = false)
        assertTrue(sup.extraBottomPx > sup.extraTopPx)

        val subDims = LatexDimensions(56f + libPadX * 2, 42f + libPadY * 2, 26f + libPadY, 56f, 42f, 26f)
        val sub = computeFormulaBoxMetrics(subDims, fontSizePx, display = false)
        assertTrue(sub.extraTopPx > sub.extraBottomPx)

        // Integrals / scripts receive extra right bleed against slanted glyph overhang.
        val plain = computeFormulaBoxMetrics(supDims, fontSizePx, display = false, slantedRightRisk = false)
        val integral = computeFormulaBoxMetrics(supDims, fontSizePx, display = false, slantedRightRisk = true)
        assertTrue(integral.extraRightPx > plain.extraRightPx)
    }

    @Test
    fun displayBoxMetricsAddsSymmetricVerticalAndGenerousHorizontalBleed() {
        val fontSizePx = 54f
        val dims = LatexDimensions(
            widthPx = 140f,
            heightPx = 100f,
            baselinePx = 56f,
            contentWidthPx = 124f,
            contentHeightPx = 90f,
            contentBaselinePx = 51f,
        )
        val metrics = computeFormulaBoxMetrics(dims, fontSizePx, display = true, slantedRightRisk = true)

        assertEquals(metrics.extraTopPx, metrics.extraBottomPx, 0.01f)
        assertTrue(metrics.extraTopPx >= fontSizePx * 0.06f - 0.001f)
        assertTrue(metrics.extraLeftPx >= fontSizePx * 0.06f - 0.001f)
        assertTrue(metrics.extraRightPx >= fontSizePx * 0.20f - 0.001f)
        assertEquals(dims.widthPx + metrics.extraLeftPx + metrics.extraRightPx, metrics.canvasWidthPx, 0.01f)
        assertEquals(dims.heightPx + metrics.extraTopPx + metrics.extraBottomPx, metrics.canvasHeightPx, 0.01f)
    }

    @Test
    fun emphasizedFormulaTokensFindsOnlyFormulasInsideStrongEmphasis() {
        val formulas = mapOf(
            '\uE000' to "a_n",
            '\uE001' to "b_n(x)",
            '\uE002' to "c_n",
            '\uE003' to "d_n",
        )
        val markdown = "Normal \uE000 and **bold \uE001 and *\uE002*** tail \uE003"
        val state = parseMarkdown(markdown) as State.Success
        val emphasized = emphasizedFormulaTokens(state.content, state.node, formulas)

        assertEquals(setOf('\uE001', '\uE002'), emphasized)
    }

    @Test
    fun formulaScrollFadeWidthScalesSmoothlyAndCapsAtViewportQuarter() {
        assertEquals(0f, formulaScrollFadeWidthPx(remainingScrollPx = 0, viewportWidthPx = 800f, maxFadePx = 60f), 0.001f)
        assertEquals(0f, formulaScrollFadeWidthPx(remainingScrollPx = -5, viewportWidthPx = 800f, maxFadePx = 60f), 0.001f)
        assertEquals(15f, formulaScrollFadeWidthPx(remainingScrollPx = 10, viewportWidthPx = 800f, maxFadePx = 60f), 0.001f)
        assertEquals(60f, formulaScrollFadeWidthPx(remainingScrollPx = 100, viewportWidthPx = 800f, maxFadePx = 60f), 0.001f)
        assertEquals(40f, formulaScrollFadeWidthPx(remainingScrollPx = 100, viewportWidthPx = 160f, maxFadePx = 60f), 0.001f)
    }

    @Test
    fun clampedInlineFormulaWidthRespectsToleranceAndBounds() {
        assertNull(clampedInlineFormulaWidthPx(naturalWidthPx = 791f, maxWidthPx = 791f))
        assertNull(clampedInlineFormulaWidthPx(naturalWidthPx = 791.8f, maxWidthPx = 791f))
        assertNull(clampedInlineFormulaWidthPx(naturalWidthPx = 900f, maxWidthPx = Float.POSITIVE_INFINITY))
        assertNull(clampedInlineFormulaWidthPx(naturalWidthPx = 900f, maxWidthPx = 0f))
        assertEquals(791f, clampedInlineFormulaWidthPx(naturalWidthPx = 850f, maxWidthPx = 791f)!!, 0.001f)
    }

    @Test
    fun constrainInlineFormulaMapClampsOnlyOverflowingEntries() {
        val density = Density(density = 2f, fontScale = 1f)
        val narrow = InlineTextContent(
            Placeholder(width = 120.sp, height = 24.sp, placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter),
        ) {}
        val wide = InlineTextContent(
            Placeholder(width = 500.sp, height = 30.sp, placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter),
        ) {}

        val fittingOnly = mapOf("a" to narrow)
        assertSame(fittingOnly, constrainInlineFormulaMap(fittingOnly, maxWidthPx = 600f, density = density, fadeColor = Color.White))

        val mixed = mapOf("a" to narrow, "b" to wide)
        val constrained = constrainInlineFormulaMap(mixed, maxWidthPx = 600f, density = density, fadeColor = Color.White)
        assertNotSame(mixed, constrained)
        assertSame(narrow, constrained["a"])
        val clampedWide = constrained["b"]!!
        assertNotSame(wide, clampedWide)
        assertEquals(300f, clampedWide.placeholder.width.value, 0.01f)
        assertEquals(wide.placeholder.height, clampedWide.placeholder.height)
        assertEquals(wide.placeholder.placeholderVerticalAlign, clampedWide.placeholder.placeholderVerticalAlign)
    }

    @Test
    fun horizontalScrollRegionRespectsDynamicActivePredicate() {
        var overflowing = false
        val region = HorizontalScrollRegion { overflowing }.apply {
            bounds = Rect(0f, 0f, 500f, 100f)
        }
        assertFalse(region.contains(Offset(100f, 50f)))
        overflowing = true
        assertTrue(region.contains(Offset(100f, 50f)))
        assertFalse(region.contains(Offset(600f, 50f)))
    }
}
