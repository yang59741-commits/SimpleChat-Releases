package com.simplechat.app.ui.markdown

import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.flavours.gfm.GFMTokenTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.parser.LinkMap
import org.intellij.markdown.parser.MarkdownParser

/**
 * 正文里的一段内容：普通 Markdown，或一段数学公式。
 *
 * 切分是**纯函数**（[splitMath]），有单测（`MathSplitTest`）——
 * 公式切错的表现是"整段正文少了一截"或者"代码块里突然冒出个公式"，
 * 从界面上几乎不可能定位。
 */
sealed interface ContentSegment {

    data class Text(val text: String) : ContentSegment

    /** [display] = true 表示独占一行的行间公式（`$$…$$` / `\[…\]` / `\begin{...}` / 独立公式行）。 */
    data class Formula(val tex: String, val display: Boolean) : ContentSegment
}

private val DISPLAY_ENVIRONMENTS = setOf(
    "equation", "equation*",
    "align", "align*",
    "aligned",
    "gather", "gather*",
    "cases", "dcases", "rcases",
    "matrix", "pmatrix", "bmatrix", "vmatrix", "Bmatrix", "Vmatrix",
    "split",
    "multline", "multline*",
    "eqnarray", "eqnarray*",
    "array",
)

private val BLOCKQUOTE_PREFIX_ONLY = Regex("""^[ \t]*(?:>[ \t]?)+$""")
private val BLOCKQUOTE_MARKER = Regex("""[ \t]*>[ \t]?""")
private val LIST_ITEM_LINE = Regex("""^[ \t]*(?:[-*+]|\d{1,9}[.)])[ \t]+.*""")

/**
 * 把一段 Markdown 切成「文本 / 公式」交替的片段。
 *
 * ### 支持的定界符与环境
 * | 写法 | 形态 |
 * |---|---|
 * | `$$…$$` | 行间（独占一行、居中） |
 * | `\[…\]` | 行间 |
 * | `\begin{equation|align|gather|cases|matrix|...}…\end{...}` | 行间 |
 * | `$…$` | 行内（内含明确数学结构时允许内侧空白，同时排除金额） |
 * | `\(…\)` | 行内 |
 * | 未加定界符的规范裸公式（如 `Σ_{k=1}^{n}`、`∫_{x₀}^{x}`、`sin(nx)/n`） | 独立行→行间，段内→行内 |
 *
 * ### 核心边界规则
 * 1. **代码 / 链接 / HTML 里的 `$` 与符号不算公式**：围栏代码块与行内代码整段跳过。
 * 2. **金额与普通文本不误伤**：`$5 和 $10`、`$ 100 $`、`2026/12/02`、`foo_bar`、`A/B` 保持原文。
 * 3. **没闭合就按普通文本**：流式期间半截公式先以原文显示，闭合后才变成公式。
 */
internal fun splitMath(content: String): List<ContentSegment> = scanMath(content, visual = true, onFormula = null)

/** Speech handles ordinary Unicode directly and applies its own pronunciation rules to explicit TeX. */
internal fun splitMathForSpeech(content: String): List<ContentSegment> =
    scanMath(content, visual = false, onFormula = null)

internal fun mathSourceRanges(markdown: String): List<IntRange> =
    MarkdownScanCache.get(markdown).mathSourceRanges()

internal fun computeMathSourceRanges(markdown: String, context: MarkdownScanContext): List<IntRange> = buildList {
    scanMath(markdown, visual = true, onFormula = { range -> add(range) }, context = context)
}

