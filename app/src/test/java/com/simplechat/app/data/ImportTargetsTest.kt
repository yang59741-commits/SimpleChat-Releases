package com.simplechat.app.data

import com.simplechat.app.db.LinkedConversationRow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ImportTargetsTest {
    @Test fun failedBatchReturnsOnlyItsOwnReservationsForRetry() = runBlocking {
        val targets = ImportTargets(
            candidates = listOf("oldest", "next", "last").map { LinkedConversationRow(it, "shared", 0) },
            titles = listOf("local"),
        )
        targets.batch {
            targets.reserveReplacement("oldest")
            targets.reserveTitle("committed")
        }
        val failure = runCatching {
            targets.batch {
                assertEquals("last", targets.otherWithTitle("shared", exceptId = "next"))
                targets.reserveReplacement("next")
                targets.reserveTitle("rolled back")
                error("Simulated database rollback")
            }
        }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertFalse(targets.canReplace("oldest"))
        assertEquals("next", targets.otherWithTitle("shared", exceptId = "incoming"))
        assertEquals(setOf("local", "committed"), targets.takenTitles)
    }
}
