package com.simplechat.app.data

import android.content.Context
import android.util.Base64
import com.simplechat.app.R
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * 图片与原件的**落盘存储**。
 *
 * ### 为什么要有它
 *
 * 附件与正文在同一行。Android 的 `CursorWindow` 只有 2MB，一行装不下整张图，
 * 那条会话就再也读不出来（`SQLiteBlobTooBigException`）—— 实测导入的历史里
 * 出现过单行 7.4MB，一点就闪退。
 *
 * 把字节搬到 `filesDir/attachments/` 之后：
 *
 * - 行里只剩几百字节 → **无论多少张图都不会超限**；
 * - 数据库不再被 base64 撑大（228MB 的归档导进来，库从几百兆降到几十兆）；
 * - 导入时那些"单张 / 单条 / 单次"的图片配额可以**全部取消**。
 *
 * ### 约定
 *
 * - 图片和音视频、PDF 原件按原始字节落盘，文本附件继续内联。
 * - JSON 备份按需读回 base64，流式归档直接复制文件。
 * - 文件缺失（用户清了数据目录）不抛异常：调用方按"原件缺失"处理。
 */
object AttachmentFiles {

    /** 相对 `filesDir` 的目录名。 */
    private const val Dir = "attachments"

    /** 落盘时的分块大小：与导入侧一致，避免自己变成一次大分配。 */
    private const val Chunk = 64 * 1024

    /**
     * 存一份附件字节，返回可以塞进 [Attachment.path] 的文件名。
     *
     * 用 UUID 命名而不是原始文件名：同一张图可能被多条消息引用，
     * 也可能有重名文件；UUID 让"文件名"变成纯标识，不承担语义。
     */
    fun save(context: Context, bytes: ByteArray, mime: String): String? = runCatching {
        val dir = dirOf(context)
        if (!dir.exists() && !dir.mkdirs()) return null
        val name = UUID.randomUUID().toString() + extensionOf(mime)
        File(dir, name).outputStream().use { out -> out.write(bytes) }
        name
    }.getOrNull()

    internal suspend fun saveStream(
        context: Context,
        input: java.io.InputStream,
        mime: String,
        maxBytes: Int? = null,
    ): String {
        val dir = dirOf(context)
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot create the attachment directory")
        val target = File(dir, UUID.randomUUID().toString() + extensionOf(mime))
        try {
            val task = currentCoroutineContext()
            target.outputStream().use { output ->
                val buffer = ByteArray(Chunk)
                var copied = 0L
                while (true) {
                    task.ensureActive()
                    val count = input.read(buffer)
                    if (count == -1) break
                    copied += count
                    if (maxBytes != null && copied > maxBytes) throw AppTextException(R.string.err_archive_damaged)
                    output.write(buffer, 0, count)
                }
                if (maxBytes != null && copied == 0L) throw AppTextException(R.string.err_archive_damaged)
            }
        } catch (e: Throwable) {
            target.delete()
            throw e
        }
        return target.name
    }

    /** 读回落盘的字节；文件不在返回 null。 */
    fun read(context: Context, name: String?): ByteArray? {
        val file = storedFile(context, name) ?: return null
        if (!file.isFile) return null
        return runCatching { file.readBytes() }.getOrNull()
    }

    /** 校验并返回落盘附件对应的只读文件句柄（沿用 canonical 路径边界校验，零越权风险）。 */
    fun resolveFile(context: Context, attachment: Attachment): File? {
        if (!attachment.isStored) return null
        val file = storedFile(context, attachment.path) ?: return null
        return file.takeIf { it.isFile }
    }

    @Volatile
    internal var onFileDeleted: ((String) -> Unit)? = null

    /** 删除落盘文件（消息 / 会话被删时调用）。 */
    fun delete(context: Context, name: String?) {
        val file = storedFile(context, name, chatOwned = true) ?: return
        if (file.isFile && file.delete()) {
            name?.let { onFileDeleted?.invoke(it) }
        }
    }

    /**
     * 把落盘附件的字节读回 [Attachment.data]，返回**可以内联**的副本。
     *
     * 两个地方必须过这一步：
     * 1. 构造请求（`toDataUrl()` 只认内联）；
     * 2. 导出备份（备份里图片是 base64 内联的，保持格式不变）。
     *
     * 读不到字节时返回原样（`data` 仍为空）—— 调用方按"原件缺失"处理，
     * 而不是让整次请求或导出失败。
     */
    fun materialize(context: Context, attachment: Attachment): Attachment {
        if (!attachment.isStored) return attachment
        val bytes = read(context, attachment.path) ?: return attachment
        return attachment.copy(
            data = Base64.encodeToString(bytes, Base64.NO_WRAP), path = null,
            byteCount = if (attachment.isOriginal) bytes.size else attachment.byteCount,
        )
    }

    /** 批量版本，见 [materialize]。 */
    fun materialize(context: Context, attachments: List<Attachment>): List<Attachment> {
        if (attachments.none { it.isStored }) return attachments
        return attachments.map { materialize(context, it) }
    }

    /**
     * 落盘附件的**字节数**（用于界面文案与 token 估算）。
     *
     * 内联的直接由 [Attachment.sizeBytes] 算；落盘的必须问文件系统，
     * 否则会算成 0 —— 那会让"这张图多大"显示错，也让 token 估算偏低。
     */
    fun sizeOf(context: Context, attachment: Attachment): Int {
        if (!attachment.isStored) return attachment.sizeBytes
        val size = storedFile(context, attachment.path)?.length() ?: return 0
        return size.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    internal fun ownedFileNames(context: Context): Set<String> =
        dirOf(context).listFiles().orEmpty().filter {
            java.nio.file.Files.isRegularFile(it.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)
        }.mapTo(HashSet()) { it.name }

    internal fun dirOf(context: Context): File = File(context.filesDir, Dir)

    private fun storedFile(context: Context, name: String?, chatOwned: Boolean = false): File? {
        if (name.isNullOrBlank()) return null
        return try {
            val root = dirOf(context).canonicalFile
            val file = File(root, name).canonicalFile
            // Image history owns its subdirectory. Chat can read those images but only releases its own files.
            file.takeIf {
                if (chatOwned) it.parentFile == root
                else it != root && it.toPath().startsWith(root.toPath())
            }
        } catch (_: IOException) {
            null
        }
    }

    /** 文件扩展名只由 MIME 决定，不使用上传或归档中的文件名。 */
    private fun extensionOf(mime: String): String = when (val type = mime.lowercase()) {
        "image/png" -> ".png"
        "image/webp" -> ".webp"
        "image/gif" -> ".gif"
        else -> OriginalFileImport.extensionForMime(type)?.let { ".$it" } ?: ".jpg"
    }
}
