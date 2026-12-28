package com.simplechat.app.markdown

/**
 * Greedily scans a contiguous math-token run starting at [start] up to [limit].
 * Returns the end index (exclusive), or [start] if no math atom starts at [start].
 */
internal fun tryScanInlineMathRun(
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

internal fun isMathBracketInterior(inside: String): Boolean {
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

private fun scanAsciiLetters(s: String, start: Int, limit: Int): Int {
    var i = start
    while (i < limit && s[i].isAsciiLetter()) i++
    return i
}