private fun scanMath(
    content: String,
    visual: Boolean,
    onFormula: ((IntRange) -> Unit)?,
    context: MarkdownScanContext? = null,
    precomputedLiterals: List<IntRange>? = null,
    onUnclosedDisplay: (() -> Unit)? = null,
): List<ContentSegment> {
    if (content.isEmpty()) return emptyList()
    val possibleMath = if (visual) mayContainAnyMath(content) else '$' in content || '\\' in content
    if (!possibleMath) {
        return listOf(ContentSegment.Text(content))
    }

    val out = mutableListOf<ContentSegment>()
    var i = 0
    var plainStart = 0
    val protected = precomputedLiterals ?: (context ?: MarkdownScanCache.get(content)).mathLiteralRanges()
    var nextRange = 0

    fun flushPlain(untilExclusive: Int) {
        if (untilExclusive > plainStart) {
            if (visual) extractBareMath(content, plainStart, untilExclusive, out, onFormula)
            else appendTextSegment(out, content.substring(plainStart, untilExclusive))
        }
        plainStart = untilExclusive
    }

    fun explicitTex(tex: String): String = if (visual) normalizeFormulaTex(tex) else tex

    fun emitDisplay(startIndex: Int, endExclusive: Int, rawTex: String) {
        val lineStart = content.lastIndexOf('\n', (startIndex - 1).coerceAtLeast(0)).let {
            if (startIndex == 0 || it < 0) 0 else it + 1
        }
        val prefixOnLine = content.substring(lineStart, startIndex)
        val inBlockquote = prefixOnLine.isNotEmpty() && BLOCKQUOTE_PREFIX_ONLY.matches(prefixOnLine)

        // If the display opener sits on a line with only `> ` before it, drop that orphan prefix.
        val flushEnd = if (inBlockquote && lineStart >= plainStart) lineStart else startIndex
        flushPlain(flushEnd)

        val cleanedTex = stripBlockquotePrefixes(rawTex, if (inBlockquote) prefixOnLine.count { it == '>' } else 0).trim()
        out += ContentSegment.Formula(explicitTex(cleanedTex), display = true)
        onFormula?.invoke(startIndex until endExclusive)
        plainStart = endExclusive
    }

    // Display TeX can contain indented lines and labels that Markdown would parse as definitions.
    // Both delimiters must be outside literals, while the text enclosed by them belongs to TeX.
    fun displayClose(delimiter: String, searchFrom: Int): Int {
        var candidate = content.indexOf(delimiter, searchFrom)
        var rangeIndex = nextRange
        while (candidate >= 0) {
            // Skip escaped closing delimiters (e.g. `\\]` is a line break followed by `]`, not `\]`).
            if (delimiter.startsWith("\\") && isEscaped(content, candidate)) {
                candidate = content.indexOf(delimiter, candidate + delimiter.length)
                continue
            }
            if (delimiter == "$$" && isEscaped(content, candidate)) {
                candidate = content.indexOf(delimiter, candidate + 1)
                continue
            }
            val range = protected.getOrNull(rangeIndex)
            if (range == null || candidate + delimiter.length - 1 < range.first) return candidate
            if (candidate > range.last) {
                rangeIndex++
                continue
            }
            candidate = content.indexOf(delimiter, range.last + 1)
            rangeIndex++
        }
        return -1
    }

    fun findEnvironmentEnd(envName: String, bodyStart: Int): Int {
        val beginToken = "\\begin{$envName}"
        val endToken = "\\end{$envName}"
        var depth = 1
        var cursor = bodyStart
        var rangeIndex = nextRange
        while (cursor < content.length) {
            while (rangeIndex < protected.size && protected[rangeIndex].last < cursor) rangeIndex++
            val target = content.indexOf('\\', cursor)
            if (target < 0) return -1
            val isBegin = content.startsWith(beginToken, target)
            val tokenLen = when {
                isBegin -> beginToken.length
                content.startsWith(endToken, target) -> endToken.length
                else -> {
                    cursor = target + 1
                    continue
                }
            }

            if (isEscaped(content, target)) {
                cursor = target + tokenLen
                continue
            }
            // Advance rangeIndex past ranges ending before target.
            while (rangeIndex < protected.size && protected[rangeIndex].last < target) rangeIndex++
            val range = protected.getOrNull(rangeIndex)
            if (range != null && target in range) {
                cursor = range.last + 1
                continue
            }
            if (isBegin) {
                depth++
            } else {
                depth--
                if (depth == 0) return target + endToken.length
            }
            cursor = target + tokenLen
        }
        return -1
    }

    while (i < content.length) {
        while (nextRange < protected.size && protected[nextRange].last < i) nextRange++
        val barrier = protected.getOrNull(nextRange)
        if (barrier != null && i == barrier.first) {
            flushPlain(i)
            appendTextSegment(out, content.substring(i, barrier.last + 1))
            i = barrier.last + 1
            plainStart = i
            nextRange++
            continue
        }
        val limit = barrier?.first ?: content.length

        // ── 行间公式 ──
        if (content.startsWith("$$", i) && !isEscaped(content, i)) {
            val end = displayClose("$$", i + 2)
            if (end < 0) {
                // Unclosed display math (e.g. during streaming): hold entire tail as raw text.
                onUnclosedDisplay?.invoke()
                flushPlain(i)
                appendTextSegment(out, content.substring(i))
                plainStart = content.length
                break
            }
            val tex = content.substring(i + 2, end)
            if (tex.isNotBlank()) {
                emitDisplay(i, end + 2, tex)
                i = end + 2
                continue
            }
            // Empty `$$$$`: skip both delimiters as plain text so the second `$` cannot open inline math.
            flushPlain(i)
            appendTextSegment(out, content.substring(i, end + 2))
            i = end + 2
            plainStart = i
            continue
        }
        if (content.startsWith("\\[", i) && !isEscaped(content, i)) {
            val end = displayClose("\\]", i + 2)
            if (end < 0) {
                onUnclosedDisplay?.invoke()
                flushPlain(i)
                appendTextSegment(out, content.substring(i))
                plainStart = content.length
                break
            }
            val tex = content.substring(i + 2, end)
            if (tex.isNotBlank()) {
                emitDisplay(i, end + 2, tex)
                i = end + 2
                continue
            }
        }
        if (content.startsWith("\\begin{", i) && !isEscaped(content, i)) {
            var closeBrace = i + 7
            while (closeBrace < content.length && (content[closeBrace].isLetter() || content[closeBrace] == '*')) closeBrace++
            if (closeBrace > i + 7 && content.getOrNull(closeBrace) == '}') {
                val envName = content.substring(i + 7, closeBrace)
                if (envName in DISPLAY_ENVIRONMENTS) {
                    val envEnd = findEnvironmentEnd(envName, closeBrace + 1)
                    if (envEnd < 0) {
                        onUnclosedDisplay?.invoke()
                        flushPlain(i)
                        appendTextSegment(out, content.substring(i))
                        plainStart = content.length
                        break
                    }
                    if (envEnd > closeBrace + 1) {
                        val rawTex = content.substring(i, envEnd)
                        emitDisplay(i, envEnd, rawTex)
                        i = envEnd
                        continue
                    }
                }
            }
        }

        // ── 行内公式 ──
        if (content.startsWith("\\(", i) && !isEscaped(content, i)) {
            val end = findInlineParenClose(content, i + 2, limit)
            if (end < 0) {
                // Unclosed inline `\( ...` during streaming: keep current line tail raw.
                val lineEnd = content.indexOf('\n', i + 2).let { if (it in (i + 2) until limit) it else limit }
                flushPlain(i)
                appendTextSegment(out, content.substring(i, lineEnd))
                i = lineEnd
                plainStart = i
                continue
            }
            val tex = content.substring(i + 2, end)
            if (tex.isNotBlank()) {
                flushPlain(i)
                out += ContentSegment.Formula(explicitTex(tex.trim()), display = false)
                onFormula?.invoke(i until end + 2)
                i = end + 2
                plainStart = i
                continue
            }
        }
        if (content[i] == '$' && !isEscaped(content, i)) {
            val close = inlineClose(content, i, limit)
            if (close > 0 && close < limit) {
                flushPlain(i)
                out += ContentSegment.Formula(
                    explicitTex(content.substring(i + 1, close).trim()),
                    display = false,
                )
                onFormula?.invoke(i..close)
                i = close + 1
                plainStart = i
                continue
            }
            if (close == -1 && looksLikeUnclosedInlineDollarMath(content, i, limit)) {
                // Unclosed `$ ...` during streaming: keep current line tail raw without leaking into bare math.
                val lineEnd = content.indexOf('\n', i + 1).let { if (it in (i + 1) until limit) it else limit }
                flushPlain(i)
                appendTextSegment(out, content.substring(i, lineEnd))
                i = lineEnd
                plainStart = i
                continue
            }
        }

        i++
    }
    flushPlain(content.length)
    return out
}

