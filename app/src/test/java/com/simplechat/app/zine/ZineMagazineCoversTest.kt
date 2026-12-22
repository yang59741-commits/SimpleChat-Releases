package com.simplechat.app.zine

import com.simplechat.app.data.Attachment
import com.simplechat.app.media.MagazineCoverChannels
import com.simplechat.app.media.MonetwlCoverConfig
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ZineMagazineCoversTest {
    @get:Rule val temporary = TemporaryFolder()
    private val store by lazy { ZineStore(temporary.root) }
    private val id = "2026-W49"
    private val original = "cover-$id-1.jpg"
    private val magazine = "cover-$id-2.jpg"
    private val config = MagazineCoverChannels(
        monetwl = MonetwlCoverConfig(
            "sk-test", MonetwlCoverConfig.DEFAULT_MODEL, "cat", "https://relay.example.test:8443/sec/v1",
        ),
    )
    private val issue = ZineIssue(
        id = id, vol = 7, monthGroup = "2026 年 12 月", weekStartIso = "2026-11-30", weekEndIso = "2026-12-06",
        dateRange = "11.30 — 12.06", postmarkPlace = "北城", postmarkDate = "2026.12.06",
        title = "雪夜暖灯与按时私密打卡", epigraph = "winter private check-in",
        createdAt = System.currentTimeMillis(), coverFile = original, coverIsArtwork = true, moods = listOf("暖灯", "初雪"),
        coverPrompt = "private drawing", coverCaption = "雪夜窗台",
        topics = listOf(ZineTopic("深夜散步", turns = 8, pct = 100, quote = "路灯下飘小雪")),
    )

    private fun CoroutineScope.covers(
        layoutRef: ByteArray? = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()),
        onGenerate: suspend (prompt: String, artwork: ByteArray, mime: String, ref: ByteArray?) -> Unit = { _, _, _, _ -> },
        nextName: () -> String = { magazine },
    ): ZineMagazineCovers {
        store.dir.mkdirs()
        store.dir.resolve(original).writeText("illustration")
        return ZineMagazineCovers(
            scope = this,
            store = store,
            config = { config },
            loadArtwork = { name ->
                store.coverFile(name)?.takeIf { it.isFile }?.let { it.readBytes() to "image/jpeg" }
            },
            loadLayoutReference = { path ->
                assertTrue(path.startsWith("zine_magazine_refs/"))
                assertTrue(path.endsWith(".jpg"))
                layoutRef
            },
            generate = { binding, prompt, artwork, mime, ref, _ ->
                assertEquals(config, binding)
                assertEquals("image/jpeg", mime)
                assertTrue(artwork.isNotEmpty())
                assertFalse(prompt.contains("私密打卡"))
                assertFalse(prompt.contains("private check-in", ignoreCase = true))
                assertFalse(prompt.contains(original))
                onGenerate(prompt, artwork, mime, ref)
                Attachment(Attachment.Kind.IMAGE, "edit.jpg", "image/jpeg", "edited")
            },
            save = { _, image -> store.dir.resolve(nextName()).apply { writeText(image.data) }.name },
        )
    }

    @Test fun editorialDrawSendsArtworkAndLayoutReferenceAndRechecksBeforeSpending() = runBlocking {
        store.saveIssue(issue)
        var loadedRef = false
        val covers = ZineMagazineCovers(
            scope = this,
            store = store,
            config = { config },
            loadArtwork = { name ->
                store.dir.mkdirs()
                store.dir.resolve(original).writeText("illustration")
                store.coverFile(name)?.takeIf { it.isFile }?.let { it.readBytes() to "image/jpeg" }
            },
            loadLayoutReference = {
                loadedRef = true
                store.deleteIssue(id)
                byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
            },
            generate = { _, _, _, _, _, _ -> throw AssertionError("issue removed before calling image api") },
            save = { _, image -> store.dir.resolve(magazine).apply { writeText(image.data) }.name },
        )
        assertFalse(covers.draw(id, scheduled = false, manual = true).getOrThrow())
        assertTrue(loadedRef)
    }

    @Test fun editorialDrawAttachesFullCoverWithTemplateDesignAndSanitizedCopy() = runBlocking {
        store.saveIssue(issue.copy(coverIsArtwork = true))
        var capturedPrompt = ""
        var capturedRef: ByteArray? = null
        val covers = covers(onGenerate = { prompt, _, _, ref ->
            capturedPrompt = prompt
            capturedRef = ref
        })
        assertTrue(covers.draw(id, scheduled = false, manual = true).getOrThrow())
        assertNotNull(capturedRef)
        assertTrue(capturedPrompt.contains("IMAGE 1"))
        assertTrue(capturedPrompt.contains("IMAGE 2"))
        assertTrue(capturedPrompt.contains("VOL.07"))
        assertTrue(capturedPrompt.contains("深夜散步"))
        assertFalse(capturedPrompt.contains(issue.postmarkPlace))
        assertFalse(capturedPrompt.contains(issue.coverCaption))
        assertFalse(capturedPrompt.contains(issue.topics.first().quote))
        val saved = store.read().issues.single()
        assertEquals(magazine, saved.magazineCoverFile)
        assertTrue(saved.magazineCoverIsFull)
        assertTrue(saved.magazineDesign.orEmpty().startsWith("ref:winter:"))
    }

    @Test fun automaticEditRespectsCloudPermissionAndDeduplicatesConcurrentBackfill() = runBlocking {
        store.saveIssue(issue)
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        var calls = 0
        val covers = covers(onGenerate = { _, _, _, _ ->
            calls++
            started.complete(Unit)
            finish.await()
        })
        assertFalse(covers.draw(id, scheduled = true).getOrThrow())
        store.updateSettings { it.copy(allowBackgroundCloud = true) }
        withTimeout(5_000) {
            val drawing = async { covers.draw(id, scheduled = true) }
            started.await()
            assertEquals(setOf(id), covers.drawing.first())
            assertFalse(covers.draw(id, scheduled = false, manual = true).getOrThrow())
            finish.complete(Unit)
            assertTrue(drawing.await().getOrThrow())
        }
        assertFalse(covers.draw(id, scheduled = false).getOrThrow())
        assertTrue(covers.drawing.first().isEmpty())
        assertEquals(1, calls)
        val saved = store.read().issues.single()
        assertEquals(original, saved.coverFile)
        assertEquals(magazine, saved.magazineCoverFile)
        assertTrue(saved.magazineCoverIsFull)
    }

    @Test fun finalizedIssueSkipsAutomaticBackfillAndExplicitRedrawBeforeSpending() = runBlocking {
        val frozen = store.saveIssue(issue.copy(firstBoundAt = issue.createdAt - 24L * 60 * 60 * 1000))
        store.updateSettings { it.copy(autoCover = true, allowBackgroundCloud = true) }
        val covers = covers(onGenerate = { _, _, _, _ -> fail("finalized issue requested a new cover") })

        assertFalse(covers.draw(id, scheduled = true).getOrThrow())
        assertFalse(covers.draw(id, scheduled = false, manual = true, confirmedSource = original).getOrThrow())
        assertFalse(covers.draw(id, scheduled = false, manual = true, replace = true).getOrThrow())
        assertEquals(frozen, store.read().issues.single())
    }

    @Test fun failedManualBackfillKeepsTheLockedOriginalUntilAnotherExplicitRequest() = runBlocking {
        val locked = store.saveIssue(issue.copy(coverLockedByUser = true))
        store.updateSettings { it.copy(autoCover = false) }
        var calls = 0
        val covers = covers(onGenerate = { _, _, _, _ -> if (++calls == 1) throw IOException("offline") })
        assertFalse(covers.draw(id, scheduled = false).getOrThrow())
        assertEquals(0, calls)
        assertTrue(covers.draw(id, scheduled = false, manual = true).isFailure)
        assertEquals(1, calls)
        assertEquals(locked, store.read().issues.single())
        assertTrue(covers.drawing.first().isEmpty())
        assertTrue(covers.draw(id, scheduled = false, manual = true).getOrThrow())
        val updated = store.read().issues.single()
        assertEquals(original, updated.coverFile)
        assertEquals(magazine, updated.magazineCoverFile)
        assertTrue(updated.magazineCoverIsFull)
        assertTrue(updated.coverLockedByUser)
    }

    @Test fun checkInPhotosAndUnidentifiedArchiveCopiesNeverReachTheImageModel() = runBlocking {
        val day = ZineDayStamp("周一", "11.30", "2026-11-30", done = true, photoFile = "proof.jpg")
        val covers = covers(onGenerate = { _, _, _, _ -> fail("unexpected upload") })
        assertNull(issue.copy(coverFile = day.photoFile, days = listOf(day)).magazineSource())
        val archived = issue.copy(coverIsArtwork = false, days = listOf(day.copy(photoFile = "clip-$id-3.jpg")))
        store.restore(listOf(archived), null)
        assertNull(archived.magazineSource(confirmedSource = original))
        assertFalse(covers.draw(id, scheduled = false, manual = true).getOrThrow())
    }

    @Test fun legacyUnmarkedCoverRequiresManualConfirmationOfThatFile() = runBlocking {
        val legacy = store.saveIssue(issue.copy(coverIsArtwork = false))
        val covers = covers()
        assertEquals(original, legacy.checkInCover())
        assertNull(legacy.magazineSource())
        assertFalse(covers.draw(id, scheduled = false, confirmedSource = original).getOrThrow())
        assertFalse(covers.draw(id, scheduled = false, manual = true, confirmedSource = "cover-$id-8.jpg").getOrThrow())
        val result = CompletableDeferred<MagazineDrawResult>()
        covers.drawMissing(id, confirmedSource = original) { result.complete(it) }
        assertEquals(MagazineDrawResult.Attached, withTimeout(5_000) { result.await() })
    }

    @Test fun automaticCoverChangeHonorsBackgroundSettingAndRechecksBindingAfterImageLoad() = runBlocking {
        store.saveIssue(issue)
        var active: MagazineCoverChannels? = config
        val covers = ZineMagazineCovers(
            scope = this, store = store, config = { active },
            loadArtwork = { byteArrayOf(1) to "image/jpeg" },
            loadLayoutReference = { active = null; byteArrayOf(2) },
            generate = { _, _, _, _, _, _ -> throw AssertionError("unexpected charge") },
        )
        covers.onCoverChanged(id, scheduled = true).join()
        assertNotNull(active)
        store.updateSettings { it.copy(allowBackgroundCloud = true) }
        covers.onCoverChanged(id, scheduled = true).join()
        assertNull(active)
        assertNull(store.read().issues.single().magazineCoverFile)
    }

    @Test fun fallbackRechecksBackgroundPermissionAndProfileDuringGeneration() = runBlocking {
        store.saveIssue(issue)
        var active = config
        var attempts = 0
        val covers = ZineMagazineCovers(
            scope = this, store = store, config = { active },
            loadArtwork = { byteArrayOf(1) to "image/jpeg" },
            loadLayoutReference = { byteArrayOf(2) },
            generate = { _, _, _, _, _, canFallback ->
                assertTrue(canFallback())
                if (++attempts == 1) {
                    store.updateSettings { it.copy(allowBackgroundCloud = false) }
                } else {
                    active = config.copy(monetwl = checkNotNull(config.monetwl).copy(profileId = "other"))
                }
                assertFalse(canFallback())
                throw IOException("primary offline")
            },
        )
        repeat(2) {
            store.updateSettings { it.copy(allowBackgroundCloud = true) }
            assertTrue(covers.draw(id, scheduled = true).exceptionOrNull() is IOException)
        }
        assertEquals(2, attempts)
        assertNull(store.read().issues.single().magazineCoverFile)
    }

    @Test fun knownArtworkRemainsEligibleWhenTheWeekAlsoContainsArchivedOrTextOnlyCheckIns() = runBlocking {
        val days = listOf(
            ZineDayStamp("周一", "11.30", "2026-11-30", done = true, photoFile = "clip-$id-3.jpg"),
            ZineDayStamp("周二", "12.01", "2026-12-01", done = true),
        )
        val covers = covers()
        val saved = store.saveIssue(issue.copy(coverIsArtwork = true, days = days))
        assertEquals(original, ZineStore(temporary.root).read().issues.single().magazineSource())
        assertNull(saved.copy(coverFile = days.first().photoFile).magazineSource())
        assertTrue(covers.draw(id, scheduled = false).getOrThrow())
    }

    @Test fun coverChangeCancelsSupersededDrawAndKeepsInFlightStateConsistent() = runBlocking {
        val updatedSource = "cover-$id-9.jpg"
        val updatedMagazine = "cover-$id-10.jpg"
        store.dir.mkdirs()
        store.dir.resolve(original).writeText("illustration-1")
        store.dir.resolve(updatedSource).writeText("illustration-2")
        store.saveIssue(issue.copy(createdAt = System.currentTimeMillis(), coverIsArtwork = true))

        val firstStarted = CompletableDeferred<Unit>()
        val firstCancelled = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val secondStarted = CompletableDeferred<Unit>()
        val releaseSecond = CompletableDeferred<Unit>()
        var attempts = 0
        val covers = ZineMagazineCovers(
            scope = this,
            store = store,
            config = { config },
            loadArtwork = { name ->
                store.coverFile(name)?.takeIf { it.isFile }?.let { it.readBytes() to "image/jpeg" }
            },
            loadLayoutReference = { byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()) },
            generate = { _, _, _, _, _, _ ->
                if (++attempts == 1) {
                    firstStarted.complete(Unit)
                    try {
                        releaseFirst.await()
                    } catch (cancelled: CancellationException) {
                        firstCancelled.complete(Unit)
                        throw cancelled
                    }
                    Attachment(Attachment.Kind.IMAGE, "first.jpg", "image/jpeg", "first")
                } else {
                    secondStarted.complete(Unit)
                    releaseSecond.await()
                    Attachment(Attachment.Kind.IMAGE, "second.jpg", "image/jpeg", "second")
                }
            },
            save = { _, image ->
                val name = if (image.data == "first") magazine else updatedMagazine
                store.dir.resolve(name).apply { writeText(image.data) }.name
            },
        )

        withTimeout(5_000) {
            val first = async { covers.draw(id, scheduled = false) }
            firstStarted.await()
            assertEquals(setOf(id), covers.drawing.first())

            assertTrue(store.updateIssueCover(id, updatedSource))
            val second = async { covers.draw(id, scheduled = false) }
            firstCancelled.await()
            secondStarted.await()
            assertEquals(setOf(id), covers.drawing.first())

            releaseSecond.complete(Unit)
            assertTrue(second.await().getOrThrow())
            assertTrue(runCatching { first.await() }.exceptionOrNull() is CancellationException)
            assertTrue(covers.drawing.first().isEmpty())
        }
        val latest = store.read().issues.single()
        assertEquals(updatedSource, latest.coverFile)
        assertEquals(updatedMagazine, latest.magazineCoverFile)
        assertTrue(latest.magazineCoverIsFull)
        assertFalse(store.dir.resolve(magazine).exists())
    }

    @Test fun drawMissingReportsAttachedSkippedAndFailedOutcomes() = runBlocking {
        store.saveIssue(issue.copy(coverIsArtwork = true))
        var shouldFail = true
        val covers = covers(onGenerate = { _, _, _, _ -> if (shouldFail) throw IOException("offline") })

        val failed = CompletableDeferred<MagazineDrawResult>()
        covers.drawMissing(id) { failed.complete(it) }
        assertEquals(MagazineDrawResult.Failed(null), withTimeout(5_000) { failed.await() })

        shouldFail = false
        val attached = CompletableDeferred<MagazineDrawResult>()
        covers.drawMissing(id) { attached.complete(it) }
        assertEquals(MagazineDrawResult.Attached, withTimeout(5_000) { attached.await() })

        val skipped = CompletableDeferred<MagazineDrawResult>()
        covers.drawMissing(id) { skipped.complete(it) }
        assertEquals(MagazineDrawResult.Skipped, withTimeout(5_000) { skipped.await() })
    }

    @Test fun cancellingAfterSaveDiscardsOrphanMagazineFile() = runBlocking {
        store.dir.mkdirs()
        store.dir.resolve(original).writeText("illustration")
        store.saveIssue(issue.copy(coverIsArtwork = true))

        val savedFile = store.dir.resolve(magazine)
        lateinit var job: Job
        val covers = ZineMagazineCovers(
            scope = this,
            store = store,
            config = { config },
            loadArtwork = { name ->
                store.coverFile(name)?.takeIf { it.isFile }?.let { it.readBytes() to "image/jpeg" }
            },
            loadLayoutReference = { byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()) },
            generate = { _, _, _, _, _, _ -> Attachment(Attachment.Kind.IMAGE, "edit.jpg", "image/jpeg", "edited") },
            save = { _, image ->
                savedFile.writeText(image.data)
                job.cancel()
                savedFile.name
            },
        )
        job = async(start = CoroutineStart.LAZY) { covers.draw(id, scheduled = false, manual = true) }
        job.start()
        assertTrue(runCatching { job.join(); job.isCancelled }.getOrDefault(false))
        assertFalse(savedFile.exists())
        assertNull(store.read().issues.single().magazineCoverFile)
        assertTrue(covers.drawing.first().isEmpty())
    }

    @Test fun redrawReplacesExistingCoverWithFreshLayoutAndPreservesOriginal() = runBlocking {
        val oldMagazine = "cover-$id-2.jpg"
        val newMagazine = "cover-$id-3.jpg"
        store.dir.mkdirs()
        store.dir.resolve(original).writeText("illustration")
        store.dir.resolve(oldMagazine).writeText("old-paper")
        val initialDesign = "ref:winter:01_classic_frame"
        store.saveIssue(issue.copy(coverIsArtwork = true, coverLockedByUser = true))
        assertTrue(store.attachMagazineCover(id, original, oldMagazine, design = initialDesign, fullCover = false))

        val covers = covers(nextName = { newMagazine })
        val outcome = CompletableDeferred<MagazineDrawResult>()
        covers.redraw(id) { outcome.complete(it) }
        assertEquals(MagazineDrawResult.Attached, withTimeout(5_000) { outcome.await() })

        val updated = store.read().issues.single()
        assertEquals(original, updated.coverFile)
        assertEquals(newMagazine, updated.magazineCoverFile)
        assertTrue(updated.magazineCoverIsFull)
        assertTrue(updated.coverLockedByUser)
        assertNotEquals(initialDesign, updated.magazineDesign)
        assertTrue(updated.magazineDesign.orEmpty().startsWith("ref:winter:"))
        assertFalse(store.dir.resolve(oldMagazine).exists())
        assertTrue(store.dir.resolve(newMagazine).exists())
    }

    @Test fun concurrentIssuesInSameCalendarMonthReserveDifferentLayouts() = runBlocking {
        val second = issue.copy(
            id = "2026-W50", vol = issue.vol + MagazineLayoutVariant.entries.size, monthGroup = "2026-12",
            weekStartIso = "2026-12-07", weekEndIso = "2026-12-13", coverFile = "cover-2026-W50-1.jpg",
        )
        store.saveIssue(issue)
        store.saveIssue(second)
        store.dir.resolve(second.coverFile!!).writeText("art-2")
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val covers = covers(
            onGenerate = { _, _, _, _ ->
                if (started.complete(Unit)) release.await()
            },
            nextName = { if (release.isCompleted) magazine else "cover-2026-W50-2.jpg" },
        )
        withTimeout(5_000) {
            val first = async { covers.draw(id, scheduled = false) }
            started.await()
            assertTrue(covers.draw(second.id, scheduled = false).getOrThrow())
            release.complete(Unit)
            assertTrue(first.await().getOrThrow())
        }
        assertEquals(2, store.read().issues.mapNotNull { it.magazineDesign }.toSet().size)
    }

    @Test fun sameMonthIssuesPickDistinctLayouts() = runBlocking {
        val id2 = "2026-W50"
        val original2 = "cover-$id2-1.jpg"
        val magazine2 = "cover-$id2-2.jpg"
        store.dir.mkdirs()
        store.dir.resolve(original).writeText("art-1")
        store.dir.resolve(original2).writeText("art-2")
        store.saveIssue(issue.copy(coverIsArtwork = true))
        store.saveIssue(
            issue.copy(
                id = id2,
                vol = 8,
                weekStartIso = "2026-12-07",
                weekEndIso = "2026-12-13",
                dateRange = "12.07 — 12.13",
                coverFile = original2,
                coverIsArtwork = true,
            ),
        )
        var counter = 0
        val covers = covers(nextName = { if (++counter == 1) magazine else magazine2 })
        assertTrue(covers.draw(id, scheduled = false, manual = true).getOrThrow())
        assertTrue(covers.draw(id2, scheduled = false, manual = true).getOrThrow())
        val designs = store.read().issues.map { it.magazineDesign }
        assertEquals(2, designs.toSet().size)
        assertTrue(designs.all { it.orEmpty().startsWith("ref:winter:") })
    }
}
