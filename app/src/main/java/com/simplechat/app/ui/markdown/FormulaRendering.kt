package com.simplechat.app.ui.markdown

import android.util.Log
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.chat.copyToClipboard
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.hrm.latex.parser.LatexParser
import com.hrm.latex.renderer.Latex
import com.hrm.latex.renderer.measure.LatexDimensions
import com.hrm.latex.renderer.measure.LatexMeasurerState
import com.hrm.latex.renderer.measure.rememberLatexMeasurer
import com.hrm.latex.renderer.model.LatexConfig
import com.hrm.latex.renderer.model.LatexFontFamilies
import com.hrm.latex.renderer.model.LatexTheme
import com.simplechat.app.ui.chat.preferHorizontalScroll
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import com.simplechat.app.ui.theme.SimpleChatTypography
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
private fun rememberFormulaRenderer(): FormulaRenderer {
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

private val DisplayFormulaShape = RoundedCornerShape(8.dp)
private val DisplayFormulaHorizontalPadding = 8.dp
private val DisplayFormulaVerticalPadding = 4.dp
private val FormulaScrollFadeMaxWidth = 20.dp
internal const val InlineFormulaOverflowTolerancePx = 1f

internal fun ScrollState.hasHorizontalOverflow(): Boolean = maxValue in 1 until Int.MAX_VALUE

internal fun formulaScrollFadeWidthPx(
    remainingScrollPx: Int,
    viewportWidthPx: Float,
    maxFadePx: Float,
): Float {
    if (remainingScrollPx <= 0 || viewportWidthPx <= 0f || maxFadePx <= 0f) return 0f
    return minOf(maxFadePx, viewportWidthPx * 0.25f, remainingScrollPx * 1.5f)
}

internal fun clampedInlineFormulaWidthPx(
    naturalWidthPx: Float,
    maxWidthPx: Float,
): Float? {
    if (!maxWidthPx.isFinite() || maxWidthPx <= 0f) return null
    if (naturalWidthPx <= maxWidthPx + InlineFormulaOverflowTolerancePx) return null
    return maxWidthPx
}

private fun Modifier.formulaHorizontalFades(
    scrollState: ScrollState,
    fadeColor: Color,
    enabled: () -> Boolean = { true },
): Modifier = drawWithCache {
    val maxFade = FormulaScrollFadeMaxWidth.toPx()
    val fadeWidth = minOf(maxFade, size.width * 0.25f)
    val leftBrush = if (fadeWidth > 0f) {
        Brush.horizontalGradient(
            colors = listOf(fadeColor, Color.Transparent),
            startX = 0f,
            endX = fadeWidth,
        )
    } else null
    val rightBrush = if (fadeWidth > 0f) {
        Brush.horizontalGradient(
            colors = listOf(Color.Transparent, fadeColor),
            startX = 0f,
            endX = fadeWidth,
        )
    } else null
    onDrawWithContent {
        drawContent()
        if (!enabled() || fadeWidth <= 0f || leftBrush == null || rightBrush == null) return@onDrawWithContent
        if (!scrollState.hasHorizontalOverflow()) return@onDrawWithContent
        val leftFade = formulaScrollFadeWidthPx(scrollState.value, size.width, maxFade)
        if (leftFade > 0f) {
            if (leftFade >= fadeWidth - 0.5f) {
                drawRect(brush = leftBrush, topLeft = Offset.Zero, size = Size(fadeWidth, size.height))
            } else {
                scale(scaleX = leftFade / fadeWidth, scaleY = 1f, pivot = Offset.Zero) {
                    drawRect(brush = leftBrush, topLeft = Offset.Zero, size = Size(fadeWidth, size.height))
                }
            }
        }
        val rightFade = formulaScrollFadeWidthPx(scrollState.maxValue - scrollState.value, size.width, maxFade)
        if (rightFade > 0f) {
            translate(left = size.width - rightFade, top = 0f) {
                if (rightFade >= fadeWidth - 0.5f) {
                    drawRect(brush = rightBrush, topLeft = Offset.Zero, size = Size(fadeWidth, size.height))
                } else {
                    scale(scaleX = rightFade / fadeWidth, scaleY = 1f, pivot = Offset.Zero) {
                        drawRect(brush = rightBrush, topLeft = Offset.Zero, size = Size(fadeWidth, size.height))
                    }
                }
            }
        }
    }
}

internal fun constrainInlineFormula(
    content: InlineTextContent,
    maxWidthPx: Float,
    density: Density,
    fadeColor: Color,
    centeredAnswer: Boolean = false,
): InlineTextContent {
    val naturalWidthPx = with(density) { content.placeholder.width.toPx() }
    val clampedWidthPx = clampedInlineFormulaWidthPx(naturalWidthPx, maxWidthPx)
    if (clampedWidthPx == null && !centeredAnswer) return content
    if (!maxWidthPx.isFinite() || maxWidthPx <= 0f) return content
    val clampedPlaceholder = Placeholder(
        width = with(density) { maxWidthPx.toSp() },
        height = content.placeholder.height,
        placeholderVerticalAlign = content.placeholder.placeholderVerticalAlign,
    )
    if (clampedWidthPx == null) {
        // A full line keeps the answer centered within its paragraph, list item or table cell.
        return InlineTextContent(clampedPlaceholder) { alternateText ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content.children(alternateText) }
        }
    }
    return InlineTextContent(clampedPlaceholder) { alternateText ->
        val scrollState = rememberScrollState()
        var viewing by remember(alternateText) { mutableStateOf(false) }
        if (viewing) FormulaViewer(alternateText) { viewing = false }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
                .clickable(onClickLabel = stringResource(R.string.formula_view)) { viewing = true }
                .formulaHorizontalFades(scrollState, fadeColor),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .preferHorizontalScroll { scrollState.hasHorizontalOverflow() }
                    .horizontalScroll(scrollState, enabled = scrollState.hasHorizontalOverflow()),
                contentAlignment = Alignment.CenterStart,
            ) {
                content.children(alternateText)
            }
        }
    }
}

