package com.simplechat.app.zine

import java.text.BreakIterator
import java.util.Locale
import kotlin.math.abs

private val NO_LINE_START = setOf(
    "，", "。", "、", "！", "？", "：", "；", "）", "》", "】", "」", "』", "”", "’",
    ",", ".", "!", "?", ":", ";", ")", "]", "}", "…", "—", "·",
)
private val NO_LINE_END = setOf("（", "《", "【", "「", "『", "“", "‘", "(", "[", "{")

internal fun splitGraphemes(text: String): List<String> {
    if (text.isEmpty()) return emptyList()
    val raw = mutableListOf<String>()
    val iterator = BreakIterator.getCharacterInstance(Locale.ROOT)
    iterator.setText(text)
    var start = iterator.first()
    var end = iterator.next()
    while (end != BreakIterator.DONE) {
        raw += text.substring(start, end)
        start = end
        end = iterator.next()
    }
    val merged = ArrayList<String>(raw.size)
    for (seg in raw) {
        if (merged.isNotEmpty() && shouldJoinGrapheme(merged.last(), seg)) {
            merged[merged.lastIndex] = merged.last() + seg
        } else {
            merged += seg
        }
    }
    return merged
}

private fun shouldJoinGrapheme(previous: String, next: String): Boolean {
    if (previous.endsWith('\u200D')) return true
    val firstCp = next.codePointAt(0)
    if (firstCp == 0x200D || firstCp == 0xFE0E || firstCp == 0xFE0F || firstCp == 0x20E3) return true
    if (firstCp in 0x1F3FB..0x1F3FF || firstCp in 0xE0020..0xE007F) return true
    if (firstCp in 0x1F1E6..0x1F1FF && isLoneRegionalIndicator(previous)) return true
    return false
}

private fun isLoneRegionalIndicator(segment: String): Boolean {
    val count = segment.codePointCount(0, segment.length)
    return count == 1 && segment.codePointAt(0) in 0x1F1E6..0x1F1FF
}

private fun graphemeWeight(grapheme: String): Float {
    if (grapheme == " ") return 0.35f
    val cp = grapheme.codePointAt(0)
    return if (cp <= 0x00FF) 0.55f else 1.0f
}

private fun isLatinWordChar(grapheme: String): Boolean {
    if (grapheme.length != 1) return false
    val c = grapheme[0]
    return c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '\'' || c == '-'
}

internal fun layoutHeadlineLines(rawTitle: String, maxGraphemes: Int = 28): List<String> {
    val clean = rawTitle.replace(Regex("\\s+"), " ").trim()
    if (clean.isEmpty()) return emptyList()
    val limit = maxGraphemes.coerceAtLeast(1)
    val rawGraphemes = splitGraphemes(clean)
    val graphemes = if (rawGraphemes.size > limit) {
        if (limit == 1) listOf("…") else rawGraphemes.take(limit - 1).dropLastWhile { it == " " } + "…"
    } else {
        rawGraphemes
    }
    val prefix = FloatArray(graphemes.size + 1)
    for (i in graphemes.indices) {
        prefix[i + 1] = prefix[i] + graphemeWeight(graphemes[i])
    }
    val totalWeight = prefix[graphemes.size]
    if (totalWeight <= 10.0f || graphemes.size <= 1) {
        return listOf(graphemes.joinToString(""))
    }

    val half = totalWeight / 2f
    var bestIndex = -1
    var bestScore = Float.MAX_VALUE
    for (k in 1 until graphemes.size) {
        val leftEnd = if (graphemes[k - 1] == " ") k - 1 else k
        val rightStart = if (graphemes[k] == " ") k + 1 else k
        if (leftEnd <= 0 || rightStart >= graphemes.size) continue

        val leftWeight = prefix[leftEnd]
        val rightWeight = totalWeight - prefix[rightStart]
        var score = abs(leftWeight - rightWeight) * 0.5f + abs(leftWeight - half) * 0.25f

        val atSpace = graphemes[k] == " " || graphemes[k - 1] == " "
        if (atSpace) {
            score -= 1.0f
        } else if (isLatinWordChar(graphemes[k - 1]) && isLatinWordChar(graphemes[k])) {
            score += 6.0f
        }
        if (graphemes[rightStart] in NO_LINE_START) score += 5.0f
        if (graphemes[leftEnd - 1] in NO_LINE_END) score += 4.0f
        if (leftWeight < 1.5f || rightWeight < 1.5f) score += 3.0f

        if (score < bestScore) {
            bestScore = score
            bestIndex = k
        }
    }
    if (bestIndex < 0) return listOf(graphemes.joinToString(""))
    val line1 = graphemes.subList(0, bestIndex).joinToString("").trimEnd()
    val line2 = graphemes.subList(bestIndex, graphemes.size).joinToString("").trimStart()
    return when {
        line1.isEmpty() -> listOf(line2)
        line2.isEmpty() -> listOf(line1)
        else -> listOf(line1, line2)
    }
}
