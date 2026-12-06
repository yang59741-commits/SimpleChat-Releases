package com.simplechat.app.ui.markdown

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.hrm.latex.parser.tokenizer.LatexToken
import com.hrm.latex.parser.tokenizer.LatexTokenizer

private fun LatexToken.isAnswerBox() = this is LatexToken.Command && (name == "boxed" || name == "fbox")

private fun answerBoxes(tex: String): List<LatexToken> {
    if ("\\boxed" !in tex && "\\fbox" !in tex) return emptyList()
    return LatexTokenizer(tex).tokenize().filter { it.isAnswerBox() }
}

internal fun isAnswerFormula(tex: String): Boolean = answerBoxes(tex).isNotEmpty()

internal fun emphasizeBoxedResults(tex: String, accent: Color): String {
    val commands = answerBoxes(tex)
    if (commands.isEmpty()) return tex
    val rgb = (accent.toArgb() and 0xffffff).toString(16).padStart(6, '0')
    return buildString {
        var start = 0
        for (command in commands) {
            append(tex, start, command.range.start)
            append("\\textcolor{#").append(rgb).append('}')
            start = command.range.end
        }
        append(tex, start, tex.length)
    }
}

private val delimiterCommands = setOf(
    "left", "middle", "right", "big", "Big", "bigg", "Bigg",
    "bigl", "bigr", "Bigl", "Bigr", "biggl", "biggr", "Biggl", "Biggr",
    "bigm", "Bigm", "biggm", "Biggm",
)

/** The caller has already identified an answer. Only peel structural endings of that answer. */
internal fun withoutAnswerTexPeriod(tex: String): String {
    if ('.' !in tex && '。' !in tex) return tex
    val tokens = LatexTokenizer(tex).tokenize().filterNot {
        it is LatexToken.EOF || it is LatexToken.Whitespace || it is LatexToken.NewLine
    }
    var end = tokens.lastIndex
    var insideAnswerBox = false
    var result: StringBuilder? = null
    while (end >= 0) {
        when (val token = tokens[end]) {
            is LatexToken.EndEnvironment -> Unit
            is LatexToken.RightBrace -> {
                var open = end
                var depth = 1
                while (depth > 0 && --open >= 0) {
                    when (tokens[open]) {
                        is LatexToken.LeftBrace -> depth--
                        is LatexToken.RightBrace -> depth++
                        else -> Unit
                    }
                }
                val owner = tokens.getOrNull(open - 1) as? LatexToken.Command ?: break
                if (owner.isAnswerBox()) insideAnswerBox = true
                else if (!insideAnswerBox || owner.name != "text") break
            }
            is LatexToken.Text -> {
                val at = token.range.end - 1
                val mark = tex.getOrNull(at)
                if (token.literal || (mark != '.' && mark != '。')) break
                if (tex.getOrNull(at - 1) in listOf('.', '。', '…')) break
                val previous = tokens.getOrNull(end - 1)
                if (at == token.range.start) {
                    if (previous == null || previous is LatexToken.LeftBrace || previous is LatexToken.BeginEnvironment) break
                    if (mark == '.' && previous is LatexToken.Command && previous.name in delimiterCommands) break
                }
                if (result == null) result = StringBuilder(tex)
                result.deleteCharAt(at)
                // A period after a closing brace may duplicate the one inside the box.
                if (at != token.range.start || previous !is LatexToken.RightBrace) break
            }
            else -> break
        }
        end--
    }
    return result?.toString() ?: tex
}
