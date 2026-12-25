package com.simplechat.app.medication

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.Attachment
import java.io.File
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CheckInFileCommitTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    @get:Rule val temp = TemporaryFolder(app.cacheDir)
    private val prefix = "photo-commit-${UUID.randomUUID()}"
    private val prefs = mutableSetOf<String>()
    private val day = LocalDate.of(2026, 1, 5)
    private val image = Attachment(Attachment.Kind.IMAGE, "new.png", "image/png",
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==")
    @Volatile private var fail = false
    private val sandbox = object : ContextWrapper(app) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = temp.root
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            val real = app.getSharedPreferences("$prefix-$name".also { synchronized(prefs) { prefs.add(it) } }, mode)
            return object : SharedPreferences by real {
                override fun edit(): SharedPreferences.Editor {
                    val editor = real.edit()
                    return object : SharedPreferences.Editor by editor {
                        override fun commit(): Boolean {
                            if (!fail) return editor.commit()
                            // Model the in-memory update even when the write fails.
                            editor.apply()
                            return false
                        }
                    }
                }
            }
        }
    }

    @After fun clean() { prefs.forEach { app.deleteSharedPreferences(it) } }

    @Test fun failedRetakeUndoAndArchiveRetainTheOldPhotoAndRecord() {
        val store = MedicationStore(sandbox)
        store.photoDir.mkdirs()
        val original = File(store.photoDir, "old.jpg").apply { writeText("original") }
        assertTrue(store.checkIn(day, original.name, 1024))
        val before = store.read()
        fail = true
        assertFalse(store.checkIn(day, "replacement.jpg"))
        assertFalse(store.undo(day))
        assertEquals(0, store.archiveExpiredPhotos(day.plusDays(61)))
        assertEquals("original", original.readText())
        assertEquals(before, store.read())
        assertEquals(before, MedicationStore(sandbox).read())
        fail = false
        assertEquals(1, store.archiveExpiredPhotos(day.plusDays(61)))
        assertTrue(store.read().records.getValue(day).isPlaceholder)
        assertFalse(original.exists())
    }

    @Test fun successfulRetakePreservesAnyOtherDayUsingTheSamePhoto() {
        val store = MedicationStore(sandbox)
        store.photoDir.mkdirs()
        val shared = File(store.photoDir, "both.jpg").apply { writeText("both") }
        val other = day.plusDays(1)
        assertTrue(store.checkIn(day, shared.name))
        assertTrue(store.checkIn(other, shared.name))
        assertTrue(store.checkIn(day, "new.jpg"))
        assertTrue(shared.isFile)
        assertTrue(store.undo(other))
        assertFalse(shared.exists())
        assertEquals("new.jpg", MedicationStore(sandbox).read().records.getValue(day).photo)
    }

    @Test fun failedCleanupAndRedrawDoNotLoseTheOriginalRewardOrDownloadFlag() = runBlocking {
        val store = RewardStore(sandbox)
        store.dir.mkdirs()
        val file = store.file("original.jpg").apply { writeText("old") }
        store.restore(mapOf(day to RewardImage(file.name, "scene")), null, setOf(day))
        val original = store.read()
        fail = true
        assertEquals(0, store.deleteImages(listOf(day)))
        assertTrue(runCatching { store.saveImage(day, image, "replacement", null) }.exceptionOrNull() is AppTextException)
        assertEquals("old", file.readText())
        assertEquals(original, store.read())
        assertEquals(original, RewardStore(sandbox).read())
        assertEquals(listOf(file.name), store.dir.list().orEmpty().toList())
        fail = false
        assertEquals(1, store.deleteImages(listOf(day)))
        assertFalse(file.exists())
        assertTrue(store.read().downloadedDays.isEmpty())
    }

    @Test fun failedReferenceChangeLeavesTheStyleAndCharacterUsable() = runBlocking {
        val store = RewardStore(sandbox)
        store.dir.mkdirs()
        val file = store.file("ref-shared.jpg").apply { writeText("kept") }
        val style = RewardStyle("ink", file.name)
        store.restore(emptyMap(), RewardSettings(characterRefs = listOf(file.name), styles = listOf(style)))
        val original = store.read()
        fail = true
        assertTrue(runCatching { store.setStyleRef(style.id, image) }.exceptionOrNull() is AppTextException)
        assertTrue(runCatching { store.removeCharacterRef(file.name) }.exceptionOrNull() is AppTextException)
        assertEquals(original, store.read())
        assertEquals(original, RewardStore(sandbox).read())
        assertEquals(listOf(file.name), store.dir.list().orEmpty().toList())
        fail = false
        store.removeCharacterRef(file.name)
        assertTrue(file.isFile)
        store.removeStyle(style.id)
        assertFalse(file.exists())
    }
}
