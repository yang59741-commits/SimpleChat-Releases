package com.simplechat.app.memory

import android.content.Context
import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class StaleGoalReviewStoreTest {
    @Test fun confirmAndDeleteUseCurrentRecordsAndRevokeOnlyAffectedReceipts() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val name = "test-stale-review-" + UUID.randomUUID()
        val context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(key: String, mode: Int) = app.getSharedPreferences(name, mode)
        }
        try {
            val store = MemoryStore(context)
            val oldTime = System.currentTimeMillis() - (MemoryStaleness.STALE_GOAL_DAYS + 10L) * MemoryStaleness.DAY_MS
            val goal = MemoryEntry("one", "First goal", oldTime, "chat", category = "goal", sourceMessageId = "source")
            val kept = goal.copy(id = "two", content = "Still active")
            val other = goal.copy(id = "three", content = "Unreviewed")
            val entries = listOf(goal, kept, other)
            store.restore { MemoryState(entries = entries) to Unit }
            store.restore { it.copy(undoOperations = entries.associate { entry -> entry.id to "receipt-" + entry.id }) to Unit }

            val snapshot = store.read().entries.take(2)
            val anotherWriter = MemoryStore(context)
            assertTrue(anotherWriter.keepStaleGoal(kept))
            assertEquals(1, store.deleteStaleGoals(snapshot))
            assertEquals(0, store.deleteStaleGoals(snapshot))
            assertFalse(store.keepStaleGoal(goal))

            val persisted = MemoryStore(context).read()
            assertEquals(listOf("two", "three"), persisted.entries.map { it.id })
            val renewed = persisted.entries.first()
            assertTrue(renewed.updatedAt > kept.updatedAt)
            assertEquals(kept.copy(updatedAt = renewed.updatedAt), renewed)
            assertEquals(mapOf("three" to "receipt-three"), persisted.undoOperations)
        } finally {
            app.deleteSharedPreferences(name)
        }
    }
}
