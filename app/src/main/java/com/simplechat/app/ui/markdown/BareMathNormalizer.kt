package com.simplechat.app.ui.markdown

/**
 * Normalizes Unicode/hybrid TeX inside extracted formulas and recovers unambiguous
 * undelimited ("bare") math expressions before CommonMark parses `_` as italics.
 *
 * All bare-math scanning reports exact [IntRange] offsets in the original [content]
 * string so [mathSourceRanges] remains aligned for citation protection.
 */

private val UNICODE_SUBSCRIPTS: Map<Char, Char> = mapOf(
    '₀' to '0', '₁' to '1', '₂' to '2', '₃' to '3', '₄' to '4',
    '₅' to '5', '₆' to '6', '₇' to '7', '₈' to '8', '₉' to '9',
    '₊' to '+', '₋' to '-', '₌' to '=', '₍' to '(', '₎' to ')',
    'ₐ' to 'a', 'ₑ' to 'e', 'ₕ' to 'h', 'ᵢ' to 'i', 'ⱼ' to 'j',
    'ₖ' to 'k', 'ₗ' to 'l', 'ₘ' to 'm', 'ₙ' to 'n', 'ₒ' to 'o',
    'ₚ' to 'p', 'ᵣ' to 'r', 'ₛ' to 's', 'ₜ' to 't', 'ᵤ' to 'u',
    'ᵥ' to 'v', 'ₓ' to 'x',
)

private val UNICODE_SUPERSCRIPTS: Map<Char, Char> = mapOf(
    '⁰' to '0', '¹' to '1', '²' to '2', '³' to '3', '⁴' to '4',
    '⁵' to '5', '⁶' to '6', '⁷' to '7', '⁸' to '8', '⁹' to '9',
    '⁺' to '+', '⁻' to '-', '⁼' to '=', '⁽' to '(', '⁾' to ')',
    'ⁱ' to 'i', 'ⁿ' to 'n',
)

private val UNICODE_GREEK_TO_TEX: Map<Char, String> = mapOf(
    'α' to "\\alpha", 'β' to "\\beta", 'γ' to "\\gamma", 'δ' to "\\delta",
    'ε' to "\\varepsilon", 'ϵ' to "\\epsilon", 'ζ' to "\\zeta", 'η' to "\\eta",
    'θ' to "\\theta", 'ϑ' to "\\vartheta", 'ι' to "\\iota", 'κ' to "\\kappa",
    'λ' to "\\lambda", 'μ' to "\\mu", 'ν' to "\\nu", 'ξ' to "\\xi",
    'π' to "\\pi", 'ϖ' to "\\varpi", 'ρ' to "\\rho", 'ϱ' to "\\varrho",
    'σ' to "\\sigma", 'ς' to "\\varsigma", 'τ' to "\\tau", 'υ' to "\\upsilon",
    'φ' to "\\varphi", 'ϕ' to "\\phi", 'χ' to "\\chi", 'ψ' to "\\psi", 'ω' to "\\omega",
    'Γ' to "\\Gamma", 'Δ' to "\\Delta", 'Θ' to "\\Theta", 'Λ' to "\\Lambda",
    'Ξ' to "\\Xi", 'Π' to "\\Pi", 'Φ' to "\\Phi", 'Ψ' to "\\Psi", 'Ω' to "\\Omega",
)

private val UNICODE_SYMBOL_TO_TEX: Map<Char, String> = mapOf(
    '∑' to "\\sum",
    '∏' to "\\prod",
    '∫' to "\\int",
    '∬' to "\\iint",
    '∭' to "\\iiint",
    '∮' to "\\oint",
    '≤' to "\\le", '⩽' to "\\le",
    '≥' to "\\ge", '⩾' to "\\ge",
    '≠' to "\\ne",
    '≈' to "\\approx",
    '⇒' to "\\Rightarrow",
    '⇔' to "\\Leftrightarrow",
    '→' to "\\to",
    '↦' to "\\mapsto",
    '∞' to "\\infty",
    '∈' to "\\in",
    '∉' to "\\notin",
    '⊂' to "\\subset",
    '⊆' to "\\subseteq",
    '∪' to "\\cup",
    '∩' to "\\cap",
    '·' to "\\cdot",
    '⋅' to "\\cdot",
    '×' to "\\times",
    '÷' to "\\div",
    '±' to "\\pm",
    '∓' to "\\mp",
    '∂' to "\\partial",
    '∇' to "\\nabla",
    '∀' to "\\forall",
    '∃' to "\\exists",
    '∅' to "\\emptyset",
)

private val TEXT_MODE_COMMANDS = setOf(
    "text", "textrm", "textbf", "textit", "textsf", "texttt", "mbox", "hbox",
)

private val FUNCTION_FORMAT_SKIP_COMMANDS = TEXT_MODE_COMMANDS + setOf(
    "mathrm", "mathbf", "mathit", "mathsf", "mathtt", "operatorname",
)

private val HYPHENATED_GREEK_LABEL = Regex("""^[\u0391-\u03C9]-\d+$""")
private val LITERAL_SCIENCE_LABEL = Regex("""(?<![A-Za-z0-9])(?:m/s²|mg/m²|(?:\d+(?:[.,]\d+)?\s*)?[μµ]g|H₂O|CO₂|B₁₂)(?![A-Za-z0-9₀-₉²³])""")
private val AREA_VOLUME_UNITS = setOf("mm", "cm", "dm", "km", "m").flatMap { listOf("${it}²", "${it}³") }.toSet()
private val AREA_VOLUME_UNIT_LABEL = Regex("""^\d+(?:mm|cm|dm|km|m)[²³]$""")
private val BARE_FRACTION_DENOM_VARS = setOf('n', 'k', 'x', 't', 'p', 'q')
private val BARE_FRACTION_NUM_VARS = setOf('x', 't', 'n', 'k')

private val MATH_FUNCTIONS = setOf(
    "arcsin", "arccos", "arctan", "limsup", "liminf",
    "sinh", "cosh", "tanh", "coth",
    "sin", "cos", "tan", "cot", "sec", "csc",
    "ln", "log", "exp", "sup", "inf", "lim", "max", "min",
    "det", "dim", "ker", "deg", "gcd", "sgn", "arg", "mod",
)

private val BARE_TEX_COMMANDS = setOf(
    "boxed", "fbox",
    "frac", "dfrac", "tfrac", "cfrac",
    "sum", "prod", "int", "iint", "iiint", "iiiint", "oint", "idotsint",
    "bigcup", "bigcap", "bigoplus", "bigotimes",
    "sqrt", "lim", "limsup", "liminf",
    "binom", "dbinom", "tbinom",
    "overset", "underset", "stackrel",
    "overline", "underline", "widehat", "widetilde",
    "vec", "hat", "bar", "tilde", "dot", "ddot",
    "mathbb", "mathcal", "mathfrak", "mathbf", "mathrm", "text",
    "left",
)

private val PROSE_STOP_WORDS = setOf(
    "a", "an", "as", "at", "be", "by", "do", "go", "he", "hi", "if", "in", "is", "it",
    "me", "my", "no", "of", "ok", "on", "or", "so", "to", "up", "us", "we",
    "all", "and", "any", "are", "but", "can", "day", "end", "etc", "for", "get", "had",
    "has", "her", "his", "how", "let", "may", "new", "not", "now", "off", "old", "one",
    "our", "out", "put", "run", "say", "see", "set", "she", "the", "too", "try", "two",
    "use", "via", "was", "way", "who", "why", "yes", "yet", "you",
    "true", "false", "null", "void", "http", "https", "www", "usd", "cny", "eur",
)

private val DIFFERENTIAL_VARS = setOf("x", "y", "z", "t", "u", "v", "r", "s", "w")

private val BIG_OPERATOR_COMMANDS = setOf(
    "\\sum", "\\prod", "\\int", "\\iint", "\\iiint", "\\oint",
    "\\bigcup", "\\bigcap", "\\bigoplus", "\\bigotimes",
    "\\lim", "\\limsup", "\\liminf", "\\sup", "\\inf", "\\max", "\\min",
)

private val RELATION_OR_BREAK_COMMANDS = setOf(
    "\\le", "\\ge", "\\ne", "\\approx", "\\Rightarrow", "\\Leftrightarrow",
    "\\to", "\\mapsto", "\\in", "\\notin", "\\subset", "\\subseteq",
    "\\cdot", "\\times", "\\div", "\\pm", "\\mp", "\\cup", "\\cap",
)

private val INTEGRAL_COMMANDS = setOf("\\int", "\\iint", "\\iiint", "\\oint")

private val URL_REGEX = Regex("""(?:https?://|www\.)\S+""", RegexOption.IGNORE_CASE)
private val HTML_TAG_REGEX = Regex("""</?[A-Za-z][A-Za-z0-9-]*(?:\s[^<>]*)?>""")
private val INLINE_MARKDOWN_LINK_REGEX = Regex("""!?\[[^\]\n]*\]\([^)\n]*\)""")
private val LIST_OR_HEADING_PREFIX_REGEX = Regex("""^[ \t]*(?:(?:>[ \t]?)+|#{1,6}[ \t]+|(?:[-*+]|\d{1,9}[.)])[ \t]+)""")
private val BARE_TEX_CMD_REGEX = Regex("""\\([A-Za-z]+)""")
private val UNICODE_RELATIONS = setOf('≤', '⩽', '≥', '⩾', '≠', '≈', '⇒', '⇔', '→', '↦', '∈', '∉', '⊂', '⊆', '∀', '∃')
private val BIG_OP_CHARS = setOf('∑', '∏', '∫', '∬', '∭', '∮')

private const val INLINE_CHAIN_SPLIT_THRESHOLD = 30
private const val INLINE_CHAIN_TARGET_MAX = 26

/** Fast scan to decide whether [content] could possibly contain delimited or bare math. */
internal fun mayContainAnyMath(content: String): Boolean = mayContainAnyMath(content, 0, content.length)

internal fun mayContainAnyMath(content: String, start: Int, end: Int): Boolean {
    for (i in start until end) {
        val c = content[i]
        if (c == '$' || c == '\\' || c == '_' || c == '^' || c == '/' ||
            c == 'Σ' || c == '√' || c == '−' || c == '′' || c == '″' ||
            c in BIG_OP_CHARS ||
            c in UNICODE_SUBSCRIPTS ||
            c in UNICODE_SUPERSCRIPTS ||
            c in UNICODE_GREEK_TO_TEX ||
            c in UNICODE_SYMBOL_TO_TEX
        ) {
            return true
        }
    }
    return false
}

