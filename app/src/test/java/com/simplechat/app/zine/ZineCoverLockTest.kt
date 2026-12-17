package com.simplechat.app.zine

import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ZineCoverLockTest {
    @get:Rule val temporary = TemporaryFolder()
    private val now = System.currentTimeMillis()
    private val hour = TimeUnit.HOURS.toMillis(1)
    private val id = "2026-W49"

    private fun issue(createdAt: Long, cover: String) = ZineIssue(
        id = id, vol = 1, monthGroup = "", weekStartIso = "2026-11-30", weekEndIso = "2026-12-06",
        dateRange = "", postmarkPlace = "", postmarkDate = "", title = "Original", epigraph = "",
        createdAt = createdAt, coverFile = cover,
    )

    private fun ZineStore.cover(number: Int) = dir.resolve("cover-$id-$number.jpg").apply {
        dir.mkdirs()
        writeText("image $number")
    }

    @Test fun legacyIssueLocksAtExactly48HoursFromItsRecordedPublication() {
        val legacy = Json.decodeFromString<ZineIssue>(
            """{"id":"$id","vol":1,"monthGroup":"","weekStartIso":"2026-11-30","weekEndIso":"2026-12-06",
                "dateRange":"","postmarkPlace":"","postmarkDate":"","title":"","epigraph":"","createdAt":$now}""",
        )
        assertFalse(legacy.isCoverLocked(now + 48 * hour - 1))
        assertTrue(legacy.lockedFields.isEmpty())
        assertFalse(legacy.coverLockedByUser)
        assertTrue(legacy.isCoverLocked(now + 48 * hour))
    }

    @Test fun manualLockRejectsLateRedrawAndRebindingUntilUnlockedWithoutExtendingFinalization() {
        val folder = temporary.newFolder()
        val store = ZineStore(folder)
        val original = store.cover(1)
        val first = now - hour
        store.saveIssue(issue(first, original.name).copy(coverCaption = "My caption"))
        store.setIssueLocks(id, emptySet(), cover = true)
        val reopened = ZineStore(folder)
        assertTrue(reopened.read().issues.single().isCoverLocked(now))
        val late = reopened.cover(2)
        assertFalse(reopened.updateIssueCover(id, late.name))
        assertFalse(late.exists())
        val generated = reopened.cover(3)
        val rebound = reopened.saveIssue(issue(now, generated.name))
        assertEquals(original.name, rebound.coverFile)
        assertEquals("My caption", rebound.coverCaption)
        assertFalse(generated.exists())
        reopened.setIssueLocks(id, emptySet(), cover = false)
        val unlocked = reopened.read().issues.single()
        assertFalse(unlocked.isCoverLocked(now))
        assertTrue(unlocked.isCoverLocked(first + 48 * hour))
        assertTrue(reopened.updateIssueCover(id, reopened.cover(4).name))
    }

    @Test fun earlyRedrawAndRebindingDoNotExtendTheDeadline() {
        val folder = temporary.newFolder()
        val store = ZineStore(folder)
        val original = store.cover(1)
        val redraw = store.cover(2)
        val first = now - hour
        store.saveIssue(issue(first, original.name))
        assertTrue(store.updateIssueCover(id, redraw.name))
        assertEquals(redraw.name, store.read().issues.single().coverFile)
        assertFalse(original.exists())
        store.saveIssue(issue(now, redraw.name))
        val rebound = ZineStore(folder).read().issues.single()
        assertFalse(rebound.isCoverLocked(first + 48 * hour - 1))
        assertTrue(rebound.isCoverLocked(first + 48 * hour))
    }

    @Test fun expiredRebindKeepsTheCoverAndDiscardsPendingGeneratedAndLateRedrawnFiles() {
        val folder = temporary.newFolder()
        val store = ZineStore(folder)
        val original = store.cover(1)
        val pending = store.cover(2)
        val generated = store.cover(3)
        val late = store.cover(4)
        store.restore(
            listOf(issue(now - 49 * hour, original.name).copy(coverCaption = "Finalized caption")), null,
            incomingPendingCovers = mapOf(id to pending.name),
        )
        store.saveIssue(issue(now, generated.name).copy(title = "Revised", coverCaption = "New caption"))
        val reopened = ZineStore(folder)
        val updated = reopened.read().issues.single()
        assertEquals("Revised", updated.title)
        assertEquals(original.name, updated.coverFile)
        assertEquals("Finalized caption", updated.coverCaption)
        assertTrue(updated.isCoverLocked(now))
        assertFalse(id in reopened.read().pendingCovers)
        assertFalse(pending.exists())
        assertFalse(generated.exists())
        assertFalse(reopened.updateIssueCover(id, late.name))
        assertFalse(late.exists())
        assertTrue(original.isFile)
        assertEquals(original.name, reopened.read().issues.single().coverFile)
    }
}
