package com.simplechat.app.data

import android.content.Context
import androidx.room.withTransaction
import com.simplechat.app.R
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.db.DraftAttachmentEntity
import com.simplechat.app.db.DraftEntity
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class ChatDraft(val text: String = "", val attachments: List<Attachment> = emptyList())

internal class ChatDraftStore(private val db: AppDatabase, private val context: Context) {
    private val dao = db.draftDao()

    suspend fun cleanOrphanOriginals() = OriginalDraftFiles.cleanPreviousSessions(context, dao)

    suspend fun releaseOriginals(removed: List<Attachment>) {
        val unused = removed.filter { OriginalDraftFiles.owns(it) && !dao.hasAttachmentPath(checkNotNull(it.path)) }
        if (unused.isNotEmpty()) OriginalDraftFiles.discard(context, unused)
    }

    private suspend fun readText(key: String) =
        readDraftText { offset, size -> dao.readTextChunk(key, offset, size) }

    suspend fun text(key: String): String? = db.withTransaction { readText(key) }

    suspend fun load(key: String): ChatDraft = db.withTransaction {
        val text = readText(key) ?: return@withTransaction ChatDraft()
        val raw = readDraftText { offset, size -> dao.readAttachmentChunk(key, offset, size) }
        ChatDraft(text, Attachments.decode(raw))
    }

    /** null 表示只改正文，空列表表示用户移除了全部附件。迁移到正式会话时一次提交两处变动。 */
    suspend fun save(
        key: String,
        text: String,
        changedAttachments: List<Attachment>? = null,
        moveFrom: String? = null,
    ) {
        val payload = if (changedAttachments.isNullOrEmpty()) null else withContext(Dispatchers.IO) {
            // 画室图片的原件可能在发送前被删除，草稿必须有自己的副本。
            val items = changedAttachments.map { item ->
                when {
                    OriginalDraftFiles.owns(item) -> item
                    item.isOriginal && item.isStored -> OriginalDraftFiles.copy(context, item, toDraft = true)
                    else -> AttachmentFiles.materialize(context, item)
                }
            }
            if (items.any { it.isStored && !OriginalDraftFiles.owns(it) }) throw AppTextException(R.string.attach_read_failed)
            Attachments.encode(items)?.encodeToByteArray()
        }
        db.withTransaction {
            val now = System.currentTimeMillis()
            val title = dao.findTitle(key)
            val body = draftForStorage(text)
            if (body == null && title == null && changedAttachments?.isEmpty() == true) {
                dao.clear(key)
            } else {
                dao.upsert(DraftEntity(key, body.orEmpty(), now, title))
                if (payload != null) dao.putAttachments(DraftAttachmentEntity(key, payload))
                else if (changedAttachments != null) dao.clearAttachments(key)
                if (body == null && title == null && payload == null) dao.clearIfEmpty(key)
            }
            if (moveFrom != null && moveFrom != key) {
                val priorTitle = dao.findTitle(moveFrom)
                dao.clear(moveFrom)
                if (priorTitle != null) dao.upsert(DraftEntity(moveFrom, "", now, priorTitle))
            }
        }
    }

    suspend fun saveTitle(key: String, title: String?) = db.withTransaction {
        val normalized = titleForStorage(title)
        val now = System.currentTimeMillis()
        val updated = dao.updateTitle(key, normalized, now)
        if (normalized == null) dao.clearIfEmpty(key)
        else if (updated == 0) dao.upsert(DraftEntity(key, "", now, normalized))
        Unit
    }
}

internal fun draftForStorage(text: String): String? = text.ifEmpty { null }

/** SQLite 按字节切片，全部拼回后再解码，以保留跨片的多字节字符及正文中的 NUL。 */
internal suspend fun readDraftText(readChunk: suspend (Int, Int) -> ByteArray?): String? {
    val chunkSize = 256 * 1024
    val first = readChunk(1, chunkSize) ?: return null
    if (first.size < chunkSize) return first.decodeToString()
    val bytes = ByteArrayOutputStream()
    bytes.write(first)
    do {
        val chunk = checkNotNull(readChunk(bytes.size() + 1, chunkSize))
        bytes.write(chunk)
    } while (chunk.size == chunkSize)
    return bytes.toString(Charsets.UTF_8.name())
}

/**
 * 待用标题的归一：`trim` 之后为空 / 全空白一律当**没起过名**。
 *
 * 空白标题比"新对话"更糟 —— 顶栏会空着一行，抽屉里那条也认不出来。
 */
internal fun titleForStorage(title: String?): String? = title?.trim()?.takeIf { it.isNotBlank() }