private fun isEscaped(content: String, index: Int): Boolean {
    var slashes = 0
    var p = index - 1
    while (p >= 0 && content[p] == '\\') {
        slashes++
        p--
    }
    return (slashes % 2) == 1
}

private fun stripBlockquotePrefixes(rawTex: String, depth: Int): String {
    if (depth == 0 || '\n' !in rawTex) return rawTex
    return rawTex.lineSequence().mapIndexed { index, line ->
        var start = 0
        if (index > 0) {
            for (level in 0 until depth) {
                val marker = BLOCKQUOTE_MARKER.matchAt(line, start) ?: break
                start = marker.range.last + 1
            }
        }
        line.substring(start)
    }.joinToString("\n")
}

private fun findInlineParenClose(content: String, from: Int, limit: Int): Int {
    var i = from
    while (i < limit - 1 && content[i] != '\n' && content[i] != '\r') {
        if (content[i] == '\\') {
            if (content[i + 1] == ')') return i
            if (content[i + 1] == '\\') i++
        }
        i++
    }
    return -1
}

internal fun computeCrlfMathLiteralRanges(content: String): List<IntRange> {
    var nextCr = content.indexOf("\r\n")
    if (nextCr < 0) {
        val parser = MarkdownParser(SharedGfmFlavour)
        val tree = parser.buildMarkdownTreeFromString(content)
        return collectMathLiteralRangesFromTree(content, tree, parser)
    }
    // The GFM parser expects LF. Convert only its literal ranges back to source offsets.
    val lf = content.replace("\r\n", "\n")
    val parser = MarkdownParser(SharedGfmFlavour)
    val ranges = collectMathLiteralRangesFromTree(lf, parser.buildMarkdownTreeFromString(lf), parser)
    var removed = 0
    fun originalOffset(offset: Int): Int {
        while (nextCr >= 0 && nextCr < offset + removed) {
            removed++
            nextCr = content.indexOf("\r\n", nextCr + 2)
        }
        return offset + removed
    }
    return ranges.map { originalOffset(it.first) until originalOffset(it.last + 1) }
}