/**
 * Normalizes Unicode subscripts/superscripts, big operators, math symbols, Greek letters,
 * and unsupported library commands inside ANY extracted formula (delimited or bare).
 * Pure ASCII LaTeX passes through unchanged except `\iiiint` and `\idotsint`.
 */
internal fun normalizeFormulaTex(tex: String): String {
    if (tex.isEmpty()) return tex
    var needsPass = false
    for (i in tex.indices) {
        val c = tex[i]
        if (c.code > 0x7F || c == '\\') {
            needsPass = true
            break
        }
    }
    if (!needsPass) return tex

    val out = StringBuilder(tex.length + 16)
    var i = 0
    while (i < tex.length) {
        val c = tex[i]

        // Preserve commands (including text-mode brace groups) and apply library workarounds.
        if (c == '\\') {
            if (i + 1 < tex.length && tex[i + 1].isAsciiLetter()) {
                var end = i + 1
                while (end < tex.length && tex[end].isAsciiLetter()) end++
                val name = tex.substring(i + 1, end)
                when (name) {
                    "iiiint" -> {
                        out.append("\\int\\!\\!\\int\\!\\!\\int\\!\\!\\int")
                        if (end < tex.length && tex[end].isAsciiLetter()) out.append(' ')
                        i = end
                        continue
                    }
                    "idotsint" -> {
                        out.append("\\int\\cdots\\int")
                        if (end < tex.length && tex[end].isAsciiLetter()) out.append(' ')
                        i = end
                        continue
                    }
                    in TEXT_MODE_COMMANDS -> {
                        out.append(tex, i, end)
                        i = end
                        while (i < tex.length && tex[i] == ' ') {
                            out.append(' ')
                            i++
                        }
                        if (i < tex.length && tex[i] == '{') {
                            val close = findMatchingBrace(tex, i)
                            if (close > i) {
                                out.append(tex, i, close + 1)
                                i = close + 1
                            }
                        }
                        continue
                    }
                    else -> {
                        out.append(tex, i, end)
                        i = end
                        continue
                    }
                }
            } else if (i + 1 < tex.length) {
                out.append(tex, i, i + 2)
                i += 2
                continue
            } else {
                out.append(c)
                i++
                continue
            }
        }

        // Grouped Unicode subscripts -> _{...}
        if (c in UNICODE_SUBSCRIPTS) {
            val start = i
            while (i < tex.length && tex[i] in UNICODE_SUBSCRIPTS) i++
            val alreadySub = out.lastOrNull() == '_'
            if (!alreadySub) out.append('_')
            out.append('{')
            for (k in start until i) out.append(UNICODE_SUBSCRIPTS.getValue(tex[k]))
            out.append('}')
            continue
        }

        // Grouped Unicode superscripts -> ^{...}
        if (c in UNICODE_SUPERSCRIPTS) {
            val start = i
            while (i < tex.length && tex[i] in UNICODE_SUPERSCRIPTS) i++
            val alreadySup = out.lastOrNull() == '^'
            if (!alreadySup) out.append('^')
            out.append('{')
            for (k in start until i) out.append(UNICODE_SUPERSCRIPTS.getValue(tex[k]))
            out.append('}')
            continue
        }

        // Greek capital Sigma: \sum when used as summation operator, otherwise \Sigma.
        if (c == 'Σ') {
            val cmd = if (isSummationSigma(tex, i)) "\\sum" else "\\Sigma"
            appendTexCommand(out, cmd, tex.getOrNull(i + 1))
            i++
            continue
        }

        // Unicode minus and primes
        when (c) {
            '−' -> {
                out.append('-')
                i++
                continue
            }
            '′' -> {
                out.append('\'')
                i++
                continue
            }
            '″' -> {
                out.append("''")
                i++
                continue
            }
            '√' -> {
                val next = tex.getOrNull(i + 1)
                if (next == '(') {
                    val close = findMatchingParen(tex, i + 1)
                    if (close > i + 1) {
                        val inner = normalizeFormulaTex(tex.substring(i + 2, close))
                        out.append("\\sqrt{").append(inner).append('}')
                        i = close + 1
                        continue
                    }
                } else if (next == '{') {
                    out.append("\\sqrt")
                    i++
                    continue
                } else if (next != null && next.isDigit()) {
                    var end = i + 2
                    while (end < tex.length && tex[end].isDigit()) end++
                    if (end + 1 < tex.length && tex[end] == '.' && tex[end + 1].isDigit()) {
                        end++
                        while (end < tex.length && tex[end].isDigit()) end++
                    }
                    out.append("\\sqrt{").append(tex, i + 1, end).append('}')
                    i = end
                    continue
                } else if (next != null && (next.isAsciiLetter() || next in UNICODE_GREEK_TO_TEX)) {
                    var end = i + 2
                    while (end < tex.length && tex[end] in UNICODE_SUBSCRIPTS) end++
                    val inner = normalizeFormulaTex(tex.substring(i + 1, end))
                    out.append("\\sqrt{").append(inner).append('}')
                    i = end
                    continue
                }
                appendTexCommand(out, "\\surd", next)
                i++
                continue
            }
        }

        UNICODE_SYMBOL_TO_TEX[c]?.let { cmd ->
            appendTexCommand(out, cmd, tex.getOrNull(i + 1))
            i++
            continue
        }

        UNICODE_GREEK_TO_TEX[c]?.let { cmd ->
            appendTexCommand(out, cmd, tex.getOrNull(i + 1))
            i++
            continue
        }

        out.append(c)
        i++
    }
    return out.toString()
}

private fun appendTexCommand(out: StringBuilder, cmd: String, nextChar: Char?) {
    out.append(cmd)
    if (nextChar != null && nextChar.isAsciiLetter()) out.append(' ')
}

/**
 * Decides whether `Σ` at [index] in [text] is used as a summation operator (`\sum`)
 * rather than a Greek variable/matrix (`\Sigma`).
 */
internal fun isSummationSigma(text: String, index: Int): Boolean {
    // Preceded directly by an identifier letter (e.g. "AΣ") suggests a matrix/symbol, not \sum.
    val prev = text.getOrNull(index - 1)
    if (prev != null && (prev.isAsciiLetter() || prev.isDigit())) return false

    var j = index + 1
    while (j < text.length && text[j] == ' ') j++
    if (j >= text.length) return false

    val next = text[j]
    // Powers and component indices also occur on covariance matrices. An indexed sum
    // needs an actual lower-limit relation or a second (upper) limit.
    if (next == '^') return false
    if (next == '_') {
        val arg = j + 1
        if (text.getOrNull(arg) != '{') return text.getOrNull(arg + 1) == '^'
        val close = findMatchingBrace(text, arg)
        if (close <= arg) return false
        return (arg + 1 until close).any { text[it] == '=' || text[it] in UNICODE_RELATIONS } ||
            text.getOrNull(close + 1) == '^'
    }
    if (next in UNICODE_SUBSCRIPTS) {
        while (j < text.length && text[j] in UNICODE_SUBSCRIPTS) {
            if (text[j++] == '₌') return true
        }
        return text.getOrNull(j)?.let { it == '^' || it in UNICODE_SUPERSCRIPTS } == true
    }
    if (next == '(' || next == '|' || next == '\\' || next.isDigit()) return true
    if (next.isAsciiLetter() || next in UNICODE_GREEK_TO_TEX) return true
    return false
}

/**
 * Scans a non-protected plain text slice `[gapStart, gapEnd)` of [content] for standalone
 * bare display equations and inline bare math spans, emitting segments to [out] and exact
 * original source ranges to [onFormula].
 */
internal fun extractBareMath(
    content: String,
    gapStart: Int,
    gapEnd: Int,
    out: MutableList<ContentSegment>,
    onFormula: ((IntRange) -> Unit)?,
) {
    if (gapStart >= gapEnd) return
    val slice = content.substring(gapStart, gapEnd)
    if (!mayContainAnyMath(slice)) {
        appendTextSegment(out, slice)
        return
    }

    var plainStart = gapStart
    fun emitFormula(start: Int, end: Int, tex: String, display: Boolean) {
        if (start > plainStart) appendTextSegment(out, content.substring(plainStart, start))
        out += ContentSegment.Formula(tex, display)
        onFormula?.invoke(start until end)
        plainStart = end
    }

    var cursor = gapStart
    while (cursor < gapEnd) {
        var lineEnd = cursor
        while (lineEnd < gapEnd && content[lineEnd] != '\n') lineEnd++
        val fullLineStart = cursor == 0 || content[cursor - 1] == '\n'
        val fullLineEnd = lineEnd == content.length || content[lineEnd] == '\n'
        val standalone = if (fullLineStart && fullLineEnd) {
            tryExtractStandaloneDisplayLine(content, cursor, lineEnd)
        } else null
        if (standalone != null) {
            emitFormula(standalone.start, standalone.endExclusive, standalone.tex, true)
        } else {
            scanInlineBareMathLine(content, cursor, lineEnd, ::emitFormula)
        }
        cursor = lineEnd + 1
    }
    if (plainStart < gapEnd) appendTextSegment(out, content.substring(plainStart, gapEnd))
}

private data class StandaloneEquation(val start: Int, val endExclusive: Int, val tex: String)

