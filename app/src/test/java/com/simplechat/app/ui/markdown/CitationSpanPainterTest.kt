package com.simplechat.app.ui.markdown

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.withStyle
import com.mikepenz.markdown.annotator.AnnotatorSettings
import com.mikepenz.markdown.annotator.DefaultAnnotatorSettings
import com.mikepenz.markdown.annotator.buildMarkdownAnnotatedString
import com.mikepenz.markdown.compose.extendedspans.ExtendedSpans
import com.mikepenz.markdown.model.State
import com.mikepenz.markdown.model.markdownAnnotator
import com.mikepenz.markdown.model.parseMarkdown
import com.simplechat.app.net.LocalReference
import com.simplechat.app.ui.chat.SourceRef
import com.simplechat.app.ui.chat.referencedLocalSources
import com.simplechat.app.ui.chat.resolveCitationLinks
import com.simplechat.app.ui.chat.resolveLocalCitationLinks
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.ast.ASTNode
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

    @Test fun `end to end markdown parsing and ExtendedSpans decorate web memory and conversation badges`() {
        val webSources = listOf(
            SourceRef(1, "https://example.com/a__b__c?q=x|y", "示例", "example.com", null, null, null),
        )
        val localReceipts = listOf(
            LocalReference("memory", "mem-1", "称呼", "叫我小陈", alias = "M1"),
            LocalReference("conversation", "msg-1", "旅行计划", "下周去杭州", "chat-1", alias = "C1"),
        )
        val raw = "正文结论[citation:1]【记忆：M1】\n\n**重点总结[M1]**\n\n- 列表条目[会话：C1]"
        val afterWeb = resolveCitationLinks(raw, webSources)
        val cited = referencedLocalSources(afterWeb, localReceipts)
        assertEquals(localReceipts, cited)
        val afterLocal = resolveLocalCitationLinks(afterWeb, cited, streaming = false)

        val blocks = finalMarkdownBlocks(afterLocal)
        assertEquals(3, blocks.size)

        val settingsRef = arrayOfNulls<AnnotatorSettings>(1)
        val annotator = markdownAnnotator { content, child ->
            val settings = settingsRef[0]
            if (child.type == MarkdownElementTypes.STRONG && settings != null) {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = Color.Red)) {
                    buildMarkdownAnnotatedString(content, child, settings)
                }
                true
            } else false
        }
        settingsRef[0] = DefaultAnnotatorSettings(
            linkTextSpanStyle = TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline)),
            codeSpanStyle = SpanStyle(background = Color.LightGray),
            annotator = annotator,
        )
        val spans = ExtendedSpans(
            RoundedInlineCodePainter(),
            CitationSpanPainter(
                foreground = Color.Gray,
                background = Color.DarkGray,
                memoryForeground = Color.Magenta,
                memoryBackground = Color.Magenta,
                conversationForeground = Color.Yellow,
                conversationBackground = Color.Yellow,
            ),
        )

        fun collectParagraphs(node: ASTNode): List<ASTNode> = buildList {
            if (node.type == MarkdownElementTypes.PARAGRAPH) {
                add(node)
            } else {
                node.children.forEach { addAll(collectParagraphs(it)) }
            }
        }

        val decoratedLinks = mutableListOf<String>()
        val decoratedKinds = blocks.map { block ->
            val parsed = parseMarkdown(block.text) as State.Success
            val paragraphs = collectParagraphs(parsed.node)
            assertTrue("expected parsed paragraphs for block: ${block.text}", paragraphs.isNotEmpty())
            paragraphs.flatMap { paragraph ->
                val annotated = buildAnnotatedString {
                    buildMarkdownAnnotatedString(parsed.content, paragraph, settingsRef[0]!!)
                }
                val extended = spans.extend(annotated)
                decoratedLinks += extended.getLinkAnnotations(0, extended.length)
                    .mapNotNull { (it.item as? LinkAnnotation.Url)?.url }
                extended.getStringAnnotations(CitationBackgroundTag, 0, extended.length).map { it.item }
            }
        }
        assertEquals(
            listOf(
                listOf(BadgeKindWeb, BadgeKindMemory),
                listOf(BadgeKindMemory),
                listOf(BadgeKindConversation),
            ),
            decoratedKinds,
        )
        assertEquals(
            listOf(
                "https://example.com/a__b__c?q=x%7Cy",
                "${LocalMemoryCitationUrlPrefix}0",
                "${LocalMemoryCitationUrlPrefix}0",
                "${LocalConversationCitationUrlPrefix}1",
            ),
            decoratedLinks,
        )
    }

    @Test fun `badge background follows the enclosing text size with an unspecified layout fallback`() {
        val text = buildAnnotatedString {
            append("标题\u202FM1\u202F")
            addStyle(SpanStyle(fontSize = 24.sp), 0, length)
        }
        val density = Density(2f, 1f)
        assertEquals(48f, resolveCitationBaseFontSizePx(text, 2, 6, 16.sp, density, 40f), 0.001f)
        assertEquals(48f, resolveCitationBaseFontSizePx(text, 2, 6, TextUnit.Unspecified, density, 40f), 0.001f)
    }
}
