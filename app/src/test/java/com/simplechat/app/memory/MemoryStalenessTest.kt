package com.simplechat.app.memory

import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryStalenessTest {

    private val nowMs = 1_800_000_000_000L

    private fun entry(
        id: String = "m1",
        category: String = "goal",
        ageMs: Long,
        remindAt: Long? = null,
    ) = MemoryEntry(
        id = id,
        content = "content-$id",
        updatedAt = nowMs - ageMs,
        category = category,
        remindAt = remindAt,
    )

    @Test
    fun `goal untouched for 90 or 120 days without future reminder is stale`() {
        assertEquals(90, MemoryStaleness.STALE_GOAL_DAYS)
        val exact90 = entry(id = "g90", ageMs = 90L * MemoryStaleness.DAY_MS)
        val aged120 = entry(id = "g120", ageMs = 120L * MemoryStaleness.DAY_MS)

        assertTrue(MemoryStaleness.isStaleGoal(exact90, nowMs))
        assertTrue(MemoryStaleness.isStaleGoal(aged120, nowMs))
    }

    @Test
    fun `goal untouched for less than 90 days is not stale`() {
        val aged30 = entry(id = "g30", ageMs = 30L * MemoryStaleness.DAY_MS)
        val aged60 = entry(id = "g60", ageMs = 60L * MemoryStaleness.DAY_MS)
        val aged89 = entry(id = "g89", ageMs = 89L * MemoryStaleness.DAY_MS)
        val justUnder90 = entry(id = "g89_999", ageMs = MemoryStaleness.STALE_GOAL_MS - 1L)

        assertFalse(MemoryStaleness.isStaleGoal(aged30, nowMs))
        assertFalse(MemoryStaleness.isStaleGoal(aged60, nowMs))
        assertFalse(MemoryStaleness.isStaleGoal(aged89, nowMs))
        assertFalse(MemoryStaleness.isStaleGoal(justUnder90, nowMs))
    }

    @Test
    fun `non goal categories untouched for 100 days are never stale`() {
        for (category in listOf("preference", "profile", "agreement", "")) {
            val aged100 = entry(
                id = "cat-$category",
                category = category,
                ageMs = 100L * MemoryStaleness.DAY_MS,
            )
            assertFalse("category '$category' should not be stale", MemoryStaleness.isStaleGoal(aged100, nowMs))
        }
    }

    @Test
    fun `goal reminder in future prevents staleness while past reminder does not`() {
        val futureReminder = entry(
            id = "future",
            ageMs = 120L * MemoryStaleness.DAY_MS,
            remindAt = nowMs + MemoryStaleness.DAY_MS,
        )
        val nearFutureReminder = entry(
            id = "near-future",
            ageMs = 120L * MemoryStaleness.DAY_MS,
            remindAt = nowMs + 1L,
        )
        val pastReminder = entry(
            id = "past",
            ageMs = 120L * MemoryStaleness.DAY_MS,
            remindAt = nowMs - 1L,
        )
        val olderPastReminder = entry(
            id = "older-past",
            ageMs = 120L * MemoryStaleness.DAY_MS,
            remindAt = nowMs - 7L * MemoryStaleness.DAY_MS,
        )

        assertFalse(MemoryStaleness.isStaleGoal(futureReminder, nowMs))
        assertFalse(MemoryStaleness.isStaleGoal(nearFutureReminder, nowMs))
        assertTrue(MemoryStaleness.isStaleGoal(pastReminder, nowMs))
        assertTrue(MemoryStaleness.isStaleGoal(olderPastReminder, nowMs))
    }

    @Test
    fun `staleGoals filters to stale goals and sorts oldest updatedAt first`() {
        val stale95 = entry(id = "stale-95", ageMs = 95L * MemoryStaleness.DAY_MS)
        val freshGoal = entry(id = "fresh-45", ageMs = 45L * MemoryStaleness.DAY_MS)
        val stale120 = entry(id = "stale-120", ageMs = 120L * MemoryStaleness.DAY_MS)
        val futureRemindedGoal = entry(
            id = "future-120",
            ageMs = 120L * MemoryStaleness.DAY_MS,
            remindAt = nowMs + MemoryStaleness.DAY_MS,
        )
        val oldPreference = entry(
            id = "pref-120",
            category = "preference",
            ageMs = 120L * MemoryStaleness.DAY_MS,
        )
        val stale90 = entry(id = "stale-90", ageMs = 90L * MemoryStaleness.DAY_MS)

        val result = MemoryStaleness.staleGoals(
            listOf(stale95, freshGoal, stale120, futureRemindedGoal, oldPreference, stale90),
            nowMs,
        )

        assertEquals(listOf("stale-120", "stale-95", "stale-90"), result.map { it.id })
    }

    @Test
    fun `staleDays computes whole days and clamps negative deltas to zero`() {
        val futureUpdated = MemoryEntry(
            id = "future-ts",
            content = "future",
            category = "goal",
            updatedAt = nowMs + 5L * MemoryStaleness.DAY_MS,
        )
        val slightlyFutureUpdated = MemoryEntry(
            id = "future-1ms",
            content = "future-1ms",
            category = "goal",
            updatedAt = nowMs + 1L,
        )
        val zeroDays = entry(id = "d0", ageMs = 0L)
        val thirtyDays = entry(id = "d30", ageMs = 30L * MemoryStaleness.DAY_MS)
        val fortyFiveAndHalf = entry(id = "d45_5", ageMs = 45L * MemoryStaleness.DAY_MS + MemoryStaleness.DAY_MS / 2)
        val ninetyDays = entry(id = "d90", ageMs = 90L * MemoryStaleness.DAY_MS)

        assertEquals(0, MemoryStaleness.staleDays(futureUpdated, nowMs))
        assertEquals(0, MemoryStaleness.staleDays(slightlyFutureUpdated, nowMs))
        assertEquals(0, MemoryStaleness.staleDays(zeroDays, nowMs))
        assertEquals(30, MemoryStaleness.staleDays(thirtyDays, nowMs))
        assertEquals(45, MemoryStaleness.staleDays(fortyFiveAndHalf, nowMs))
        assertEquals(90, MemoryStaleness.staleDays(ninetyDays, nowMs))
    }

    @Test fun reviewNeverDeletesChangedOrNewlyEligibleGoals() {
        val unchanged = entry("unchanged", ageMs = MemoryStaleness.STALE_GOAL_MS)
        val edited = unchanged.copy(id = "edited")
        val snoozed = unchanged.copy(id = "snoozed")
        val kept = unchanged.copy(id = "kept")
        val removed = unchanged.copy(id = "removed")
        val newGoal = unchanged.copy(id = "new")
        val remaining = listOf(
            edited.copy(content = "changed while reviewing"),
            snoozed.copy(remindAt = nowMs + MemoryStaleness.DAY_MS),
            kept.copy(updatedAt = nowMs), newGoal,
        )
        val state = MemoryState(entries = remaining + unchanged)
        val reviewed = listOf(unchanged, edited, snoozed, kept, removed)
        val (next, count) = MemoryStaleness.removeReviewed(state, reviewed, nowMs)
        assertEquals(1, count)
        assertEquals(remaining, next.entries)
        assertEquals(0, MemoryStaleness.removeReviewed(next, reviewed, nowMs).second)
    }

    @Test fun confirmingKeepsSourceAndReminderAndRejectsReplacedEntries() {
        val goal = entry(ageMs = MemoryStaleness.STALE_GOAL_MS, remindAt = nowMs - 20)
            .copy(pinned = false, sourceConversationId = "a", sourceMessageId = "b", evidence = "original evidence")
        val state = MemoryState(entries = listOf(goal))
        val (next, kept) = MemoryStaleness.keepReviewed(state, goal, nowMs)
        assertTrue(kept)
        assertEquals(listOf(goal.copy(updatedAt = nowMs)), next.entries)
        assertEquals(next to false, MemoryStaleness.keepReviewed(next, goal, nowMs))
        assertEquals(state to 0, MemoryStaleness.removeReviewed(state, listOf(goal), nowMs - 1))
    }

    @Test fun pinnedGoalsAreExemptFromStalenessAndRemoval() {
        val pinnedGoal = entry(id = "pinned-goal", ageMs = 90L * MemoryStaleness.DAY_MS).copy(pinned = true)
        val unpinnedGoal = entry(id = "stale-goal", ageMs = 90L * MemoryStaleness.DAY_MS).copy(pinned = false)

        assertFalse(MemoryStaleness.isStaleGoal(pinnedGoal, nowMs))
        assertEquals(listOf("stale-goal"), MemoryStaleness.staleGoals(listOf(pinnedGoal, unpinnedGoal), nowMs).map { it.id })
        assertEquals(Long.MAX_VALUE, MemoryStaleness.nextRefreshDelay(listOf(pinnedGoal), nowMs))

        val state = MemoryState(entries = listOf(pinnedGoal, unpinnedGoal))
        val (afterRemove, removedCount) = MemoryStaleness.removeReviewed(state, listOf(pinnedGoal, unpinnedGoal), nowMs)
        assertEquals(1, removedCount)
        assertEquals(listOf(pinnedGoal), afterRemove.entries)
        assertEquals(afterRemove to false, MemoryStaleness.keepReviewed(afterRemove, pinnedGoal, nowMs))
    }

    @Test fun refreshAtAgeThresholdFutureReminderAndNextBadgeDay() {
        val almost = entry(ageMs = MemoryStaleness.STALE_GOAL_MS - 11)
        val deferred = entry(ageMs = MemoryStaleness.STALE_GOAL_MS, remindAt = nowMs + 35)
        val old = entry(ageMs = 105L * MemoryStaleness.DAY_MS - 3)
        assertEquals(11L, MemoryStaleness.nextRefreshDelay(listOf(almost, deferred), nowMs))
        assertEquals(35L, MemoryStaleness.nextRefreshDelay(listOf(deferred), nowMs))
        assertEquals(3L, MemoryStaleness.nextRefreshDelay(listOf(old), nowMs))
    }

    @Test
    fun `memory context tags goals stale at 90 days and leaves 89-day goals untagged`() {
        val aged89 = entry(id = "g89", ageMs = 89L * MemoryStaleness.DAY_MS)
        val exact90 = entry(id = "g90", ageMs = 90L * MemoryStaleness.DAY_MS)

        val freshContext = MemorySelection.context(listOf(aged89), "", zone = ZoneOffset.UTC, nowMs = nowMs)
        val staleContext = MemorySelection.context(listOf(exact90), "", zone = ZoneOffset.UTC, nowMs = nowMs)

        assertFalse(freshContext.contains("天未更新"))
        assertTrue(staleContext.contains("[超过90天未更新]"))
        assertFalse(staleContext.contains("[超过30天未更新]"))
    }
}