private fun tryExtractStandaloneDisplayLine(
    content: String,
    lineStart: Int,
    lineEnd: Int,
): StandaloneEquation? {
    var s = lineStart
    var e = lineEnd
    while (s < e && (content[s] == ' ' || content[s] == '\t')) s++
    while (e > s && (content[e - 1] == ' ' || content[e - 1] == '\t')) e--
    if (e - s < 2) return null

    val trimmed = content.substring(s, e)
    // Never promote Markdown headings, blockquotes, lists, tables, rules, fences, URLs, or quotes.
    if (trimmed.startsWith("#") || trimmed.startsWith(">") || trimmed.startsWith("|") ||
        trimmed.startsWith("```") || trimmed.startsWith("~~~") ||
        trimmed.startsWith("---") || trimmed.startsWith("***") || trimmed.startsWith("___") ||
        LIST_OR_HEADING_PREFIX_REGEX.containsMatchIn(trimmed) ||
        URL_REGEX.containsMatchIn(trimmed) ||
        HTML_TAG_REGEX.containsMatchIn(trimmed) ||
        "**" in trimmed || "__" in trimmed || "`" in trimmed
    ) return null

    // Strip optional trailing sentence punctuation (attached cleanly inside display TeX so
    // MarkdownWithMath's Column never renders an orphan comma line below the equation box).
    val last = trimmed.last()
    val (body, trailingTexPunct) = when (last) {
        ',', '，' -> trimmed.dropLast(1).trimEnd() to ","
        ';', '；' -> trimmed.dropLast(1).trimEnd() to ";"
        '.', '。' -> if (!trimmed.endsWith("...")) trimmed.dropLast(1).trimEnd() to "." else trimmed to ""
        else -> trimmed to ""
    }
    if (body.isEmpty() || LITERAL_SCIENCE_LABEL.matches(body)) return null
    // A separated bracket label at the end may be a web/local citation. Let the
    // inline scanner leave it in Markdown; adjacent indices such as a[1] stay math.
    if (body.endsWith(']') || body.endsWith('】')) {
        val open = if (body.last() == ']') '[' else '【'
        var depth = 0
        for (idx in body.indices.reversed()) {
            if (body[idx] == body.last()) depth++
            if (body[idx] == open && --depth == 0) {
                if (idx > 0 && body[idx - 1].isWhitespace() &&
                    !isMathBracketInterior(body.substring(idx + 1, body.lastIndex))) return null
                break
            }
        }
    }
    // Trailing incomplete script/escape token during streaming (e.g. `σₙ = Aₙbₙ + Σ_{k=1}^`)
    if (body.endsWith('^') || body.endsWith('_') || body.endsWith('\\')) return null

    // Reject CJK, prose punctuation, quotes, or unbalanced brackets/braces.
    for (ch in body) {
        if (isCjkOrProseChar(ch)) return null
        if (ch == '"' || ch == '“' || ch == '”' || ch == '‘' || ch == '’' ||
            ch == '（' || ch == '）' || ch == '、' || ch == '：' || ch == '？' || ch == '！'
        ) return null
    }
    if (!hasBalancedDelimiters(body)) return null
    if (containsSnakeCaseIdentifier(body)) return null
    if (containsProseWordInStandalone(body)) return null

    val hasStrongAnchor = hasStrongStandaloneAnchor(body)
    if (!hasStrongAnchor) return null

    val tex = convertBareMathToLatex(body) + trailingTexPunct
    return StandaloneEquation(s, e, tex)
}

private fun hasStrongStandaloneAnchor(body: String): Boolean {
    if (hasBareTexCommand(body)) return true
    var hasScriptOrSymbolCue = false
    for (i in body.indices) {
        val c = body[i]
        if (c in BIG_OP_CHARS) return true
        if (c == 'Σ' && isSummationSigma(body, i)) return true
        if (c in UNICODE_SUBSCRIPTS || c in UNICODE_SUPERSCRIPTS ||
            c in UNICODE_GREEK_TO_TEX || c == '−' || isValidMathScriptAt(body, i)
        ) {
            hasScriptOrSymbolCue = true
        }
    }
    // Plain tokens like "H₂O", "CO₂", "100m²", or "x₀" must not promote to centered display blocks
    // unless paired with an equation/relation (`=`, `≤`, `≥`, `⇒`, `→`, `<`, `>`).
    val hasRel = body.any { it == '=' || it == '<' || it == '>' || it in UNICODE_RELATIONS }
    if (hasRel && (hasScriptOrSymbolCue || hasQualifiedBareFraction(body))) {
        return true
    }
    return false
}

private fun containsProseWordInStandalone(body: String): Boolean {
    var i = 0
    while (i < body.length) {
        val c = body[i]
        if (c == '\\') {
            i++
            while (i < body.length && body[i].isAsciiLetter()) i++
            continue
        }
        if (c.isAsciiLetter()) {
            val start = i
            while (i < body.length && body[i].isAsciiLetter()) i++
            val word = body.substring(start, i)
            if (word.length >= 2) {
                val lower = word.lowercase()
                if (lower in MATH_FUNCTIONS) continue
                if (isDifferentialToken(word)) continue
                if (word.length >= 4) return true
                if (lower in PROSE_STOP_WORDS) return true
                // 2-3 letter ASCII token in standalone math is only allowed as tight variable product
                // like nx, kx, dx, dt (not uppercase acronym like USD/API or English word).
                if (word.length == 3 && !word.all { it.isLowerCase() }) return true
                if (word.length == 3 && word !in setOf("kxy", "xyz", "abc", "nxy")) return true
            }
            continue
        }
        i++
    }
    return false
}

/**
 * Scans a prose line `[lineStart, lineEnd)` for inline bare math spans, splitting long
 * inline equation chains at depth-0 relations/operators so prose wraps cleanly.
 */
private fun scanInlineBareMathLine(
    content: String,
    lineStart: Int,
    lineEnd: Int,
    emitFormula: (Int, Int, String, Boolean) -> Unit,
) {
    if (lineStart >= lineEnd) return
    val line = content.substring(lineStart, lineEnd)
    if (!mayContainAnyMath(line)) return

    // Preserve Markdown leading list/heading/blockquote markers untouched.
    val prefixMatch = LIST_OR_HEADING_PREFIX_REGEX.find(line)
    val scanStartInLine = prefixMatch?.range?.last?.plus(1) ?: 0

    val exclusions = findLocalLineExclusions(line, scanStartInLine)
    val isTableRow = line.trimStart().startsWith('|')

    var exclusionIndex = 0
    var pos = scanStartInLine
    while (pos < line.length) {
        val excl = exclusions.getOrNull(exclusionIndex)
        if (excl != null && pos >= excl.first) {
            exclusionIndex++
            pos = excl.last + 1
            continue
        }
        val nextExclStart = excl?.first ?: line.length

        // Check if a bare math span can start at `pos`.
        val candidateEnd = tryScanInlineMathRun(line, pos, nextExclStart, isTableRow)
        if (candidateEnd > pos) {
            // Streaming guard: if the run terminated right before an unclosed script brace (`^{` / `_{`)
            // or an unclosed bare TeX command (`\frac{1}{`), hold the incomplete run back as plain text.
            val unclosedEnd = findUnclosedStreamingTail(line, candidateEnd, nextExclStart)
            if (unclosedEnd > candidateEnd) {
                pos = unclosedEnd
                continue
            }

            val trimmedRange = trimInlineMathRun(line, pos, candidateEnd)
            if (trimmedRange != null) {
                val rawRun = line.substring(trimmedRange.first, trimmedRange.last + 1)
                if (!mayContainAnyMath(rawRun)) {
                    pos = candidateEnd
                    continue
                }
                if (isQualifiedInlineBareMath(rawRun, line, trimmedRange.first, trimmedRange.last + 1)) {
                    emitInlineBareMathRun(
                        line = line,
                        lineOffsetInContent = lineStart,
                        start = trimmedRange.first,
                        endExclusive = trimmedRange.last + 1,
                        emitFormula = emitFormula,
                    )
                    pos = trimmedRange.last + 1
                    continue
                }
            }
            // Did not qualify: emit the scanned chunk as plain text so we don't re-scan sub-offsets
            // inside rejected words/dates/identifiers (except when an anchor appears later inside).
            val advanceTo = nextPossibleStartAfterRejection(line, pos, candidateEnd)
            pos = advanceTo
            continue
        }

        pos++
    }
}

private fun nextPossibleStartAfterRejection(line: String, start: Int, end: Int): Int {
    // Advance past a contiguous ASCII word or digit/slash date/count atom so e.g. "2026/12/02"
    // or "foo_bar" or "A/B" is skipped atomically without slicing the tail.
    var i = start
    val first = line[i]
    if (first.isAsciiLetter() || first.isDigit()) {
        while (i < end && (line[i].isAsciiLetter() || line[i].isDigit() || line[i] == '_' || line[i] == '/')) i++
        return i.coerceAtLeast(start + 1)
    }
    return start + 1
}

private fun findUnclosedStreamingTail(line: String, candidateEnd: Int, limit: Int): Int {
    if (candidateEnd >= limit) return candidateEnd
    val c = line[candidateEnd]
    // Unclosed `^{...` or `_{...` (or trailing `^`/`_` at EOF) directly continuing the math run.
    if (c == '_' || c == '^') {
        if (candidateEnd + 1 == limit) return limit
        if (candidateEnd + 1 < limit && line[candidateEnd + 1] == '{' &&
            findMatchingBrace(line, candidateEnd + 1, limit) < 0
        ) {
            return limit
        }
    }
    // Unclosed bare TeX command (e.g. `a + \frac{1}{`)
    if (c == '\\' && candidateEnd + 1 < limit && line[candidateEnd + 1].isAsciiLetter()) {
        var nameEnd = candidateEnd + 1
        while (nameEnd < limit && line[nameEnd].isAsciiLetter()) nameEnd++
        val name = line.substring(candidateEnd + 1, nameEnd)
        if (name in BARE_TEX_COMMANDS) {
            val openBrace = line.indexOf('{', nameEnd)
            if (openBrace in nameEnd until limit && findMatchingBrace(line, openBrace, limit) < 0) {
                return limit
            }
        }
    }
    return candidateEnd
}

private fun findLocalLineExclusions(line: String, fromIndex: Int): List<IntRange> {
    val ranges = mutableListOf<IntRange>()
    for (m in URL_REGEX.findAll(line, fromIndex)) ranges += m.range
    for (m in HTML_TAG_REGEX.findAll(line, fromIndex)) ranges += m.range
    for (m in INLINE_MARKDOWN_LINK_REGEX.findAll(line, fromIndex)) ranges += m.range
    for (m in LITERAL_SCIENCE_LABEL.findAll(line, fromIndex)) ranges += m.range
    if (ranges.size <= 1) return ranges
    ranges.sortBy { it.first }
    val merged = ArrayList<IntRange>(ranges.size)
    for (r in ranges) {
        val last = merged.lastOrNull()
        if (last != null && r.first <= last.last + 1) {
            merged[merged.lastIndex] = last.first..maxOf(last.last, r.last)
        } else {
            merged += r
        }
    }
    return merged
}

/**
 * Greedily scans a contiguous math-token run starting at [start] up to [limit].
 * Returns the end index (exclusive), or [start] if no math atom starts at [start].
 */
