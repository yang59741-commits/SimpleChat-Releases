package com.simplechat.app.data

import com.simplechat.app.R
import com.simplechat.app.adventure.AdventureBlueprint
import com.simplechat.app.data.archive.StreamingChatArchive
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.util.Base64
import java.util.zip.ZipFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StreamingBackupJsonTest {
    @get:Rule val temporary = TemporaryFolder()

    private val text = "一行\t\"引号\"\n第二行\r\n\\路径\\🌙\u0000{\"attachments\":[],\"data\":\"\"}"
    private val metadata = BackupFile(
        exportedAt = 123,
        stickyNotes = BackupStickyNotes(remindersEnabled = false),
        presets = listOf(BackupPreset("p1", text, text, createdAt = 1)),
    )
    private val conversation = BackupConversation(
        id = "c1", title = text, mode = "CREATIVE", systemPrompt = text, createdAt = 1, updatedAt = 2,
        enabledPresetIds = listOf("p1"), branchLabels = mapOf("m1" to text),
        immersiveRoleplaySince = 1_699_123_456_789L,
        messageDigests = listOf(BackupMessageDigest("m1", "sample", text, 2)),
        compactions = listOf(BackupCompaction("s1", "m1", text, 1, 2)),
    )
    private val message = BackupMessage(id = "m1", role = "user", content = text, createdAt = 1)
    private val original = Attachment(
        Attachment.Kind.ORIGINAL, "附件\".bin", "application/octet-stream", data = "", path = "blob", byteCount = 1,
    )

    private fun roundTrip(
        chats: List<BackupConversation>,
        resolve: (Attachment) -> File? = { error("No stored attachment") },
    ): BackupFile = runBlocking {
        val out = ByteArrayOutputStream()
        StreamingBackupJson.write(metadata, chats.size, out, load = { chats[it] }, resolve = resolve)
        backupJson.decodeFromString<BackupFile>(out.toString("UTF-8"))
    }

    @Test fun emptyConversationListPreservesMetadata() {
        assertEquals(metadata, roundTrip(emptyList()))
    }

    @Test fun unreadShelfIsBackedUpWithoutAnyConversations() = runBlocking {
        val book = AdventureBlueprint("unread", title = "星际", hook = "星光", background = "深夜", goal = "看星星")
        val shelfOnly = BackupFile(exportedAt = 12, adventureShelf = listOf(book))
        val json = ByteArrayOutputStream()
        StreamingBackupJson.write(shelfOnly, 0, json, load = { error("No chats") }, resolve = { null })
        assertEquals(shelfOnly, backupJson.decodeFromString<BackupFile>(json.toString("UTF-8")))
        val archive = temporary.newFile()
        StreamingChatArchive.write(
            shelfOnly, 0, archive.outputStream(), load = { error("No chats") },
            markdown = { null }, image = { null }, extras = emptyList(), progress = {},
        )
        ZipFile(archive).use { assertEquals(shelfOnly, StreamingChatArchive.metadata(it)) }
        assertEquals(listOf(R.string.adventure_shelf_title), shelfOnly.personalSections())
        assertEquals(1, shelfOnly.personalRecordCount())
    }

    @Test fun roundTripPreservesEscapesAndNestedListsInOrder() {
        val note = Attachment(Attachment.Kind.TEXT, text, data = text, sourceTruncated = true)
        val image = Attachment(Attachment.Kind.IMAGE, "sample", "image/png", "AQI=", width = 2, height = 1)
        val reply = BackupMessage(
            id = "m2", parentId = "m1", role = "assistant", content = text, active = false,
            reasoning = text, model = text, errorMessage = text, stopReason = text, createdAt = 2,
        )
        val chats = listOf(
            conversation.copy(messages = listOf(message.copy(attachments = listOf(note, image)), reply)),
            BackupConversation("c2", "empty", "ROLEPLAY", createdAt = 3, updatedAt = 4),
        )
        assertEquals(metadata.copy(conversations = chats), roundTrip(chats))
    }

    @Test fun storedAttachmentsRoundTripAcrossBase64BoundariesAndKeepImageMetadata() {
        val bytes = ByteArray(256 * 1024 + 1) { (it * 31).toByte() }
        val file = temporary.newFile().apply { writeBytes(bytes) }
        val image = Attachment(
            Attachment.Kind.IMAGE, "图", "image/png", data = "", width = 77, height = 55,
            path = "photo", byteCount = 12,
        )
        val photo = temporary.newFile().apply { writeBytes(byteArrayOf(-1, -2, -3, -4)) }
        fun withAttachments(vararg items: Attachment) =
            conversation.copy(messages = listOf(message.copy(attachments = items.toList())))
        val decoded = roundTrip(listOf(withAttachments(original, image))) {
            when (it.path) {
                original.path -> file
                image.path -> photo
                else -> error("Unexpected file")
            }
        }
        val expected = withAttachments(
            original.copy(path = null, data = Base64.getEncoder().encodeToString(bytes), byteCount = bytes.size),
            image.copy(path = null, data = Base64.getEncoder().encodeToString(photo.readBytes())),
        )
        assertEquals(metadata.copy(conversations = listOf(expected)), decoded)
    }

    @Test fun missingOriginalIsReportedInsteadOfWritingAnEmptyAttachment() {
        val chat = conversation.copy(messages = listOf(message.copy(attachments = listOf(original))))
        val failure = assertThrows(AppTextException::class.java) { roundTrip(listOf(chat)) { null } }
        assertEquals(R.string.backup_missing_attachment, failure.text.resId)
    }

    @Test fun originalLimitUsesActualBytesAcrossConversationsAndAcceptsTheExactLimit() {
        val limit = OriginalFileImport.MAX_INLINE_BYTES
        val block = ByteArray(8192) { it.toByte() }
        val file = temporary.newFile()
        file.outputStream().use { stream -> repeat(limit / block.size) { stream.write(block) } }
        val extra = temporary.newFile().apply { writeBytes(byteArrayOf(7)) }
        val sink = object : OutputStream() {
            var written = 0L
            var longestWrite = 0
            override fun write(b: Int) { written++ }
            override fun write(b: ByteArray, off: Int, len: Int) {
                written += len
                longestWrite = maxOf(longestWrite, len)
            }
        }
        var loaded = 0
        val failure = assertThrows(AppTextException::class.java) {
            runBlocking {
                StreamingBackupJson.write(
                    metadata, 2, sink,
                    load = { index ->
                        loaded++
                        // Allow buffered output to retain the last chunk while reading the next chat.
                        if (index == 1) assertTrue(sink.written >= limit)
                        val item = original.copy(path = "blob-$index")
                        conversation.copy(id = "c$index", messages = listOf(message.copy(attachments = listOf(item))))
                    },
                    resolve = { if (it.path == "blob-0") file else extra },
                )
            }
        }
        assertEquals(R.string.chat_original_json_limit, failure.text.resId)
        assertEquals(2, loaded)
        assertTrue(sink.longestWrite < limit)
    }
}
