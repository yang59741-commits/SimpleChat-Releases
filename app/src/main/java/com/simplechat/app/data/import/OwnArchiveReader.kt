package com.simplechat.app.data.import

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.ImportBudget
import com.simplechat.app.data.ImportLimits
import com.simplechat.app.data.readImportBytes
import com.simplechat.app.data.BackupFile
import com.simplechat.app.data.OriginalFileImport
import com.simplechat.app.data.archive.ChatArchive
import java.util.Base64
import java.util.zip.ZipFile

/**
 * 读本应用自己的 ZIP 归档（`manifest.json` + `backup.json`）。
 *
 * 返回 null 表示"不是我们的包"，调用方再识别外部格式。
 * 同一份 `BackupFile` 模型贯穿两种导出形态，所以这里不需要任何映射。
 */
internal fun readOwnArchive(zip: ZipFile): BackupFile? {
    val streaming = com.simplechat.app.data.archive.StreamingChatArchive
    val metadata = streaming.metadata(zip)
    if (metadata != null) {
        // This explicit materializing API also supports callers that do not own a Room repository.
        val media = ImportBudget(ImportLimits.INLINE_TOTAL)
        val conversations = streaming.conversations(zip, metadata).map { conversation ->
            conversation.copy(messages = conversation.messages.map { message ->
                message.copy(attachments = message.attachments.map { a ->
                    val path = a.path ?: return@map a
                    if (!streaming.isAttachmentEntry(a, path)) throw AppTextException(R.string.err_archive_damaged)
                    val entry = zip.getEntry(path) ?: throw AppTextException(R.string.err_archive_damaged)
                    if (entry.size <= 0) throw AppTextException(R.string.err_archive_damaged)
                    val limit = if (a.isOriginal) OriginalFileImport.MAX_INLINE_BYTES else ImportLimits.IMAGE
                    val bytes = zip.readImportBytes(entry, limit, media)
                    a.copy(
                        path = null, data = Base64.getEncoder().encodeToString(bytes),
                        byteCount = if (a.isOriginal) bytes.size else a.byteCount,
                    )
                })
            })
        }.toList()
        return metadata.copy(conversations = conversations, conversationEntries = emptyList())
    }
    return ChatArchive.readBackupJson { name ->
        // 读单个条目失败（包被截断）不该把整次导入变成一句英文异常：
        // 读不到就当"不是我们的归档"，交给后面的分支给出更准确的判断
        val limit = if (name == ChatArchive.MANIFEST) ImportLimits.MANIFEST else ImportLimits.BACKUP
        try {
            zip.getEntry(name)?.let { entry -> zip.readImportBytes(entry, limit) }
        } catch (_: java.io.IOException) {
            null
        }
    }
}
