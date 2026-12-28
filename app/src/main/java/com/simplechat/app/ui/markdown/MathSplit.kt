package com.simplechat.app.ui.markdown

import com.simplechat.app.markdown.ContentSegment
import com.simplechat.app.markdown.LIST_ITEM_LINE
import com.simplechat.app.markdown.MarkdownScanCache
import com.simplechat.app.markdown.MarkdownScanContext
import com.simplechat.app.markdown.mayContainAnyMath
import com.simplechat.app.markdown.scanMath
import com.simplechat.app.markdown.splitMath

internal sealed interface MathPart {
    data class Prose(val text: String, val formulas: Map<Char, String>) : MathPart {
        @Volatile private var cachedBlocks: List<MarkdownBlock>? = null

        fun finalBlocks(imageAlt: () -> String = markdownImageAlt): List<MarkdownBlock> {
            cachedBlocks?.let { return it }
            var usedLocalizedAlt = false
            val blocks = finalMarkdownBlocks(text) {
                usedLocalizedAlt = true
                imageAlt()
            }
            // Image placeholders follow the current language. Repeated reference links can
            // expand a short source many times over, beyond the parent cache's text budget.
            if (!usedLocalizedAlt && blocks.sumOf { it.text.length.toLong() } <= 2L * text.length) {
                cachedBlocks = blocks
            }
            return blocks
        }
    }
    data class Display(val tex: String) : MathPart
}

/** Shares completed replies between background warm-up and composition. */
internal object MarkdownMathCache {
    private const val MaxEntries = 64
    private const val MaxSourceChars = 256 * 1024
    private val entries = LinkedHashMap<String, List<MathPart>>(16, 0.75f, true)
    private var sourceChars = 0

    fun get(content: String): List<MathPart> {
        if (content.length > MaxSourceChars) return markdownMathParts(content)
        synchronized(entries) { entries[content] }?.let { return it }

        // A cold parse on the warm-up thread must not hold up the UI's cache reads.
        val parts = markdownMathParts(content)
        return synchronized(entries) {
            entries[content]?.let { return@synchronized it }
            entries[content] = parts
            sourceChars += content.length
            while (entries.size > MaxEntries || sourceChars > MaxSourceChars) {
                val oldest = entries.keys.first()
                entries.remove(oldest)
                sourceChars -= oldest.length
            }
            parts
        }
    }

    fun put(content: String, parts: List<MathPart>) {
        if (content.length > MaxSourceChars) return
        synchronized(entries) {
            if (content in entries) return
            entries[content] = parts
            sourceChars += content.length
            while (entries.size > MaxEntries || sourceChars > MaxSourceChars) {
                val oldest = entries.keys.first()
                entries.remove(oldest)
                sourceChars -= oldest.length
            }
        }
    }

    fun clear() {
        synchronized(entries) {
            entries.clear()
            sourceChars = 0
        }
        MarkdownScanCache.clear()
    }
}

/**
 * Incremental streaming splitter for [MarkdownWithMath]. Seals completed paragraph prefixes outside
 * code fences and multi-line display math so streaming ticks only scan the growing tail.
 */
internal class StreamingMathSplitter {
    private var previous = ""
    private var lastParts: List<MathPart> = emptyList()
    private var forceFullPass = false
    private var hasMathCue = false
    private val reservedPua = HashSet<Char>()
    private val usedTokens = HashSet<Char>()
    private var nextTokenCode = 0xE000

    private var sealedRawEnd = 0
    private val sealedParts = mutableListOf<MathPart>()
    private val sealedProseText = StringBuilder()
    private val sealedProseFormulas = LinkedHashMap<Char, String>()
    private var sealedProseFormulasSnapshot: Map<Char, String> = emptyMap()

    private var lineStart = 0
    private var fence: String? = null
    private var previousLineBlank = false

