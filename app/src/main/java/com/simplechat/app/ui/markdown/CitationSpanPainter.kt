package com.simplechat.app.ui.markdown

import android.graphics.Paint
import android.graphics.Rect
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
import androidx.compose.ui.unit.em
import com.mikepenz.markdown.compose.extendedspans.ExtendedSpanPainter
import com.mikepenz.markdown.compose.extendedspans.SpanDrawInstructions

/** The padded subscript label is reserved for verified web and local citations. */
internal class CitationSpanPainter(
    private val foreground: Color,
    private val background: Color,
    private val memoryForeground: Color = Color(0xFF7D62A6),
    private val memoryBackground: Color = Color(0xFF7D62A6).copy(alpha = 0.16f),
    private val conversationForeground: Color = foreground,
    private val conversationBackground: Color = background,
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
            baselineShift = BaselineShift(-CitationBaselineOffset),
            textDecoration = TextDecoration.None,
        )
        return LinkAnnotation.Url(
            linkAnnotation.url,
            TextLinkStyles(style = style, focusedStyle = style, hoveredStyle = style, pressedStyle = style),
            linkAnnotation.linkInteractionListener,
        )
    }

    override fun drawInstructionsFor(layoutResult: TextLayoutResult, color: Color?): SpanDrawInstructions {
        val text = layoutResult.layoutInput.text
        val spans = text.getStringAnnotations(CitationBackgroundTag, 0, text.length)
        if (spans.isEmpty()) return NoSpanDrawInstructions
        return SpanDrawInstructions {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = with(layoutResult.layoutInput.density) {
                    layoutResult.layoutInput.style.fontSize.toPx()
                } * CitationFontScale
            }
            spans.forEach { span ->
                val firstGlyph = span.start + 1
                val lastGlyph = span.end - 2
                val line = layoutResult.getLineForOffset(firstGlyph)
                if (line != layoutResult.getLineForOffset(lastGlyph)) return@forEach
                val first = layoutResult.getBoundingBox(firstGlyph)
                val last = layoutResult.getBoundingBox(lastGlyph)
                val label = text.text.substring(firstGlyph, lastGlyph + 1)
                val ink = Rect()
                paint.getTextBounds(label, 0, label.length, ink)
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
                drawRoundRect(
                    color = fill,
                    topLeft = Offset(centerX - width / 2, centerY - height / 2),
                    size = Size(width, height),
                    cornerRadius = CornerRadius(height / 2),
                )
            }
        }
    }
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
private const val CitationFontScale = 0.74f
private const val CitationBaselineOffset = 0.20f