private fun tryScanInlineMathRun(
    line: String,
    start: Int,
    limit: Int,
    isTableRow: Boolean,
): Int {
    if (start >= limit) return start
    val first = line[start]
    if (first.isWhitespace() || isHardInlineBoundary(line, start)) return start
    // Do not start mid-word or right after a path slash (e.g. 'N' in "foo_N", 'a' in "/usr/a_b").
    if (start > 0 && line[start - 1] == '/') return start
    if (start > 0 && (first.isAsciiLetter() || first.isDigit()) &&
        (line[start - 1].isAsciiLetter() || line[start - 1].isDigit() || line[start - 1] == '_')
    ) return start

    // Do not start on a stray closing bracket or bare binary operator (except prefix unary -/−/±).
    if (first in ")]},.;:=+*/·⋅×÷≤⩽≥⩾≠≈⇒⇔→↦∈∉⊂⊆∪∩") return start
    if ((first == '-' || first == '−' || first == '±') && start + 1 >= limit) return start
    if (first == '<' || first == '>') return start

    var i = start
    var consumedAtom = false

    while (i < limit) {
        val c = line[i]
        if (isHardInlineBoundary(line, i)) break

        // Horizontal whitespace inside a math run: only cross if a valid math continuation follows.
        if (c == ' ' || c == '\t') {
            var next = i
            while (next < limit && (line[next] == ' ' || line[next] == '\t')) next++
            if (next >= limit || isHardInlineBoundary(line, next)) break
            if (!canContinueMathAfterSpace(line, start, i, next, limit, isTableRow)) break
            i = next
            continue
        }

        // Bare LaTeX command: \frac{...}{...}, \sum_{...}^{...}, etc.
        if (c == '\\') {
            val cmdEnd = scanBareTexCommandAtom(line, i, limit)
            if (cmdEnd <= i) break
            i = cmdEnd
            consumedAtom = true
            continue
        }

        // Balanced (...) group containing only math tokens.
        if (c == '(') {
            val close = findMathGroupClose(line, i, '(', ')', limit)
            if (close < 0) break
            i = close + 1
            consumedAtom = true
            continue
        }

        // Balanced [...] math interval (only when interior contains a math cue like Greek/minus/sub/sup).
        if (c == '[') {
            val close = findMathGroupClose(line, i, '[', ']', limit)
            if (close < 0) break
            val inside = line.substring(i + 1, close)
            if (!isMathBracketInterior(inside)) break
            i = close + 1
            consumedAtom = true
            continue
        }

        // Balanced |...| absolute value / norm group (never across spaces at boundary, never table pipes).
        if (c == '|') {
            if (isTableRow) break
            val close = findMathAbsClose(line, i, limit)
            if (close < 0) break
            i = close + 1
            consumedAtom = true
            continue
        }

        // Subscript / superscript attached to previous atom.
        if (c == '_' || c == '^') {
            if (!consumedAtom) break
            val scriptEnd = scanScriptAfterBase(line, start, i, limit)
            if (scriptEnd <= i) break
            i = scriptEnd
            continue
        }

        // Unicode subscripts, superscripts, primes.
        if (c in UNICODE_SUBSCRIPTS || c in UNICODE_SUPERSCRIPTS || c == '′' || c == '″' || c == '\'') {
            if (!consumedAtom) break
            i++
            continue
        }

        // Big operators and Greek/Unicode symbols.
        if (c in BIG_OP_CHARS || (c == 'Σ' && isSummationSigma(line, i))) {
            i++
            consumedAtom = true
            continue
        }
        if (c == 'Σ' || c in UNICODE_GREEK_TO_TEX || c == '∞' || c == '∂' || c == '∇' || c == '∅' || c == '√') {
            i++
            consumedAtom = true
            continue
        }

        // Math operators / relations (only valid after an atom, or prefix unary -/−/±).
        if (isInlineMathOperatorChar(c)) {
            if (!consumedAtom && c != '-' && c != '−' && c != '±') break
            // Reject Markdown double-star or double-dash (`--`, `——`).
            if ((c == '-' && line.getOrNull(i + 1) == '-') || c == '*') break
            i++
            continue
        }

        // Numbers (including decimals like 0.5).
        if (c.isDigit()) {
            while (i < limit && line[i].isDigit()) i++
            if (i + 1 < limit && line[i] == '.' && line[i + 1].isDigit()) {
                i++
                while (i < limit && line[i].isDigit()) i++
            }
            consumedAtom = true
            continue
        }

        // ASCII letters: math function, differential, or short variable/product.
        if (c.isAsciiLetter()) {
            val wordEnd = scanAsciiLetters(line, i, limit)
            val word = line.substring(i, wordEnd)
            if (!isAllowedInlineAsciiWord(line, start, i, wordEnd, word, consumedAtom)) break
            i = wordEnd
            consumedAtom = true
            continue
        }

        break
    }

    return i
}

private fun isHardInlineBoundary(line: String, index: Int): Boolean {
    val c = line[index]
    if (isCjkOrProseChar(c)) return true
    if (c == '`' || c == '~' || c == '*' || c == '"' || c == '“' || c == '”' ||
        c == '‘' || c == '’' || c == '（' || c == '）' || c == '【' || c == '】' ||
        c == '《' || c == '》' || c == '「' || c == '」' || c == '『' || c == '』' ||
        c == '，' || c == '。' || c == '；' || c == '：' || c == '、' || c == '？' ||
        c == '！' || c == '—' || c == '…' || c == '?' || c == '!' || c == ':' || c == ';'
    ) return true
    if (c == '_' && line.getOrNull(index + 1) == '_') return true
    if (c == ',' || c == '.') {
        // Decimal point is handled inside digit scanner; top-level comma/period ends inline math.
        return true
    }
    return false
}

private fun canContinueMathAfterSpace(
    line: String,
    runStart: Int,
    spaceStart: Int,
    next: Int,
    limit: Int,
    isTableRow: Boolean,
): Boolean {
    val nextChar = line[next]
    // Look at the last non-space char before this space.
    val prevChar = line[spaceStart - 1]

    // Operator on the right (e.g. "aₙ = ...", "bₖ − ...", "x₀ ∈ I", "|Aₙ(x)| ⩽ M", "... · arctan(nx)")
    if (isInlineMathOperatorChar(nextChar) && nextChar != '*') {
        // Ensure something math-like actually follows the operator too (avoid dangling "x - 中文").
        var afterOp = next + 1
        while (afterOp < limit && (line[afterOp] == ' ' || line[afterOp] == '\t')) afterOp++
        if (afterOp >= limit || isHardInlineBoundary(line, afterOp)) return false
        val afterChar = line[afterOp]
        if (afterChar.isAsciiLetter()) {
            val wEnd = scanAsciiLetters(line, afterOp, limit)
            val w = line.substring(afterOp, wEnd)
            if (!isAllowedInlineAsciiWord(line, runStart, afterOp, wEnd, w, true)) return false
        }
        return true
    }

    // Integral differential (e.g. "\int_{0}^{1} x^2 dx", "\int_0^1 f(t) dt") after any integrand atom.
    if (nextChar == 'd') {
        val wEnd = scanAsciiLetters(line, next, limit)
        val w = line.substring(next, wEnd)
        if (isDifferentialToken(w) && containsIntegralInSlice(line.substring(runStart, spaceStart))) return true
    }

    // Operator or big operator or math function on the left (e.g. "= Σ", "⩽ 1/", "Σ aₙ", "sin kx", "∈ I")
    if (isInlineMathOperatorChar(prevChar) || prevChar in BIG_OP_CHARS ||
        prevChar == 'Σ' || prevChar == '}' || prevChar in UNICODE_SUBSCRIPTS || prevChar in UNICODE_SUPERSCRIPTS ||
        prevChar == ')' || prevChar == '|' || prevChar == '′' ||
        endsWithMathFunction(line, runStart, spaceStart) || endsWithBigOpWithLimits(line, runStart, spaceStart)
    ) {
        if (nextChar == '\\') return scanBareTexCommandAtom(line, next, limit) > next
        if (nextChar in BIG_OP_CHARS || (nextChar == 'Σ' && isSummationSigma(line, next))) return true
        if (nextChar in UNICODE_GREEK_TO_TEX || nextChar == '∞' || nextChar == '∂' || nextChar == '∇' || nextChar == '√') return true
        if (nextChar == '(') return findMathGroupClose(line, next, '(', ')', limit) > next
        if (nextChar == '|') return !isTableRow && findMathAbsClose(line, next, limit) > next
        if (nextChar.isDigit()) return true
        if (nextChar.isAsciiLetter()) {
            val wEnd = scanAsciiLetters(line, next, limit)
            val w = line.substring(next, wEnd)
            if (isAllowedInlineAsciiWord(line, runStart, next, wEnd, w, true)) {
                // After a regular operand like "aₙ(x)" or "x", only allow a following plain ASCII
                // operand across space if the left side ended with an operator, bigop(+limits),
                // math function (e.g. "sin kx"), or the right side itself has math structure
                // (like "aₙ(x) bₙ(x)" or "dt" after an integral).
                if (isInlineMathOperatorChar(prevChar) || prevChar in BIG_OP_CHARS ||
                    prevChar == 'Σ' || endsWithMathFunction(line, runStart, spaceStart) || endsWithBigOpWithLimits(line, runStart, spaceStart)
                ) return true
                if (isDifferentialToken(w) && containsIntegralInSlice(line.substring(runStart, spaceStart))) return true
                val afterWord = line.getOrNull(wEnd)
                if (afterWord != null && (afterWord == '(' || afterWord == '_' || afterWord == '^' ||
                        afterWord in UNICODE_SUBSCRIPTS || afterWord in UNICODE_SUPERSCRIPTS)
                ) return true
                return false
            }
        }
    }

    return false
}

private fun endsWithMathFunction(slice: String, start: Int, end: Int): Boolean {
    var i = end
    while (i > start && slice[i - 1].isAsciiLetter()) i--
    if (i == end) return false
    return slice.substring(i, end).lowercase() in MATH_FUNCTIONS
}

