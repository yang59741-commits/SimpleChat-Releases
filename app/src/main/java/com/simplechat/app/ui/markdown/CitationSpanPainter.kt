package com.simplechat.app.ui.markdown

import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.LinkInteractionListener
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.isUnspecified
import com.mikepenz.markdown.compose.extendedspans.ExtendedSpanPainter
import com.mikepenz.markdown.compose.extendedspans.SpanDrawInstructions

internal val LocalWebCitationPreview = staticCompositionLocalOf<((String) -> Unit)?> { null }

/** The padded subscript label is reserved for verified web and local citations. */
internal class CitationSpanPainter(
    private val foreground: Color,
    private val background: Color,
    private val memoryForeground: Color = Color(0xFF7D62A6),
    private val memoryBackground: Color = Color(0xFF7D62A6).copy(alpha = 0.16f),
    private val conversationForeground: Color = foreground,
    private val conversationBackground: Color = background,
    private val onWebCitation: ((String) -> Unit)? = null,
) : ExtendedSpanPainter() {
    override fun decorate(
        span: SpanStyle,
        start: Int,
        end: Int,
        text: AnnotatedString,
        builder: AnnotatedString.Builder,
    ): SpanStyle = span

    override fun decorate(
        linkAnnotation: LinkAnnotation,
        start: Int,
        end: Int,
        text: AnnotatedString,
        builder: AnnotatedString.Builder,
    ): LinkAnnotation {
        if (linkAnnotation !is LinkAnnotation.Url) return linkAnnotation
        val label = text.text.substring(start, end)
        val kind = citationBadgeKind(label, linkAnnotation.url) ?: return linkAnnotation
        builder.addStringAnnotation(CitationBackgroundTag, kind, start, end)
        val textColor = when (kind) {
            BadgeKindMemory -> memoryForeground
            BadgeKindConversation -> conversationForeground
            else -> foreground
        }
        val style = SpanStyle(
            color = textColor,
            fontSize = CitationFontScale.em,
            letterSpacing = 0.05.em,
            baselineShift = BaselineShift(-CitationBaselineOffset),
            textDecoration = TextDecoration.None,
        )
        return LinkAnnotation.Url(
            linkAnnotation.url,
            TextLinkStyles(style = style, focusedStyle = style, hoveredStyle = style,
                pressedStyle = style.copy(textDecoration = TextDecoration.Underline)),
            if (kind == BadgeKindWeb && onWebCitation != null) LinkInteractionListener {
                onWebCitation.invoke(linkAnnotation.url)
            } else linkAnnotation.linkInteractionListener,
        )
    }

    private class PillGeometry(
        val fill: Color,
        val topLeft: Offset,
        val size: Size,
        val cornerRadius: CornerRadius,
    )

    override fun drawInstructionsFor(layoutResult: TextLayoutResult, color: Color?): SpanDrawInstructions {
        val text = layoutResult.layoutInput.text
        val spans = text.getStringAnnotations(CitationBackgroundTag, 0, text.length)
        if (spans.isEmpty()) return NoSpanDrawInstructions
        val density = layoutResult.layoutInput.density
        val baseFontSize = layoutResult.layoutInput.style.fontSize
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val input = layoutResult.layoutInput
        paint.typeface = input.fontFamilyResolver.resolve(
            input.style.fontFamily, input.style.fontWeight ?: FontWeight.Normal,
            input.style.fontStyle ?: FontStyle.Normal, input.style.fontSynthesis ?: FontSynthesis.All,
        ).value as? Typeface
        val ink = Rect()
        val pills = ArrayList<PillGeometry>(spans.size)
        for (span in spans) {
            val firstGlyph = span.start + 1
            val lastGlyph = span.end - 2
            if (firstGlyph < 0 || firstGlyph > lastGlyph || lastGlyph >= text.length) continue
            val line = layoutResult.getLineForOffset(firstGlyph)
            if (line != layoutResult.getLineForOffset(lastGlyph)) continue
            val first = layoutResult.getBoundingBox(firstGlyph)
            val last = layoutResult.getBoundingBox(lastGlyph)
            val resolvedBasePx = resolveCitationBaseFontSizePx(
                text = text,
                start = span.start,
                end = span.end,
                baseFontSize = baseFontSize,
                density = density,
                fallbackBoxHeight = first.height,
            )
            if (!resolvedBasePx.isFinite() || resolvedBasePx <= 0f) continue
            paint.textSize = resolvedBasePx * CitationFontScale
            paint.getTextBounds(text.text, firstGlyph, lastGlyph + 1, ink)
            // Center the fill around the label ink, not the font's ascent/descent
            // or reserved padding. Those include whitespace unrelated to the glyph.
            val baseline = layoutResult.getLineBaseline(line) - paint.ascent() * CitationBaselineOffset
            val centerX = (first.left + last.right) / 2
            val centerY = baseline + ink.exactCenterY()
            val padding = paint.textSize * 0.16f
            val height = ink.height() + padding * 2
            val width = maxOf(height, last.right - first.left + padding * 2)
            val fill = when (span.item) {
                BadgeKindMemory -> memoryBackground
                BadgeKindConversation -> conversationBackground
                else -> background
            }
            pills += PillGeometry(
                fill = fill,
                topLeft = Offset(centerX - width / 2, centerY - height / 2),
                size = Size(width, height),
                cornerRadius = CornerRadius(height / 2),
            )
        }
        if (pills.isEmpty()) return NoSpanDrawInstructions
        return SpanDrawInstructions {
            for (i in pills.indices) {
                val pill = pills[i]
                drawRoundRect(
                    color = pill.fill,
                    topLeft = pill.topLeft,
                    size = pill.size,
                    cornerRadius = pill.cornerRadius,
                )
            }
        }
    }
}

