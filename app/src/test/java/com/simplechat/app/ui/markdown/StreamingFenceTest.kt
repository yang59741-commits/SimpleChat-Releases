package com.simplechat.app.ui.markdown

import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.parser.MarkdownParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamingFenceTest {
    private val blocks = StreamingMarkdownNormalizer()
    private val math = StreamingMathSplitter()
    private val parser = MarkdownParser(GFMFlavourDescriptor())

    private fun checkFence(raw: String) {
        val prefix = requireNotNull(streamingFenceHead(raw))
        fun node(text: String) = parser.buildMarkdownTreeFromString(text)
            .children.single { it.type == MarkdownElementTypes.CODE_FENCE }
        val full = FenceSource(raw, node(raw))
        val live = FenceSource(raw, node(prefix), continued = true)
        assertEquals(full.language, live.language)
        assertEquals(full.closed, live.closed)
        assertEquals(full.lineCount, live.lineCount)
        assertEquals(full.fullSource(), live.fullSource())
        assertEquals(full.display(false), live.display(false))
        assertEquals(full.display(true), live.display(true))
    }

    @Test fun continuationMatchesGfmForCopyAndBothDisplayModes() {
        for (marker in listOf("```", "~~~")) for (language in listOf("", "kotlin", "c++")) {
            val start = marker + language + "\n"
            for (body in listOf("\n\n", "x\ny", " x\n\t y\n  ", "\n  中\n\n\n", "\t1\n$-a\n\n",
                "    abc\n".repeat(80) + " less indented\n", "x\n\n" + marker.take(2))) {
                checkFence(start + body)
            }
            assertEquals(null, streamingFenceHead(start + "x\ny\n" + marker + "\nplain"))
        }
    }

    private fun checkPrefix(raw: String) {
        assertEquals(raw, finalMarkdownBlocks(raw), blocks.blocks(raw))
        assertEquals(raw, markdownMathParts(raw), math.parts(raw))
        if (isSingleOpenFence(raw)) {
            assertEquals(listOf(MarkdownBlock(0, raw)), blocks.blocks(raw))
            assertEquals(listOf(MathPart.Prose(raw, emptyMap())), math.parts(raw))
            assertSame(raw, withStreamingCursor(raw))
        }
    }

    @Test fun appendedCodePreservesBlankLinesMarkupAndClosingBoundary() {
        for (marker in listOf("```", "~~~")) {
            val start = marker + "kotlin\n"
            val open = start + "\n\n  val x_y = \"\$z\$ / 2\"\n  \n\n<br>**bold**\n[a]: https://example.org\n"
            assertTrue(isSingleOpenFence(start))
            assertTrue(isSingleOpenFence(open))
            val closed = open + marker
            val doc = closed + "\n\n末尾 \\(x^2\\)"
            for (n in 1..doc.length) checkPrefix(doc.take(n))
            assertFalse(isSingleOpenFence(closed))
            assertEquals(closed, withStreamingCursor(closed))
            assertTrue(withStreamingCursor(doc).endsWith("▍"))
        }
    }

    @Test fun rewritesDoNotLeakFenceStateOrSwallowProse() {
        val open = "```\n    * ok\n\n\n"
        assertTrue(isSingleOpenFence(open))
        for (text in listOf(
            "\n$open", "  $open", "开头\n\n$open", "$open```\n\n结尾",
            "```kotlin\r\nval x = 2", "````kotlin\n```\n", "```lang extra\ntext",
            "```kt", "```a`b\ntext", "~~~text\nabc~~~xyz", "普通文字 \\(x^2\\)",
        )) {
            checkPrefix(open)
            assertFalse(text, isSingleOpenFence(text))
            checkPrefix(text)
        }
    }
}
