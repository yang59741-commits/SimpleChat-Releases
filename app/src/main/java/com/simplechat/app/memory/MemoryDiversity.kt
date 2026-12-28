package com.simplechat.app.memory

/**
 * A bounded maximal marginal relevance pass for overflowing prompts. Repeated descriptions
 * may move later; no entry is removed and the tool still exposes the full list.
 */
internal object MemoryDiversity {
    private const val LIMIT = 30
    private val qualified = Regex(
        """\d|不|没|仅|改|取消|禁止|拒绝|别再|未|更正|\b(?:not|no|never|except|instead|only|changed|cancelled)\b""",
        RegexOption.IGNORE_CASE,
    )

    fun rank(
        pinned: List<MemoryEntry>,
        matches: List<MemoryEntry>,
        scores: Map<MemoryEntry, Double>,
    ): List<MemoryEntry> {
        if (matches.size < 2) return matches
        val pool = matches.take(LIMIT)
        val terms = (pinned.take(LIMIT) + pool).associateWith { entry ->
            if (entry.isAdventureMemory || entry.category == "agreement" ||
                MemoryReminderTime.isPendingReminder(entry) || qualified.containsMatchIn(entry.content)
            ) emptySet() else MemorySelection.terms(entry.recallBody)
        }
        val best = scores.getValue(matches.first())
        val pending = pool.toMutableList()
        val selected = ArrayList<MemoryEntry>(pool.size)
        val penalties = mutableMapOf<MemoryEntry, Double>()

        fun penalize(previous: MemoryEntry) {
            val seen = terms.getValue(previous)
            if (seen.size < 8) return
            for (entry in pending) {
                if (entry.category != previous.category) continue
                val words = terms.getValue(entry)
                // Reject impossible overlaps before counting shared terms.
                if (minOf(words.size, seen.size) * 5 < maxOf(words.size, seen.size) * 4) continue
                val common = words.count { it in seen }
                val similarity = common.toDouble() / (words.size + seen.size - common)
                if (similarity >= 0.80) {
                    penalties[entry] = maxOf(penalties[entry] ?: 0.0, best * 0.25 * similarity)
                }
            }
        }
        pinned.take(LIMIT).forEach(::penalize)
        while (pending.isNotEmpty()) {
            val next = pending.maxBy { scores.getValue(it) - (penalties[it] ?: 0.0) }
            pending.remove(next)
            selected += next
            penalize(next)
        }
        return selected + matches.drop(LIMIT)
    }
}
