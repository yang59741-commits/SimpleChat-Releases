package com.simplechat.app.data

import android.content.Context
import android.util.Base64
import androidx.room.withTransaction
import com.simplechat.app.R
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.db.AttachmentRefDao
import com.simplechat.app.db.AttachmentRefEntity
import com.simplechat.app.db.MessageEntity
import com.simplechat.app.media.SilentSpeechCondenser
import com.simplechat.app.media.SpeechCondenseCache
import com.simplechat.app.media.SpeechTableSummaryCache
import com.simplechat.app.net.ChatUploads
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class AttachmentChanges {
    val released = mutableSetOf<String>()
    val created = mutableSetOf<String>()
    val deletedMessages = mutableSetOf<String>()
}

internal fun MessageEntity.storedPaths(): List<String> =
    Attachments.decode(attachments).mapNotNull { it.path }.distinct()

internal suspend fun AttachmentRefDao.registerAttachmentPaths(id: String, paths: Collection<String>) {
    if (paths.isNotEmpty()) upsertAll(paths.map { AttachmentRefEntity(it, id) })
}

internal class ChatMessageAssets(
    private val db: AppDatabase,
    private val context: Context,
    private val tableSummaryCache: SpeechTableSummaryCache,
    private val condenseCache: SpeechCondenseCache,
    private val speechCondenser: SilentSpeechCondenser?,
) {
    private val attachmentRefs = db.attachmentRefDao()

    // External import can stage image files before the corresponding Room transaction begins.
    private val stagedImportLock = Mutex()

    suspend fun cleanOrphanAttachments() = stagedImportLock.withLock {
        val candidates = withContext(Dispatchers.IO) { AttachmentFiles.ownedFileNames(context) }
        deleteUnreferencedFiles(candidates)
    }

    suspend fun <T> withStagedImport(block: suspend (ImportImages) -> T): T = stagedImportLock.withLock {
        val images = ImportImages(context)
        try {
            block(images)
        } finally {
            deleteUnreferencedFiles(images.stagedPaths)
        }
    }

    suspend fun clearSpeechHistory(
        container: com.simplechat.app.AppContainer?,
        cache: com.simplechat.app.media.CloudSpeechCache,
    ) {
        speechCondenser?.cancelAllRequests()
        container?.speechNotes?.clear()
        tableSummaryCache.clear()
        condenseCache.clear()
        cache.clear()
    }

    suspend fun <T> withAttachmentCleanup(write: suspend (AttachmentChanges) -> T): T {
        val files = AttachmentChanges()
        val result = try {
            db.withTransaction { write(files) }
        } catch (error: Throwable) {
            // 事务回滚不能撤销本批已写入文件系统的图片。
            deleteUnreferencedFiles(files.created)
            throw error
        }
        if (files.deletedMessages.isNotEmpty()) {
            withContext(NonCancellable) {
                speechCondenser?.let { files.deletedMessages.forEach(it::cancelRequests) }
                (context.applicationContext as? com.simplechat.app.App)?.container?.speechNotes?.removeMessages(files.deletedMessages)
                tableSummaryCache.removeMessages(files.deletedMessages)
                condenseCache.removeMessages(files.deletedMessages)
            }
        }
        deleteUnreferencedFiles(files.released)
        return result
    }

    private suspend fun deleteUnreferencedFiles(candidates: Set<String>) {
        if (candidates.isEmpty()) return
        withContext(NonCancellable + Dispatchers.IO) {
            // 业务事务已提交；复查和删文件共用一个写事务，避免并发分叉在两步之间登记。
            try {
                db.withTransaction {
                    candidates.chunked(900).forEach { paths ->
                        val referenced = attachmentRefs.sharedPaths(paths).toHashSet()
                        paths.filterNot(referenced::contains).forEach { AttachmentFiles.delete(context, it) }
                    }
                }
            } catch (error: android.database.sqlite.SQLiteException) {
                // 已提交的导入不能因为事后文件清理失败而被当成写入失败再执行一次。
                android.util.Log.w(ImportLogTag, "无法清理已无引用的附件", error)
            }
        }
    }

    /** 在序列化消息前落盘，避免大批图片或直传原件反复转成整条 JSON、撑满数据库单行。 */
    suspend fun offload(attachments: List<Attachment>, created: MutableSet<String>): List<Attachment> {
        if (attachments.none { it.isBinary && (!it.isStored || OriginalDraftFiles.owns(it)) }) return attachments
        return attachments.map { attachment ->
            if (OriginalDraftFiles.owns(attachment)) {
                val stored = OriginalDraftFiles.copy(context, attachment, toDraft = false)
                created.add(checkNotNull(stored.path))
                return@map stored
            }
            if (!attachment.isBinary || attachment.isStored) return@map attachment
            if (attachment.isOriginal) {
                if (!OriginalFileImport.supportedMime(attachment.mime)) throw AppTextException(R.string.chat_original_unreadable)
                if (attachment.sizeBytes > OriginalFileImport.MAX_BYTES) throw AppTextException(R.string.chat_original_too_large)
            }
            val bytes = try {
                Base64.decode(attachment.data, Base64.NO_WRAP)
            } catch (error: IllegalArgumentException) {
                if (attachment.isOriginal) throw AppTextException(R.string.chat_original_unreadable)
                return@map attachment
            }
            if (attachment.isOriginal) {
                if (!OriginalFileImport.matchesHeader(bytes, attachment.mime)) {
                    throw AppTextException(R.string.chat_original_unreadable)
                }
                if (bytes.size > OriginalFileImport.MAX_BYTES) throw AppTextException(R.string.chat_original_too_large)
            }
            val stored = AttachmentFiles.saveStream(context, bytes.inputStream(), attachment.mime)
            created.add(stored)
            attachment.copy(data = "", path = stored, byteCount = if (attachment.isOriginal) bytes.size else 0)
        }
    }

    /** 把落盘附件的字节读回内存，供构造请求 / 导出备份使用（都在 IO 上做）。 */
    suspend fun materialize(attachments: List<Attachment>): List<Attachment> =
        if (attachments.none { it.isStored }) attachments
        else withContext(Dispatchers.IO) { AttachmentFiles.materialize(context, attachments) }

    /** 本轮只登记文件，网络层在实际写请求时才打开原件。旧版内联数据仍可直接发送。 */
    suspend fun prepareOriginalUploads(attachments: List<Attachment>, uploads: ChatUploads): List<Attachment> =
        withContext(Dispatchers.IO) {
            var total = 0L
            attachments.map { item ->
                val file = if (item.isStored) OriginalDraftFiles.checkedFile(context, item) else null
                val size = file?.length() ?: item.sizeBytes.toLong()
                total += size
                if (total > OriginalFileImport.MAX_BYTES) throw AppTextException(R.string.chat_original_too_large)
                if (file == null) item
                else item.copy(data = uploads.register(file, size), path = null, byteCount = size.toInt())
            }
        }

    /**
     * 构造请求前整理附件：**字节读回内存 + 图片按真实内容校正**。
     *
     * 两件事合成一个入口，是因为它们在请求链路上本来就是同一步：
     * 读字节 → 判格式 → 必要时转码 → 回 base64。为什么要按内容判断、为什么要转码，
     * 见 [ApiImage]：历史里的图片可能是服务端不认的格式，而**每一轮都会重发**，
     * 一张坏图能让整个会话永远发不出去。
     *
     * @return 可内联的附件 + 无法读取的图片序号（从 0 起，不包含文本附件）。宁可少一张图，
     *   也不能让整轮请求 400 —— 丢弃数量由调用方如实告诉用户。
     */
    suspend fun prepareRequestAttachments(
        attachments: List<Attachment>,
    ): Pair<List<Attachment>, List<Int>> {
        if (attachments.isEmpty()) return attachments to emptyList()
        return withContext(Dispatchers.IO) {
            val missing = mutableListOf<Int>()
            var ordinal = 0
            val prepared = attachments.mapNotNull { attachment ->
                if (!attachment.isImage) return@mapNotNull attachment
                val imageIndex = ordinal++
                val bytes = if (attachment.isStored) {
                    AttachmentFiles.read(context, attachment.path)
                } else {
                    runCatching { Base64.decode(attachment.data, Base64.NO_WRAP) }.getOrNull()
                }
                val image = bytes?.let { ApiImage.prepare(it) }
                if (image == null) {
                    missing += imageIndex
                    null
                } else {
                    attachment.copy(mime = image.mediaType, data = image.base64, path = null)
                }
            }
            prepared to missing
        }
    }
}

/** 附件列的截断长度：40 万字符 ≈ 300KB 图，远小于 2MB 的 CursorWindow。 */
internal const val CappedAttachmentsChars = 400_000