private fun endsWithBigOpWithLimits(slice: String, start: Int, end: Int): Boolean {
    // Matches "...Σ_{k=1}^{n}", "...Σ_{k=1}^n", "...∫_{x₀}^{x}", "...\sum_{k=1}^n"
    var i = end - 1
    var sawScript = false
    while (i >= start) {
        if (slice[i] == '}') {
            val open = findMatchingBraceBackward(slice, i)
            if (open <= start) break
            val before = slice[open - 1]
            if (before == '_' || before == '^') {
                sawScript = true
                i = open - 2
                continue
            }
            break
        } else if (i > start && (slice[i].isAsciiLetter() || slice[i].isDigit()) &&
            (slice[i - 1] == '_' || slice[i - 1] == '^')
        ) {
            sawScript = true
            i -= 2
            continue
        } else if (slice[i] in UNICODE_SUBSCRIPTS || slice[i] in UNICODE_SUPERSCRIPTS) {
            sawScript = true
            i--
            continue
        } else {
            break
        }
    }
    if (!sawScript || i < start) return false
    val c = slice[i]
    if (c in BIG_OP_CHARS || c == 'Σ') return true
    if (c.isAsciiLetter()) {
        var s = i
        while (s > start && slice[s - 1].isAsciiLetter()) s--
        val cmd = slice.substring(s, i + 1)
        if (s > start && slice[s - 1] == '\\') {
            return cmd in setOf("sum", "prod", "int", "iint", "iiint", "iiiint", "oint", "idotsint", "lim", "limsup", "liminf", "bigcup", "bigcap", "sup", "inf", "max", "min")
        }
        return cmd.lowercase() in setOf("lim", "limsup", "liminf", "sup", "inf", "max", "min")
    }
    return false
}

private fun containsIntegralInSlice(slice: String): Boolean =
    '∫' in slice || '∬' in slice || '∭' in slice || '∮' in slice || "\\int" in slice || "\\oint" in slice

private fun isAllowedInlineAsciiWord(
    line: String,
    runStart: Int,
    wordStart: Int,
    wordEnd: Int,
    word: String,
    inExistingRun: Boolean,
): Boolean {
    val lower = word.lowercase()
    val subscriptableFunc = lower in setOf("lim", "limsup", "liminf", "sup", "inf", "max", "min", "log")
    // Reject snake_case identifiers like "foo_bar", "version_code", "test_1", "log_file", "max_retry".
    if (word.length >= 2 && wordEnd < line.length && line[wordEnd] == '_') {
        val afterUnderscore = line.getOrNull(wordEnd + 1)
        val afterSecond = line.getOrNull(wordEnd + 2)
        val isMathFuncSub = subscriptableFunc && (
            afterUnderscore == '{' ||
                (afterUnderscore != null && (afterUnderscore.isDigit() || afterUnderscore.isAsciiLetter()) &&
                    (afterSecond == null || (!afterSecond.isAsciiLetter() && !afterSecond.isDigit() && afterSecond != '_')))
            )
        if (!isMathFuncSub) return false
    }
    if (wordStart > 0 && line[wordStart - 1] == '_') {
        // Multi-char unbraced subscript like "a_bar" is NOT math.
        if (word.length >= 2) return false
    }

    if (word.length == 1) return true
    if (lower in MATH_FUNCTIONS) {
        // Require math-like follower for English-ambiguous functions ("in"/"mod"/"arg"/"max"/"min"/"sup"/"inf"/"log"/"exp"/"deg"/"det")
        // so normal English prose like "max value" or "log file" is never hijacked.
        val next = line.getOrNull(wordEnd)
        if (next == '(' || next == '|' || next == '_' || next == '^' || next == '{' ||
            next in UNICODE_SUBSCRIPTS || next in UNICODE_SUPERSCRIPTS
        ) return true
        // Allow "sin kx", "cos nx", "tan x" when followed by space + short variable/Greek/number.
        if (lower in setOf("sin", "cos", "tan", "cot", "sec", "csc", "ln", "log", "exp") && next == ' ') {
            val afterSpace = line.getOrNull(wordEnd + 1)
            if (afterSpace != null && (afterSpace.isAsciiLetter() || afterSpace.isDigit() || afterSpace in UNICODE_GREEK_TO_TEX)) {
                val argEnd = scanAsciiLetters(line, wordEnd + 1, line.length)
                if (argEnd - (wordEnd + 1) <= 2) return true
            }
        }
        return false
    }

    // Differentials like "dt", "dx" inside an integral expression.
    if (inExistingRun && isDifferentialToken(word) && containsIntegralInSlice(line.substring(runStart, wordStart))) {
        return true
    }

    // 2-letter tight math variable products (e.g. "kx", "nx", "ab") ONLY when already inside a
    // math context (like "sin kx", "2kπ") or immediately followed by script/paren/Greek (like "2kπ").
    if (word.length == 2 && lower !in PROSE_STOP_WORDS && word.all { it.isLowerCase() }) {
        val next = line.getOrNull(wordEnd)
        if (inExistingRun) return true
        if (next != null && (next in UNICODE_GREEK_TO_TEX || next in UNICODE_SUBSCRIPTS ||
                next in UNICODE_SUPERSCRIPTS || next == '(' || next == '^')
        ) return true
    }

    // e.g. "2k" followed by "π" is handled as digit '2' + single letter 'k' + 'π'.
    return false
}

private fun scanBareTexCommandAtom(line: String, start: Int, limit: Int): Int {
    if (start + 1 >= limit || line[start] != '\\' || !line[start + 1].isAsciiLetter()) return start
    var i = start + 1
    while (i < limit && line[i].isAsciiLetter()) i++
    val name = line.substring(start + 1, i)
    if (name !in BARE_TEX_COMMANDS && name !in MATH_FUNCTIONS) return start

    // Special: \left ... \right
    if (name == "left") {
        val rightIdx = line.indexOf("\\right", i)
        if (rightIdx < 0 || rightIdx >= limit) return start
        var end = rightIdx + 6
        if (end < limit) {
            if (line[end] == '\\') {
                end++
                while (end < limit && line[end].isAsciiLetter()) end++
            } else {
                end++
            }
        }
        return end.coerceAtMost(limit)
    }

    // Consume optional [...] (e.g. \sqrt[3]{x}) and required {...} arguments.
    var consumedArg = false
    if (name == "sqrt" && i < limit && line[i] == '[') {
        val close = findMathGroupClose(line, i, '[', ']', limit)
        if (close > i) i = close + 1
    }
    val requiredBraces = when (name) {
        "frac", "dfrac", "tfrac", "cfrac", "binom", "dbinom", "tbinom", "overset", "underset", "stackrel" -> 2
        "sqrt", "overline", "underline", "widehat", "widetilde", "vec", "hat", "bar", "tilde", "dot", "ddot",
        "mathbb", "mathcal", "mathfrak", "mathbf", "mathrm", "text", "boxed", "fbox" -> 1
        else -> 0
    }
    for (argIdx in 0 until requiredBraces) {
        while (i < limit && line[i] == ' ') i++
        if (i >= limit || line[i] != '{') return start // Unclosed/incomplete during streaming -> keep plain text
        val close = findMatchingBrace(line, i, limit)
        if (close < 0) return start
        i = close + 1
        consumedArg = true
    }
    if (requiredBraces > 0 && !consumedArg) return start

    // Consume any attached scripts on \sum, \int, \prod, \lim, etc.
    while (i < limit && (line[i] == '_' || line[i] == '^')) {
        val sEnd = scanScriptAfterBase(line, start, i, limit)
        if (sEnd <= i) break
        i = sEnd
    }
    return i
}

private fun scanScriptAfterBase(line: String, runStart: Int, scriptIndex: Int, limit: Int): Int {
    val c = line[scriptIndex]
    val nextIndex = scriptIndex + 1
    if (nextIndex >= limit) return scriptIndex

    if (c == '_') {
        // Reject snake_case: check base before '_' is NOT a multi-letter ASCII word.
        if (scriptIndex > runStart && line[scriptIndex - 1].isAsciiLetter()) {
            var b = scriptIndex - 1
            while (b > runStart && line[b - 1].isAsciiLetter()) b--
            val baseLen = scriptIndex - b
            val isTexCmd = b > runStart && line[b - 1] == '\\'
            val baseWord = line.substring(b, scriptIndex).lowercase()
            if (baseLen >= 2 && !isTexCmd && baseWord !in setOf("lim", "limsup", "liminf", "sup", "inf", "max", "min", "log")) {
                return scriptIndex
            }
        }
    }

    val next = line[nextIndex]
    if (next == '{') {
        val close = findMatchingBrace(line, nextIndex, limit)
        if (close < 0) return scriptIndex // Unclosed brace -> do not partially consume
        return close + 1
    }
    if (next.isAsciiLetter() || next.isDigit()) {
        val after = line.getOrNull(nextIndex + 1)
        // Reject unbraced multi-char subscript like "a_bar" or "x_12" (snake_case / identifier).
        if (c == '_' && after != null && (after.isAsciiLetter() || after.isDigit() || after == '_')) {
            return scriptIndex
        }
        // For superscripts like ^n or ^2, allow single letter or multi-digit integer (^2, ^10).
        if (c == '^' && next.isDigit()) {
            var end = nextIndex + 1
            while (end < limit && line[end].isDigit()) end++
            return end
        }
        if (c == '^' && after != null && after.isAsciiLetter()) {
            // e.g. x^2y handled above; x^nx unlikely unbraced, consume single char.
            return nextIndex + 1
        }
        return nextIndex + 1
    }
    if (next == '\\') {
        var end = nextIndex + 1
        while (end < limit && line[end].isAsciiLetter()) end++
        if (end > nextIndex + 1) return end
    }
    return scriptIndex
}

private fun findMathGroupClose(line: String, openIdx: Int, openCh: Char, closeCh: Char, limit: Int): Int {
    var depth = 0
    var i = openIdx
    while (i < limit) {
        val c = line[i]
        if (c == '\\') {
            i += 2
            continue
        }
        if (isCjkOrProseChar(c) || c == '`' || c == '"' || c == '“' || c == '”' || c == '（' || c == '）') {
            return -1
        }
        if (c == openCh) depth++
        else if (c == closeCh) {
            depth--
            if (depth == 0) {
                // Reject empty groups or prose phrases inside parens like "(see above)" or "(foo bar)".
                val inner = line.substring(openIdx + 1, i)
                if (inner.isBlank()) return -1
                if (containsEnglishProsePhrase(inner)) return -1
                return i
            }
        }
        i++
    }
    return -1
}

