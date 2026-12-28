package com.simplechat.app.ui.markdown

import android.util.Log
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import com.hrm.latex.parser.LatexParser
import com.hrm.latex.renderer.measure.LatexDimensions
import com.hrm.latex.renderer.measure.LatexMeasurerState
import com.hrm.latex.renderer.measure.rememberLatexMeasurer
import com.hrm.latex.renderer.model.LatexConfig
import com.hrm.latex.renderer.model.LatexFontFamilies
import com.hrm.latex.renderer.model.LatexTheme
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import com.simplechat.app.ui.theme.WenKai
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal val LocalFormulaRenderer = compositionLocalOf<FormulaRenderer?> { null }

/** Optional override for inline horizontal-scroll fade edges when Markdown sits on a custom surface. */
internal val LocalFormulaFadeColor = compositionLocalOf<Color?> { null }

internal class PreparedFormula(
    val inline: InlineTextContent?,
    val failed: Boolean = false,
)

/** Extra wrapper padding and final box dimensions computed from [LatexDimensions]. */
internal data class FormulaBoxMetrics(
    val canvasWidthPx: Float,
    val canvasHeightPx: Float,
    val extraLeftPx: Float,
    val extraTopPx: Float,
    val extraRightPx: Float,
    val extraBottomPx: Float,
    val baselinePx: Float,
)

private const val FormulaCacheMaxEntries = 384
private const val FormulaLogTag = "FormulaRendering"
internal const val MathAxisHeightRatio = 0.25f

/** Each instance owns one library measurer and one rendering environment. The parser, text
 * measurer and internal layout caches are mutable, so only one worker may use them at a time. */
internal class FormulaRenderer private constructor(
    private val worker: Mutex,
    internal val darkTheme: Boolean,
    private val render: (tex: String, display: Boolean, inkColor: Color?) -> PreparedFormula,
) {
    constructor(
        worker: Mutex = Mutex(),
        measure: (String, Boolean) -> InlineTextContent?,
    ) : this(
        worker = worker,
        darkTheme = false,
        render = { tex, display, _ -> PreparedFormula(measure(tex, display)) },
    )

    private data class Key(
        val tex: String,
        val display: Boolean,
        val inkColorArgb: Int?,
    )

    private val cache = LinkedHashMap<Key, PreparedFormula>(16, 0.75f, true)

    fun cached(tex: String, display: Boolean, inkColor: Color? = null): PreparedFormula? =
        synchronized(cache) { cache[Key(tex, display, inkColor?.toArgb())] }

    suspend fun prepare(tex: String, display: Boolean, inkColor: Color? = null): PreparedFormula {
        cached(tex, display, inkColor)?.let { return it }
        val key = Key(tex, display, inkColor?.toArgb())
        return withContext(Dispatchers.Default) {
            worker.withLock {
                cached(tex, display, inkColor) ?: render(tex, display, inkColor).also { prepared ->
                    synchronized(cache) {
                        if (cache.size >= FormulaCacheMaxEntries) cache.remove(cache.keys.first())
                        cache[key] = prepared
                    }
                }
            }
        }
    }

    suspend fun warm(part: MathPart) {
        when (part) {
            is MathPart.Display -> prepare(part.tex, display = true)
            is MathPart.Prose -> part.formulas.values.forEach { prepare(it, display = false) }
        }
    }

    companion object {
        internal fun create(
            worker: Mutex = Mutex(),
            darkTheme: Boolean,
            render: (tex: String, display: Boolean, inkColor: Color?) -> PreparedFormula,
        ): FormulaRenderer = FormulaRenderer(worker, darkTheme, render)
    }
}

internal fun isKatexFontsReady(fontFamilies: LatexFontFamilies): Boolean =
    fontFamilies.mainBytes != null &&
        fontFamilies.mathBytes != null &&
        fontFamilies.size1Bytes != null &&
        fontFamilies.size2Bytes != null

/**
 * Formats TeX source so `latex-renderer` enters `MathStyle.TEXT` for inline formulas and
 * `MathStyle.DISPLAY` for display equations.
 *
 * `LatexConfig` in `latex-renderer:1.7.3` has no `mathStyle` field and defaults top-level
 * documents to `MathStyle.DISPLAY`. Wrapping inline TeX in `$...$` parses into a single
 * `LatexNode.InlineMath` group that renders in `MathStyle.TEXT` while preserving `MathSpacing`
 * across all siblings (compact inline fractions, side limits on `\sum`/`\prod`/`\lim`, and
 * compact `KaTeX_Size1` integrals). Falls back to `\textstyle` if [tex] contains an unescaped `$`
 * or `%` comment, or ends with an odd run of backslashes.
 */
internal fun styledLatexSource(tex: String, display: Boolean): String {
    val trimmed = tex.trim()
    if (trimmed.isEmpty() || display) return trimmed
    if (hasUnescapedChar(trimmed, '$') || hasUnescapedChar(trimmed, '%') || endsWithOddBackslashes(trimmed)) {
        return "\\textstyle $trimmed"
    }
    return "$$trimmed$"
}