internal fun constrainInlineFormulaMap(
    entries: Map<String, InlineTextContent>,
    maxWidthPx: Float,
    density: Density,
    fadeColor: Color,
    answerTokens: Set<Char> = emptySet(),
): Map<String, InlineTextContent> {
    if (entries.isEmpty() || !maxWidthPx.isFinite() || maxWidthPx <= 0f) return entries
    var changed = false
    val constrained = LinkedHashMap<String, InlineTextContent>(entries.size)
    for ((key, value) in entries) {
        val updated = constrainInlineFormula(value, maxWidthPx, density, fadeColor, key.singleOrNull() in answerTokens)
        if (updated !== value) changed = true
        constrained[key] = updated
    }
    return if (changed) constrained else entries
}

@Composable
internal fun rememberFormulaInlineContent(
    formulas: Map<Char, String>,
    emphasizedTokens: Set<Char> = emptySet(),
    emphasizedColor: Color? = null,
): Map<String, InlineTextContent> {
    val renderer = LocalFormulaRenderer.current ?: rememberFormulaRenderer()
    fun inkFor(id: Char): Color? = if (id in emphasizedTokens) emphasizedColor else null
    var entries by remember(renderer, formulas, emphasizedTokens, emphasizedColor) {
        mutableStateOf(
            formulas.mapNotNull { (id, tex) ->
                renderer.cached(tex, display = false, inkColor = inkFor(id))?.inlineOrWarning(tex)?.let { id.toString() to it }
            }.toMap(),
        )
    }
    // Only the local map publishes content to this composition. A background warm-up may
    // finish after its initial snapshot and before this effect starts.
    if (entries.size < formulas.size) {
        LaunchedEffect(renderer, formulas, emphasizedTokens, emphasizedColor) {
            val prepared = formulas.mapNotNull { (id, tex) ->
                renderer.prepare(tex, display = false, inkColor = inkFor(id)).inlineOrWarning(tex)?.let { id.toString() to it }
            }.toMap()
            if (entries != prepared) entries = prepared
        }
    }
    return entries
}

@Composable
internal fun DisplayFormula(tex: String, modifier: Modifier, streaming: Boolean = false) {
    val answer = remember(tex) { isAnswerFormula(tex) }
    val fontSize = if (answer) AnswerFormulaFontSize else DisplayFormulaFontSize
    val renderer = LocalFormulaRenderer.current ?: rememberFormulaRenderer()
    var result by remember(renderer, tex) { mutableStateOf(renderer.cached(tex, display = true)) }
    if (result == null) LaunchedEffect(renderer, tex) { result = renderer.prepare(tex, display = true) }
    val scrollState = key(tex) { rememberScrollState() }
    val prepared = result
    val surfaceColor = if (answer) Color.Transparent else MaterialTheme.colorScheme.surface
    val fadeColor = if (answer) LocalFormulaFadeColor.current ?: MaterialTheme.colorScheme.surface else surfaceColor
    val fallbackInkColor = MaterialTheme.colorScheme.onSurface
    var viewing by remember(tex) { mutableStateOf(false) }
    if (viewing) FormulaViewer(tex) { viewing = false }
    BoxWithConstraints(
        modifier = modifier
            .retainMinHeightWhileStreaming(streaming, tex)
            .clip(DisplayFormulaShape)
            .background(surfaceColor)
            .clickable(enabled = tex.isNotBlank() && prepared?.failed != true,
                onClickLabel = stringResource(R.string.formula_view)) { viewing = true }
            .formulaHorizontalFades(scrollState, fadeColor) { prepared != null },
    ) {
        val minContentWidth = if (constraints.hasBoundedWidth) maxWidth else 0.dp
        // Measuring the empty loading placeholder as scroll content would clamp a restored offset to zero.
        val scrolling = if (prepared == null) Modifier else Modifier
            .preferHorizontalScroll { scrollState.hasHorizontalOverflow() }
            .horizontalScroll(scrollState, enabled = scrollState.hasHorizontalOverflow())
        Box(Modifier.fillMaxWidth().then(scrolling)) {
            Box(
                modifier = Modifier
                    .widthIn(min = minContentWidth)
                    .padding(
                        horizontal = DisplayFormulaHorizontalPadding,
                        vertical = DisplayFormulaVerticalPadding,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    tex.isBlank() -> Unit
                    prepared == null -> Spacer(Modifier.height(
                        if (tex.length > 90 || '\n' in tex || "\\frac" in tex || "\\begin" in tex) 72.dp else 48.dp,
                    ))
                    prepared.inline == null && !prepared.failed -> {
                        // Preserve the native display path for valid zero-width or zero-height
                        // constructs, including labels and standalone spacing.
                        val answerColor = LocalChatColors.current.sayText
                        val source = remember(tex, answerColor) { emphasizeBoxedResults(tex, answerColor) }
                        Latex(source, config = buildFormulaConfig(fontSize, fallbackInkColor, renderer.darkTheme))
                    }
                    prepared.inline == null -> {
                        FormulaWarning(tex)
                    }
                    else -> prepared.inline.children(tex)
                }
            }
        }
    }
}

