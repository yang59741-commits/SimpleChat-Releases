package com.simplechat.app.data

import android.content.Context
import com.simplechat.app.R
import com.simplechat.app.data.archive.StreamingChatArchive
import com.simplechat.app.data.import.ExternalBackup

/** 外部解析器可能在 Room 事务前写图片。仅本次实际写出的文件可以被当作本地附件引用。 */
internal class ImportImages(
    private val context: Context,
    private val archive: ArchiveEntryReader? = null,
) {
    private val staged = mutableSetOf<String>()
    val stagedPaths: Set<String> get() = staged
    val streamsFromArchive: Boolean get() = archive != null

    val naming = ExternalBackup.ImportNaming(
        storeImage = { bytes, mime -> AttachmentFiles.save(context, bytes, mime)?.also(staged::add) },
    )

    suspend fun resolve(attachment: Attachment, created: MutableSet<String>): Attachment {
        val path = attachment.path ?: return attachment
        if (!attachment.isBinary) return attachment.copy(path = null)
        if (archive == null) {
            return if (attachment.isImage && path in staged) attachment else attachment.copy(path = null)
        }
        if (!StreamingChatArchive.isAttachmentEntry(attachment, path)) throw AppTextException(R.string.err_archive_damaged)
        val input = archive.open(path) ?: throw AppTextException(R.string.err_archive_damaged)
        val local = input.use {
            AttachmentFiles.saveStream(context, it, attachment.mime, if (attachment.isOriginal) OriginalFileImport.MAX_BYTES else ImportLimits.IMAGE)
        }
        created += local
        val restored = attachment.copy(path = local, data = "")
        return if (attachment.isOriginal) restored.copy(byteCount = AttachmentFiles.sizeOf(context, restored)) else restored
    }
}
