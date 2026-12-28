package com.simplechat.app.data.archive

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.BackupConversation
import com.simplechat.app.data.BackupFile
import com.simplechat.app.data.ImportLimits
import com.simplechat.app.data.OriginalFileImport
import com.simplechat.app.data.limitedImport
import com.simplechat.app.data.readImportBytes
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

@OptIn(ExperimentalSerializationApi::class)
internal object StreamingChatArchive {
    private val json = Json { ignoreUnknownKeys = true }
    private val attachmentEntry = Regex("""attachments/[1-9][0-9]*\.(?:jpeg|png|webp|gif|bin)""")
    fun isAttachmentEntry(attachment: Attachment, path: String): Boolean =
        attachmentEntry.matches(path) && (attachment.isImage ||
            (attachment.isOriginal && path.endsWith(".bin") && OriginalFileImport.supportedMime(attachment.mime)))

    private fun conversationEntry(index: Int) = "conversations/${index + 1}.json"

    suspend fun write(
        metadata: BackupFile,
        count: Int,
        out: OutputStream,
        load: suspend (Int) -> BackupConversation,
        markdown: suspend (String) -> String?,
        image: (Attachment) -> InputStream?,
        extras: List<ChatArchive.ExtraFile>,
        progress: (Float) -> Unit,
    ) {
        val entries = List(count, ::conversationEntry)
        val stored = HashMap<String, String>()
        var attachmentNumber = 0
        var messages = 0
        var documents = 0
        ZipOutputStream(out.buffered()).use { zip ->
            fun entry(name: String, write: () -> Unit) {
                zip.putNextEntry(ZipEntry(name))
                write()
                zip.closeEntry()
            }
            fun externalize(a: Attachment): Attachment {
                if (!a.isBinary) return a.copy(path = null)
                val previous = a.path?.let(stored::get)
                if (previous != null) return a.copy(path = previous, data = "")
                if (a.data.isEmpty() && !a.isStored) {
                    if (a.isOriginal) throw AppTextException(R.string.backup_missing_attachment, a.name)
                    return a
                }
                val extension = if (a.isOriginal) "bin" else when (a.mime.lowercase()) {
                    "image/jpeg" -> "jpeg"
                    "image/png" -> "png"
                    "image/webp" -> "webp"
                    "image/gif" -> "gif"
                    else -> "bin"
                }
                val name = "attachments/${++attachmentNumber}.$extension"
                val input = image(a) ?: throw AppTextException(R.string.backup_missing_attachment, a.name)
                input.use { entry(name) { it.copyTo(zip) } }
                a.path?.let { stored[it] = name }
                return a.copy(path = name, data = "")
            }
            entry(ChatArchive.BACKUP) {
                json.encodeToStream(metadata.copy(conversations = emptyList(), conversationEntries = entries), zip)
            }
            entries.forEachIndexed { index, path ->
                val raw = load(index)
                val conv = raw.copy(messages = raw.messages.map { it.copy(attachments = it.attachments.map(::externalize)) })
                entry(path) { json.encodeToStream(conv, zip) }
                messages += conv.messages.size
                markdown(conv.id)?.let { doc ->
                    entry("markdown/" + ChatArchive.documentName(index + 1, conv.title)) { zip.write(doc.toByteArray()) }
                    documents++
                }
                progress((index + 1f) / (count + extras.size + 1))
            }
            extras.distinctBy { it.entryName }.forEachIndexed { index, extra ->
                if (extra.source.isFile) extra.source.inputStream().use { input -> entry(extra.entryName) { input.copyTo(zip) } }
                progress((count + index + 1f) / (count + extras.size + 1))
            }
            entry(ChatArchive.MANIFEST) {
                zip.write(buildJsonObject {
                    put("format", ChatArchive.FORMAT)
                    put("version", 2)
                    put("exportedAt", metadata.exportedAt)
                    put("conversations", count)
                    put("messages", messages)
                    put("documents", documents)
                }.toString().toByteArray())
            }
        }
        progress(1f)
    }

    fun metadata(zip: ZipFile): BackupFile? {
        val entry = zip.getEntry(ChatArchive.MANIFEST) ?: return null
        val bytes = zip.readImportBytes(entry, ImportLimits.MANIFEST)
        val manifest = try {
            json.parseToJsonElement(bytes.decodeToString()).jsonObject
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (manifest["format"]?.jsonPrimitive?.content != ChatArchive.FORMAT) return null
        if (bytes.size > 1024 * 1024) throw AppTextException(R.string.import_size_exceeded)
        when (manifest["version"]?.jsonPrimitive?.intOrNull) {
            1 -> return null
            2 -> Unit
            else -> damaged()
        }
        val backup: BackupFile = read(zip, ChatArchive.BACKUP)
        if (backup.format != BackupFile.FORMAT || backup.conversations.isNotEmpty() ||
            manifest["conversations"]?.jsonPrimitive?.intOrNull != backup.conversationEntries.size ||
            !backup.conversationEntries.withIndex().all { (i, path) -> path == conversationEntry(i) && zip.getEntry(path) != null }
        ) damaged()
        return backup
    }

    fun conversations(zip: ZipFile, metadata: BackupFile): Sequence<BackupConversation> =
        metadata.conversationEntries.asSequence().map { read<BackupConversation>(zip, it) }

    private inline fun <reified T> read(zip: ZipFile, name: String): T {
        val entry = zip.getEntry(name) ?: damaged()
        return try {
            val limit = if (name == ChatArchive.BACKUP) ImportLimits.BACKUP else ImportLimits.SESSION
            if (entry.size > limit) throw AppTextException(R.string.import_size_exceeded)
            zip.getInputStream(entry).limitedImport(limit).use { json.decodeFromStream<T>(it) }
        } catch (_: SerializationException) {
            damaged()
        }
    }

    private fun damaged(): Nothing = throw AppTextException(R.string.err_archive_damaged)
}