internal fun resolveCitationBaseFontSizePx(
    text: AnnotatedString,
    start: Int,
    end: Int,
    baseFontSize: TextUnit,
    density: Density,
    fallbackBoxHeight: Float,
): Float = with(density) {
    val spanSize = text.spanStyles
        .lastOrNull { it.start <= start && it.end >= end && !it.item.fontSize.isUnspecified && it.item.fontSize.isSp }
        ?.item?.fontSize
    if (spanSize != null) return spanSize.toPx()
    if (!baseFontSize.isUnspecified && baseFontSize.isSp) return baseFontSize.toPx()
    return fallbackBoxHeight * 0.72f
}

internal fun isCitationBadge(label: String): Boolean =
    label.startsWith('\u202F') && label.endsWith('\u202F') &&
        label.length > 2 && label.substring(1, label.lastIndex).all { it in '0'..'9' }

internal fun isLocalCitationBadge(label: String, prefix: Char): Boolean =
    label.startsWith('\u202F') && label.endsWith('\u202F') &&
        label.length > 3 && label[1] == prefix &&
        label.substring(2, label.lastIndex).all { it in '0'..'9' }

internal fun citationBadgeKind(label: String, url: String): String? = when {
    url.startsWith(LocalMemoryCitationUrlPrefix) && isLocalCitationBadge(label, 'M') -> BadgeKindMemory
    url.startsWith(LocalConversationCitationUrlPrefix) && isLocalCitationBadge(label, 'C') -> BadgeKindConversation
    isCitationBadge(label) -> BadgeKindWeb
    else -> null
}

internal const val LocalCitationUrlPrefix = "simplechat-local://"
internal const val LocalMemoryCitationUrlPrefix = "simplechat-local://memory/"
internal const val LocalConversationCitationUrlPrefix = "simplechat-local://conversation/"
internal const val BadgeKindWeb = "web"
internal const val BadgeKindMemory = "memory"
internal const val BadgeKindConversation = "conversation"
internal const val CitationBackgroundTag = "simplechat_web_citation"
private const val CitationFontScale = 0.79f
private const val CitationBaselineOffset = 0.20f
