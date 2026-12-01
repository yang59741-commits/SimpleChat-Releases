package com.simplechat.app.ui.markdown

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.style.TextDecoration
import com.mikepenz.markdown.compose.extendedspans.ExtendedSpans
import org.junit.Assert.*
import org.junit.Test

class CitationSpanPainterTest {
    @Test fun `citation style preserves the real URL while ordinary links retain their style`() {
        val source = AnnotatedString.Builder().apply {
            append(" 1  example")
            addLink(LinkAnnotation.Url("https://example.com/source"), 0, 3)
            addLink(LinkAnnotation.Url("https://example.com/ordinary"), 4, 11)
        }.toAnnotatedString()
        val decorated = ExtendedSpans(CitationSpanPainter(Color.Gray, Color.DarkGray)).extend(source)
        assertEquals(source.text, decorated.text)
        val links = decorated.getLinkAnnotations(0, decorated.length)
        assertEquals("https://example.com/source", (links.first().item as LinkAnnotation.Url).url)
        val style = links.first().item.styles!!.style!!
        assertEquals(TextDecoration.None, style.textDecoration)
        assertTrue(style.baselineShift!!.multiplier < 0f)
        assertNull(links.last().item.styles)
        assertEquals(1, decorated.getStringAnnotations(CitationBackgroundTag, 0, decorated.length).size)
    }

    @Test fun `local memory and conversation badges receive distinct colors and kinds`() {
        val source = AnnotatedString.Builder().apply {
            append("\u202FM1\u202F \u202FC1\u202F \u202FM1\u202F")
            addLink(LinkAnnotation.Url("${LocalMemoryCitationUrlPrefix}0"), 0, 4)
            addLink(LinkAnnotation.Url("${LocalConversationCitationUrlPrefix}1"), 5, 9)
            addLink(LinkAnnotation.Url("https://example.com/ordinary"), 10, 14)
        }.toAnnotatedString()
        val decorated = ExtendedSpans(
            CitationSpanPainter(
                foreground = Color.Gray,
                background = Color.DarkGray,
                memoryForeground = Color.Magenta,
                memoryBackground = Color.Magenta,
                conversationForeground = Color.Yellow,
                conversationBackground = Color.Yellow,
            ),
        ).extend(source)
        val links = decorated.getLinkAnnotations(0, decorated.length)
        assertEquals(Color.Magenta, links[0].item.styles!!.style!!.color)
        assertEquals(TextDecoration.None, links[0].item.styles!!.style!!.textDecoration)
        assertTrue(links[0].item.styles!!.style!!.baselineShift!!.multiplier < 0f)
        assertEquals(Color.Yellow, links[1].item.styles!!.style!!.color)
        assertNull(links[2].item.styles)
        val badges = decorated.getStringAnnotations(CitationBackgroundTag, 0, decorated.length)
        assertEquals(listOf(BadgeKindMemory, BadgeKindConversation), badges.map { it.item })
    }
}
