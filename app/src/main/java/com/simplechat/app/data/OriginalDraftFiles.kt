package com.simplechat.app.data

import android.content.Context
import com.simplechat.app.R
import com.simplechat.app.db.DraftDao
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 草稿有独立的目录项。撤销编辑、发送事务回滚和删除历史消息都不会破坏另一份引用。 */
internal object OriginalDraftFiles {
    private const val ROOT = "drafts/"
    private val session = UUID.randomUUID().toString()
    val PREFIX = "$ROOT$session/"

    fun directory(context: Context) = File(AttachmentFiles.dirOf(context), PREFIX)

    fun owns(item: Attachment) = item.isOriginal && item.path?.startsWith(ROOT) == true

    fun checkedFile(context: Context, item: Attachment): File {
        val file = AttachmentFiles.resolveFile(context, item) ?: throw AppTextException(R.string.chat_original_unreadable)
        val size = file.length()
        if (size > OriginalFileImport.MAX_BYTES) throw AppTextException(R.string.chat_original_too_large)
        try {
            if ((item.byteCount > 0 && size != item.byteCount.toLong()) ||
                !OriginalFileImport.matchesHeader(file, item.mime)
            ) throw AppTextException(R.string.chat_original_unreadable)
        } catch (e: IOException) {
            throw AppTextException(R.string.chat_original_unreadable).apply { initCause(e) }
        }
        return file
    }

    // 应用内的原件只读。优先为同一份字节创建硬链接，存储不支持时再按块复制。
    fun copy(context: Context, item: Attachment, toDraft: Boolean): Attachment {
        val source = checkedFile(context, item)
        val directory = if (toDraft) directory(context) else AttachmentFiles.dirOf(context)
        val suffix = OriginalFileImport.extensionForMime(item.mime) ?: throw AppTextException(R.string.chat_original_unsupported)
        val target = File(directory, "${UUID.randomUUID()}.$suffix")
        try {
            if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) throw IOException()
            if (!link(target, source)) {
                if (source.length() > directory.usableSpace) throw AppTextException(R.string.chat_original_storage_full)
                source.copyTo(target, bufferSize = 64 * 1024)
            }
            val path = if (toDraft) PREFIX + target.name else target.name
            return item.copy(path = path, data = "", byteCount = target.length().toInt())
        } catch (e: IOException) {
            target.delete()
            val reason = if (e.isStorageFull()) R.string.chat_original_storage_full else R.string.chat_original_unreadable
            throw AppTextException(reason).apply { initCause(e) }
        }
    }

    private fun link(target: File, source: File): Boolean = try {
        Files.createLink(target.toPath(), source.toPath())
        true
    } catch (_: UnsupportedOperationException) {
        false
    } catch (_: IOException) {
        false
    }

    suspend fun discard(context: Context, items: List<Attachment>) = withContext(Dispatchers.IO) {
        val root = File(AttachmentFiles.dirOf(context), ROOT).canonicalFile
        items.filter(::owns).forEach { item ->
            val file = AttachmentFiles.resolveFile(context, item) ?: return@forEach
            if (file.parentFile?.parentFile == root) file.delete()
        }
    }

    /** 仅检查上次进程留下的文件。本次选择中或尚未刷入 Room 的草稿不能被启动清理误删。 */
    suspend fun cleanPreviousSessions(context: Context, dao: DraftDao) = withContext(Dispatchers.IO) {
        val root = File(AttachmentFiles.dirOf(context), ROOT)
        for (dir in root.listFiles().orEmpty()) {
            if (dir.name == session || !Files.isDirectory(dir.toPath(), NOFOLLOW_LINKS)) continue
            for (file in dir.listFiles().orEmpty()) {
                if (Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) && !dao.hasAttachmentPath("$ROOT${dir.name}/${file.name}")) {
                    file.delete()
                }
            }
            dir.delete()
        }
    }
}
