package com.simplechat.app.memory

/**
 * Imports and warehouse promotions can leave two versions of a topic with different IDs.
 * An explicit correction supersedes an old value for automatic recall only. Tool reads still
 * expose both records, including their IDs and dates, to support inspection and undo.
 */
internal class MemoryRevisions(entries: List<MemoryEntry>) {
    private val latest = entries.asSequence().filter {
        !it.isAdventureMemory && it.topic.isNotBlank() && it.updatedAt > 0L &&
            (CompanionSignals.isCorrection(it.evidence) || CompanionSignals.isCorrection(it.content) ||
                replacement.containsMatchIn(it.evidence))
    }.groupBy { MemoryRules.key(it.topic) }.mapValues { (_, group) -> group.maxOf { it.updatedAt } }

    fun historical(entry: MemoryEntry): Boolean {
        if (latest.isEmpty() || entry.isAdventureMemory || entry.topic.isBlank() || entry.updatedAt <= 0) return false
        val replacedAt = latest[MemoryRules.key(entry.topic)] ?: return false
        return entry.updatedAt < replacedAt
    }

    fun current(entries: List<MemoryEntry>): List<MemoryEntry> {
        if (latest.isEmpty()) return entries
        return entries.filter { it.pinned || MemoryReminderTime.isPendingReminder(it) || !historical(it) }
    }

    private companion object {
        val replacement = Regex("""(?:以后改|以后请?叫我|搬到|搬去|现在住|现在改用|换成|from now on|moved to)""", RegexOption.IGNORE_CASE)
    }
}