    private fun reset() {
        previous = ""
        lastParts = emptyList()
        forceFullPass = false
        hasMathCue = false
        reservedPua.clear()
        usedTokens.clear()
        nextTokenCode = 0xE000
        sealedRawEnd = 0
        sealedParts.clear()
        sealedProseText.setLength(0)
        sealedProseFormulas.clear()
        sealedProseFormulasSnapshot = emptyMap()
        lineStart = 0
        fence = null
        previousLineBlank = false
    }

    fun takeFinalParts(content: String): List<MathPart>? {
        val result = if (content == previous && previous.isNotEmpty() && lastParts.isNotEmpty()) lastParts else null
        reset()
        return result
    }

    fun parts(content: String): List<MathPart> {
        // GFM treats the entire fence as literal, including '$', '_' and slash characters.
        if (isSingleOpenFence(content)) return listOf(MathPart.Prose(content, emptyMap()))
        if (content.isEmpty()) {
            reset()
            return emptyList()
        }
        if (content == previous && lastParts.isNotEmpty()) return lastParts

        val appending = previous.isNotEmpty() && content.startsWith(previous)
        if (!appending) reset()
        val appendedAt = if (appending) previous.length else 0
        previous = content

        if (!forceFullPass) {
            val refSearchStart = (appendedAt - 1).coerceAtLeast(0)
            if (content.indexOf("]:", refSearchStart) >= 0 || content.indexOf('\r', appendedAt) >= 0) {
                forceFullPass = true
            }
        }
        if (forceFullPass) {
            return markdownMathParts(content).also { lastParts = it }
        }

        for (idx in appendedAt until content.length) {
            val c = content[idx]
            if (c in '\uE000'..'\uF8FF') {
                reservedPua.add(c)
                if (c in usedTokens) {
                    forceFullPass = true
                    return markdownMathParts(content).also { lastParts = it }
                }
            }
        }
        if (!hasMathCue) {
            hasMathCue = mayContainAnyMath(content, appendedAt, content.length)
        }
        if (!hasMathCue) {
            return listOf(MathPart.Prose(content, emptyMap())).also { lastParts = it }
        }

        var candidateBoundary = sealedRawEnd
        var end = content.indexOf('\n', lineStart)
        while (end >= 0) {
            val line = content.substring(lineStart, end)
            if (lineStart > sealedRawEnd && fence == null && previousLineBlank &&
                line.isNotBlank() && !line.first().isWhitespace()
            ) {
                candidateBoundary = lineStart
            }
            fence = nextFence(fence, line)
            previousLineBlank = line.isBlank()
            lineStart = end + 1
            end = content.indexOf('\n', lineStart)
        }

        if (candidateBoundary > sealedRawEnd) {
            val slice = content.substring(sealedRawEnd, candidateBoundary)
            val sliceLiterals = MarkdownScanContext(slice).mathLiteralRanges()
            val unclosedProtected = sliceLiterals.lastOrNull()?.last == slice.lastIndex
            if (!unclosedProtected) {
                var unclosedDisplay = false
                val sliceSegs = scanMath(
                    content = slice,
                    visual = true,
                    onFormula = null,
                    precomputedLiterals = sliceLiterals,
                    onUnclosedDisplay = { unclosedDisplay = true },
                )
                if (!unclosedDisplay && !endsPendingAnswerPeriod(sliceSegs)) {
                    sealSegments(sliceSegs)
                    sealedRawEnd = candidateBoundary
                }
            }
        }

        val tail = content.substring(sealedRawEnd)
        val tailLiterals = if (sealedRawEnd == 0) {
            MarkdownScanCache.get(tail).mathLiteralRanges()
        } else {
            MarkdownScanContext(tail).mathLiteralRanges()
        }
        val tailSegs = scanMath(
            content = tail,
            visual = true,
            onFormula = null,
            precomputedLiterals = tailLiterals,
        )
        return normalizeListContinuations(combineWithTail(content, tailSegs)).also { lastParts = it }
    }

    private fun nextAvailableToken(fromCode: Int): Int {
        var code = fromCode
        while (code <= 0xF8FF && code.toChar() in reservedPua) code++
        return code
    }