internal fun collectMathLiteralRangesFromTree(
    content: String,
    tree: ASTNode,
    parser: MarkdownParser,
): List<IntRange> {
    val links by lazy { LinkMap.buildLinkMap(tree, content) }
    return buildList {
        fun protect(start: Int, end: Int) {
            if (end <= start) return
            val previous = lastOrNull()
            if (previous != null && previous.last + 1 == start) {
                this[lastIndex] = previous.first until end
            } else add(start until end)
        }
        fun visit(node: ASTNode, offset: Int) {
            val start = offset + node.startOffset
            val end = offset + node.endOffset
            when (node.type) {
                MarkdownElementTypes.CODE_FENCE, MarkdownElementTypes.CODE_SPAN,
                MarkdownElementTypes.INLINE_LINK, MarkdownElementTypes.IMAGE, MarkdownElementTypes.AUTOLINK,
                MarkdownElementTypes.LINK_DEFINITION, MarkdownElementTypes.HTML_BLOCK,
                GFMTokenTypes.GFM_AUTOLINK, GFMTokenTypes.TABLE_SEPARATOR, MarkdownTokenTypes.HTML_TAG ->
                    protect(start, end)
                MarkdownElementTypes.FULL_REFERENCE_LINK, MarkdownElementTypes.SHORT_REFERENCE_LINK -> {
                    val label = node.children.firstOrNull { it.type == MarkdownElementTypes.LINK_LABEL }
                    if (label != null && links.getLinkInfo(content.substring(offset + label.startOffset, offset + label.endOffset)) != null) {
                        protect(start, end)
                    } else node.children.forEach { visit(it, offset) }
                }
                MarkdownElementTypes.CODE_BLOCK -> {
                    for (line in node.children) {
                        val lineStart = offset + line.startOffset
                        val lineEnd = offset + line.endOffset
                        val raw = content.substring(lineStart, lineEnd)
                        val trimmed = raw.trim()
                        if (trimmed.startsWith("\\end{") && trimmed.removePrefix("\\end{").removeSuffix("}") in DISPLAY_ENVIRONMENTS) continue
                        // Accept model-generated four-space bullets, but keep nested code, links and spans literal.
                        if (node.parent?.type == MarkdownElementTypes.MARKDOWN_FILE && raw.startsWith("    ") &&
                            raw.getOrNull(4)?.isWhitespace() == false && LIST_ITEM_LINE.matches(raw)
                        ) {
                            visit(parser.buildMarkdownTreeFromString(raw.substring(4)), lineStart + 4)
                        } else protect(lineStart, lineEnd)
                    }
                }
                else -> node.children.forEach { visit(it, offset) }
            }
        }
        visit(tree, 0)
    }
}

