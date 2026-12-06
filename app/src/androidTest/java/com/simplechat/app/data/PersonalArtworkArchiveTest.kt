package com.simplechat.app.data

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.R
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.media.ImageGeneration
import com.simplechat.app.media.ImageGenerationStatus
import com.simplechat.app.media.ImageHistoryStore
import com.simplechat.app.medication.MedicationStore
import com.simplechat.app.medication.RewardStore
import com.simplechat.app.memory.MemoryStore
import com.simplechat.app.zine.ZineStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PersonalArtworkArchiveTest {
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext

    private class Sandbox(val app: Context, val root: File) : ContextWrapper(app) {
        private val id = UUID.randomUUID().toString()
        private val preferences = mutableSetOf<String>()
        override fun getApplicationContext(): Context = this
        override fun getFilesDir() = File(root, "files").apply { mkdirs() }
        override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
        override fun getSharedPreferences(name: String, mode: Int) =
            app.getSharedPreferences("artwork-$id-$name".also(preferences::add), mode)
        override fun getSystemService(name: String): Any? =
            if (name == Context.ALARM_SERVICE) null else super.getSystemService(name)

        val zine = ZineStore(this)
        val history = ImageHistoryStore(filesDir)
        suspend fun withRepository(block: suspend (ChatRepository) -> Unit) {
            val databaseName = "artwork-$id.db"
            val db = AppDatabase.build(app, databaseName)
            try {
                val personal = PersonalBackup(this, MemoryStore(this), MedicationStore(this), RewardStore(this), zine, history)
                val repo = ChatRepository(db, this, personal)
                try { block(repo) } finally { repo.searchIndexer.awaitPendingRequests() }
            } finally {
                db.close()
                app.deleteDatabase(databaseName)
                preferences.forEach { app.deleteSharedPreferences(it) }
            }
        }
    }

    private fun image(name: String, color: Int): Attachment {
        val bmp = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        val bytes = try {
            bmp.eraseColor(color)
            ByteArrayOutputStream().use { out ->
                check(bmp.compress(Bitmap.CompressFormat.PNG, 100, out))
                out.toByteArray()
            }
        } finally { bmp.recycle() }
        return Attachment(Attachment.Kind.IMAGE, name, "image/png", Base64.getEncoder().encodeToString(bytes), 8, 8)
    }

    @Test fun restoreAppliesPauseOnlyToSuccessfullyImportedConversationIds() = runBlocking {
        val root = File(app.cacheDir, "pause-restore-${UUID.randomUUID()}").apply { mkdirs() }
        try {
            val target = Sandbox(app, root)
            target.withRepository { repo ->
                val memory = MemoryStore(target)
                val original = BackupConversation("source", "Story", "CREATIVE", createdAt = 1, updatedAt = 1,
                    messages = listOf(BackupMessage("user", role = "user", content = "fixture", createdAt = 1)))
                val bytes = backupJson.encodeToString(BackupFile(exportedAt = 1, conversations = listOf(original),
                    memory = BackupMemory(pausedConversationIds = setOf("source", "absent")))).toByteArray()

                repo.importExternal(bytes, target.cacheDir, ImportMode.MERGE)
                assertEquals(setOf("source"), memory.read().pausedConversationIds)
                memory.setConversationPaused("source", false)
                repo.importExternal(bytes, target.cacheDir, ImportMode.MERGE)
                assertTrue(memory.read().pausedConversationIds.isEmpty())
                repo.importExternal(bytes, target.cacheDir, ImportMode.RENAME)
                val exported = backupJson.decodeFromString<BackupFile>(repo.exportBackup())
                val copy = exported.conversations.single { it.id != "source" }
                assertEquals(setOf(copy.id), exported.memory?.pausedConversationIds)
                val fork = requireNotNull(repo.forkConversation(copy.messages.single().id))
                assertEquals(setOf(copy.id, fork), memory.read().pausedConversationIds)

                val count = repo.conversationCount()
                target.getSharedPreferences("simplechat_memory", Context.MODE_PRIVATE).edit()
                    .putString("state", "synthetic-corrupt-ciphertext").commit()
                assertTrue(runCatching { repo.forkConversation(copy.messages.single().id) }.isFailure)
                assertEquals(count, repo.conversationCount())
                assertTrue(runCatching { repo.exportBackup() }.isFailure)
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun fileAndByteImportsPreserveUnboundCoverClipResultAndReferenceAfterReopening() = runBlocking {
        val root = File(app.cacheDir, "personal-artwork-${UUID.randomUUID()}").apply { mkdirs() }
        try {
            val source = Sandbox(app, File(root, "source"))
            val archive = File(root, "synthetic.zip")
            val reference = image("reference.png", Color.RED)
            val result = image("result.png", Color.BLUE)
            val clip = source.zine.clipImageToWeek(source, result, "Blue", setAsCover = true, anchor = LocalDate.of(2026, 12, 3))
            val coverName = source.zine.read().pendingCovers.getValue(clip.weekId)
            val coverBytes = requireNotNull(source.zine.coverFile(coverName)).readBytes()
            val clipBytes = requireNotNull(source.zine.clipFile(clip.imageFile)).readBytes()
            val record = source.history.begin(ImageGeneration(prompt = "Blue artwork", referenceImages = listOf(reference)))
            val completed = source.history.complete(record.id, result, seconds = 2, estimatedCostFen = 28)
            source.withRepository { repo -> archive.outputStream().use { repo.exportArchive(it) } }

            for (viaBytes in listOf(false, true)) {
                val target = Sandbox(app, File(root, if (viaBytes) "bytes" else "file"))
                target.withRepository { repo ->
                    repeat(2) { attempt ->
                        val (report, summary) = if (viaBytes) {
                            repo.importExternal(archive.readBytes(), target.cacheDir, ImportMode.MERGE)
                        } else {
                            repo.importExternal(archive, target.cacheDir, ImportMode.MERGE)
                        }
                        assertTrue(report.failures.isEmpty())
                        assertEquals(attempt == 0, summary.contains(Res.get(R.string.import_personal_artwork, 1, 0, 0)))
                        val reopened = ZineStore(target)
                        val state = reopened.read()
                        assertTrue(state.issues.isEmpty())
                        assertEquals(listOf(clip), state.clippedPolaroids)
                        assertEquals(mapOf(clip.weekId to coverName), state.pendingCovers)
                        assertArrayEquals(coverBytes, requireNotNull(reopened.coverFile(coverName)).readBytes())
                        assertArrayEquals(clipBytes, requireNotNull(reopened.clipFile(clip.imageFile)).readBytes())

                        val history = ImageHistoryStore(target.filesDir)
                        val restored = history.load().single()
                        assertEquals(completed, restored)
                        assertEquals(ImageGenerationStatus.SUCCEEDED, restored.status)
                        assertArrayEquals(Base64.getDecoder().decode(result.data), AttachmentFiles.read(target, restored.image?.path))
                        assertArrayEquals(Base64.getDecoder().decode(reference.data),
                            AttachmentFiles.read(target, restored.referenceImages.single().path))
                        assertEquals(2, history.ownedImagesDir.listFiles().orEmpty().size)
                        assertEquals(2, reopened.dir.listFiles().orEmpty().count { it.extension == "jpg" })
                    }
                }
            }
        } finally { root.deleteRecursively() }
    }
}