    private fun endsPendingAnswerPeriod(segs: List<ContentSegment>): Boolean {
        val last = segs.lastOrNull() ?: return false
        if (last is ContentSegment.Formula) return isAnswerFormula(last.tex)
        val prev = segs.getOrNull(segs.lastIndex - 1) as? ContentSegment.Formula ?: return false
        if (!isAnswerFormula(prev.tex)) return false
        return (last as ContentSegment.Text).text.all { it.isWhitespace() || it in "*_~" }
    }

    private fun sealSegments(segs: List<ContentSegment>) {
        var afterAnswer = false
        for (part in segs) {
            when (part) {
                is ContentSegment.Text -> {
                    sealedProseText.append(if (afterAnswer) withoutFollowingAnswerPeriod(part.text) else part.text)
                    afterAnswer = false
                }
                is ContentSegment.Formula -> {
                    afterAnswer = isAnswerFormula(part.tex)
                    val tex = if (afterAnswer) withoutAnswerTexPeriod(part.tex) else part.tex
                    if (part.display) {
                        if (sealedProseText.isNotEmpty()) {
                            sealedParts += MathPart.Prose(sealedProseText.toString(), sealedProseFormulasSnapshot)
                            sealedProseText.setLength(0)
                            sealedProseFormulas.clear()
                            sealedProseFormulasSnapshot = emptyMap()
                        }
                        sealedParts += MathPart.Display(tex)
                    } else {
                        val code = nextAvailableToken(nextTokenCode)
                        if (code <= 0xF8FF) {
                            val token = code.toChar()
                            nextTokenCode = code + 1
                            usedTokens.add(token)
                            sealedProseFormulas[token] = tex
                            sealedProseFormulasSnapshot = sealedProseFormulas.toMap()
                            sealedProseText.append(token)
                        } else {
                            sealedProseText.append('$').append(tex).append('$')
                        }
                    }
                }
            }
        }
    }

    private fun combineWithTail(fullContent: String, tailSegs: List<ContentSegment>): List<MathPart> {
        if (sealedParts.isEmpty() && sealedProseFormulas.isEmpty() && tailSegs.none { it is ContentSegment.Formula }) {
            return listOf(MathPart.Prose(fullContent, emptyMap()))
        }
        val out = ArrayList<MathPart>(sealedParts.size + 3)
        out.addAll(sealedParts)

        val prose = StringBuilder(sealedProseText.length + 64)
        prose.append(sealedProseText)
        var formulas: MutableMap<Char, String>? = null
        var hasSealedFormulas = sealedProseFormulas.isNotEmpty()
        var tokenCode = nextTokenCode

        fun flush() {
            if (prose.isNotEmpty()) {
                val map = when {
                    formulas != null -> formulas!!.toMap()
                    hasSealedFormulas -> sealedProseFormulasSnapshot
                    else -> emptyMap()
                }
                out += MathPart.Prose(prose.toString(), map)
                prose.setLength(0)
                formulas = null
                hasSealedFormulas = false
            }
        }

        var afterAnswer = false
        for (part in tailSegs) {
            when (part) {
                is ContentSegment.Text -> {
                    prose.append(if (afterAnswer) withoutFollowingAnswerPeriod(part.text) else part.text)
                    afterAnswer = false
                }
                is ContentSegment.Formula -> {
                    afterAnswer = isAnswerFormula(part.tex)
                    val tex = if (afterAnswer) withoutAnswerTexPeriod(part.tex) else part.tex
                    if (part.display) {
                        flush()
                        out += MathPart.Display(tex)
                    } else {
                        val code = nextAvailableToken(tokenCode)
                        if (code <= 0xF8FF) {
                            val token = code.toChar()
                            tokenCode = code + 1
                            if (formulas == null) {
                                formulas = if (hasSealedFormulas) LinkedHashMap(sealedProseFormulas) else LinkedHashMap()
                            }
                            formulas!![token] = tex
                            prose.append(token)
                        } else {
                            prose.append('$').append(tex).append('$')
                        }
                    }
                }
            }
        }
        flush()
        return out
    }
}

