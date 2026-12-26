package com.simplechat.app.data

import android.content.Context
import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.db.AppDatabase
import java.io.File
import java.util.Base64
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ImportRoundTripTest {
    private val png = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
    )

    private class Fixture(val app: Context) : ContextWrapper(app) {
        private val name = "import-test-${UUID.randomUUID()}"
        val root = File(app.cacheDir, name).apply { mkdirs() }
        override fun getApplicationContext(): Context = this
        override fun getFilesDir() = root
        override fun getCacheDir() = root
        override fun getSharedPreferences(key: String, mode: Int) = app.getSharedPreferences(name, mode)
        private val db = AppDatabase.build(app, name)
        val labels = BranchLabelStore(this)
        val repo = ChatRepository(db, this, branchLabelStore = labels)

        suspend fun close() {
            repo.searchIndexer.awaitPendingRequests()
            db.close()
            app.deleteDatabase(name)
            app.deleteSharedPreferences(name)
            root.deleteRecursively()
        }
    }

    private suspend fun withFixture(check: suspend Fixture.() -> Unit) {
        val fixture = Fixture(InstrumentationRegistry.getInstrumentation().targetContext.applicationContext)
        try {
            fixture.check()
        } finally {
            fixture.close()
        }
    }

    private fun File.writeZip(vararg entries: Pair<String, ByteArray>) {
        ZipOutputStream(outputStream()).use { zip ->
            for ((path, bytes) in entries) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }

    private fun deepSeekArchive(file: File) {
        file.writeZip(
            "manifest.json" to """{"export_format_version":3}""".toByteArray(),
            "chat_sessions/one.json" to """{"id":"one","title":"One","messages":[{"id":1,"role":"USER","fragments":[
                {"type":"REQUEST","content":"Image?"},{"type":"FILE","files":[
                {"is_image":true,"export_path":"chat_sessions/one_files/image.png"}]}]}]}""".toByteArray(),
            "chat_sessions/one_files/image.png" to png,
            "chat_sessions/two.json" to """{"id":"two","title":"Two","messages":[{"id":1,"role":"USER","fragments":[
                {"type":"REQUEST","content":"Another"}]}]}""".toByteArray(),
        )
    }

    @Test fun externalImagesKeepTheirBytesAndDuplicateImportsLeaveNoOrphans() = runBlocking {
        withFixture {
            val deepSeek = File(root, "deepseek.zip").also(::deepSeekArchive)
            val chatbox = File(root, "chatbox.zip")
            chatbox.writeZip(
                "manifest.json" to """{"format":"chatbox-backup","resources":[{"kind":"image",
                    "originalStorageKeys":["img"],"path":"resources/picture.png"}]}""".toByteArray(),
                "sessions/pic.json" to """{"id":"pic","name":"Image","messages":[{"id":"user","role":"user",
                    "contentParts":[{"type":"image","storageKey":"img"}]}]}""".toByteArray(),
                "resources/picture.png" to png,
            )
            val retained = mutableSetOf<String>()
            for ((file, id) in listOf(deepSeek to "deepseek-one", chatbox to "pic")) {
                val before = repo.conversationCount()
                val preview = repo.previewImport(file, root, ImportMode.MERGE)
                assertEquals(before, repo.conversationCount())
                assertEquals(retained, AttachmentFiles.ownedFileNames(this))
                assertEquals(0, preview.missingAttachments)
                val report = repo.importExternal(file, root, ImportMode.MERGE).first
                assertEquals(preview.added, report.conversations)
                assertEquals(0, report.droppedImages)
                assertTrue(report.failures.isEmpty())
                val image = repo.loadActivePath(id).single().attachments.single()
                retained += requireNotNull(image.path)
                val duplicate = repo.importExternal(file, root, ImportMode.MERGE).first
                assertEquals(report.conversations, duplicate.alreadyPresent)
                assertEquals(retained, AttachmentFiles.ownedFileNames(this))
                assertArrayEquals(png, AttachmentFiles.read(this, image.path))
            }
        }
    }

    @Test fun cancellingAfterParsingAnImageReleasesUncommittedFiles() = runBlocking {
        withFixture {
            val archive = File(root, "cancel.zip").also(::deepSeekArchive)
            val failure = runCatching {
                repo.importExternal(archive, root, ImportMode.MERGE) { fraction ->
                    if (fraction > 0f) {
                        assertEquals(1, AttachmentFiles.ownedFileNames(this).size)
                        throw CancellationException("Cancel before first batch")
                    }
                }
            }.exceptionOrNull()
            assertTrue(failure is CancellationException)
            assertEquals(0, repo.conversationCount())
            assertTrue(AttachmentFiles.ownedFileNames(this).isEmpty())
        }
    }

    private fun conversation(id: String, attachments: List<Attachment> = emptyList()) = BackupConversation(
        id, "Shared", "CREATIVE", createdAt = 1, updatedAt = 1,
        messages = listOf(BackupMessage("message-$id", role = "user", content = id, attachments = attachments, createdAt = 1)),
    )

    @Test fun immersiveBoundarySurvivesRepeatedActivationAndReplacementUntilDeletion() = runBlocking {
        withFixture {
            fun backup(since: Long?) = BackupFile(
                exportedAt = 100,
                conversations = listOf(conversation("a").copy(immersiveRoleplaySince = since)),
            )
            repo.importParsed(backup(null), ImportMode.MERGE)
            assertNull(labels.immersiveRoleplaySince("a"))
            val before = labels.immersiveRoleplayChanges.value
            repo.importParsed(backup(30L), ImportMode.REPLACE_SAME)
            assertTrue(labels.immersiveRoleplayChanges.value > before)
            assertEquals(30L, labels.immersiveRoleplaySince("a"))
            val enabled = labels.immersiveRoleplayChanges.value
            labels.enableImmersiveRoleplay("a", 60L)
            repo.importParsed(backup(10L), ImportMode.REPLACE_SAME)
            repo.importParsed(backup(null), ImportMode.REPLACE_SAME)
            assertEquals(enabled, labels.immersiveRoleplayChanges.value)
            assertEquals(30L, BranchLabelStore(this).immersiveRoleplaySince("a"))
            val exported = backupJson.decodeFromString<BackupFile>(repo.exportBackup()).conversations.single()
            assertEquals(30L, exported.immersiveRoleplaySince)
            val fork = requireNotNull(repo.forkConversation("message-a"))
            assertEquals(30L, labels.immersiveRoleplaySince(fork))
            repo.deleteConversations(listOf("a"))
            assertFalse(labels.isImmersiveRoleplay("a"))
            assertTrue(labels.isImmersiveRoleplay(fork))
        }
    }

    @Test fun inlineBackupCannotClaimAnExistingLocalFileByPath() = runBlocking {
        withFixture {
            val local = requireNotNull(AttachmentFiles.save(this, byteArrayOf(1, 2, 3), "image/png"))
            val image = Attachment(Attachment.Kind.IMAGE, "image", "image/png", Base64.getEncoder().encodeToString(png), path = local)
            val input = BackupFile(exportedAt = 1, conversations = listOf(conversation("new", listOf(image))))
            repo.importBackup(Json.encodeToString(input), ImportMode.MERGE)
            val imported = repo.loadActivePath("new").single().attachments.single()
            assertNotEquals(local, imported.path)
            assertArrayEquals(png, AttachmentFiles.read(this, imported.path))
            assertArrayEquals(byteArrayOf(1, 2, 3), AttachmentFiles.read(this, local))
        }
    }

    @Test fun replacePreservesBothIncomingConversationsAndPrioritizesId() = runBlocking {
        withFixture {
            val first = BackupFile(exportedAt = 1, conversations = listOf(conversation("a"), conversation("b")))
            val report = repo.importParsed(first, ImportMode.REPLACE_SAME)
            assertEquals(2, report.conversations)
            assertEquals(2, repo.conversationCount())
            assertEquals("a", repo.loadActivePath("a").single().content)
            assertEquals("b", repo.loadActivePath("b").single().content)

            val next = first.copy(conversations = listOf(conversation("a"), conversation("c"), conversation("d")))
            val restored = repo.importParsed(next, ImportMode.REPLACE_SAME)
            assertEquals(1, restored.preservedTitleConflicts)
            assertEquals(3, restored.conversations)
            assertEquals(3, repo.conversationCount())
            assertNull(repo.findConversation("b"))
            for (id in listOf("a", "c", "d")) assertEquals(id, repo.loadActivePath(id).single().content)
        }
    }

    @Test fun encryptedPreviewAuthenticatesAndRemovesTempFilesWithoutWriting() = runBlocking {
        withFixture {
            val image = Attachment(Attachment.Kind.IMAGE, "pic.png", "image/png", Base64.getEncoder().encodeToString(png))
            val input = BackupFile(exportedAt = 1, conversations = listOf(conversation("backup", listOf(image))))
            repo.importParsed(input, ImportMode.MERGE)
            val file = File(root, "encrypted.bak")
            val password = "preview-fixture".toCharArray()
            file.outputStream().use { repo.exportArchive(it, password) }
            withFixture {
                val original = BackupFile(exportedAt = 2, conversations = listOf(conversation("local")))
                repo.importParsed(original, ImportMode.MERGE)
                val scratch = File(root, "scratch").apply { mkdirs() }
                val rejected = runCatching {
                    repo.previewImport(file, scratch, ImportMode.REPLACE_SAME, "incorrect".toCharArray())
                }.exceptionOrNull()
                assertTrue(rejected is AppTextException)
                assertTrue(scratch.listFiles()!!.isEmpty())
                val replace = repo.previewImport(file, scratch, ImportMode.REPLACE_SAME, password)
                assertEquals(1, replace.replaced)
                val rename = repo.previewImport(file, scratch, ImportMode.RENAME, password)
                assertEquals(1, rename.added)
                assertEquals(0, rename.replaced)
                assertEquals(1, rename.titleConflicts)
                assertEquals(1, repo.conversationCount())
                assertEquals("local", repo.loadActivePath("local").single().content)
                assertTrue(scratch.listFiles()!!.isEmpty())
                assertTrue(AttachmentFiles.ownedFileNames(this).isEmpty())
            }
            password.fill('\u0000')
        }
    }

    @Test fun fullJsonRestoresBranchMetadataButSingleConversationDoesNotShareIt() = runBlocking {
        withFixture {
            val input = BackupFile(exportedAt = 1, conversations = listOf(conversation("source")))
            repo.importParsed(input, ImportMode.MERGE)
            labels.setConversationModelLock("source", "profile", "model")
            labels.setLabel("message-source", "Branch name")
            val shared = Json.decodeFromString<BackupFile>(requireNotNull(repo.exportConversation("source"))).conversations.single()
            assertNull(shared.modelLock)
            assertTrue(shared.branchLabels.isEmpty())
            val full = repo.exportBackup()
            withFixture {
                repo.importBackup(full, ImportMode.MERGE)
                assertEquals(ConversationModelLock("profile", "model"), labels.modelLockFor("source"))
                assertEquals("Branch name", labels.labelFor("message-source"))
            }
        }
    }
}
