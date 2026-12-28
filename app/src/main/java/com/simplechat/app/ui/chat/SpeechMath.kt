package com.simplechat.app.ui.chat

import com.simplechat.app.R
import com.simplechat.app.data.Res
import com.simplechat.app.markdown.ContentSegment
import com.simplechat.app.markdown.splitMathForSpeech

private val LatexTextWrapper = Regex("""\\(?:text|mathrm|mathbf|mathit|operatorname)\s*\{([^{}]*)\}""")
private val LatexFrac = Regex("""\\(?:d?frac)\s*\{([^{}]+)\}\s*\{([^{}]+)\}""")
private val LatexSquareRoot = Regex("""\\sqrt\s*\{([A-Za-z0-9.]+)\}""")
private val LatexCommand = Regex("""\\[A-Za-z]+""")
private val DigitMultiplication = Regex("""(?<=\d)(?:\*|[ \t]+\*[ \t]+)(?=\d)""")

internal class SpeechWords(
    val codeNotice: String,
    val power: String,
    val subscript: String,
    val squared: String,
    val cubed: String,
    val formula: String,
    val greek: List<String>,
) {
    companion object {
        fun localized() = SpeechWords(
            Res.get(R.string.speech_code_notice), Res.get(R.string.speech_power), Res.get(R.string.speech_subscript),
            Res.get(R.string.speech_squared), Res.get(R.string.speech_cubed), Res.get(R.string.speech_formula),
            Res.get(R.string.speech_greek).split('|'),
        )
    }
}

private val GreekCommands = "alpha beta gamma delta epsilon zeta eta theta iota kappa lambda mu nu xi omicron pi rho sigma tau upsilon phi chi psi omega".split(' ')
private const val GreekGlyphs = "αβγδεζηθικλμνξοπρστυφχψω"
private val LatexIndex = Regex("""([_^])(?:\{([A-Za-z0-9+-]+)\}|([A-Za-z0-9]))""")
private val GreekOrPowerGlyph = Regex("[α-ωΑ-Ω²³₀-₉]")

private fun speakMathGlyphs(text: String, words: SpeechWords): String = GreekOrPowerGlyph.replace(text) {
    val ch = it.value.single()
    when {
        ch == '²' -> words.squared
        ch == '³' -> words.cubed
        ch in '₀'..'₉' -> words.subscript + (ch - '₀')
        else -> words.greek.getOrNull(GreekGlyphs.indexOf(ch.lowercaseChar())) ?: it.value
    }
}

internal fun verbalizeBasicMath(input: String, cjk: Boolean, words: SpeechWords? = null): String {
    val segments = splitMathForSpeech(input)
    val assembled = buildString(input.length) {
        for (segment in segments) {
            when (segment) {
                is ContentSegment.Text -> append(verbalizePlainMathSymbols(words?.let { speakMathGlyphs(segment.text, it) } ?: segment.text, cjk))
                is ContentSegment.Formula -> append(verbalizeLatex(segment.tex, cjk, words))
            }
        }
    }
    return assembled
}

private fun verbalizeLatex(tex: String, cjk: Boolean, words: SpeechWords?): String {
    var s = LatexTextWrapper.replace(tex) { it.groupValues[1] }
    s = LatexFrac.replace(s) { match ->
        val num = match.groupValues[1].trim()
        val den = match.groupValues[2].trim()
        if (cjk) "${den}分之${num}" else "$num over $den"
    }
    s = LatexSquareRoot.replace(s) {
        val value = it.groupValues[1]
        if (cjk) "${value}的平方根" else "the square root of $value"
    }
    if (words != null) {
        s = LatexIndex.replace(s) {
            val arg = it.groupValues[2].ifEmpty { it.groupValues[3] }
            when {
                it.groupValues[1] == "_" -> words.subscript + arg
                arg == "2" -> words.squared
                arg == "3" -> words.cubed
                else -> words.power + arg
            }
        }
        s = speakMathGlyphs(s, words)
    }
    s = LatexCommand.replace(s) { match ->
        when (match.value) {
            "\\times", "\\cdot" -> "×"
            "\\div" -> "÷"
            "\\approx" -> "≈"
            "\\le", "\\leq" -> "≤"
            "\\ge", "\\geq" -> "≥"
            "\\pm" -> "±"
            else -> words?.greek?.getOrNull(GreekCommands.indexOf(match.value.drop(1).lowercase())) ?: match.value
        }
    }.replace(Regex("""\\[,;:! ]"""), " ")
    if (s.any { it in "\\{}^_&#" }) {
        return words?.formula ?: if (cjk) "公式见表格" else "see the formula in the table"
    }
    return verbalizePlainMathSymbols(s, cjk)
}

private fun verbalizePlainMathSymbols(text: String, cjk: Boolean): String = text
    .replace(DigitMultiplication, "×")
    .replace("×", if (cjk) "乘以" else " times ")
    .replace("÷", if (cjk) "除以" else " divided by ")
    .replace("≈", if (cjk) "约等于" else " about ")
    .replace("≤", if (cjk) "小于等于" else " less than or equal to ")
    .replace("≥", if (cjk) "大于等于" else " greater than or equal to ")
    .replace("±", if (cjk) "正负" else " plus or minus ")
