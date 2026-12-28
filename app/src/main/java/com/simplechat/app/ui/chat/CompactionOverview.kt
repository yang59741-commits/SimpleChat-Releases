package com.simplechat.app.ui.chat

import com.simplechat.app.data.TokenEstimate
import com.simplechat.app.db.CompactionEntity
import com.simplechat.app.db.RecapSegment
import com.simplechat.app.db.RecapSegments
import com.simplechat.app.net.TokenizerFamily

/** The model only writes a new section. The overview is rebuilt locally from its source sections. */
internal object CompactionOverview {
    /** Leave room for coherent, separately addressable episodes even on very large models. */
    const val SECTION_CHARS = 48_000
    private val sentenceBreak = Regex("""(?<=[。！？!?])|(?<=\.)\s+|\n+""")
    private val important = Regex(
        """约定|答应|承诺|称呼|边界|禁止|不要|未完成|未解决|待确认|更正|改为|不再|第一次|纪念|""" +
            """\b(?:agreed|promise[d]?|boundary|never|don't|pending|instead|first time|anniversary)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val corrected = Regex("""更正|取消|改为|改成|不再|已完成|作废|instead|no longer|cancelled|resolved""", RegexOption.IGNORE_CASE)
    private const val MAX_UNITS = 480
    private data class UnitText(val index: Int, val text: String, val score: Int)

    fun initial(previous: CompactionEntity?, path: List<String>): List<RecapSegment> {
        if (previous == null || previous.summary.isBlank() || path.isEmpty()) return emptyList()
        val end = path.indexOf(previous.throughMessageId)
        if (end < 0) return emptyList()
        if (onPath(previous, path)) return previous.segments
        // V18, typed edits and older imports have no section data. Keep their exact recap.
        return listOf(RecapSegment(path.first(), previous.throughMessageId, previous.summary))
    }

    fun onPath(record: CompactionEntity, path: List<String>): Boolean {
        if (record.summary.isBlank() || record.segments.isEmpty() ||
            record.segments.last().endId != record.throughMessageId ||
            record.scopeMessageId?.let { it !in path } == true
        ) return false
        val positions = path.withIndex().associate { it.value to it.index }
        var last = -1
        for (piece in record.segments) {
            val left = positions[piece.startId] ?: return false
            val right = positions[piece.endId] ?: return false
            if (left <= last || right < left || piece.text.isBlank()) return false
            last = right
        }
        return true
    }

    /** Fold the oldest neighboring sections only when the persisted index itself is full. */
    fun append(old: List<RecapSegment>, piece: RecapSegment, family: TokenizerFamily): List<RecapSegment> {
        val pages = (old + piece).toMutableList()
        while (pages.size > 1 && (pages.size > RecapSegments.MAX_PARTS ||
                RecapSegments.validated(pages, piece.endId, piece.text).isEmpty())) {
            val oldest = pages.take(minOf(4, pages.size - 1).coerceAtLeast(2))
            val merged = summarize(oldest.map { it.text }, 800, family)
            pages.subList(0, oldest.size).clear()
            pages.add(0, RecapSegment(oldest.first().startId, oldest.last().endId, merged))
        }
        return RecapSegments.validated(pages, piece.endId, piece.text)
    }

    fun render(pages: List<RecapSegment>, mode: CompactionPromptMode, family: TokenizerFamily): String {
        if (pages.size == 1) return pages.first().text
        val target = if (mode == CompactionPromptMode.LITERARY) 2_000 else 1_200
        return summarize(pages.map { it.text }, target, family)
    }

    /** Prefer whole clauses. Never synthesize a claim by concatenating two unrelated fragments. */
    fun summarize(parts: List<String>, limit: Int, family: TokenizerFamily): String {
        val full = parts.joinToString("\n")
        if (TokenEstimate.of(full, family) <= limit) return full
        val units = mutableListOf<UnitText>()
        for ((section, part) in parts.withIndex()) {
            val recent = section == parts.lastIndex
            val age = (parts.lastIndex - section).coerceAtMost(12)
            for (sentence in sentenceBreak.splitToSequence(part)) {
                val text = sentence.trim()
                if (text.isBlank()) continue
                val weight = when {
                    corrected.containsMatchIn(text) -> 60
                    important.containsMatchIn(text) -> 40
                    else -> 0
                }
                units += UnitText(units.size, text, weight + (if (recent) 30 else 0) - age)
            }
        }
        var remaining = limit
        val chosen = mutableListOf<UnitText>()
        val seen = mutableSetOf<String>()
        val tail = units.lastIndex
        for (unit in units.sortedWith(compareByDescending<UnitText> {
            it.score + if (it.index == tail) 90 else 0
        }.thenByDescending { it.index })) {
            if (!seen.add(unit.text)) continue
            val cost = TokenEstimate.of(unit.text, family) + 1
            if (cost <= remaining) {
                chosen += unit
                remaining -= cost
            }
            if (remaining <= 1 || chosen.size >= MAX_UNITS) break
        }
        if (chosen.isNotEmpty()) return chosen.sortedBy { it.index }.joinToString("\n") { it.text }
        // Unpunctuated imported text may be larger than the entire overview. Its source stays indexed.
        return excerptToBudget(parts.last(), limit, family)
    }

    private fun excerptToBudget(text: String, limit: Int, family: TokenizerFamily): String {
        var lo = 0
        var hi = text.length
        while (lo < hi) {
            val mid = lo + (hi - lo + 1) / 2
            if (TokenEstimate.of(text.take(mid) + "…", family) <= limit) lo = mid else hi = mid - 1
        }
        return text.take(lo).trimEnd { it.isHighSurrogate() } + "…"
    }
}
