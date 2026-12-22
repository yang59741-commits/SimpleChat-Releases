package com.simplechat.app.zine

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class ZineStoreAssetsTest {
    private lateinit var root: File
    private lateinit var context: Context
    private lateinit var store: ZineStore

    @Before fun setUp() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(app.cacheDir, "zine-test-${UUID.randomUUID()}").apply { mkdirs() }
        context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = root
        }
        store = ZineStore(context)
        store.dir.mkdirs()
    }

    @After fun tearDown() { root.deleteRecursively() }

    @Test fun restoredStampCannotClaimAnExistingCoverOrEnableCloudOnAnotherDevice() {
        val cover = File(store.dir, "cover-2026-W49-12.jpg").apply { writeText("cover fixture") }
        store.restore(emptyList(), ZineSettings(customPawFile = cover.name, allowBackgroundCloud = true))
        assertNull(store.read().settings.customPawFile)
        assertFalse(store.read().settings.allowBackgroundCloud)
        store.resetCustomPaw()
        assertTrue(cover.isFile)
    }

    @Test fun scheduledRebindingPreservesOpenedCapsuleAndPreviouslyDrawnCoverAcrossRestart() {
        val cover = File(store.dir, "cover-2026-W49-14.jpg").apply { writeText("art") }
        val issue = ZineIssue(
            id = "2026-W49", vol = 1, monthGroup = "", weekStartIso = "2026-11-30", weekEndIso = "2026-12-06",
            dateRange = "", postmarkPlace = "", postmarkDate = "", title = "Preview", epigraph = "",
            coverFile = cover.name, coverCaption = "My cover",
        )
        store.saveIssue(issue)
        store.unsealIssue(issue.id)
        store.sealCapsule(issue.id)
        store.saveIssue(issue.copy(title = "Full week", coverFile = "check-in.jpg", coverCaption = "New caption", autoBound = true))
        val full = ZineStore(context).read().issues.single()
        assertEquals("Full week", full.title)
        assertTrue(full.autoBound)
        assertFalse(full.sealed)
        assertTrue(full.capsuleSealed)
        assertEquals(cover.name, full.coverFile)
        assertEquals("New caption", full.coverCaption)
        store.saveIssue(issue)
        assertTrue(store.read().issues.single().autoBound)
    }

    private fun image(color: Int): com.simplechat.app.data.Attachment {
        val bmp = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(color)
        val bytes = java.io.ByteArrayOutputStream().use { out ->
            try { check(bmp.compress(Bitmap.CompressFormat.PNG, 100, out)) } finally { bmp.recycle() }
            out.toByteArray()
        }
        return com.simplechat.app.data.Attachment(com.simplechat.app.data.Attachment.Kind.IMAGE, "fixture.png",
            "image/png", android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP))
    }

    @Test fun finalizedIssueRejectsClippingAndLeavesNoTemporaryImages() {
        val anchor = java.time.LocalDate.of(2026, 12, 6)
        val week = ZineCompiler.weekWindow(anchor)
        val cover = File(store.dir, "cover-${week.id}-15.jpg").apply { writeText("original") }
        val frozen = store.saveIssue(ZineIssue(
            id = week.id, vol = 1, monthGroup = "", weekStartIso = week.start.toString(), weekEndIso = week.end.toString(),
            dateRange = "", postmarkPlace = "", postmarkDate = "", title = "", epigraph = "",
            coverFile = cover.name, coverCaption = "Original", createdAt = System.currentTimeMillis() - 24L * 60 * 60 * 1000,
        ))
        val originalFiles = requireNotNull(store.dir.list()).toSet()
        for (asCover in listOf(false, true)) {
            assertThrows(ZineFinalizedException::class.java) {
                runBlocking { store.clipImageToWeek(context, image(Color.BLUE), "New", setAsCover = asCover, anchor = anchor) }
            }
            val state = ZineStore(context).read()
            assertEquals(frozen, state.issues.single())
            assertTrue(state.clippedPolaroids.isEmpty())
            assertTrue(state.pendingCovers.isEmpty())
            assertEquals(originalFiles, requireNotNull(store.dir.list()).toSet())
            assertEquals("original", cover.readText())
        }
    }

    @Test fun clippingWithManualCoverLockAddsPhotoWithoutChangingOrQueuingACover() = runBlocking {
        val anchor = java.time.LocalDate.of(2026, 12, 6)
        val week = ZineCompiler.weekWindow(anchor)
        val cover = File(store.dir, "cover-${week.id}-15.jpg").apply { writeText("original") }
        store.saveIssue(ZineIssue(
            id = week.id, vol = 1, monthGroup = "", weekStartIso = week.start.toString(), weekEndIso = week.end.toString(),
            dateRange = "", postmarkPlace = "", postmarkDate = "", title = "", epigraph = "",
            coverFile = cover.name, coverCaption = "Original", createdAt = System.currentTimeMillis(), coverLockedByUser = true,
        ))

        val clip = store.clipImageToWeek(context, image(Color.BLUE), "New", setAsCover = true, anchor = anchor)
        val state = ZineStore(context).read()
        val bound = state.issues.single()
        assertEquals(clip.toPolaroid(), bound.polaroids.single())
        assertTrue(requireNotNull(store.clipFile(clip.imageFile)).isFile)
        assertEquals(cover.name, bound.coverFile)
        assertEquals("Original", bound.coverCaption)
        assertEquals("original", cover.readText())
        assertTrue(state.pendingCovers.isEmpty())
        assertEquals(listOf(cover.name), requireNotNull(store.dir.list()).filter { it.startsWith("cover-") })
    }

    @Test fun consecutiveClipsKeepDistinctImagesAndReplacingTheManualCoverReleasesItsFile() = runBlocking {
        val anchor = java.time.LocalDate.of(2026, 12, 6)
        val first = store.clipImageToWeek(context, image(Color.RED), "First", setAsCover = true, anchor = anchor)
        val oldCover = requireNotNull(store.coverFile(store.read().pendingCovers[first.weekId]))
        val second = store.clipImageToWeek(context, image(Color.BLUE), "Second", setAsCover = true, anchor = anchor)
        val reopened = ZineStore(context)
        assertEquals(listOf(first, second), reopened.read().clippedPolaroids)
        assertNotEquals(first.imageFile, second.imageFile)
        assertFalse(oldCover.exists())
        val cover = requireNotNull(reopened.coverFile(reopened.read().pendingCovers[second.weekId]))
        assertTrue(cover.readBytes().contentEquals(requireNotNull(reopened.clipFile(second.imageFile)).readBytes()))
        assertTrue(requireNotNull(reopened.clipFile(first.imageFile)).isFile)
    }

    @Test fun clippedArtSurvivesStaleBindingAndDeletionReleasesOnlyItsOwnFiles() {
        val id = "2026-W49"
        val cover = File(store.dir, "cover-$id-21.jpg").apply { writeText("manual") }
        val clip = File(store.dir, "clip-$id-22.jpg").apply { writeText("photo") }
        val generated = File(store.dir, "cover-$id-23.jpg").apply { writeText("stale") }
        val secondId = "2026-W50"
        val otherCover = File(store.dir, "cover-$secondId-24.jpg").apply { writeText("other") }
        val photo = ClippedZinePolaroid(
            id = "one", weekId = id, day = "周一", date = "11.30", title = "Caption", imageFile = clip.name,
        )
        store.restore(emptyList(), null, listOf(photo, photo), mapOf(id to cover.name, secondId to otherCover.name))
        assertEquals(1, ZineStore(context).read().clippedPolaroids.size)
        store.restore(emptyList(), null, incomingPendingCovers = mapOf("2026-W51" to "cover-2026-W51-101.jpg"))
        assertFalse(store.read().pendingCovers.containsKey("2026-W51"))
        val stale = ZineIssue(
            id = id, vol = 1, monthGroup = "", weekStartIso = "2026-11-30", weekEndIso = "2026-12-06",
            dateRange = "", postmarkPlace = "", postmarkDate = "", title = "", epigraph = "", coverFile = generated.name,
        )
        store.saveIssue(stale)
        val bound = ZineStore(context).read().issues.single()
        assertEquals(cover.name, bound.coverFile)
        assertEquals(listOf(photo.toPolaroid()), bound.polaroids)
        assertFalse(generated.exists())
        val redrawn = File(store.dir, "cover-$id-25.jpg").apply { writeText("redrawn") }
        store.updateIssueCover(id, redrawn.name)
        assertEquals(redrawn.name, ZineStore(context).read().issues.single().coverFile)
        assertFalse(store.read().pendingCovers.containsKey(id))
        assertFalse(cover.exists())
        store.deleteIssue(id)
        assertFalse(redrawn.exists())
        val reopened = ZineStore(context).read()
        assertTrue(reopened.clippedPolaroids.isEmpty())
        assertTrue(reopened.issues.isEmpty())
        assertEquals(mapOf(secondId to otherCover.name), reopened.pendingCovers)
        assertTrue(otherCover.isFile)
        assertFalse(clip.exists())
        assertFalse(cover.exists())
    }

    @Test fun galleryPublishesAnIndexedPngWithReadablePixels() = runBlocking {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val grant = "pm grant ${context.packageName} ${Manifest.permission.WRITE_EXTERNAL_STORAGE}"
            val response = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(grant)
            ParcelFileDescriptor.AutoCloseInputStream(response).use { it.readBytes() }
        }
        val issue = ZineIssue(
            id = "2026-W49", vol = (System.nanoTime() and 0xFFFFFF).toInt(), monthGroup = "",
            weekStartIso = "2026-11-30", weekEndIso = "2026-12-06", dateRange = "",
            postmarkPlace = "", postmarkDate = "", title = "", epigraph = "",
        )
        val bitmap = Bitmap.createBitmap(44, 31, Bitmap.Config.ARGB_8888)
        val displayName = try {
            ZinePosterRenderer.saveToGallery(context, bitmap, issue).getOrThrow()
        } finally {
            bitmap.recycle()
        }
        val media = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val resolver = context.contentResolver
        val row = resolver.query(media, arrayOf("_id", "_size", "_data"), "_display_name=?", arrayOf(displayName), null)!!.use {
            assertTrue(it.moveToFirst())
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                assertTrue(it.getLong(1) > 0)
                assertTrue(it.getString(2).endsWith("/Pictures/SimpleChat/$displayName"))
            }
            ContentUris.withAppendedId(media, it.getLong(0))
        }
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(row)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
            assertEquals("image/png", bounds.outMimeType)
            assertEquals(44, bounds.outWidth)
            assertEquals(31, bounds.outHeight)
        } finally {
            resolver.delete(row, null, null)
        }
        Unit
    }

    @Test fun importingLargeTransparentStampProducesBoundedSquareAndReplacesOnlyTheOwnedStamp() = runBlocking {
        val source = File(root, "wide.png")
        val pixels = Bitmap.createBitmap(3072, 1536, Bitmap.Config.ARGB_8888)
        pixels.eraseColor(Color.argb(100, 50, 100, 200))
        source.outputStream().use { pixels.compress(Bitmap.CompressFormat.PNG, 100, it) }
        pixels.recycle()
        val name = store.importCustomPaw(context, Uri.fromFile(source)).getOrThrow()
        val file = requireNotNull(store.pawFile(name))
        val result = BitmapFactory.decodeFile(file.path)
        assertEquals(384, result.width)
        assertEquals(384, result.height)
        assertEquals(100, Color.alpha(result.getPixel(190, 190)))
        result.recycle()
        assertEquals(name, ZineStore(context).read().settings.customPawFile)
        store.resetCustomPaw()
        assertFalse(file.exists())
        assertTrue(source.isFile)
    }
}