private fun hasUnescapedChar(text: String, target: Char): Boolean {
    var escaped = false
    for (ch in text) {
        if (escaped) {
            escaped = false
        } else if (ch == '\\') {
            escaped = true
        } else if (ch == target) {
            return true
        }
    }
    return false
}

private fun endsWithOddBackslashes(text: String): Boolean {
    var count = 0
    var index = text.lastIndex
    while (index >= 0 && text[index] == '\\') {
        count++
        index--
    }
    return count % 2 == 1
}

internal fun hasSlantedRightRisk(tex: String): Boolean =
    "\\int" in tex || "\\iint" in tex || "\\iiint" in tex || "\\oint" in tex || '^' in tex || '_' in tex

internal fun buildFormulaConfig(
    fontSize: TextUnit,
    inkColor: Color,
    darkTheme: Boolean,
    fontFamilies: LatexFontFamilies? = null,
): LatexConfig = LatexConfig(
    fontSize = fontSize,
    theme = if (darkTheme) {
        LatexTheme.dark(inkColor, Color.Transparent)
    } else {
        LatexTheme.light(inkColor, Color.Transparent)
    },
    fontFamilies = fontFamilies,
)

/**
 * Computes wrapper padding around the library's pre-measured canvas (`dimensions.widthPx` ×
 * `dimensions.heightPx`, baseline at `dimensions.baselinePx`):
 * - For inline formulas, centers the TeX math axis (`baselinePx - 0.25 * fontSizePx`) on the
 *   vertical midpoint of the `InlineTextContent` `Placeholder` (`PlaceholderVerticalAlign.TextCenter`),
 *   so superscripts (`x^2`), subscripts (`b_{k+1}`), fractions, summations, and integrals align on
 *   the same baseline without clipping.
 * - For display formulas, adds generous horizontal/vertical ink bleed so slanted `\int`, `\sum`
 *   limits, and tall fractions never clip at scroll container edges.
 */
internal fun computeFormulaBoxMetrics(
    dimensions: LatexDimensions,
    fontSizePx: Float,
    display: Boolean,
    slantedRightRisk: Boolean = false,
): FormulaBoxMetrics {
    val baseWidth = dimensions.widthPx.coerceAtLeast(0f)
    val baseHeight = dimensions.heightPx.coerceAtLeast(0f)
    val safeFont = fontSizePx.coerceAtLeast(1f)
    val slantedExtraRight = if (slantedRightRisk) maxOf(0.12f * safeFont, 3f) else 0f

    if (display) {
        val extraLeft = maxOf(0.06f * safeFont, 2f)
        val extraRight = maxOf(0.08f * safeFont, 2f) + slantedExtraRight
        val extraVertical = maxOf(0.06f * safeFont, 2f)
        return FormulaBoxMetrics(
            canvasWidthPx = baseWidth + extraLeft + extraRight,
            canvasHeightPx = baseHeight + extraVertical * 2f,
            extraLeftPx = extraLeft,
            extraTopPx = extraVertical,
            extraRightPx = extraRight,
            extraBottomPx = extraVertical,
            baselinePx = extraVertical + dimensions.baselinePx,
        )
    }

    val axisHeightPx = safeFont * MathAxisHeightRatio
    val maxAxisDrift = baseHeight + safeFont
    val axisY = (dimensions.baselinePx - axisHeightPx).coerceIn(-maxAxisDrift, maxAxisDrift)
    val aboveAxis = axisY
    val belowAxis = baseHeight - axisY
    val halfHeight = maxOf(aboveAxis, belowAxis)
    val extraTop = (halfHeight - aboveAxis).coerceAtLeast(0f)
    val extraBottom = (halfHeight - belowAxis).coerceAtLeast(0f)
    val extraLeft = 0f
    val extraRight = maxOf(0.04f * safeFont, 1f) + slantedExtraRight

    return FormulaBoxMetrics(
        canvasWidthPx = baseWidth + extraLeft + extraRight,
        canvasHeightPx = baseHeight + extraTop + extraBottom,
        extraLeftPx = extraLeft,
        extraTopPx = extraTop,
        extraRightPx = extraRight,
        extraBottomPx = extraBottom,
        baselinePx = extraTop + dimensions.baselinePx,
    )
}

internal fun wrapFormulaInlineContent(
    baseInline: InlineTextContent,
    styledTex: String,
    metrics: FormulaBoxMetrics,
    density: Density,
): InlineTextContent {
    val placeholder = Placeholder(
        width = with(density) { metrics.canvasWidthPx.toSp() },
        height = with(density) { metrics.canvasHeightPx.toSp() },
        placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter,
    )
    val startDp = with(density) { metrics.extraLeftPx.toDp() }
    val topDp = with(density) { metrics.extraTopPx.toDp() }
    val endDp = with(density) { metrics.extraRightPx.toDp() }
    val bottomDp = with(density) { metrics.extraBottomPx.toDp() }
    return InlineTextContent(placeholder) {
        Box(
            modifier = Modifier.absolutePadding(
                left = startDp,
                top = topDp,
                right = endDp,
                bottom = bottomDp,
            ),
        ) {
            baseInline.children(styledTex)
        }
    }
}

