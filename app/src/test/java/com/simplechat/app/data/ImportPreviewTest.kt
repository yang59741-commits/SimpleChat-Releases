package com.simplechat.app.data

import com.simplechat.app.R
import com.simplechat.app.data.archive.ArchiveEncryption
import com.simplechat.app.data.archive.ChatArchive
import com.simplechat.app.data.import.ExternalBackup
import com.simplechat.app.db.LinkedConversationRow
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ImportPreviewTest {
    private val local = listOf(LinkedConversationRow("local", "Shared", 1))
    private fun conversation(id: String) = BackupConversation(id, "Shared", "CREATIVE", createdAt = 1, updatedAt = 1)

    private suspend fun preview(
        file: File,
        mode: ImportMode = ImportMode.REPLACE_SAME,
        password: CharArray? = null,
    ): ImportPreview {
        var missing = 0
        val naming = ExternalBackup.ImportNaming(
            previewOnly = true,
            missingAttachment = { missing++; "" },
            storeImage = { _, _ -> error("Preview must not save images") },
        )
        return withImportSource(file, requireNotNull(file.parentFile), password, naming, {}) { input ->
            input.preview(mode, local, {}) { missing }
        }
    }

    private fun File.archive(vararg entries: Pair<String, String>) {
        ZipOutputStream(outputStream()).use { output ->
            for ((path, data) in entries) {
                output.putNextEntry(ZipEntry(path))
                output.write(data.toByteArray())
                output.closeEntry()
            }
        }
    }

    @Test fun legacyZipAndPlainJsonUseTheSameSelectionRules() = runBlocking {
        val backup = BackupFile(exportedAt = 1, conversations = listOf(conversation("local"), conversation("other")))
        val file = File.createTempFile("preview-legacy-", ".bak")
        try {
            file.writeBytes(ChatArchive.write(backup, emptyList()))
            val replacement = preview(file)
            assertEquals(1, replacement.replaced)
            assertEquals(1, replacement.added)
            assertEquals(1, replacement.titleConflicts)
            file.writeText(backupJson.encodeToString(backup))
            assertEquals(replacement, preview(file))
            val merged = preview(file, ImportMode.MERGE)
            assertEquals(1, merged.skipped)
            assertEquals(1, merged.added)
            assertEquals(0, merged.replaced)
        } finally {
            file.delete()
        }
    }

    @Test fun encryptedPreviewCleansUpAfterRejectionAndChangingMode() = runBlocking {
        val dir = kotlin.io.path.createTempDirectory("preview-cipher-").toFile()
        val file = File(dir, "archive.scbackup")
        val password = "demo pass".toCharArray()
        try {
            val backup = BackupFile(exportedAt = 1, conversations = listOf(conversation("local")))
            ArchiveEncryption.encrypt(file.outputStream(), password).use { it.write(ChatArchive.write(backup, emptyList())) }
            val error = runCatching { preview(file, password = "incorrect".toCharArray()) }.exceptionOrNull()
            assertEquals(R.string.backup_password_invalid, (error as AppTextException).text.resId)
            assertEquals(listOf(file), dir.listFiles()!!.toList())
            assertEquals(1, preview(file, ImportMode.MERGE, password).skipped)
            assertEquals(1, preview(file, ImportMode.REPLACE_SAME, password).replaced)
            assertEquals(listOf(file), dir.listFiles()!!.toList())
        } finally {
            password.fill('\u0000')
            file.delete()
            dir.delete()
        }
    }

    @Test fun missingStreamedImageDoesNotConsumeTheOldConversation() = runBlocking {
        val image = Attachment(Attachment.Kind.IMAGE, "missing.png", "image/png", "", path = "attachments/1.png")
        val broken = conversation("broken").copy(messages = listOf(
            BackupMessage("msg", role = "user", content = "", attachments = listOf(image), createdAt = 1),
        ))
        val paths = listOf("conversations/1.json", "conversations/2.json")
        val file = File.createTempFile("preview-stream-", ".zip")
        try {
            file.archive(
                "manifest.json" to """{"format":"simplechat-archive","version":2,"conversations":2}""",
                "backup.json" to backupJson.encodeToString(BackupFile(exportedAt = 1, conversationEntries = paths)),
                paths[0] to backupJson.encodeToString(broken),
                paths[1] to backupJson.encodeToString(conversation("valid")),
            )
            val result = preview(file)
            assertEquals(1, result.unavailable)
            assertEquals(1, result.missingAttachments)
            assertEquals(1, result.replaced)
            assertEquals(0, result.added)
        } finally {
            file.delete()
        }
    }

    @Test fun streamingOriginalsCannotReadOutsideTheArchiveAttachmentDirectory() = runBlocking {
        val escaped = "attachments/../private.bin"
        val original = Attachment(Attachment.Kind.ORIGINAL, "clip.mp4", "video/mp4", "", path = escaped)
        val broken = conversation("broken").copy(messages = listOf(
            BackupMessage("msg", role = "user", content = "", attachments = listOf(original), createdAt = 1),
        ))
        val file = File.createTempFile("preview-original-", ".zip")
        val path = "conversations/1.json"
        try {
            file.archive(
                "manifest.json" to """{"format":"simplechat-archive","version":2,"conversations":1}""",
                "backup.json" to backupJson.encodeToString(BackupFile(exportedAt = 1, conversationEntries = listOf(path))),
                path to backupJson.encodeToString(broken),
                escaped to "forbidden",
            )
            val result = preview(file)
            assertEquals(1, result.unavailable)
            assertEquals(1, result.missingAttachments)
            assertEquals(0, result.replaced)
            val error = runCatching { ExternalBackup.parse(file.readBytes()) }.exceptionOrNull()
            assertEquals(R.string.err_archive_damaged, (error as AppTextException).text.resId)
        } finally {
            file.delete()
        }
    }

    @Test fun lazyDeepSeekCountsMissingImagesAndDocumentsAndUnreadableSessions() = runBlocking {
        val file = File.createTempFile("preview-deepseek-", ".zip")
        try {
            file.archive(
                "manifest.json" to """{"export_format_version":3}""",
                "chat_sessions/a.json" to """{"id":"a","title":"One","messages":[{"id":1,"role":"USER","fragments":[
                    {"type":"REQUEST","content":"Image?"},{"type":"FILE","files":[
                    {"is_image":true,"export_path":"no-image.png"},{"is_image":false,"file_name":"notes.txt"}]}]}]}""",
                "chat_sessions/b.json" to """{"id":"b","messages":[]}""",
            )
            val result = preview(file)
            assertEquals(1, result.added)
            assertEquals(1, result.unavailable)
            assertEquals(2, result.missingAttachments)
        } finally {
            file.delete()
        }
    }

    @Test fun chatboxDoesNotClaimZeroMissingFilesForAnUnreadableSession() = runBlocking {
        val file = File.createTempFile("preview-chatbox-", ".zip")
        try {
            file.archive(
                "manifest.json" to """{"format":"chatbox-backup","resources":[{"kind":"image",
                    "originalStorageKeys":["img"],"path":"picture.png"}]}""",
                "sessions/a.json" to """{"id":"a","name":"One","messages":[{"role":"user",
                    "contentParts":[{"type":"image","storageKey":"img"}]}]}""",
                "picture.png" to "Attachment listing only",
                "sessions/b.json" to "{",
            )
            val result = preview(file)
            assertEquals(1, result.added)
            assertEquals(1, result.unavailable)
            assertNull(result.missingAttachments)
        } finally {
            file.delete()
        }
    }
}
