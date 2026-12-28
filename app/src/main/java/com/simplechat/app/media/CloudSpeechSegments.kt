package com.simplechat.app.media

/**
 * 朗读分段：
 * - 单段上限统一为 300 字（[FIRST_SPEECH_PART_CHARS] 与 [MAX_SPEECH_PART_CHARS] 均为 300），
 *   300 字以内的回复或口语精简段落绝不二次切分，减少额外请求并配合预备播放器实现段间零停顿衔接；
 * - 句末标点后自动吸附连续句末符号与右引号/右括号（如 `？！」`、`。”`），绝不把孤立右引号劈到下一段；
 * - 英文句点 `.` 排除小数/版本号（如 `3.14`、`1.1.36`）与缩写，避免把数字拆碎；
 * - 自动跳过不含任何可读文字/字母/数字的纯标点残片，防止云端因空音频报错中断整篇朗读。
 */
internal fun speechParts(
    text: String,
    maxChars: Int = MAX_SPEECH_PART_CHARS,
    firstMaxChars: Int = FIRST_SPEECH_PART_CHARS,
): List<String> {
    val parts = mutableListOf<String>()
    var start = 0
    while (start < text.length) {
        while (start < text.length && text[start].isWhitespace()) start++
        if (start >= text.length) break

        val currentMax = if (parts.isEmpty() && text.length - start > maxChars) {
            minOf(maxChars, firstMaxChars)
        } else {
            maxChars
        }
        var end = minOf(start + currentMax, text.length)
        if (end < text.length) {
            val minIndex = start + (currentMax * 2) / 5
            end = findParagraphBreak(text, minIndex, end)
                ?: findSentenceBreak(text, minIndex, end)
                ?: findClauseBreak(text, minIndex, end)
                ?: safeHardCut(text, start, end)
        }
        val piece = text.substring(start, end).trim()
        if (hasSpeakableContent(piece)) {
            parts += piece
        }
        start = end
    }
    return parts
}

private val SentenceEndRepeats = charArrayOf('。', '！', '？', '!', '?', '.')
private val TrailingClosers = charArrayOf('”', '’', '」', '』', '》', '】', '）', ')', ']', '"', '\'')

private fun findParagraphBreak(text: String, minIndex: Int, limit: Int): Int? {
    for (i in (limit - 1) downTo minIndex) {
        if (text[i] == '\n') return i + 1
    }
    return null
}

internal fun findSentenceBreak(text: String, minIndex: Int, limit: Int): Int? {
    for (i in (limit - 1) downTo minIndex) {
        if (!isSentenceTerminator(text, i)) continue
        var cut = i + 1
        while (cut < text.length && text[cut] in SentenceEndRepeats) cut++
        while (cut < text.length && text[cut] in TrailingClosers) cut++
        if (cut <= limit) return cut
    }
    return null
}

private fun isSentenceTerminator(text: String, index: Int): Boolean = when (text[index]) {
    '。', '！', '？', '!', '?' -> true
    '.' -> {
        val prev = text.getOrNull(index - 1)
        val next = text.getOrNull(index + 1)
        val decimal = prev?.isDigit() == true && next?.isDigit() == true
        val identifier = next != null && (next in 'a'..'z' || next in 'A'..'Z' || next == '.')
        !decimal && !identifier
    }
    else -> false
}

private fun findClauseBreak(text: String, minIndex: Int, limit: Int): Int? {
    for (i in (limit - 1) downTo minIndex) {
        val ch = text[i]
        if (ch !in charArrayOf('；', ';', '，', ',', '、', ' ')) continue
        if (ch == ',' && text.getOrNull(i - 1)?.isDigit() == true && text.getOrNull(i + 1)?.isDigit() == true) continue
        var cut = i + 1
        if (ch != ' ') {
            while (cut < text.length && text[cut] in TrailingClosers) cut++
        }
        if (cut <= limit) return cut
    }
    return null
}

private fun safeHardCut(text: String, start: Int, limit: Int): Int {
    var cut = minOf(limit, text.length)
    while (cut < text.length && cut > start + 1 && (text[cut] in TrailingClosers || text[cut] in SentenceEndRepeats)) {
        cut--
    }
    if (cut > start + 1 && text[cut - 1].isHighSurrogate()) cut--
    // 若剩余尾部只剩无文字的右引号/标点（如全段无标点长句末尾接 `。”`），回退两字让尾部带可读字词一起合成。
    if (cut < text.length && !hasSpeakableContent(text.substring(cut))) {
        var back = cut
        var movedChars = 0
        while (back > start + 2 && movedChars < 2) {
            back--
            if (text[back].isLowSurrogate() && back > start + 2) back--
            if (Character.isLetterOrDigit(text.codePointAt(back))) movedChars++
        }
        if (movedChars > 0) cut = back
    }
    val minAdvance = if (text[start].isHighSurrogate() && start + 2 <= text.length) start + 2 else start + 1
    return maxOf(minAdvance, cut)
}

internal fun hasSpeakableContent(text: String): Boolean {
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        if (Character.isLetterOrDigit(cp)) return true
        i += Character.charCount(cp)
    }
    return false
}

internal const val FIRST_SPEECH_PART_CHARS = 300
internal const val MAX_SPEECH_PART_CHARS = 300
