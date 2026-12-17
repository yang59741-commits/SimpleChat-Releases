package com.simplechat.app.data

import android.content.Context
import android.net.Uri
import com.simplechat.app.R
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** 聊天原件入口，不走文档提取、PDF 渲染或音视频转码。 */
internal object OriginalFileImport {
    const val MAX_BYTES = 128 * 1024 * 1024
    const val MAX_INLINE_BYTES = 16 * 1024 * 1024

    private val formats = mapOf(
        "wav" to "audio/wav", "mp3" to "audio/mpeg", "m4a" to "audio/mp4",
        "aac" to "audio/aac", "ogg" to "audio/ogg", "oga" to "audio/ogg", "flac" to "audio/flac",
        "mp4" to "video/mp4", "webm" to "video/webm", "mov" to "video/quicktime",
        "pdf" to "application/pdf",
    )

    fun supportedMime(mime: String): Boolean = mime in formats.values

    internal fun extensionForMime(mime: String): String? = formats.entries.firstOrNull { it.value == mime }?.key

    suspend fun read(
        context: Context,
        uri: Uri,
        selected: List<Attachment>,
        mimeProblem: (String) -> Int?,
    ): Attachment {
        var completed: File? = null
        return try {
            withContext(Dispatchers.IO) {
                val directory = OriginalDraftFiles.directory(context)
                readOriginal(
                    directory,
                    AttachmentImport.displayName(context, uri).orEmpty(),
                    context.contentResolver.getType(uri).orEmpty(),
                    AttachmentImport.declaredSize(context, uri),
                    selected,
                    mimeProblem,
                ) { context.contentResolver.openInputStream(uri) }.also {
                    completed = File(directory, checkNotNull(it.path).removePrefix(OriginalDraftFiles.PREFIX))
                }
            }
        } catch (cancelled: CancellationException) {
            // 写完后切回调用方时也可能被取消，此时草稿还没有接管文件。
            completed?.let { withContext(NonCancellable + Dispatchers.IO) { it.delete() } }
            throw cancelled
        } catch (error: AppTextException) {
            throw error
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            val reason = if (error is IOException && error.message.orEmpty().contains("ENOSPC")) {
                R.string.chat_original_storage_full
            } else R.string.chat_original_unreadable
            throw AppTextException(reason).apply { initCause(error) }
        }
    }

    internal suspend fun readOriginal(
        directory: File,
        displayName: String,
        declaredMime: String,
        declaredSize: Long,
        selected: List<Attachment>,
        mimeProblem: (String) -> Int? = { null },
        open: () -> InputStream?,
    ): Attachment {
        val used = selected.filter { it.isOriginal }.sumOf {
            (it.byteCount.takeIf { count -> count > 0 } ?: it.sizeBytes.coerceAtLeast(0)).toLong()
        }
        val available = MAX_BYTES - used
        if (available <= 0 || declaredSize > available) throw AppTextException(R.string.chat_original_too_large)
        val name = displayName.substringAfterLast('/').substringAfterLast('\\').filterNot(Char::isISOControl).trim()
        val hint = when (val type = declaredMime.substringBefore(';').trim().lowercase()) {
            "audio/x-wav", "audio/wave" -> "audio/wav"
            "audio/mp3" -> "audio/mpeg"
            "audio/x-m4a" -> "audio/mp4"
            "audio/x-aac" -> "audio/aac"
            "application/ogg" -> "audio/ogg"
            "audio/x-flac" -> "audio/flac"
            else -> type
        }
        val extension = name.substringAfterLast('.', "").lowercase()
        // 录音机也可能把纯音频 MP4 保存为 .mp4，容器名本身无法区分音轨与视频。
        val mime = if (extension == "mp4" && hint == "audio/mp4") hint
            else formats[extension] ?: hint.takeIf(::supportedMime)
                ?: throw AppTextException(R.string.chat_original_unsupported)
        mimeProblem(mime)?.let { throw AppTextException(it) }
        currentCoroutineContext().ensureActive()
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
            throw IOException("Cannot create draft directory")
        }
        if (declaredSize > directory.usableSpace) throw AppTextException(R.string.chat_original_storage_full)
        val suffix = checkNotNull(extensionForMime(mime))
        val target = File(directory, "${UUID.randomUUID()}.$suffix")
        try {
            val size = open()?.use { it.copyBounded(target, available.toInt()) }
                ?: throw AppTextException(R.string.chat_original_unreadable)
            currentCoroutineContext().ensureActive()
            if (size < declaredSize || !matchesHeader(target, mime)) {
                throw AppTextException(R.string.chat_original_unreadable)
            }
            return Attachment(
                kind = Attachment.Kind.ORIGINAL,
                name = name.ifEmpty { "file.$suffix" },
                mime = mime,
                data = "",
                path = OriginalDraftFiles.PREFIX + target.name,
                byteCount = size,
            )
        } catch (error: Throwable) {
            target.delete()
            throw error
        }
    }

    // 云盘等提供者可能不报告大小。读到上限后必须再检查一个字节，不能悄悄发送文件前缀。
    private suspend fun InputStream.copyBounded(target: File, limit: Int): Int {
        val task = currentCoroutineContext()
        val buffer = ByteArray(64 * 1024)
        var copied = 0
        target.outputStream().use { output ->
            while (true) {
                task.ensureActive()
                val count = read(buffer, 0, minOf(buffer.size, limit - copied + 1))
                task.ensureActive()
                if (count < 0) break
                if (count == 0) throw AppTextException(R.string.chat_original_unreadable)
                if (copied + count > limit) throw AppTextException(R.string.chat_original_too_large)
                output.write(buffer, 0, count)
                copied += count
            }
        }
        return copied
    }

    internal fun matchesHeader(file: File, mime: String): Boolean {
        // WebM 的标记最远可从第 256 个偏移量开始，占 4 字节。
        val size = file.length()
        if (size < 5) return false
        val header = ByteArray(minOf(260L, size).toInt())
        DataInputStream(file.inputStream()).use { it.readFully(header) }
        return matchesHeader(header, mime)
    }

    // 仅核对容器标记，避免将改名的普通文件当成媒体或 PDF 提交。
    internal fun matchesHeader(bytes: ByteArray, mime: String): Boolean {
        if (bytes.size < 5) return false
        fun has(tag: String, start: Int = 0) = start + tag.length <= bytes.size &&
            tag.indices.all { bytes[start + it] == tag[it].code.toByte() }
        val sync = bytes[0].toInt() == -1
        val flags = bytes[1].toInt() and 0xff
        return when (mime) {
            "application/pdf" -> has("%PDF-")
            "audio/wav" -> has("RIFF") && has("WAVE", 8)
            "audio/mpeg" -> has("ID3") || (sync && (flags and 0xe6) == 0xe2)
            "audio/aac" -> has("ADIF") || (sync && (flags and 0xf6) == 0xf0)
            "audio/ogg" -> has("OggS")
            "audio/flac" -> has("fLaC")
            "video/webm" -> has("\u001aE\u00df\u00a3") && (4..minOf(256, bytes.size - 4)).any { has("webm", it) }
            "video/quicktime" -> has("ftypqt  ", 4) || has("moov", 4) || has("wide", 4) || has("mdat", 4)
            "audio/mp4", "video/mp4" -> has("ftyp", 4) && bytes.size >= 12 &&
                (has("iso", 8) || has("mp4", 8) || has("avc1", 8) || has("dash", 8) ||
                    has(if (mime == "audio/mp4") "M4A " else "M4V ", 8))
            else -> false
        }
    }
}
