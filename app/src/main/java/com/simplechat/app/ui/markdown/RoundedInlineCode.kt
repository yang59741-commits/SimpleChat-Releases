package com.simplechat.app.ui.markdown

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isUnspecified
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isUnspecified
import com.mikepenz.markdown.compose.extendedspans.ExtendedSpanPainter
import com.mikepenz.markdown.compose.extendedspans.SpanDrawInstructions
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.ast.ASTNode

internal fun ASTNode.hasInlineCode(): Boolean =
    type == MarkdownElementTypes.CODE_SPAN || children.any { it.hasInlineCode() }

internal data class InlineCodeLineBox(
    val line: Int,
    val left: Float,
    val right: Float,
    val baseline: Float,
    val prevBaseline: Float? = null,
    val nextBaseline: Float? = null,
)

/**
 * Center the pill vertically around monospace glyph ink (~[-0.77em, +0.21em] from baseline)
 * instead of the paragraph/table line box, whose asymmetric leading leaves almost no bottom room
 * for descenders (`g`, `p`, `/`) while letting raw line boxes touch across wrapped lines.
 */
internal fun computeInlineCodePillRect(
    box: InlineCodeLineBox,
    codeFontSizePx: Float,
    minVerticalSeamPx: Float,
    horizontalPaddingPx: Float,
): Rect {
    var top = box.baseline - codeFontSizePx * TopAscentFactor
    var bottom = box.baseline + codeFontSizePx * BottomDescentFactor

    box.prevBaseline?.let { prev ->
        val prevBottom = prev + codeFontSizePx * BottomDescentFactor
        val overlap = (prevBottom + minVerticalSeamPx) - top
        if (overlap > 0f) top += overlap * 0.5f
    }
    box.nextBaseline?.let { next ->
        val nextTop = next - codeFontSizePx * TopAscentFactor
        val overlap = (bottom + minVerticalSeamPx) - nextTop
        if (overlap > 0f) bottom -= overlap * 0.5f
    }

    val left = box.left - horizontalPaddingPx
    val right = (box.right + horizontalPaddingPx).coerceAtLeast(left)
    val safeHeight = (bottom - top).coerceAtLeast(0f)
    return Rect(left = left, top = top, right = right, bottom = top + safeHeight)
}