/**
 * Distinguishes a streaming unclosed inline `$ ...` (e.g. `计算 $\frac{1}{2} + x`) from
 * currency (`苹果 $5，Σ aₙ 收敛`, `价格 $ 100`).
 */
private fun looksLikeUnclosedInlineDollarMath(content: String, open: Int, limit: Int): Boolean {
    val firstIdx = open + 1
    if (firstIdx >= limit) return false
    val first = content[firstIdx]
    if (first == '$' || first == '\n' || first.isDigit()) return false

    val lineEnd = content.indexOf('\n', firstIdx).let { if (it in firstIdx until limit) it else limit }
    val tail = content.substring(firstIdx, lineEnd)
    val trimmed = tail.trim()
    if (trimmed.isEmpty()) return false
    if (hasBareCjkOutsideTextCommand(trimmed)) return false

    if (first == ' ' || first == '\t') {
        // Spaced `$ ...` is only treated as unclosed math if TeX syntax (`\`, `_`, `^`, `{`) is present.
        return trimmed.any { it == '\\' || it == '_' || it == '^' || it == '{' }
    }
    return first == '\\' || hasClearDelimitedMathCue(trimmed)
}

private const val REJECTED_DOLLAR = -2 // A later dollar was found but cannot close this opener.

/**
 * 找行内公式的闭合 `$`，找不到返回 -1。
 *
 * 规则：
 * - 不跨行（遇到 `\n` 终止），`\$` 转义不当作闭合，`$$` 留给行间公式。
 * - 无内侧空白的标准 `$...$` 按经典规则闭合（并规避 `$5 + $10` 类双金额串）。
 * - 带内侧空白的 `$ ... $`（如 `$ \frac{1}{2} $`）仅在内部存在明确数学/TeX 特征且非金额时闭合。
 */
