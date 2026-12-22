package com.simplechat.app.zine

import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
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

    @Test fun legacyIssueFinalizesAtExactly24HoursFromItsRecordedPublication() {
        val legacy = Json.decodeFromString<ZineIssue>(
            """{"id":"$id","vol":1,"monthGroup":"","weekStartIso":"2026-11-30","weekEndIso":"2026-12-06",
                "dateRange":"","postmarkPlace":"","postmarkDate":"","title":"","epigraph":"","createdAt":$now}""",
        )
        assertFalse(legacy.isFinalized(now + 24 * hour - 1))
        assertFalse(legacy.isCoverLocked(now + 24 * hour - 1))
        assertTrue(legacy.lockedFields.isEmpty())
        assertFalse(legacy.coverLockedByUser)
        assertTrue(legacy.isFinalized(now + 24 * hour))
        assertTrue(legacy.isCoverLocked(now + 24 * hour))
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
        assertFalse(reopened.read().issues.single().isFinalized(now))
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
        assertTrue(unlocked.isCoverLocked(first + 24 * hour))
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
        assertEquals(first, rebound.firstBoundAt)
        assertFalse(rebound.isFinalized(first + 24 * hour - 1))
        assertFalse(rebound.isCoverLocked(first + 24 * hour - 1))
        assertTrue(rebound.isFinalized(first + 24 * hour))
        assertTrue(rebound.isCoverLocked(first + 24 * hour))
    }

    @Test fun expiredRebindKeepsTheWholeIssueAndDiscardsPendingGeneratedAndLateRedrawnFiles() {
        val folder = temporary.newFolder()
        val store = ZineStore(folder)
        val original = store.cover(1)
        val pending = store.cover(2)
        val generated = store.cover(3)
        val late = store.cover(4)
        val frozen = issue(now - 25 * hour, original.name).copy(coverCaption = "Finalized caption")
        store.restore(
            listOf(frozen), null,
            incomingPendingCovers = mapOf(id to pending.name),
        )
        assertEquals(frozen, store.saveIssue(issue(now, generated.name).copy(title = "Revised", coverCaption = "New caption")))
        val reopened = ZineStore(folder)
        val updated = reopened.read().issues.single()
        assertEquals(frozen, updated)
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

    @Test fun finalizedIssueRejectsLateEditorialAndSnapshotChangesAfterRebinding() {
        val folder = temporary.newFolder()
        val store = ZineStore(folder)
        val frozen = issue(now, store.cover(1).name).copy(
            firstBoundAt = now - 25 * hour,
            memories = listOf(ZineMemoryItem("m1", "goal", "topic", "content")),
        )
        store.restore(listOf(frozen), null)
        assertThrows(ZineFinalizedException::class.java) { store.updateEditorial(id, "New", "Caption", "Letter") }
        assertNull(store.applyPolishedEditorial(frozen, frozen.copy(title = "Polished"), scheduled = true))
        store.setIssueLocks(id, setOf(ZineEditorialField.TITLE), cover = true)
        store.saveMagazineDesign(id, "new-design")
        store.updateWeeklyCost(frozen, ZineWeeklyCost(imageCount = 2))
        store.syncMemoryPinned("m1", true)
        assertEquals(frozen, store.read().issues.single())
        assertEquals(frozen, ZineStore(folder).read().issues.single())
    }

    @Test fun finalizedIssueKeepsExcerptsAndCapsuleButCanStillBeOpenedForReading() {
        val folder = temporary.newFolder()
        val store = ZineStore(folder)
        val excerptTime = java.time.LocalDate.of(2026, 12, 6).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val entry = ZineExcerpt("entry", id, "Original", "", 0, excerptTime)
        val frozen = store.saveIssue(issue(now - 24 * hour, store.cover(1).name).copy(excerpts = listOf(entry)))
        assertTrue(frozen.sealed)
        assertFalse(frozen.capsuleSealed)
        store.clipExcerpt("New", "", 0, excerptTime)
        val later = store.read().pendingExcerpts.single()
        assertEquals("New", later.text)
        assertEquals(setOf(entry, later), store.read().excerptsFor(id).toSet())
        assertThrows(ZineFinalizedException::class.java) { store.removeExcerpt(entry) }
        store.sealCapsule(id)
        assertEquals(frozen, store.read().issues.single())
        store.unsealIssue(id)
        val journal = ZineStore(folder)
        assertEquals(listOf(later), journal.read().pendingExcerpts)
        journal.removeExcerpt(later)
        val reopened = ZineStore(folder).read()
        assertEquals(frozen.copy(sealed = false), reopened.issues.single())
        assertTrue(reopened.pendingExcerpts.isEmpty())
    }
}
