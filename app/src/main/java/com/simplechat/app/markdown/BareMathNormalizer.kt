package com.simplechat.app.markdown

/**
 * Normalizes Unicode/hybrid TeX inside extracted formulas and recovers unambiguous
 * undelimited ("bare") math expressions before CommonMark parses `_` as italics.
 *
 * All bare-math scanning reports exact [IntRange] offsets in the original [content]
 * string so [mathSourceRanges] remains aligned for citation protection.
 */

private val TEXT_MODE_COMMANDS = setOf(
    "text", "textrm", "textbf", "textit", "textsf", "texttt", "mbox", "hbox",
)

private val FUNCTION_FORMAT_SKIP_COMMANDS = TEXT_MODE_COMMANDS + setOf(
    "mathrm", "mathbf", "mathit", "mathsf", "mathtt", "operatorname",
)

private val INTEGRAL_COMMANDS = setOf("\\int", "\\iint", "\\iiint", "\\oint")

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

private fun findMatchingParen(s: String, openIdx: Int): Int =
    findMatchingDelim(s, openIdx, '(', ')')
