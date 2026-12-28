package com.simplechat.app.markdown

internal val UNICODE_SUBSCRIPTS: Map<Char, Char> = mapOf(
    '₀' to '0', '₁' to '1', '₂' to '2', '₃' to '3', '₄' to '4',
    '₅' to '5', '₆' to '6', '₇' to '7', '₈' to '8', '₉' to '9',
    '₊' to '+', '₋' to '-', '₌' to '=', '₍' to '(', '₎' to ')',
    'ₐ' to 'a', 'ₑ' to 'e', 'ₕ' to 'h', 'ᵢ' to 'i', 'ⱼ' to 'j',
    'ₖ' to 'k', 'ₗ' to 'l', 'ₘ' to 'm', 'ₙ' to 'n', 'ₒ' to 'o',
    'ₚ' to 'p', 'ᵣ' to 'r', 'ₛ' to 's', 'ₜ' to 't', 'ᵤ' to 'u',
    'ᵥ' to 'v', 'ₓ' to 'x',
)

internal val UNICODE_SUPERSCRIPTS: Map<Char, Char> = mapOf(
    '⁰' to '0', '¹' to '1', '²' to '2', '³' to '3', '⁴' to '4',
    '⁵' to '5', '⁶' to '6', '⁷' to '7', '⁸' to '8', '⁹' to '9',
    '⁺' to '+', '⁻' to '-', '⁼' to '=', '⁽' to '(', '⁾' to ')',
    'ⁱ' to 'i', 'ⁿ' to 'n',
)

internal val UNICODE_GREEK_TO_TEX: Map<Char, String> = mapOf(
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

internal val UNICODE_SYMBOL_TO_TEX: Map<Char, String> = mapOf(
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

internal val MATH_FUNCTIONS = setOf(
    "arcsin", "arccos", "arctan", "limsup", "liminf",
    "sinh", "cosh", "tanh", "coth",
    "sin", "cos", "tan", "cot", "sec", "csc",
    "ln", "log", "exp", "sup", "inf", "lim", "max", "min",
    "det", "dim", "ker", "deg", "gcd", "sgn", "arg", "mod",
)

internal val BARE_TEX_COMMANDS = setOf(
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

internal val PROSE_STOP_WORDS = setOf(
    "a", "an", "as", "at", "be", "by", "do", "go", "he", "hi", "if", "in", "is", "it",
    "me", "my", "no", "of", "ok", "on", "or", "so", "to", "up", "us", "we",
    "all", "and", "any", "are", "but", "can", "day", "end", "etc", "for", "get", "had",
    "has", "her", "his", "how", "let", "may", "new", "not", "now", "off", "old", "one",
    "our", "out", "put", "run", "say", "see", "set", "she", "the", "too", "try", "two",
    "use", "via", "was", "way", "who", "why", "yes", "yet", "you",
    "true", "false", "null", "void", "http", "https", "www", "usd", "cny", "eur",
)

internal val DIFFERENTIAL_VARS = setOf("x", "y", "z", "t", "u", "v", "r", "s", "w")

internal val UNICODE_RELATIONS = setOf('≤', '⩽', '≥', '⩾', '≠', '≈', '⇒', '⇔', '→', '↦', '∈', '∉', '⊂', '⊆', '∀', '∃')
internal val BIG_OP_CHARS = setOf('∑', '∏', '∫', '∬', '∭', '∮')

internal fun findMatchingDelim(s: String, openIdx: Int, openCh: Char, closeCh: Char): Int {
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

internal fun isDifferentialToken(word: String): Boolean =
    word.length == 2 && word[0] == 'd' && word[1].toString() in DIFFERENTIAL_VARS

internal fun isInlineMathOperatorChar(c: Char): Boolean =
    c == '=' || c == '<' || c == '>' || c == '+' || c == '-' || c == '−' ||
        c == '/' || c == '·' || c == '⋅' || c == '×' || c == '÷' || c == '±' || c == '∓' ||
        c in UNICODE_RELATIONS || c == '∪' || c == '∩'

internal fun isCjkOrProseChar(c: Char): Boolean = when (Character.UnicodeScript.of(c.code)) {
    Character.UnicodeScript.HAN,
    Character.UnicodeScript.HIRAGANA,
    Character.UnicodeScript.KATAKANA,
    Character.UnicodeScript.HANGUL,
    -> true
    else -> false
}

internal fun Char.isAsciiLetter(): Boolean = this in 'a'..'z' || this in 'A'..'Z'