private fun PreparedFormula.inlineOrWarning(tex: String): InlineTextContent? {
    inline?.let { return it }
    if (!failed) return null
    return InlineTextContent(
        Placeholder((tex.length.coerceIn(4, 22) * 9 + 10).sp, 24.sp, PlaceholderVerticalAlign.TextCenter),
    ) { FormulaWarning(tex) }
}

@Composable
private fun FormulaWarning(tex: String) {
    val context = LocalContext.current
    val colors = LocalChatColors.current
    Text(
        text = tex,
        modifier = Modifier.background(colors.fieldBackground, DisplayFormulaShape)
            .clickable(onClickLabel = stringResource(R.string.formula_copy)) { copyToClipboard(context, tex) }
            .padding(horizontal = 5.dp),
        fontFamily = FontFamily.Monospace,
        color = colors.warningText,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun FormulaViewer(tex: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val renderer = LocalFormulaRenderer.current ?: rememberFormulaRenderer()
    var prepared by remember(renderer, tex) { mutableStateOf(renderer.cached(tex, display = true)) }
    LaunchedEffect(renderer, tex) { prepared = renderer.prepare(tex, display = true) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).windowInsetsPadding(WindowInsets.safeDrawing)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.formula_view), Modifier.weight(1f).padding(start = 16.dp),
                    style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = { copyToClipboard(context, tex) }) { Text(stringResource(R.string.formula_copy)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
            }
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).clipToBounds(), contentAlignment = Alignment.Center) {
                val inline = prepared?.inline
                if (inline == null) {
                    Text(tex, Modifier.padding(16.dp), fontFamily = FontFamily.Monospace)
                } else {
                    val density = LocalDensity.current
                    val width = with(density) { inline.placeholder.width.toPx() }.coerceAtLeast(1f)
                    val height = with(density) { inline.placeholder.height.toPx() }.coerceAtLeast(1f)
                    val viewportWidth = constraints.maxWidth.toFloat()
                    val viewportHeight = constraints.maxHeight.toFloat()
                    val fit = minOf(1f, viewportWidth / width, viewportHeight / height).coerceAtLeast(0.001f)
                    var zoom by remember(tex, fit) { mutableFloatStateOf(fit) }
                    var pan by remember(tex, fit) { mutableStateOf(Offset.Zero) }
                    Box(Modifier.fillMaxSize()
                        .pointerInput(tex, fit) {
                            detectTapGestures(onDoubleTap = {
                                zoom = if (zoom > fit) fit else maxOf(1f, fit * 2)
                                pan = Offset.Zero
                            })
                        }
                        .pointerInput(tex, fit, viewportWidth, viewportHeight) {
                            detectTransformGestures { centroid, delta, factor, _ ->
                                val next = (zoom * factor).coerceIn(fit, 6f)
                                val anchor = centroid - Offset(size.width / 2f, size.height / 2f)
                                val shifted = anchor + (pan - anchor) * (next / zoom) + delta
                                val maxX = ((width * next - viewportWidth) / 2).coerceAtLeast(0f)
                                val maxY = ((height * next - viewportHeight) / 2).coerceAtLeast(0f)
                                pan = Offset(shifted.x.coerceIn(-maxX, maxX), shifted.y.coerceIn(-maxY, maxY))
                                zoom = next
                            }
                        }, contentAlignment = Alignment.Center,
                    ) {
                        Box(Modifier.wrapContentSize(Alignment.Center, unbounded = true)
                            .requiredSize(with(density) { width.toDp() }, with(density) { height.toDp() })
                            .graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = pan.x; translationY = pan.y }) {
                            inline.children(tex)
                        }
                    }
                }
            }
        }
    }
}