private fun findMathAbsClose(line: String, openIdx: Int, limit: Int): Int {
    // Reject Markdown table style "| col |" (space immediately inside opening bar).
    if (openIdx + 1 >= limit || line[openIdx + 1].isWhitespace()) return -1
    var parenDepth = 0
    var braceDepth = 0
    var i = openIdx + 1
    while (i < limit) {
        val c = line[i]
        if (c == '\\') {
            i += 2
            continue
        }
        if (isCjkOrProseChar(c) || c == '`' || c == '"' || c == '“' || c == '”' || c == '（' || c == '）') {
            return -1
        }
        when (c) {
            '(' -> parenDepth++
            ')' -> {
                if (parenDepth == 0) return -1
                parenDepth--
            }
            '{' -> braceDepth++
            '}' -> {
                if (braceDepth == 0) return -1
                braceDepth--
            }
            '|' -> if (parenDepth == 0 && braceDepth == 0) {
                if (line[i - 1].isWhitespace()) return -1
                val inner = line.substring(openIdx + 1, i)
                if (inner.isBlank() || containsEnglishProsePhrase(inner)) return -1
                return i
            }
        }
        i++
    }
    return -1
}

private fun isMathBracketInterior(inside: String): Boolean {
    if (inside.isBlank()) return false
    // Reject simple citations/tags like [1], [a], [TODO], [NOTE].
    if (inside.all { it.isDigit() || it.isAsciiLetter() || it == ' ' || it == '!' }) return false
    return inside.any {
        it in UNICODE_GREEK_TO_TEX || it in UNICODE_SUBSCRIPTS || it in UNICODE_SUPERSCRIPTS ||
            it == '−' || it == '∞' || it == '_' || it == '^' || it == '\\'
    }
}

private fun containsEnglishProsePhrase(inner: String): Boolean {
    var i = 0
    while (i < inner.length) {
        if (inner[i] == '\\') {
            i++
            while (i < inner.length && inner[i].isAsciiLetter()) i++
            continue
        }
        if (inner[i].isAsciiLetter()) {
            val s = i
            while (i < inner.length && inner[i].isAsciiLetter()) i++
            val word = inner.substring(s, i)
            val lower = word.lowercase()
            if (word.length >= 4 && lower !in MATH_FUNCTIONS) return true
            if (word.length in 2..3 && lower in PROSE_STOP_WORDS) return true
            continue
        }
        i++
    }
    return false
}

private fun trimInlineMathRun(line: String, start: Int, endExclusive: Int): IntRange? {
    var s = start
    var e = endExclusive
    while (s < e && line[s].isWhitespace()) s++
    while (e > s && line[e - 1].isWhitespace()) e--
    // Trim dangling trailing operators/punctuation.
    while (e > s && (line[e - 1].isWhitespace() || isInlineMathOperatorChar(line[e - 1]))) {
        e--
    }
    while (s < e && line[s].isWhitespace()) s++
    if (s >= e) return null
    return s until e
}

/**
 * Strict qualification gate to guarantee zero false positives on normal text, dates,
 * counts, snake_case identifiers, abbreviations, and `true/false`.
 */
private fun isQualifiedInlineBareMath(
    raw: String,
    line: String,
    start: Int,
    endExclusive: Int,
): Boolean {
    if (raw.isEmpty()) return false
    if (containsSnakeCaseIdentifier(raw)) return false
    if (!hasBalancedDelimiters(raw)) return false
    if (HYPHENATED_GREEK_LABEL.matches(raw)) return false
    if (AREA_VOLUME_UNIT_LABEL.matches(raw)) return false
    if (raw in AREA_VOLUME_UNITS) {
        var prev = start - 1
        while (prev >= 0 && (line[prev] == ' ' || line[prev] == '\t')) prev--
        if (prev >= 0 && line[prev].isDigit()) return false
    }

    // 1. Bare LaTeX command (\frac, \sum, \int, \sqrt, \lim, ...)
    if (hasBareTexCommand(raw)) return true

    // 2. Big operators (∑, ∏, ∫, ∬, ∭, ∮, or summation Σ)
    for (i in raw.indices) {
        val c = raw[i]
        if (c in BIG_OP_CHARS) return true
        if (c == 'Σ' && isSummationSigma(raw, i)) return true
    }

    // 3. Valid math subscript/superscript (Unicode or TeX)
    for (i in raw.indices) {
        val c = raw[i]
        if (c in UNICODE_SUBSCRIPTS || c in UNICODE_SUPERSCRIPTS) return true
        if (isValidMathScriptAt(raw, i)) return true
    }

    // 4. Qualified bare math fraction (e.g. 1/n, ε/3, 2ε/3, sin(nx)/n, x/(1+n²x²), 1/|sin(x/2)|)
    if (hasQualifiedBareFraction(raw)) return true

    // 5. Greek letter paired with another math token (e.g. ε>0, 2kπ, [δ, 2π−δ], |x−x₀| <δ)
    if (raw.any { it in UNICODE_GREEK_TO_TEX } && raw.length >= 2) {
        // Must have a digit, operator, bracket, or letter alongside the Greek char.
        if (raw.any { it.isDigit() || it.isAsciiLetter() || isInlineMathOperatorChar(it) || it in "()[]|" }) {
            return true
        }
    }

    // 6. Unicode math relation connecting two operands (e.g. x ≤ M, x ∈ I, x → 0)
    val relIdx = raw.indexOfFirst { it in UNICODE_RELATIONS }
    if (relIdx > 0 && relIdx < raw.lastIndex) return true

    // Ignore unused params warning cleanly; keep bounds check if needed later.
    if (start < 0 || endExclusive > line.length) return false
    return false
}

private fun hasBareTexCommand(text: String): Boolean {
    if ('\\' !in text) return false
    for (m in BARE_TEX_CMD_REGEX.findAll(text)) {
        if (m.groupValues[1] in BARE_TEX_COMMANDS) return true
    }
    return false
}

private fun isValidMathScriptAt(text: String, i: Int): Boolean {
    val c = text[i]
    if (c != '_' && c != '^') return false
    if (i == 0 || i + 1 >= text.length) return false
    val prev = text[i - 1]
    val next = text[i + 1]
    val validBase = prev.isAsciiLetter() || prev == ')' || prev == ']' || prev == '}' ||
        prev in BIG_OP_CHARS || prev == 'Σ' || prev in UNICODE_GREEK_TO_TEX
    if (!validBase) return false
    if (c == '_' && prev.isAsciiLetter()) {
        // Reject multi-letter base before '_' unless it's a TeX command or math function like lim_.
        var b = i - 1
        while (b > 0 && text[b - 1].isAsciiLetter()) b--
        val baseLen = i - b
        if (baseLen >= 2 && (b == 0 || text[b - 1] != '\\') &&
            text.substring(b, i).lowercase() !in setOf("lim", "limsup", "liminf", "sup", "inf", "max", "min", "log")
        ) return false
    }
    if (next == '{') return findMatchingBrace(text, i + 1) > i + 1
    if (next.isAsciiLetter() || next.isDigit()) {
        val after = text.getOrNull(i + 2)
        if (c == '_' && after != null && (after.isAsciiLetter() || after.isDigit() || after == '_')) return false
        return true
    }
    return false
}

private fun hasQualifiedBareFraction(raw: String): Boolean {
    var paren = 0
    var brace = 0
    var bracket = 0
    var inAbs = false
    for (i in raw.indices) {
        when (raw[i]) {
            '(' -> paren++
            ')' -> if (paren > 0) paren--
            '{' -> brace++
            '}' -> if (brace > 0) brace--
            '[' -> bracket++
            ']' -> if (bracket > 0) bracket--
            '|' -> inAbs = !inAbs
            '/' -> if (paren == 0 && brace == 0 && bracket == 0 && !inAbs) {
                val left = raw.substring(0, i).trim()
                val right = raw.substring(i + 1).trim()
                if (left.isEmpty() || right.isEmpty()) continue
                if (isQualifiedFractionSides(left, right)) return true
            }
        }
    }
    return false
}

private fun isQualifiedFractionSides(left: String, right: String): Boolean {
    // Reject pure numeric ratios (dates 2026/12/02, counts 6/6, 0/3).
    val numAtom = extractRightmostFractionAtom(left)
    val denAtom = extractLeftmostFractionAtom(right)
    if (numAtom.isEmpty() || denAtom.isEmpty()) return false
    if (numAtom.all { it.isDigit() || it == '.' } && denAtom.all { it.isDigit() || it == '.' }) return false

    // Reject uppercase/uppercase abbreviations (A/B, I/O, N/A, UI/UX) and plain word/word (true/false, m/s, km/h).
    if (numAtom.all { it.isAsciiLetter() } && denAtom.all { it.isAsciiLetter() }) return false
    if (numAtom.length >= 2 && numAtom.all { it.isAsciiLetter() } && numAtom.lowercase() !in MATH_FUNCTIONS) return false
    if (denAtom.length >= 2 && denAtom.all { it.isAsciiLetter() } && denAtom.lowercase() !in MATH_FUNCTIONS) return false

    // Strong math cues on either side: Greek, function, script, parenthesized/abs math expression,
    // or narrow classic math variable ratios (e.g. 1/n, 1/k, 1/x, 2/n, x/2) excluding unit rates
    // like 60/s, 3/d, 100/h, 5/g, 2/w, 10/y and label ratios like p/1.
    val combined = "$numAtom/$denAtom"
    if (combined.any {
            it in UNICODE_GREEK_TO_TEX || it in UNICODE_SUBSCRIPTS || it in UNICODE_SUPERSCRIPTS ||
                it == '_' || it == '^' || it == '\\' || it == '(' || it == '|'
        }
    ) return true
    if (numAtom in setOf("1", "2") && denAtom.length == 1 && denAtom[0] in BARE_FRACTION_DENOM_VARS) return true
    if (numAtom.length == 1 && numAtom[0] in BARE_FRACTION_NUM_VARS && denAtom.all { it.isDigit() } && denAtom != "1") return true
    return false
}

private fun extractRightmostFractionAtom(left: String): String {
    var i = left.length - 1
    while (i >= 0 && left[i].isWhitespace()) i--
    val end = i + 1
    var paren = 0
    var brace = 0
    var inAbs = false
    while (i >= 0) {
        val c = left[i]
        when {
            c == ')' -> paren++
            c == '(' -> if (paren > 0) paren-- else break
            c == '}' -> brace++
            c == '{' -> if (brace > 0) brace-- else break
            c == '|' -> inAbs = !inAbs
            paren == 0 && brace == 0 && !inAbs && (c.isWhitespace() || isInlineMathOperatorChar(c)) -> break
        }
        i--
    }
    return left.substring(i + 1, end)
}

