package com.simplechat.app.ui.markdown

import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.ASTNode

/** Offsets refer to the full Markdown document. Only copying or expanding needs the complete body. */
internal class FenceSource(
    private val content: String,
    node: ASTNode,
    private val continued: Boolean = false,
) {
    private val children = node.children
    val language = children.firstOrNull { it.type == MarkdownTokenTypes.FENCE_LANG }?.let {
        content.substring(it.startOffset, it.endOffset).trim().takeWhile { ch -> !ch.isWhitespace() }
    }
    private val close = children.lastOrNull { it.type == MarkdownTokenTypes.CODE_FENCE_END }
    val closed: Boolean get() = close != null
    private val start = children.firstOrNull { it.type == MarkdownTokenTypes.EOL }?.endOffset ?: node.endOffset
    private val end: Int
    val lineCount: Int

    init {
        var limit = if (continued) content.length else node.endOffset
        if (close != null) {
            limit = close.startOffset
            while (limit > start && content[limit - 1] != '\n') limit--
            if (limit > start) limit--
            if (limit > start && content[limit - 1] == '\r') limit--
        } else {
            while (limit > start && content[limit - 1] in "\r\n") limit--
        }
        end = limit.coerceAtLeast(start)
        var lines = 1
        for (i in start until end) if (content[i] == '\n') lines++
        lineCount = lines
    }

    fun fullSource(): String = content.substring(start, end).replace("\r\n", "\n")

    fun display(collapsed: Boolean): String {
        if (start == end || children.size < 3) return ""
        // The renderer takes these AST offsets before replaceIndent(). The open fence also
        // includes its last child, which may still be receiving characters.
        val first = children[2].startOffset
        val last = if (closed) {
            val firstContent = if (language != null && children.size > 3) 3 else 2
            children[(children.size - 2).coerceAtLeast(firstContent)].endOffset
        } else if (continued) content.length else children.last().endOffset
        if (!collapsed) return content.substring(first, last).replaceIndent()
        return dedentedPrefix(content, first, last, CollapsedRenderLines)
    }
}

/** Equivalent to replaceIndent().truncatedToLines(limit), without allocating any hidden lines. */
internal fun dedentedPrefix(text: String, start: Int, end: Int, limit: Int): String {
    var minIndent = Int.MAX_VALUE
    var lineStart = start
    var firstVisible = start
    var lastVisible = end
    var visibleLines = 0
    // A less-indented line outside the preview still affects the indentation of the preview.
    while (lineStart <= end) {
        var i = lineStart
        while (i < end && text[i] != '\n' && text[i] != '\r' && text[i].isWhitespace()) i++
        val blank = i == end || text[i] == '\r' || text[i] == '\n'
        if (!blank) minIndent = minOf(minIndent, i - lineStart)
        while (i < end && text[i] != '\n' && text[i] != '\r') i++
        if (i == end) {
            if (blank) {
                lastVisible = lineStart
                if (lastVisible > start && text[lastVisible - 1] == '\n') lastVisible--
                if (lastVisible > start && text[lastVisible - 1] == '\r') lastVisible--
            }
            break
        }
        if (text[i] == '\r' && i + 1 < end && text[i + 1] == '\n') i++
        if (lineStart == start && blank) {
            firstVisible = i + 1
        } else {
            visibleLines++
            // At least one complete hidden row follows the preview. With zero common
            // indent no later row (including a final blank one) can change what is shown.
            if (visibleLines > limit && minIndent == 0) break
        }
        lineStart = i + 1
    }
    val indent = if (minIndent == Int.MAX_VALUE) 0 else minIndent
    return buildString {
        var pos = firstVisible
        var count = 0
        while (pos < lastVisible && count < limit) {
            val from = pos
            while (pos < lastVisible && text[pos] != '\n' && text[pos] != '\r') pos++
            append(text, from + minOf(indent, pos - from), pos)
            if (pos < lastVisible) {
                append('\n')
                if (text[pos] == '\r' && pos + 1 < lastVisible && text[pos + 1] == '\n') pos++
                pos++
            }
            count++
        }
    }
}