private fun inlineClose(content: String, open: Int, limit: Int = content.length): Int {
    val firstIdx = open + 1
    if (firstIdx >= limit) return -1
    if (content[firstIdx] == '$') return -1 // "$$" 是行间公式，交给上面处理

    val hasLeadingSpace = content[firstIdx] == ' ' || content[firstIdx] == '\t'
    if (content[firstIdx].isWhitespace() && !hasLeadingSpace) return -1

    var i = firstIdx
    while (i < limit) {
        val c = content[i]
        if (c == '\n' || c == '\r') return -1
        if (c == '\\') {
            if (content.getOrNull(i + 1) == '\n' || content.getOrNull(i + 1) == '\r') return -1
            i += 2
            continue
        }
        if (c == '$') {
            val raw = content.substring(firstIdx, i)
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return REJECTED_DOLLAR

            val hasTrailingSpace = content[i - 1] == ' ' || content[i - 1] == '\t'
            if (content[i - 1].isWhitespace() && !hasTrailingSpace) return REJECTED_DOLLAR

            // Currency guard: "$5 和 $10", "$5 + $10", "$100 - $200" where both "$" precede digits.
            val nextAfterClose = content.getOrNull(i + 1)
            val startsWithDigit = trimmed.first().isDigit()
            if (startsWithDigit && nextAfterClose?.isLetter() == true && CURRENCY_PROSE.containsMatchIn(trimmed)) {
                return REJECTED_DOLLAR
            }
            if (startsWithDigit && nextAfterClose != null && nextAfterClose.isDigit()) return REJECTED_DOLLAR

            if (startsWithDigit && hasTrailingSpace && !hasLeadingSpace &&
                (nextAfterClose?.isLetter() == true || nextAfterClose == '\\')) return REJECTED_DOLLAR

            if (hasLeadingSpace || hasTrailingSpace) {
                if (!isValidSpacedInlineMath(trimmed)) return REJECTED_DOLLAR
            } else {
                // Even without spaces, avoid matching "$5到$10" when a currency amount runs into prose.
                if (startsWithDigit && hasBareCjkOutsideTextCommand(trimmed) && '\\' !in trimmed) return REJECTED_DOLLAR
            }
            return i
        }
        i++
    }
    return -1
}

private val CURRENCY_PROSE = Regex("""^\d+(?:[.,]\d+)?\s+[A-Za-z]{2,}\b""")

private fun isValidSpacedInlineMath(trimmed: String): Boolean {
    if (trimmed.isEmpty()) return false
    // Dangling trailing operator (e.g. "$5 + $10" -> trimmed "5 +") is not a closed formula.
    if (trimmed.last() in "+-*/=<>,;") return false
    if (hasBareCjkOutsideTextCommand(trimmed)) return false
    return hasClearDelimitedMathCue(trimmed)
}

private fun hasClearDelimitedMathCue(trimmed: String): Boolean {
    if (trimmed.any {
            it == '\\' || it == '_' || it == '^' || it == '{' || it == '}' ||
                it == '=' || it == '<' || it == '>' ||
                it == '+' || it == '-' || it == '−' || it == '/' ||
                it == '≤' || it == '⩽' || it == '≥' || it == '⩾' ||
                it == '≠' || it == '≈' || it == '⇒' || it == '⇔' ||
                it == '→' || it == '∞' || it == '∈' || it == '±' ||
                it == '×' || it == '·' || it == '∂' || it == '∇' ||
                it == '∀' || it == '∃' || it == '∑' || it == 'Σ' ||
                it == '∏' || it == '∫' || it == '∬' || it == '∭' || it == '∮' || it == '√'
        }
    ) return true
    // Greek letters and Unicode sub/superscripts
    for (c in trimmed) {
        if (c in '\u0391'..'\u03C9' || c in '\u2070'..'\u209F' || c == '²' || c == '³' || c == '¹') {
            return true
        }
    }
    return false
}

private fun hasBareCjkOutsideTextCommand(tex: String): Boolean {
    var i = 0
    while (i < tex.length) {
        if (tex[i] == '\\') {
            var end = i + 1
            while (end < tex.length && (tex[end] in 'a'..'z' || tex[end] in 'A'..'Z')) end++
            val name = tex.substring(i + 1, end)
            i = end
            if (name in setOf("text", "textrm", "textbf", "textit", "mathrm", "operatorname", "mbox")) {
                while (i < tex.length && tex[i] == ' ') i++
                if (i < tex.length && tex[i] == '{') {
                    val close = findMatchingBrace(tex, i)
                    if (close > i) {
                        i = close + 1
                        continue
                    }
                }
            }
            continue
        }
        val script = Character.UnicodeScript.of(tex[i].code)
        if (script == Character.UnicodeScript.HAN ||
            script == Character.UnicodeScript.HIRAGANA ||
            script == Character.UnicodeScript.KATAKANA ||
            script == Character.UnicodeScript.HANGUL
        ) return true
        i++
    }
    return false
}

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