private fun extractLeftmostFractionAtom(right: String): String {
    var i = 0
    while (i < right.length && right[i].isWhitespace()) i++
    val start = i
    var paren = 0
    var brace = 0
    var inAbs = false
    while (i < right.length) {
        val c = right[i]
        when {
            c == '(' -> paren++
            c == ')' -> if (paren > 0) paren-- else break
            c == '{' -> brace++
            c == '}' -> if (brace > 0) brace-- else break
            c == '|' -> inAbs = !inAbs
            paren == 0 && brace == 0 && !inAbs && (c.isWhitespace() || isInlineMathOperatorChar(c)) -> break
        }
        i++
    }
    return right.substring(start, i)
}

/**
 * Emits a qualified inline bare math run `[start, endExclusive)` in [line].
 * Long chains (> [INLINE_CHAIN_SPLIT_THRESHOLD] chars) are split cleanly at depth-0
 * relational/additive operators so prose wraps naturally on narrow screens.
 */
private fun emitInlineBareMathRun(
    line: String,
    lineOffsetInContent: Int,
    start: Int,
    endExclusive: Int,
    emitFormula: (Int, Int, String, Boolean) -> Unit,
) {
    val length = endExclusive - start
    if (length <= INLINE_CHAIN_SPLIT_THRESHOLD) {
        val tex = convertBareMathToLatex(line.substring(start, endExclusive))
        emitFormula(lineOffsetInContent + start, lineOffsetInContent + endExclusive, tex, false)
        return
    }

    val atoms = splitLongInlineChainPieces(line, start, endExclusive)
    if (atoms.size <= 1) {
        val tex = convertBareMathToLatex(line.substring(start, endExclusive))
        emitFormula(lineOffsetInContent + start, lineOffsetInContent + endExclusive, tex, false)
        return
    }

    // Greedily merge consecutive small pieces up to INLINE_CHAIN_TARGET_MAX while
    // preferring to keep breaks at relational operators (=, <, ≤, ⩽, >, ≥, ⩾).
    val chunks = ArrayList<IntRange>(atoms.size)
    var curStart = atoms[0].first
    var curEnd = atoms[0].last
    for (idx in 1 until atoms.size) {
        val next = atoms[idx]
        val startsWithRelation = isRelationStart(line[next.first])
        val mergedLen = next.last - curStart + 1
        if (!startsWithRelation && mergedLen <= INLINE_CHAIN_TARGET_MAX) {
            curEnd = next.last
        } else {
            chunks += curStart..curEnd
            curStart = next.first
            curEnd = next.last
        }
    }
    chunks += curStart..curEnd

    for (chunk in chunks) {
        val tex = convertBareMathToLatex(line.substring(chunk.first, chunk.last + 1))
        emitFormula(lineOffsetInContent + chunk.first, lineOffsetInContent + chunk.last + 1, tex, false)
    }
}

private fun isRelationStart(c: Char): Boolean =
    c == '=' || c == '<' || c == '>' || c in UNICODE_RELATIONS

/**
 * Splits `[start, endExclusive)` at whitespace immediately preceding a depth-0
 * relational or additive operator (`=`, `<`, `>`, `≤`, `⩽`, `≥`, `⩾`, `+`, `−`, `-`).
 */
private fun splitLongInlineChainPieces(line: String, start: Int, endExclusive: Int): List<IntRange> {
    val pieces = mutableListOf<IntRange>()
    var pieceStart = start
    var paren = 0
    var brace = 0
    var bracket = 0
    var inAbs = false
    var i = start

    while (i < endExclusive) {
        val c = line[i]
        when {
            c == '\\' -> {
                i += 2
                continue
            }
            c == '(' -> paren++
            c == ')' -> if (paren > 0) paren--
            c == '{' -> brace++
            c == '}' -> if (brace > 0) brace--
            c == '[' -> bracket++
            c == ']' -> if (bracket > 0) bracket--
            c == '|' -> inAbs = !inAbs
            paren == 0 && brace == 0 && bracket == 0 && !inAbs && c.isWhitespace() -> {
                var next = i
                while (next < endExclusive && line[next].isWhitespace()) next++
                if (next < endExclusive && i > pieceStart && isChainBreakOperator(line[next])) {
                    pieces += pieceStart until i
                    pieceStart = next
                    i = next + 1
                    continue
                }
                i = next
                continue
            }
        }
        i++
    }
    if (pieceStart < endExclusive) pieces += pieceStart until endExclusive
    return pieces
}

private fun isChainBreakOperator(c: Char): Boolean =
    c == '=' || c == '<' || c == '>' || c == '+' || c == '-' || c == '−' || c in UNICODE_RELATIONS

/**
 * Full bare-math-to-LaTeX pipeline:
 * 1. Unicode/symbol/script normalization ([normalizeFormulaTex])
 * 2. Upright standard math function names (`\sin`, `\cos`, `\arctan`, `\sup`, ...)
 * 3. Thin-space before integral differentials (`\,dt`, `\,dx`, ...)
 * 4. Top-level `/` conversion to `\frac{num}{den}` (no micro-nesting inside parens/abs).
 */
internal fun convertBareMathToLatex(rawBare: String): String {
    var tex = normalizeFormulaTex(rawBare.trim())
    tex = formatBareMathFunctions(tex)
    tex = convertBareSlashesToFractions(tex)
    return tex.trim()
}

private fun formatBareMathFunctions(tex: String): String {
    val out = StringBuilder(tex.length + 12)
    val hasIntegral = INTEGRAL_COMMANDS.any { it in tex }
    var i = 0
    while (i < tex.length) {
        val c = tex[i]
        if (c == '\\') {
            var end = i + 1
            while (end < tex.length && tex[end].isAsciiLetter()) end++
            val name = tex.substring(i + 1, end)
            out.append(tex, i, end)
            i = end
            if (name in FUNCTION_FORMAT_SKIP_COMMANDS) {
                while (i < tex.length && tex[i] == ' ') {
                    out.append(' ')
                    i++
                }
                if (i < tex.length && tex[i] == '{') {
                    val close = findMatchingBrace(tex, i)
                    if (close > i) {
                        out.append(tex, i, close + 1)
                        i = close + 1
                    }
                }
            }
            continue
        }
        if (hasIntegral && c == ' ') {
            var j = i
            while (j < tex.length && tex[j] == ' ') j++
            if (j + 1 < tex.length && tex[j] == 'd' && tex[j + 1].toString() in DIFFERENTIAL_VARS) {
                val after = tex.getOrNull(j + 2)
                if (after == null || !after.isAsciiLetter()) {
                    out.append("\\,d").append(tex[j + 1])
                    i = j + 2
                    continue
                }
            }
            out.append(tex, i, j)
            i = j
            continue
        }
        if (c.isAsciiLetter()) {
            val start = i
            while (i < tex.length && tex[i].isAsciiLetter()) i++
            val word = tex.substring(start, i)
            if (word in MATH_FUNCTIONS) {
                out.append('\\').append(word)
            } else {
                out.append(word)
            }
            continue
        }
        out.append(c)
        i++
    }
    return out.toString()
}

private sealed interface FracToken {
    val text: String

    data class Space(override val text: String) : FracToken
    data class Slash(override val text: String = "/") : FracToken
    data class Op(override val text: String) : FracToken
    data class BigOp(override val text: String) : FracToken
    data class Func(override val text: String) : FracToken
    data class Command(override val text: String) : FracToken
    data class Group(override val text: String, val kind: Char) : FracToken // '(', '[', '{', '|'
    data class Script(override val text: String) : FracToken // _{...}, ^{...}, _x, ^2
    data class Atom(override val text: String) : FracToken
}

/**
 * Converts depth-0 `/` inside normalized bare math into `\frac{num}{den}` while leaving
 * slashes nested inside `(...)`, `[...]`, `{...}`, or `|...|` unstacked (e.g. `1/|\sin(x/2)|`
 * becomes `\frac{1}{|\sin(x/2)|}`).
 */
internal fun convertBareSlashesToFractions(tex: String): String {
    if ('/' !in tex) return tex
    val tokens = tokenizeForFractions(tex)
    val reduced = ArrayList<FracToken>(tokens.size)
    var k = 0
    while (k < tokens.size) {
        if (tokens[k] !is FracToken.Slash) {
            reduced += tokens[k++]
            continue
        }
        val numEnd = skipSpacesBackward(reduced, reduced.lastIndex)
        val numStart = findNumeratorStart(reduced, numEnd)
        val denStart = skipSpacesForward(tokens, k + 1)
        val denEnd = findDenominatorEnd(tokens, denStart)
        if (numStart > numEnd || denStart > denEnd) {
            reduced += tokens[k++]
            continue
        }
        val num = reduced.subList(numStart, numEnd + 1).joinToString("") { it.text }.trim()
        val den = tokens.subList(denStart, denEnd + 1).joinToString("") { it.text }.trim()
        if (num.isEmpty() || den.isEmpty()) {
            reduced += tokens[k++]
            continue
        }
        reduced.subList(numStart, reduced.size).clear()
        if (reduced.lastOrNull() is FracToken.BigOp) reduced += FracToken.Space(" ")
        reduced += FracToken.Atom("\\frac{${stripOuterGroupingParens(num)}}{${stripOuterGroupingParens(den)}}")
        k = denEnd + 1
    }
    return reduced.joinToString("") { it.text }
}

