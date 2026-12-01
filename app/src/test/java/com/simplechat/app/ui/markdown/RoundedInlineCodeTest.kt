package com.simplechat.app.ui.markdown

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isUnspecified
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import com.mikepenz.markdown.annotator.DefaultAnnotatorSettings
import com.mikepenz.markdown.annotator.buildMarkdownAnnotatedString
import com.mikepenz.markdown.compose.extendedspans.ExtendedSpans
import com.mikepenz.markdown.model.markdownAnnotator
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.flavours.gfm.GFMTokenTypes
import org.intellij.markdown.parser.MarkdownParser
import org.junit.Assert.*
import org.junit.Test

class RoundedInlineCodeTest {
    @Test fun `inline code detection uses parsed nodes without treating fenced code or escaped ticks as pills`() {
        val parser = MarkdownParser(GFMFlavourDescriptor())
        assertTrue(parser.buildMarkdownTreeFromString("中文 `textarea` 说明").hasInlineCode())
        assertTrue(parser.buildMarkdownTreeFromString("- `AbortController` + `finish_reason`").hasInlineCode())
        assertFalse(parser.buildMarkdownTreeFromString("```kotlin\nval x = 1\n```").hasInlineCode())
        assertFalse(parser.buildMarkdownTreeFromString("\\`普通文本\\`").hasInlineCode())
    }

    @Test fun `background decoration preserves selectable content and keeps adjacent spans separate`() {
        val original = AnnotatedString.Builder().apply {
            append(" textarea  focus() ")
            addStyle(SpanStyle(background = Color.Gray), 0, 10)
            addStyle(SpanStyle(background = Color.Gray), 10, length)
            addStringAnnotation("reference", "https://example.com", 1, 9)
        }.toAnnotatedString()
        val decorated = ExtendedSpans(RoundedInlineCodePainter()).extend(original)
        assertEquals(original.text, decorated.text)
        assertEquals(original.getStringAnnotations("reference", 0, original.length),
            decorated.getStringAnnotations("reference", 0, decorated.length))
        val backgrounds = decorated.getStringAnnotations(InlineCodeBackgroundTag, 0, decorated.length)
        assertEquals(2, backgrounds.size)
        assertEquals(10, backgrounds.first().end)
        assertEquals(10, backgrounds.last().start)
        assertTrue(decorated.spanStyles.all { it.item.background.isUnspecified })
    }

    @Test fun `wrapped table inline code pills keep vertical seam, descender clearance, and wrapped edge padding`() {
        val codeFontSizePx = 38.16f
        val minSeamPx = 8.4f
        val horizontalPadPx = 6.875f
        val line1 = InlineCodeLineBox(
            line = 1,
            left = 0f,
            right = 340f,
            baseline = 1121f,
            prevBaseline = 1065f,
            nextBaseline = 1177f,
        )
        val line2 = InlineCodeLineBox(
            line = 2,
            left = 0f,
            right = 160f,
            baseline = 1177f,
            prevBaseline = 1121f,
            nextBaseline = null,
        )

        val rect1 = computeInlineCodePillRect(line1, codeFontSizePx, minSeamPx, horizontalPadPx)
        val rect2 = computeInlineCodePillRect(line2, codeFontSizePx, minSeamPx, horizontalPadPx)

        // Upper and lower wrapped lines do not touch or overlap.
        assertTrue("Expected positive vertical seam, got ${rect2.top - rect1.bottom}", rect2.top - rect1.bottom >= minSeamPx)
        // Both cap top (~baseline - 29px) and `g`/`/` descender (~baseline + 8px) stay inside the pill.
        assertTrue(rect1.top < 1121f - 29f)
        assertTrue(rect1.bottom > 1121f + 8f)
        // Wrapped break at x = 0 still gets symmetric horizontal padding for rounded corners.
        assertEquals(-horizontalPadPx, rect1.left, 0.01f)
        assertEquals(340f + horizontalPadPx, rect1.right, 0.01f)
        assertEquals(-horizontalPadPx, rect2.left, 0.01f)
        assertEquals(160f + horizontalPadPx, rect2.right, 0.01f)
    }

    @Test fun `ultra-tight consecutive lines still enforce minimum vertical seam`() {
        val codeFontSizePx = 38f
        val minSeamPx = 9f
        val topLine = InlineCodeLineBox(line = 0, left = 10f, right = 100f, baseline = 40f, nextBaseline = 84f)
        val midLine = InlineCodeLineBox(line = 1, left = 0f, right = 120f, baseline = 84f, prevBaseline = 40f, nextBaseline = 128f)
        val botLine = InlineCodeLineBox(line = 2, left = 0f, right = 80f, baseline = 128f, prevBaseline = 84f)

        val r0 = computeInlineCodePillRect(topLine, codeFontSizePx, minSeamPx, 6f)
        val r1 = computeInlineCodePillRect(midLine, codeFontSizePx, minSeamPx, 6f)
        val r2 = computeInlineCodePillRect(botLine, codeFontSizePx, minSeamPx, 6f)

        assertEquals(minSeamPx, r1.top - r0.bottom, 0.01f)
        assertEquals(minSeamPx, r2.top - r1.bottom, 0.01f)
    }

    @Test fun `gfm table cells decorate inline code backgrounds and citation badges via ExtendedSpans`() {
        val markdown = "| 模型 | 备注 |\n|---|---|\n| `text-embedding-3-small` | 限额 [\u202F1\u202F](https://example.com) |"
        val tree = MarkdownParser(GFMFlavourDescriptor()).buildMarkdownTreeFromString(markdown)
        val cells = mutableListOf<ASTNode>()
        fun collectCells(node: ASTNode) {
            if (node.type == GFMTokenTypes.CELL) cells += node
            node.children.forEach(::collectCells)
        }
        collectCells(tree)
        assertEquals(4, cells.size)

        val settings = DefaultAnnotatorSettings(
            linkTextSpanStyle = TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline)),
            codeSpanStyle = SpanStyle(background = Color.LightGray),
            annotator = markdownAnnotator(),
        )
        val spans = ExtendedSpans(
            RoundedInlineCodePainter(),
            CitationSpanPainter(Color.Gray, Color.DarkGray),
        )

        val codeCell = buildAnnotatedString { buildMarkdownAnnotatedString(markdown, cells[2], settings) }
        val decoratedCodeCell = spans.extend(codeCell)
        assertEquals(1, decoratedCodeCell.getStringAnnotations(InlineCodeBackgroundTag, 0, decoratedCodeCell.length).size)
        assertTrue(decoratedCodeCell.spanStyles.all { it.item.background.isUnspecified })

        val citationCell = buildAnnotatedString { buildMarkdownAnnotatedString(markdown, cells[3], settings) }
        val decoratedCitationCell = spans.extend(citationCell)
        assertEquals(1, decoratedCitationCell.getStringAnnotations(CitationBackgroundTag, 0, decoratedCitationCell.length).size)
    }
}
