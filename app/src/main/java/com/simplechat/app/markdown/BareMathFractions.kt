package com.simplechat.app.markdown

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