private fun tokenizeForFractions(tex: String): List<FracToken> {
    val out = mutableListOf<FracToken>()
    var i = 0
    while (i < tex.length) {
        val c = tex[i]
        when {
            c.isWhitespace() -> {
                val s = i
                while (i < tex.length && tex[i].isWhitespace()) i++
                out += FracToken.Space(tex.substring(s, i))
            }
            c == '/' -> {
                out += FracToken.Slash()
                i++
            }
            c == '(' -> {
                val close = findMatchingDelim(tex, i, '(', ')')
                if (close > i) {
                    out += FracToken.Group(tex.substring(i, close + 1), '(')
                    i = close + 1
                } else {
                    out += FracToken.Op("(")
                    i++
                }
            }
            c == '[' -> {
                val close = findMatchingDelim(tex, i, '[', ']')
                if (close > i) {
                    out += FracToken.Group(tex.substring(i, close + 1), '[')
                    i = close + 1
                } else {
                    out += FracToken.Op("[")
                    i++
                }
            }
            c == '{' -> {
                val close = findMatchingBrace(tex, i)
                if (close > i) {
                    out += FracToken.Group(tex.substring(i, close + 1), '{')
                    i = close + 1
                } else {
                    out += FracToken.Op("{")
                    i++
                }
            }
            c == '|' -> {
                val close = findMatchingAbsBarInTex(tex, i)
                if (close > i) {
                    out += FracToken.Group(tex.substring(i, close + 1), '|')
                    i = close + 1
                } else {
                    out += FracToken.Op("|")
                    i++
                }
            }
            c == '_' || c == '^' -> {
                val s = i
                i++
                if (i < tex.length) {
                    if (tex[i] == '{') {
                        val close = findMatchingBrace(tex, i)
                        i = if (close > i) close + 1 else i + 1
                    } else if (tex[i] == '\\') {
                        i++
                        while (i < tex.length && tex[i].isAsciiLetter()) i++
                    } else {
                        i++
                    }
                }
                out += FracToken.Script(tex.substring(s, i))
            }
            c == '\\' -> {
                val s = i
                i++
                if (i < tex.length && tex[i].isAsciiLetter()) {
                    while (i < tex.length && tex[i].isAsciiLetter()) i++
                } else if (i < tex.length) {
                    i++
                }
                val cmd = tex.substring(s, i)
                val name = cmd.removePrefix("\\")
                out += when {
                    cmd in BIG_OPERATOR_COMMANDS -> FracToken.BigOp(cmd)
                    cmd in RELATION_OR_BREAK_COMMANDS -> FracToken.Op(cmd)
                    name in MATH_FUNCTIONS -> FracToken.Func(cmd)
                    else -> FracToken.Command(cmd)
                }
            }
            c in "=<>+-,;*" -> {
                out += FracToken.Op(c.toString())
                i++
            }
            else -> {
                val s = i
                i++
                while (i < tex.length && tex[i] !in " \t\n/()[]{}|_^\\=<>+-,;*") i++
                out += FracToken.Atom(tex.substring(s, i))
            }
        }
    }
    return out
}

private fun skipSpacesBackward(tokens: List<FracToken>, from: Int): Int {
    var i = from
    while (i >= 0 && tokens[i] is FracToken.Space) i--
    return i
}

private fun skipSpacesForward(tokens: List<FracToken>, from: Int): Int {
    var i = from
    while (i < tokens.size && tokens[i] is FracToken.Space) i++
    return i
}

private fun findNumeratorStart(tokens: List<FracToken>, end: Int): Int {
    if (end < 0) return 1
    var i = end
    while (i >= 0) {
        when (val tok = tokens[i]) {
            is FracToken.Op, is FracToken.BigOp, is FracToken.Slash -> return i + 1
            is FracToken.Script -> {
                // If this script belongs to a BigOp (e.g. \sum_{k=1}^{n}), stop AFTER the script!
                if (scriptBelongsToBigOp(tokens, i)) return i + 1
                i--
            }
            is FracToken.Space -> {
                // Allow a space right after a trig/log function (including scripts like `\sin^2 x/2`), otherwise stop.
                var beforeSpace = skipSpacesBackward(tokens, i - 1)
                while (beforeSpace >= 0 && tokens[beforeSpace] is FracToken.Script) beforeSpace--
                if (beforeSpace >= 0 && tokens[beforeSpace] is FracToken.Func) {
                    i = beforeSpace
                    continue
                }
                return i + 1
            }
            else -> i--
        }
    }
    return 0
}

private fun scriptBelongsToBigOp(tokens: List<FracToken>, scriptIdx: Int): Boolean {
    var i = scriptIdx
    while (i >= 0 && (tokens[i] is FracToken.Script || tokens[i] is FracToken.Space)) i--
    return i >= 0 && tokens[i] is FracToken.BigOp
}

private fun findDenominatorEnd(tokens: List<FracToken>, start: Int): Int {
    if (start >= tokens.size) return start - 1
    var i = start
    while (i < tokens.size) {
        when (tokens[i]) {
            is FracToken.Op, is FracToken.BigOp, is FracToken.Slash, is FracToken.Space -> return i - 1
            is FracToken.Func -> {
                i++
                // Consume scripts attached to the function first (e.g. `\sin^2 x`, `\log_2 x`).
                while (i < tokens.size && tokens[i] is FracToken.Script) i++
                // Consume the function's immediate argument (e.g. \sin(x), \sin x, \sin^2 x)
                if (i < tokens.size && tokens[i] is FracToken.Space) {
                    val after = skipSpacesForward(tokens, i)
                    if (after < tokens.size && (tokens[after] is FracToken.Atom || tokens[after] is FracToken.Command)) {
                        i = after + 1
                        while (i < tokens.size && tokens[i] is FracToken.Script) i++
                        continue
                    }
                    return i - 1
                }
            }
            else -> i++
        }
    }
    return tokens.size - 1
}

private fun stripOuterGroupingParens(s: String): String {
    if (s.length < 2 || s.first() != '(' || s.last() != ')') return s
    val close = findMatchingDelim(s, 0, '(', ')')
    return if (close == s.lastIndex) s.substring(1, s.lastIndex).trim() else s
}

private fun findMatchingAbsBarInTex(tex: String, openIdx: Int): Int {
    if (openIdx + 1 >= tex.length || tex[openIdx + 1].isWhitespace()) return -1
    var paren = 0
    var brace = 0
    var bracket = 0
    var i = openIdx + 1
    while (i < tex.length) {
        when (tex[i]) {
            '\\' -> {
                i += 2
                continue
            }
            '(' -> paren++
            ')' -> if (paren > 0) paren-- else return -1
            '{' -> brace++
            '}' -> if (brace > 0) brace-- else return -1
            '[' -> bracket++
            ']' -> if (bracket > 0) bracket-- else return -1
            '|' -> if (paren == 0 && brace == 0 && bracket == 0) {
                return if (tex[i - 1].isWhitespace()) -1 else i
            }
        }
        i++
    }
    return -1
}

private fun findMatchingDelim(s: String, openIdx: Int, openCh: Char, closeCh: Char): Int {
    var depth = 0
    var i = openIdx
    while (i < s.length) {
        if (s[i] == '\\') {
            i += 2
            continue
        }
        if (s[i] == openCh) depth++
        else if (s[i] == closeCh) {
            depth--
            if (depth == 0) return i
        }
        i++
    }
    return -1
}

internal fun findMatchingBrace(s: String, openIdx: Int, limit: Int = s.length): Int {
    var depth = 0
    var i = openIdx
    while (i < limit) {
        if (s[i] == '\\') {
            i += 2
            continue
        }
        if (s[i] == '{') depth++
        else if (s[i] == '}') {
            depth--
            if (depth == 0) return i
        }
        i++
    }
    return -1
}

private fun findMatchingBraceBackward(s: String, closeIdx: Int): Int {
    var depth = 0
    var i = closeIdx
    while (i >= 0) {
        if (s[i] == '}') depth++
        else if (s[i] == '{') {
            depth--
            if (depth == 0) return i
        }
        i--
    }
    return -1
}

private fun findMatchingParen(s: String, openIdx: Int): Int =
    findMatchingDelim(s, openIdx, '(', ')')

private fun hasBalancedDelimiters(text: String): Boolean {
    var paren = 0
    var brace = 0
    var bracket = 0
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (c == '\\') {
            i += 2
            continue
        }
        when (c) {
            '(' -> paren++
            ')' -> if (--paren < 0) return false
            '{' -> brace++
            '}' -> if (--brace < 0) return false
            '[' -> bracket++
            ']' -> if (--bracket < 0) return false
        }
        i++
    }
    return paren == 0 && brace == 0 && bracket == 0
}

private fun containsSnakeCaseIdentifier(text: String): Boolean {
    var braceDepth = 0
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (c == '\\') {
            i++
            while (i < text.length && text[i].isAsciiLetter()) i++
            continue
        }
        if (c == '{') {
            braceDepth++
            i++
            continue
        }
        if (c == '}') {
            if (braceDepth > 0) braceDepth--
            i++
            continue
        }
        if (c == '_' && braceDepth == 0) {
            var left = i
            while (left > 0 && text[left - 1].isAsciiLetter()) left--
            val leftLen = i - left
            val isLeftCmd = left > 0 && text[left - 1] == '\\'
            val leftWord = text.substring(left, i).lowercase()
            if (leftLen >= 2 && !isLeftCmd &&
                leftWord !in setOf("lim", "limsup", "liminf", "sup", "inf", "max", "min", "log")
            ) return true

            if (i + 1 < text.length && text[i + 1] != '{') {
                var right = i + 1
                while (right < text.length && (text[right].isAsciiLetter() || text[right].isDigit())) right++
                if (right - (i + 1) >= 2) return true
            }
        }
        i++
    }
    return false
}

private fun isDifferentialToken(word: String): Boolean =
    word.length == 2 && word[0] == 'd' && word[1].toString() in DIFFERENTIAL_VARS

private fun isInlineMathOperatorChar(c: Char): Boolean =
    c == '=' || c == '<' || c == '>' || c == '+' || c == '-' || c == '−' ||
        c == '/' || c == '·' || c == '⋅' || c == '×' || c == '÷' || c == '±' || c == '∓' ||
        c in UNICODE_RELATIONS || c == '∪' || c == '∩'

private fun isCjkOrProseChar(c: Char): Boolean = when (Character.UnicodeScript.of(c.code)) {
    Character.UnicodeScript.HAN,
    Character.UnicodeScript.HIRAGANA,
    Character.UnicodeScript.KATAKANA,
    Character.UnicodeScript.HANGUL,
    -> true
    else -> false
}

private fun scanAsciiLetters(s: String, start: Int, limit: Int): Int {
    var i = start
    while (i < limit && s[i].isAsciiLetter()) i++
    return i
}

private fun Char.isAsciiLetter(): Boolean = this in 'a'..'z' || this in 'A'..'Z'

internal fun appendTextSegment(out: MutableList<ContentSegment>, text: String) {
    if (text.isEmpty()) return
    val last = out.lastOrNull()
    if (last is ContentSegment.Text) {
        out[out.lastIndex] = ContentSegment.Text(last.text + text)
    } else {
        out += ContentSegment.Text(text)
    }
}