/** One private-use character per inline formula keeps the Markdown delimiters and text
 * offsets intact, including when the typewriter reveals one character at a time. */
internal fun markdownMathParts(content: String): List<MathPart> {
    val parts = splitMath(content)
    if (parts.none { it is ContentSegment.Formula }) return listOf(MathPart.Prose(content, emptyMap()))
    val reserved = content.filter { it in '\uE000'..'\uF8FF' }.toSet()
    val tokens = ('\uE000'..'\uF8FF').asSequence().filterNot { it in reserved }.iterator()
    return normalizeListContinuations(buildList {
        val prose = StringBuilder()
        val formulas = mutableMapOf<Char, String>()
        fun flush() {
            if (prose.isNotEmpty()) add(MathPart.Prose(prose.toString(), formulas.toMap()))
            prose.clear()
            formulas.clear()
        }
        var afterAnswer = false
        for (part in parts) {
            when (part) {
                is ContentSegment.Text -> {
                    prose.append(if (afterAnswer) withoutFollowingAnswerPeriod(part.text) else part.text)
                    afterAnswer = false
                }
                is ContentSegment.Formula -> {
                    afterAnswer = isAnswerFormula(part.tex)
                    val tex = if (afterAnswer) withoutAnswerTexPeriod(part.tex) else part.tex
                    if (part.display) {
                        flush()
                        add(MathPart.Display(tex))
                    } else if (tokens.hasNext()) {
                        val token = tokens.next()
                        formulas[token] = tex
                        prose.append(token)
                    } else {
                        prose.append('$').append(tex).append('$')
                    }
                }
            }
        }
        flush()
    })
}

/** A display equation splits a list item into separate Markdown roots. Remove the old
 * list indent from its continuation while retaining the extra indent of actual code. */
private fun normalizeListContinuations(parts: List<MathPart>): List<MathPart> {
    if (parts.size < 3) return parts
    var indent = 0
    return parts.mapIndexed { index, part ->
        if (part is MathPart.Display) {
            val before = (parts.getOrNull(index - 1) as? MathPart.Prose)?.text
            if (before != null && before.isNotBlank()) {
                val start = before.lineSequence().toList().asReversed()
                    .firstOrNull { it.isNotBlank() && (LIST_ITEM_LINE.matches(it) || !it.startsWith(' ')) }
                indent = if (start != null && LIST_ITEM_LINE.matches(start)) {
                    val openerIndent = before.substringAfterLast('\n')
                    if (openerIndent.isNotEmpty() && openerIndent.all { it == ' ' }) openerIndent.length else 4
                } else 0
            }
            part
        } else if (part is MathPart.Prose && indent > 0 && parts.getOrNull(index - 1) is MathPart.Display) {
            val prefix = " ".repeat(indent)
            val normalized = part.text.splitToSequence('\n').mapIndexed { lineIndex, line ->
                if (lineIndex == 0 || line.isBlank() || indent == 0) line
                else if (line.startsWith(prefix)) line.removePrefix(prefix)
                else { indent = 0; line }
            }.joinToString("\n")
            if (normalized == part.text) part else MathPart.Prose(normalized, part.formulas)
        } else part
    }
}

private fun withoutFollowingAnswerPeriod(text: String): String {
    // Closing Markdown emphasis may sit between the math delimiter and the sentence stop.
    val at = text.indexOfFirst { !it.isWhitespace() && it !in "*_~" }
    if (at < 0 || text[at] !in "。.") return text
    val next = text.getOrNull(at + 1)
    if (text[at] == '.' && (next == '.' || next?.isDigit() == true)) return text
    val prefix = text.substring(0, at).trimEnd(' ', '\t')
    val suffix = text.substring(at + 1)
    return prefix + if (suffix.isBlank()) suffix.trimStart(' ', '\t') else suffix
}
