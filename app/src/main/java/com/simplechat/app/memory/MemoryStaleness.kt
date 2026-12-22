package com.simplechat.app.memory

/**
 * 记忆时效自洁规则（纯函数，有单测）。
 *
 * 针对 `goal`（周期超过半年左右的长期目标与大方向）类别：超过 [STALE_GOAL_DAYS] 天（90 天）未更新、
 * 且不存在未来提醒时刻的条目，标为「可能已过时」，由用户决定删除还是继续保留，
 * 定期协助复核长期目标是否仍在推进。
 */
internal object MemoryStaleness {

    const val STALE_GOAL_DAYS = 90
    const val DAY_MS = 24L * 60L * 60L * 1000L
    const val STALE_GOAL_MS = STALE_GOAL_DAYS * DAY_MS

    fun isStaleGoal(entry: MemoryEntry, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (entry.pinned) return false
        if (entry.category != "goal" || MemoryTiering.isProfile(entry.category, entry.topic, entry.content)) return false
        if (nowMs - entry.updatedAt < STALE_GOAL_MS) return false
        // 已排期到未来的主动提醒不算过时
        val remindAt = entry.remindAt
        if (remindAt != null && remindAt > nowMs) return false
        return true
    }

    fun staleGoals(entries: List<MemoryEntry>, nowMs: Long = System.currentTimeMillis()): List<MemoryEntry> =
        entries.filter { isStaleGoal(it, nowMs) }.sortedBy { it.updatedAt }

    fun staleDays(entry: MemoryEntry, nowMs: Long = System.currentTimeMillis()): Int =
        ((nowMs - entry.updatedAt).coerceAtLeast(0L) / DAY_MS).toInt()

    fun nextRefreshDelay(entries: List<MemoryEntry>, nowMs: Long): Long = entries.asSequence()
        .filter { it.category == "goal" && !it.pinned && !MemoryTiering.isProfile(it.category, it.topic, it.content) }
        .map { entry ->
            if (isStaleGoal(entry, nowMs)) {
                DAY_MS - (nowMs - entry.updatedAt) % DAY_MS
            } else {
                val eligibleAt = maxOf(entry.updatedAt.coerceAtMost(Long.MAX_VALUE - STALE_GOAL_MS) + STALE_GOAL_MS,
                    entry.remindAt ?: Long.MIN_VALUE)
                (eligibleAt - nowMs).coerceAtLeast(1L)
            }
        }.minOrNull() ?: Long.MAX_VALUE

    fun removeReviewed(state: MemoryState, reviewed: List<MemoryEntry>, nowMs: Long): Pair<MemoryState, Int> {
        val expected = reviewed.mapTo(HashSet()) { it.contentIdentity() }
        val remaining = state.entries.filterNot { !it.pinned && it.contentIdentity() in expected && isStaleGoal(it, nowMs) }
        val remainingIds = remaining.mapTo(HashSet()) { it.id }
        val archived = state.entries.filterNot { it.id in remainingIds }
        return state.copy(entries = remaining, archivedGoals = (state.archivedGoals + archived).distinctBy { it.id }) to archived.size
    }

    fun keepReviewed(state: MemoryState, reviewed: MemoryEntry, nowMs: Long): Pair<MemoryState, Boolean> {
        val targetIdentity = reviewed.contentIdentity()
        val live = state.entries.firstOrNull { it.contentIdentity() == targetIdentity } ?: return state to false
        if (!isStaleGoal(live, nowMs)) return state to false
        return state.copy(entries = state.entries.map {
            if (it.id == live.id) it.copy(updatedAt = nowMs) else it
        }) to true
    }
}