// The library returns null both for a zero-ink document and for parse/layout errors.
internal fun unmeasuredDisplayHasDiagnostics(tex: String): Boolean =
    LatexParser().parseWithDiagnostics(tex).hasDiagnostics

private fun renderPreparedFormula(
    tex: String,
    display: Boolean,
    fontSize: TextUnit,
    inkColor: Color,
    answerColor: Color,
    darkTheme: Boolean,
    measurerDarkFlag: Boolean,
    measurer: LatexMeasurerState,
    density: Density,
): PreparedFormula {
    return try {
        val styledTex = styledLatexSource(emphasizeBoxedResults(tex, answerColor), display)
        if (styledTex.isEmpty()) return PreparedFormula(inline = null, failed = false)
        val config = buildFormulaConfig(
            fontSize = fontSize,
            inkColor = inkColor,
            darkTheme = darkTheme,
        )
        // `LatexTheme.light/dark(inkColor, Transparent)` is a Fixed theme, so formula ink and
        // background strictly follow `LocalIsDarkTheme` / `inkColor`. Passing `measurerDarkFlag`
        // (matched to Compose's system dark flag) prevents `toInlineTextContent` inside
        // `latex-renderer:1.7.3` from triggering an unsynchronized UI-thread remeasure when
        // app theme and Android system dark mode differ.
        val baseInline = measurer.inlineContent(styledTex, config, measurerDarkFlag)
            ?: return PreparedFormula(inline = null, failed = unmeasuredDisplayHasDiagnostics(styledTex))
        val dimensions = measurer.measure(styledTex, config, measurerDarkFlag)
            ?: return PreparedFormula(inline = baseInline, failed = false)
        val fontSizePx = with(density) { fontSize.toPx() }
        val metrics = computeFormulaBoxMetrics(
            dimensions = dimensions,
            fontSizePx = fontSizePx,
            display = display,
            slantedRightRisk = hasSlantedRightRisk(tex),
        )
        PreparedFormula(
            inline = wrapFormulaInlineContent(baseInline, styledTex, metrics, density),
            failed = false,
        )
    } catch (failure: RuntimeException) {
        Log.w(FormulaLogTag, "Unable to measure LaTeX formula", failure)
        PreparedFormula(inline = null, failed = true)
    }
}

@Composable
internal fun ProvideFormulaRendering(content: @Composable () -> Unit) {
    val resolver = LocalFontFamilyResolver.current
    LaunchedEffect(resolver) {
        withContext(Dispatchers.Default) {
            try {
                resolver.preload(WenKai)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: IllegalStateException) {
                Log.w("ChatTypography", "Unable to preload the bundled text font", failure)
            }
        }
    }
    val renderer = rememberFormulaRenderer()
    CompositionLocalProvider(LocalFormulaRenderer provides renderer, content = content)
}

@Composable
internal fun rememberFormulaRenderer(): FormulaRenderer {
    val scheme = MaterialTheme.colorScheme
    val answerColor = LocalChatColors.current.sayText
    val darkTheme = LocalIsDarkTheme.current
    // Read ONLY to match `toInlineTextContent`'s internal system-dark check and prevent
    // unsynchronized UI-thread remeasurement; all ink & theme colors derive from `darkTheme`.
    val systemDark = isSystemInDarkTheme()
    val density = LocalDensity.current
    val defaultConfig = remember(scheme.onSurface, darkTheme, InlineFormulaFontSize) {
        buildFormulaConfig(
            fontSize = InlineFormulaFontSize,
            inkColor = scheme.onSurface,
            darkTheme = darkTheme,
        )
    }
    // Starts the library's shared KaTeX TTF loader and returns a new `LatexMeasurerState`
    // whenever KaTeX bytes publish, or density/fontScale, resolver, layoutDirection, or theme changes.
    val measurer = rememberLatexMeasurer(defaultConfig)
    // A colour, theme, density, or KaTeX font publication can replace the renderer cache while a
    // previous measurement finishes on the shared underlying Compose TextMeasurer / LayoutUtils.
    val worker = remember { Mutex() }
    return remember(
        measurer,
        density,
        scheme.onSurface,
        answerColor,
        darkTheme,
        systemDark,
        InlineFormulaFontSize,
        DisplayFormulaFontSize,
        AnswerFormulaFontSize,
    ) {
        val defaultInkColor = scheme.onSurface
        FormulaRenderer.create(
            worker = worker,
            darkTheme = darkTheme,
        ) { tex, display, inkColor ->
            val answer = isAnswerFormula(tex)
            renderPreparedFormula(
                tex = tex,
                display = display || answer,
                fontSize = when {
                    answer -> AnswerFormulaFontSize
                    display -> DisplayFormulaFontSize
                    else -> InlineFormulaFontSize
                },
                inkColor = inkColor ?: defaultInkColor,
                answerColor = answerColor,
                darkTheme = darkTheme,
                measurerDarkFlag = systemDark,
                measurer = measurer,
                density = density,
            )
        }
    }
}
