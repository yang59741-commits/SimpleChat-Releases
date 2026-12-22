package com.simplechat.app.zine

import com.simplechat.app.data.BackupZine
import com.simplechat.app.data.PersonalArchive
import com.simplechat.app.medication.MedicationState
import com.simplechat.app.medication.RewardState
import java.io.IOException
import java.time.LocalDate
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ZineMagazineStoreTest {
    @get:Rule val temporary = TemporaryFolder()
    private val id = "2026-W49"
    private val store by lazy { ZineStore(temporary.root) }
    private fun cover(number: Int) = store.dir.resolve("cover-$id-$number.jpg").apply {
        store.dir.mkdirs()
        writeText("image $number")
    }

    private fun issue(source: String) = ZineIssue(
        id = id, vol = 1, monthGroup = "", weekStartIso = "2026-11-30", weekEndIso = "2026-12-06",
        dateRange = "", postmarkPlace = "", postmarkDate = "", title = "Original", epigraph = "",
        createdAt = System.currentTimeMillis(), coverFile = source,
    )

    @Test fun lockedBackIssueKeepsItsOriginalAndBothImagesAreBackedUp() {
        val source = cover(1)
        val magazine = cover(2)
        val old = store.saveIssue(issue(source.name).copy(coverLockedByUser = true))
        assertFalse(old.isFinalized())
        assertTrue(store.attachMagazineCover(id, source.name, magazine.name))
        val duplicate = cover(3)
        assertFalse(store.attachMagazineCover(id, source.name, duplicate.name))
        assertFalse(duplicate.exists())
        val reopened = ZineStore(temporary.root)
        assertEquals(old.copy(magazineCoverFile = magazine.name), reopened.read().issues.single())
        val rebound = reopened.saveIssue(issue(cover(4).name))
        assertEquals(source.name, rebound.coverFile)
        assertEquals(magazine.name, rebound.magazineCoverFile)
        assertTrue(rebound.isCoverLocked())
        val entries = PersonalArchive.zineEntries(BackupZine(issues = listOf(rebound)))
        assertEquals(setOf(source.name, magazine.name), entries.map { it.second }.toSet())
        assertTrue(source.isFile && magazine.isFile)
    }

    @Test fun finalizedIssueRejectsLateBackfillOrRedrawAndKeepsTheArchivedCover() {
        val source = cover(1)
        val frozen = issue(source.name).copy(firstBoundAt = 1)
        store.restore(listOf(frozen), null)
        val backfill = cover(2)
        assertFalse(store.attachMagazineCover(id, source.name, backfill.name))
        assertFalse(backfill.exists())
        assertEquals(frozen, store.read().issues.single())

        val previous = cover(3)
        val archived = frozen.copy(id = "2026-W50", magazineCoverFile = previous.name, magazineCoverIsFull = true)
        store.restore(listOf(archived), null)
        val redraw = cover(4)
        assertFalse(store.attachMagazineCover(archived.id, source.name, redraw.name, replaceExisting = true))
        assertFalse(redraw.exists())
        assertTrue(source.isFile && previous.isFile)
        val unchanged = ZineStore(temporary.root).read().issues.single { it.id == archived.id }
        assertEquals(archived, unchanged)
        assertEquals(setOf(source.name, previous.name), PersonalArchive.zineEntries(BackupZine(issues = listOf(unchanged))).map { it.second }.toSet())
    }

    @Test fun replacingOrDeletingSourceDiscardsDerivedAndLateImages() {
        val first = cover(1)
        val magazine = cover(2)
        store.saveIssue(issue(first.name))
        assertTrue(store.attachMagazineCover(id, first.name, magazine.name))
        val next = cover(3)
        assertTrue(store.updateIssueCover(id, next.name))
        assertNull(store.read().issues.single().magazineCoverFile)
        assertFalse(magazine.exists())
        val stale = cover(4)
        assertFalse(store.attachMagazineCover(id, first.name, stale.name))
        assertFalse(stale.exists())
        val replacement = cover(5)
        assertTrue(store.attachMagazineCover(id, next.name, replacement.name))
        store.deleteIssue(id)
        assertFalse(replacement.exists())
        val late = cover(6)
        assertFalse(store.attachMagazineCover(id, next.name, late.name))
        assertFalse(late.exists())
    }

    @Test fun missingAndUnsafeMagazineFilesDoNotPreventBackfill() {
        val source = cover(1)
        val unsafe = issue(source.name).copy(magazineCoverFile = "../other.jpg")
        store.restore(listOf(unsafe), null)
        assertNull(store.read().issues.single().magazineCoverFile)
        assertFalse(store.attachMagazineCover(id, source.name, "../other.jpg"))
        assertFalse(store.attachMagazineCover(id, source.name, source.name))
        assertTrue(source.isFile)
        val missing = cover(2)
        assertTrue(store.attachMagazineCover(id, source.name, missing.name))
        assertTrue(missing.delete())
        val reopened = ZineStore(temporary.root)
        assertNull(reopened.read().issues.single().magazineCoverFile)
        assertTrue(reopened.attachMagazineCover(id, source.name, cover(3).name))
    }

    @Test fun withdrawingCheckInRemovesItsMagazineEvenAfterFinalization() {
        val source = "reward.jpg"
        val stamp = ZineDayStamp("周一", "11.30", "2026-11-30", done = true, rewardFile = source)
        val magazine = cover(2)
        val archived = issue(source).copy(createdAt = 1, days = listOf(stamp), magazineCoverFile = magazine.name)
        store.restore(listOf(archived), null)
        assertEquals(archived, store.read().issues.single())
        assertTrue(archived.isFinalized())
        assertTrue(store.syncMedication(MedicationState(), RewardState(), LocalDate.parse(stamp.isoDate)))
        val updated = store.read().issues.single()
        assertNull(updated.coverFile)
        assertNull(updated.magazineCoverFile)
        assertFalse(magazine.exists())
    }

    @Test fun filesReferencedByAnotherIssueSurviveReplacement() {
        val source = cover(1)
        val shared = cover(2)
        store.saveIssue(issue(source.name))
        assertTrue(store.attachMagazineCover(id, source.name, shared.name))
        store.saveIssue(issue(shared.name).copy(id = "2026-W50"))
        val rebound = store.saveIssue(issue(cover(3).name))
        assertNull(rebound.magazineCoverFile)
        assertTrue(shared.isFile)
        store.deleteIssue("2026-W50")
        assertFalse(shared.exists())
    }

    @Test fun preserveExternalImageKeepsUnlockedRewardUsableWithoutDuplicatingFiles() {
        val rewardName = "2026-11-30-reward.jpg"
        val externalFile = temporary.newFile(rewardName).apply { writeText("reward-bytes") }
        val stamp = ZineDayStamp("周一", "11.30", "2026-11-30", done = true, rewardFile = rewardName, photoFile = null)
        val magazine = cover(2)
        val frozen = issue(rewardName).copy(
            createdAt = 1,
            days = listOf(stamp),
            polaroids = listOf(ZinePolaroid("周一", "11.30", "奖励", imageFile = rewardName, isReward = true)),
            magazineCoverFile = magazine.name,
        )
        store.restore(listOf(frozen), null)
        assertEquals(frozen, store.read().issues.single())

        assertTrue(store.preserveExternalImage(rewardName, externalFile))
        val archived = store.read().issues.single()
        val archivedCover = archived.coverFile
        assertNotNull(archivedCover)
        assertTrue(ZineStore.isClipName(archivedCover!!))
        assertTrue(archived.coverIsArtwork)
        assertEquals(archivedCover, archived.days.single().rewardFile)
        assertEquals(archivedCover, archived.polaroids.single().imageFile)
        assertEquals(magazine.name, archived.magazineCoverFile)
        assertEquals(archivedCover, archived.checkInCover())
        assertEquals(archivedCover, archived.magazineSource())
        val archivedFiles = store.dir.listFiles().orEmpty().filter { it.name.startsWith("clip-$id-") || it.name.startsWith("cover-$id-") }
        assertEquals(setOf(archivedCover, magazine.name), archivedFiles.map { it.name }.toSet())

        val reopened = ZineStore(temporary.root).read().issues.single()
        assertEquals(magazine.name, reopened.magazineCoverFile)
    }

    @Test fun archivedProofUsesOnePrivateClipAndIsRemovedFromLockedCoverOnUndo() {
        val proof = temporary.newFile("proof.jpg").apply { writeText("private photo") }
        val day = ZineDayStamp("周一", "11.30", "2026-11-30", done = true, photoFile = proof.name)
        store.saveIssue(issue(proof.name).copy(
            coverLockedByUser = true, coverIsArtwork = true, days = listOf(day),
            polaroids = listOf(ZinePolaroid("周一", "11.30", "打卡", imageFile = proof.name, isReward = false)),
        ))
        assertTrue(store.preserveExternalImage(proof.name, proof))
        val reopened = ZineStore(temporary.root)
        val archived = reopened.read().issues.single()
        val clip = requireNotNull(archived.days.single().photoFile)
        assertTrue(ZineStore.isClipName(clip))
        assertEquals(clip, archived.coverFile)
        assertEquals(clip, archived.polaroids.single().imageFile)
        assertFalse(archived.coverIsArtwork)
        assertNull(archived.checkInCover())
        assertNull(archived.magazineSource())
        assertEquals(listOf(clip), store.dir.listFiles().orEmpty().filter { it.extension == "jpg" }.map { it.name })

        assertTrue(reopened.syncMedication(MedicationState(), RewardState(), LocalDate.parse(day.isoDate)))
        val undone = reopened.read().issues.single()
        assertNull(undone.coverFile)
        assertTrue(undone.polaroids.isEmpty())
        assertNull(undone.magazineSource())
    }

    @Test fun deletionReleasesDayOnlyClipsButKeepsAnotherIssuesDayReferences() {
        fun clip(n: Int) = store.dir.resolve("clip-$id-$n.jpg").apply {
            store.dir.mkdirs()
            writeText("file $n")
        }
        val sharedPhoto = clip(1)
        val sharedReward = clip(2)
        val onlyPhoto = clip(3)
        val onlyReward = clip(4)
        val shared = ZineDayStamp("周一", "11.30", done = true, photoFile = sharedPhoto.name, rewardFile = sharedReward.name)
        val only = shared.copy(photoFile = onlyPhoto.name, rewardFile = onlyReward.name)
        store.saveIssue(issue(sharedPhoto.name).copy(
            days = listOf(only),
            polaroids = listOf(ZinePolaroid("周一", "11.30", "奖励", imageFile = sharedReward.name)),
        ))
        store.saveIssue(issue(cover(10).name).copy(id = "2026-W50", days = listOf(shared)))
        store.deleteIssue(id)
        assertTrue(sharedPhoto.isFile && sharedReward.isFile)
        assertFalse(onlyPhoto.exists())
        assertFalse(onlyReward.exists())
        store.deleteIssue("2026-W50")
        assertFalse(sharedPhoto.exists())
        assertFalse(sharedReward.exists())
    }

    @Test fun failedStateWriteDoesNotPublishAnUncommittedRedrawOrArchive() {
        val proof = temporary.newFile("proof.jpg").apply { writeText("photo") }
        val source = cover(1)
        val previous = cover(2)
        val replacement = cover(3)
        val day = ZineDayStamp("周一", "11.30", done = true, photoFile = proof.name)
        store.saveIssue(issue(source.name).copy(coverIsArtwork = true, days = listOf(day)))
        assertTrue(store.attachMagazineCover(id, source.name, previous.name))
        val before = store.read()
        val blocker = store.dir.resolve("zine_state.json.tmp")
        assertTrue(blocker.mkdir())
        assertThrows(IOException::class.java) {
            store.attachMagazineCover(id, source.name, replacement.name, replaceExisting = true)
        }
        store.discardUnusedCover(replacement.name)
        assertFalse(replacement.exists())
        assertTrue(previous.isFile)
        assertEquals(before, store.read())
        assertThrows(IOException::class.java) { store.preserveExternalImage(proof.name, proof) }
        assertEquals(before, store.read())
        assertEquals(before, ZineStore(temporary.root).read())
        assertTrue(store.dir.listFiles().orEmpty().none { ZineStore.isClipName(it.name) })
        assertTrue(blocker.delete())
        assertTrue(store.preserveExternalImage(proof.name, proof))
    }

    @Test fun saveIssuePreservesDesignAndDesignHelpersPersistAndDiscardOrphans() {
        val source = cover(1)
        val magazine = cover(2)
        store.saveIssue(issue(source.name))
        assertTrue(store.attachMagazineCover(id, source.name, magazine.name, design = "gouache:peach:garden"))
        assertEquals("gouache:peach:garden", store.read().issues.single().magazineDesign)

        val rebound = store.saveIssue(issue(source.name).copy(title = "Updated", magazineDesign = null))
        assertEquals("gouache:peach:garden", rebound.magazineDesign)

        store.saveMagazineDesign(id, "risograph:lilac:sky")
        assertEquals("risograph:lilac:sky", ZineStore(temporary.root).read().issues.single().magazineDesign)

        val orphan = cover(9)
        store.discardUnusedCover(orphan.name)
        assertFalse(orphan.exists())
        store.discardUnusedCover(magazine.name)
        assertTrue(magazine.isFile)
    }

    @Test fun missingLocalSourceResetsMagazineCoverOnLoad() {
        val source = cover(1)
        val magazine = cover(2)
        store.saveIssue(issue(source.name))
        assertTrue(store.attachMagazineCover(id, source.name, magazine.name))
        assertTrue(source.delete())

        val reopened = ZineStore(temporary.root)
        assertNull(reopened.read().issues.single().magazineCoverFile)
    }

    @Test fun olderPublicBadgesSurviveJournalEditsCleanupAndRestore() {
        val folder = temporary.newFolder()
        val directory = folder.resolve("zine").apply { mkdirs() }
        val spring = "custom-stamp-dog-101.png"
        val attendance = "custom-paw-200.png"
        val badges = listOf(spring, attendance)
        badges.forEach { directory.resolve(it).writeText("badge") }
        directory.resolve("zine_state.json").writeText(
            """{"settings":{"deliveryTime":"20:30","customPawFile":"$attendance",
                "customSeasonStamps":{"dog":"$spring"},"customBadgePrompt":"paper flowers"}}""",
        )
        val old = ZineStore(folder)
        old.clipExcerpt("hello", "", 1)
        old.cleanupOrphanFiles(minAgeMs = 0L)
        val reopened = ZineStore(folder)
        val settings = reopened.readOrThrow().settings
        assertEquals("20:30", settings.deliveryTime)
        assertEquals("paper flowers", settings.customBadgePrompt)
        assertEquals(spring, reopened.badgeFile(ZineBadgeSlot.SPRING, settings)?.name)
        assertEquals(attendance, reopened.badgeFile(ZineBadgeSlot.ATTENDANCE, settings)?.name)

        val destination = temporary.newFolder()
        val restored = ZineStore(destination)
        restored.dir.mkdirs()
        badges.forEach { directory.resolve(it).copyTo(restored.dir.resolve(it)) }
        restored.restore(emptyList(), settings)
        assertEquals(settings, ZineStore(destination).readOrThrow().settings)
    }

    @Test fun corruptStateFileIsNotOverwrittenBySubsequentPersists() {
        val dir = temporary.root.resolve("zine").apply { mkdirs() }
        val stateFile = dir.resolve("zine_state.json")
        stateFile.writeText("{corrupt-json")
        val orphanCover = dir.resolve("cover-$id-1.jpg").apply { writeText("image 1") }

        val broken = ZineStore(temporary.root)
        assertTrue(broken.read().issues.isEmpty())
        assertThrows(IOException::class.java) {
            broken.updateDraftSnapshot(ZineDraftSnapshot(id, chatDayMask = 1, memoryDayMask = 0))
        }
        assertThrows(IOException::class.java) { broken.saveIssue(issue(orphanCover.name)) }
        assertThrows(IOException::class.java) { broken.clipExcerpt("excerpt", "", 0) }
        assertThrows(IOException::class.java) { broken.readOrThrow() }
        assertThrows(IOException::class.java) { broken.restore(listOf(issue(orphanCover.name)), null) }
        assertTrue(broken.read().pendingExcerpts.isEmpty())
        assertEquals("{corrupt-json", stateFile.readText())
        assertEquals(0, broken.cleanupOrphanFiles(minAgeMs = 0L))
        assertTrue(orphanCover.isFile)
        val external = temporary.newFile("proof.jpg").apply { writeText("photo") }
        assertThrows(IOException::class.java) { broken.preserveExternalImage(external.name, external) }
    }

    @Test fun cleanupOrphanFilesDeletesStaleUnreferencedAndKeepsReferencedOrFresh() {
        val source = cover(1)
        val magazine = cover(2)
        store.saveIssue(issue(source.name))
        assertTrue(store.attachMagazineCover(id, source.name, magazine.name))

        val staleOrphan = cover(7).apply { setLastModified(1_000L) }
        val staleTmp = store.dir.resolve("cover-$id-8.tmp").apply { writeText("half"); setLastModified(1_000L) }
        val freshOrphan = cover(9)

        val removed = store.cleanupOrphanFiles(minAgeMs = 60_000L, nowMs = freshOrphan.lastModified() + 1_000L)
        assertEquals(2, removed)
        assertFalse(staleOrphan.exists())
        assertFalse(staleTmp.exists())
        assertTrue(freshOrphan.isFile)
        assertTrue(source.isFile)
        assertTrue(magazine.isFile)
        assertTrue(store.dir.resolve("zine_state.json").isFile)
    }

    @Test fun zineBackupEntriesIncludeClipCoverAndPlanZineSkipsLocalDuplicates() {
        val clipCover = "clip-$id-101.jpg"
        val magCover = "cover-$id-102.jpg"
        val existingIssue = issue(clipCover).copy(magazineCoverFile = magCover, coverIsArtwork = true)
        val entries = PersonalArchive.zineEntries(BackupZine(issues = listOf(existingIssue)))
        assertEquals(setOf(clipCover, magCover), entries.map { it.second }.toSet())

        val newId = "2026-W50"
        val newCover = "cover-$newId-201.jpg"
        val newMag = "cover-$newId-202.jpg"
        val localState = ZineState(issues = listOf(existingIssue))
        val localExcerpt = ZineExcerpt("ex-1", id, "note text", "", 0, 100L)
        val incoming = BackupZine(
            settings = ZineSettings(autoBind = false, customPawFile = "custom-paw-1.png"),
            issues = listOf(
                existingIssue.copy(
                    coverFile = "cover-$id-999.jpg",
                    magazineCoverFile = "cover-$id-998.jpg",
                    excerpts = listOf(localExcerpt),
                ),
                issue(newCover).copy(id = newId, magazineCoverFile = newMag),
            ),
            pendingCovers = mapOf(id to "cover-$id-777.jpg", "2026-W51" to "cover-2026-W51-301.jpg"),
        )
        val plan = PersonalArchive.planZine(localState, incoming)
        assertEquals(listOf(newId), plan.issues.map { it.id })
        assertNull(plan.settings)
        assertEquals(listOf(localExcerpt), plan.excerpts)
        assertEquals(setOf(newCover, newMag, "cover-2026-W51-301.jpg"), plan.files.map { it.second }.toSet())

        val emptyPlan = PersonalArchive.planZine(ZineState(), BackupZine(settings = incoming.settings))
        assertEquals(incoming.settings, emptyPlan.settings)
        assertEquals(setOf("custom-paw-1.png"), emptyPlan.files.map { it.second }.toSet())
    }

    @Test fun duplicateIssueCanRepairMissingOriginalWithoutImportingAnotherMagazineCover() {
        val original = cover(1)
        store.saveIssue(issue(original.name).copy(coverIsArtwork = true))
        assertTrue(original.delete())
        val local = ZineStore(temporary.root).read()
        val incoming = local.issues.single().copy(title = "Backup", magazineCoverFile = "cover-$id-2.jpg")

        val plan = PersonalArchive.planZine(local, BackupZine(issues = listOf(incoming)))

        assertTrue(plan.issues.isEmpty())
        assertEquals(listOf(PersonalArchive.ZINE_DIR + original.name to original.name), plan.files)
    }

    @Test fun computeCoverSampleSizeDownsamplesSafely() {
        assertEquals(1, ZineStore.computeCoverSampleSize(1600, 1200, 1600))
        assertEquals(2, ZineStore.computeCoverSampleSize(3200, 2400, 1600))
        assertEquals(4, ZineStore.computeCoverSampleSize(6400, 4800, 1600))
        assertEquals(1, ZineStore.computeCoverSampleSize(0, 0, 1600))
        assertEquals(1, ZineStore.computeCoverSampleSize(-10, -20, 0))
    }

    @Test fun attachMagazineCoverReplacesExistingFullOrLegacyCoverWhileKeepingOriginalAndLocks() {
        val source = cover(1)
        val legacyMag = cover(2)
        val fullMag1 = cover(3)
        val fullMag2 = cover(4)
        val created = System.currentTimeMillis()
        val original = store.saveIssue(
            issue(source.name).copy(
                createdAt = created,
                firstBoundAt = created,
                coverLockedByUser = true,
            ),
        )
        assertTrue(store.attachMagazineCover(id, source.name, legacyMag.name, design = "gouache:peach:garden"))
        assertFalse(store.read().issues.single().magazineCoverIsFull)

        // replaceExisting = false still rejects replacement and deletes the candidate file
        val rejected = cover(5)
        assertFalse(store.attachMagazineCover(id, source.name, rejected.name, fullCover = true, replaceExisting = false))
        assertFalse(rejected.exists())
        assertTrue(legacyMag.isFile)

        // replaceExisting = true upgrades legacy decorative paper to full editorial cover
        assertTrue(
            store.attachMagazineCover(
                id, source.name, fullMag1.name,
                design = "spring_01_classic_frame",
                fullCover = true,
                replaceExisting = true,
            ),
        )
        assertFalse(legacyMag.exists())
        assertTrue(fullMag1.isFile)
        val upgraded = ZineStore(temporary.root).read().issues.single()
        assertEquals(source.name, upgraded.coverFile)
        assertEquals(original.firstBoundAt, upgraded.firstBoundAt)
        assertTrue(upgraded.coverLockedByUser)
        assertEquals(fullMag1.name, upgraded.magazineCoverFile)
        assertTrue(upgraded.magazineCoverIsFull)
        assertEquals("spring_01_classic_frame", upgraded.magazineDesign)

        // Second replacement swaps fullMag1 -> fullMag2 and cleans up fullMag1
        assertTrue(
            store.attachMagazineCover(
                id, source.name, fullMag2.name,
                design = "spring_02_fullbleed_cinema",
                fullCover = true,
                replaceExisting = true,
            ),
        )
        assertFalse(fullMag1.exists())
        assertTrue(fullMag2.isFile)
        val redrawn = ZineStore(temporary.root).read().issues.single()
        assertEquals(fullMag2.name, redrawn.magazineCoverFile)
        assertTrue(redrawn.magazineCoverIsFull)
        assertEquals("spring_02_fullbleed_cinema", redrawn.magazineDesign)
        assertEquals(source.name, redrawn.coverFile)
    }

    @Test fun legacyJsonWithoutMagazineCoverIsFullDefaultsFalseAndResetsClearFlag() {
        val decoded = Json { ignoreUnknownKeys = true }.decodeFromString<ZineIssue>(
            """{"id":"$id","vol":1,"monthGroup":"","weekStartIso":"2026-11-30","weekEndIso":"2026-12-06",
                "dateRange":"","postmarkPlace":"","postmarkDate":"","title":"Old","epigraph":"",
                "coverFile":"cover-$id-1.jpg","magazineCoverFile":"cover-$id-2.jpg"}""",
        )
        assertFalse(decoded.magazineCoverIsFull)

        val source = cover(1)
        val fullMag = cover(2)
        store.saveIssue(issue(source.name))
        assertTrue(store.attachMagazineCover(id, source.name, fullMag.name, fullCover = true))
        assertTrue(store.read().issues.single().magazineCoverIsFull)

        // Replacing source cover resets magazineCoverFile and magazineCoverIsFull
        val nextSource = cover(3)
        assertTrue(store.updateIssueCover(id, nextSource.name))
        val afterSwap = store.read().issues.single()
        assertNull(afterSwap.magazineCoverFile)
        assertFalse(afterSwap.magazineCoverIsFull)

        // Missing source on reload also clears magazineCoverIsFull
        val fullMag2 = cover(4)
        assertTrue(store.attachMagazineCover(id, nextSource.name, fullMag2.name, fullCover = true))
        assertTrue(nextSource.delete())
        val reopened = ZineStore(temporary.root).read().issues.single()
        assertNull(reopened.magazineCoverFile)
        assertFalse(reopened.magazineCoverIsFull)
    }
}