/** Paint each wrapped line independently; the renderer's inserted edge spaces stay transparent. */
internal class RoundedInlineCodePainter(
    private val onLineCount: ((Int) -> Unit)? = null,
) : ExtendedSpanPainter() {
    override fun decorate(
        span: SpanStyle,
        start: Int,
        end: Int,
        text: AnnotatedString,
        builder: AnnotatedString.Builder,
    ): SpanStyle {
        if (span.background.isUnspecified) return span
        builder.addStringAnnotation(InlineCodeBackgroundTag, span.background.toArgb().toString(), start, end)
        return span.copy(background = Color.Unspecified)
    }

    override fun decorate(
        linkAnnotation: LinkAnnotation,
        start: Int,
        end: Int,
        text: AnnotatedString,
        builder: AnnotatedString.Builder,
    ): LinkAnnotation = linkAnnotation

    override fun drawInstructionsFor(layoutResult: TextLayoutResult, color: Color?): SpanDrawInstructions {
        onLineCount?.invoke(layoutResult.lineCount)
        val layoutInput = layoutResult.layoutInput
        val text = layoutInput.text
        val spans = text.getStringAnnotations(InlineCodeBackgroundTag, 0, text.length)
        if (spans.isEmpty()) return NoSpanDrawInstructions

        val lineCount = layoutResult.lineCount
        val backgrounds = spans.mapNotNull { span ->
            val lines = LinkedHashMap<Int, Rect>()
            // The renderer adds one decorative space on either side of the code span.
            val padded = span.end - span.start > 2 &&
                text[span.start].isWhitespace() && text[span.end - 1].isWhitespace()
            val first = if (padded) span.start + 1 else span.start
            val endExclusive = if (padded) span.end - 1 else span.end
            for (offset in first until endExclusive) {
                val line = layoutResult.getLineForOffset(offset)
                val box = layoutResult.getBoundingBox(offset)
                val previous = lines[line]
                lines[line] = if (previous == null) box else Rect(
                    minOf(previous.left, box.left), minOf(previous.top, box.top),
                    maxOf(previous.right, box.right), maxOf(previous.bottom, box.bottom),
                )
            }
            if (lines.isEmpty()) return@mapNotNull null
            val codeFontSizePx = resolveCodeFontSizePx(
                text = text,
                start = span.start,
                end = span.end,
                fallbackStyle = layoutInput.style,
                density = layoutInput.density,
                fallbackBoxHeight = lines.values.first().height,
            )
            val lineBoxes = lines.map { (line, box) ->
                InlineCodeLineBox(
                    line = line,
                    left = box.left,
                    right = box.right,
                    baseline = layoutResult.getLineBaseline(line),
                    prevBaseline = if (line > 0) layoutResult.getLineBaseline(line - 1) else null,
                    nextBaseline = if (line + 1 < lineCount) layoutResult.getLineBaseline(line + 1) else null,
                )
            }
            Triple(Color(span.item.toInt()), codeFontSizePx, lineBoxes)
        }
        if (backgrounds.isEmpty()) return NoSpanDrawInstructions

        return SpanDrawInstructions {
            val maxCornerPx = 4.dp.toPx()
            val maxHorizontalPadPx = 2.5.dp.toPx()
            val minSeamFloorPx = 2.5.dp.toPx()
            backgrounds.forEach { (background, codeFontSizePx, lineBoxes) ->
                val minVerticalSeamPx = maxOf(minSeamFloorPx, codeFontSizePx * MinSeamFactor)
                val horizontalPaddingPx = minOf(maxHorizontalPadPx, codeFontSizePx * HorizontalPadFactor)
                lineBoxes.forEach { lineBox ->
                    val rect = computeInlineCodePillRect(
                        box = lineBox,
                        codeFontSizePx = codeFontSizePx,
                        minVerticalSeamPx = minVerticalSeamPx,
                        horizontalPaddingPx = horizontalPaddingPx,
                    )
                    val radius = minOf(maxCornerPx, rect.height * 0.5f)
                    drawRoundRect(
                        color = background,
                        topLeft = Offset(rect.left, rect.top),
                        size = Size(rect.width, rect.height),
                        cornerRadius = CornerRadius(radius, radius),
                    )
                }
            }
        }
    }
}

private fun resolveCodeFontSizePx(
    text: AnnotatedString,
    start: Int,
    end: Int,
    fallbackStyle: TextStyle,
    density: Density,
    fallbackBoxHeight: Float,
): Float = with(density) {
    val spanFontSize = text.spanStyles
        .lastOrNull { it.start <= start && it.end >= end && !it.item.fontSize.isUnspecified }
        ?.item?.fontSize
    val baseFontSize = fallbackStyle.fontSize
    when {
        spanFontSize != null && spanFontSize.isSp -> spanFontSize.toPx()
        spanFontSize != null && spanFontSize.isEm && baseFontSize.isSp -> baseFontSize.toPx() * spanFontSize.value
        baseFontSize.isSp -> baseFontSize.toPx()
        else -> fallbackBoxHeight * 0.72f
    }
}

internal const val InlineCodeBackgroundTag = "simplechat_inline_code_background"
private const val TopAscentFactor = 0.89f
private const val BottomDescentFactor = 0.31f
private const val MinSeamFactor = 0.22f
private const val HorizontalPadFactor = 0.18f

// ExtendedSpans compares its observable instruction list after each text layout.
internal val NoSpanDrawInstructions = SpanDrawInstructions { }
