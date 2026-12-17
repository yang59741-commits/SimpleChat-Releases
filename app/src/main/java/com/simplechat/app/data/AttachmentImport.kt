package com.simplechat.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.util.Base64
import androidx.core.content.FileProvider
import com.simplechat.app.R
import com.simplechat.app.data.import.DocumentTextExtractors
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 把用户选中的图片/文件变成一条 [Attachment]。
 *
 * 全部在 IO 线程上做：一张 4000×3000 的照片解码 + 压缩要几百毫秒，
 * 放主线程就是一次肉眼可见的卡顿。
 */
object AttachmentImport {

    /**
     * 图片压缩后的最长边。
     *
     * 官方 Vision 指南写得很清楚：图片在推理前会被统一缩到
     * 「总像素约等于 1300×1300」 —— 本地留更大的副本**不会**让模型看得更清，
     * 只会让数据库和请求体白白变大。留 1600 是给服务端缩放留一点余量。
     */
    private const val IMAGE_MAX_SIDE = 1600

    private const val JPEG_QUALITY = 88

    /** 文本附件上限。超过就拒绝，而不是发一个把上下文挤爆的请求。 */
    const val TEXT_MAX_CHARS = 100_000

    /** 图片原始文件上限（超过直接拒绝，避免解码时 OOM）。 */
    private const val IMAGE_MAX_BYTES = 24L * 1024 * 1024

    // ── 拍照 ──────────────────────────────────────────────

    /**
     * 给「拍照」开一个空的**中转文件**，返回可交给相机 App 的 URI。
     *
     * 必须走 FileProvider：从 Android 7 起直接传 `file://` 会抛
     * `FileUriExposedException`。返回的是**空文件**，相机负责往里写。
     */
    fun newCaptureUri(context: Context): Uri {
        val dir = File(context.cacheDir, "captures").apply { mkdirs() }
        val file = File(dir, "capture-${System.currentTimeMillis()}.jpg")
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    /**
     * 拍完就删 —— 它只是中转。
     *
     * 照片已经被解码、压到 1600px、转 base64 落库了，中转文件没有留下的理由。
     * 失败也静默：删不掉最多是占一点缓存，不该为此打扰用户。
     */
    fun discardCapture(context: Context, uri: Uri) {
        runCatching { context.contentResolver.delete(uri, null, null) }
    }

    // ── 图片 ──────────────────────────────────────────────

    suspend fun image(context: Context, uri: Uri): Result<Attachment> =
        withContext(Dispatchers.IO) {
            runCatching {
                val declared = declaredSize(context, uri)
                if (declared > IMAGE_MAX_BYTES) throw AppTextException(R.string.err_image_too_big)

                val decoded = decodeImage(context, uri)
                val keepTransparency = com.simplechat.app.media.MediaApi.hasTransparentPixels(decoded)
                val output = if (keepTransparency) decoded else flatten(decoded)
                val bytes = ByteArrayOutputStream().use { out ->
                    if (keepTransparency) {
                        output.compress(Bitmap.CompressFormat.PNG, 100, out)
                    } else {
                        output.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
                    }
                    out.toByteArray()
                }
                val defaultName = if (keepTransparency) "image.png" else "image.jpg"
                val mime = if (keepTransparency) "image/png" else "image/jpeg"

                Attachment(
                    kind = Attachment.Kind.IMAGE,
                    name = displayName(context, uri) ?: defaultName,
                    mime = mime,
                    data = Base64.encodeToString(bytes, Base64.NO_WRAP),
                    width = output.width,
                    height = output.height,
                )
            }
        }

    /**
     * 解码并**按需缩小**。
     *
     * API 28+ 用 `ImageDecoder`：它会顺带把 EXIF 方向摆正，
     * 手机竖着拍的照片才不会躺着进模型。
     * API 26–27 回落到 `BitmapFactory`，方向要自己读 EXIF 补。
     */
    @Suppress("DEPRECATION")
    internal fun decodeImage(context: Context, uri: Uri, maxSide: Int = IMAGE_MAX_SIDE): Bitmap {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                // 软件位图才画得进 Canvas（硬件位图不允许被绘制到别的画布上）
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width
                val h = info.size.height
                val scale = maxSide.toFloat() / max(w, h).coerceAtLeast(1)
                if (scale < 1f) {
                    decoder.setTargetSize(
                        (w * scale).toInt().coerceAtLeast(1),
                        (h * scale).toInt().coerceAtLeast(1),
                    )
                }
            }
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val sample = sampleSize(bounds.outWidth, bounds.outHeight, maxSide)

        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val raw = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        } ?: throw AppTextException(R.string.err_image_read)

        val degrees = context.contentResolver.openInputStream(uri)?.use { input ->
            when (ExifInterface(input).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } ?: 0f

        if (degrees == 0f) return raw
        val matrix = Matrix().apply { postRotate(degrees) }
        return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
    }

    private fun sampleSize(width: Int, height: Int, maxSide: Int): Int {
        var sample = 1
        var longest = max(width, height)
        while (longest / 2 >= maxSide) {
            sample *= 2
            longest /= 2
        }
        return sample
    }

    /** 压到白底上：JPEG 没有透明通道，直接压会让透明区域变成黑块。 */
    private fun flatten(src: Bitmap): Bitmap {
        if (!src.hasAlpha()) return src
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        Canvas(out).apply {
            drawColor(Color.WHITE)
            drawBitmap(src, 0f, 0f, null)
        }
        return out
    }

    // ── 纯文本文件 ────────────────────────────────────────

    /**
     * 读一个纯文本文件。
     *
     * 刻意**按 UTF-8 严格解码**：二进制文件用宽松解码也能出一堆字符，
     * 那种"垃圾进上下文"比直接报错糟糕得多 —— 用户看不出发出去的是乱的。
     */
    suspend fun text(context: Context, uri: Uri): Result<Attachment> =
        withContext(Dispatchers.IO) {
            runCatching {
                val name = displayName(context, uri) ?: Res.get(R.string.attach_default_text_name)
                val raw = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw AppTextException(R.string.err_file_read)
                if (raw.size > TEXT_MAX_CHARS * 4) {
                    throw AppTextException(R.string.err_file_too_big, TEXT_MAX_CHARS * 4 / 1024)
                }

                val text = runCatching { decodePlainText(raw) }
                    .getOrElse { throw AppTextException(R.string.err_not_plain_text) }

                if (text.length > TEXT_MAX_CHARS) {
                    throw AppTextException(R.string.err_text_too_long, text.length, TEXT_MAX_CHARS)
                }
                if (text.isBlank()) throw AppTextException(R.string.err_file_empty)

                Attachment(
                    kind = Attachment.Kind.TEXT,
                    name = name,
                    mime = "text/plain",
                    data = text,
                )
            }
        }

    // ── 文档：docx/epub/pptx/xlsx 出文本，pdf 优先抽文本（API 35+）否则转图片 ──

    /** 扫描件 / API 34 及以下回落为图片时，最多渲染几页。每页 ≈ 1024 token，再多会一口吃掉上下文。 */
    internal const val PDF_MAX_PAGES = 12

    /** Android 15+ 原生文本抽取最多扫描的页数。 */
    private const val PDF_TEXT_MAX_PAGES = 200

    /** 判定为「文本型 PDF」所需的最低有效非空白字符数，低于此值视为扫描件回落图片渲染。 */
    private const val PDF_MIN_TEXT_NON_WHITESPACE = 40

    private const val PDF_MAX_BYTES = 40L * 1024 * 1024

    /** 导入文档的结果：可能产出多个附件（扫描版 PDF 一页一张图）。 */
    data class DocumentImport(
        val attachments: List<Attachment>,
        /** 有损的地方，如实告诉用户。null 表示无损。 */
        val note: String? = null,
    )

    /**
     * 导入一份「文档」附件。
     *
     * | 格式 | 做法 |
     * |---|---|
     * | `.docx` / `.epub` / `.pptx` / `.xlsx` | 零依赖 ZIP + XML 抽取正文，任何模型都能读 |
     * | `.pdf` | Android 15+ 优先用 `PdfRenderer.Page.getTextContents()` 零依赖抽全文（突破 12 页限制且不依赖视觉模型）；扫描件或低版本系统自动回落为最多 12 页 JPEG 图片 |
     *
     * 识别格式看**文件头**，不看扩展名：用户手里的文件叫什么名字都有可能。
     */
    internal class PdfRangeRequired(val total: Int) : Exception()
    internal fun parsePdfRange(text: String, total: Int): IntRange? {
        val parts = text.trim().split(Regex("""\s*[-–—]\s*"""))
        if (parts.size !in 1..2) return null
        val first = parts.first().toIntOrNull() ?: return null
        val last = parts.last().toIntOrNull() ?: return null
        return (first..last).takeIf { first in 1..total && last in first..total && last - first < PDF_MAX_PAGES }
    }

    suspend fun document(context: Context, uri: Uri, pdfRange: IntRange? = null): Result<DocumentImport> =
        withContext(Dispatchers.IO) {
            runCatching {
                val head = readHead(context, uri, 8)
                if (head.isEmpty()) throw AppTextException(R.string.err_file_read)

                when {
                    head.startsWithAscii("%PDF") -> importPdf(context, uri, pdfRange)
                    head.startsWithBytes(0x50, 0x4B) -> importZipDocument(context, uri)
                    // OLE 复合文档 = 上古 .doc / .xls / .ppt
                    head.startsWithBytes(0xD0, 0xCF, 0x11, 0xE0) ->
                        throw AppTextException(R.string.err_doc_legacy)

                    /*
                     * 剩下的**一律按纯文本试**（md / txt / json / 代码…）。
                     *
                     * 刻意不做 MIME / 扩展名白名单：`.md` 在不同设备上被报成
                     * `text/markdown`、`text/x-markdown` 甚至
                     * `application/octet-stream`，按名单过滤只会让用户
                     * "根本看不到自己的文件"。真正的把关是**严格 UTF-8 解码** ——
                     * 二进制文件会在这里直接报错。
                     */
                    else -> DocumentImport(listOf(text(context, uri).getOrThrow()))
                }
            }
        }

    private fun importPdf(context: Context, uri: Uri, pdfRange: IntRange?): DocumentImport {
        val declared = declaredSize(context, uri)
        if (declared > PDF_MAX_BYTES) throw AppTextException(R.string.err_pdf_too_big)

        val descriptor = context.contentResolver.openFileDescriptor(uri, "r")
            ?: throw AppTextException(R.string.err_pdf_open)
        val name = displayName(context, uri) ?: "document.pdf"

        descriptor.use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                val total = renderer.pageCount
                if (total <= 0) throw AppTextException(R.string.err_pdf_no_pages)

                // Android 15+ (API 35+) 优先原生零依赖抽文本，彻底突破 12 页与视觉模型限制
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                    tryExtractPdfTextApi35(renderer, name, total)?.let { return it }
                }

                // 扫描件或 API < 35：自动回落为逐页渲染图片（最多 12 页）
                if (pdfRange == null && total > PDF_MAX_PAGES) throw PdfRangeRequired(total)
                val pages = pdfRange ?: 1..total
                require(pages.first in 1..total && pages.last in pages.first..total && pages.last - pages.first < PDF_MAX_PAGES)
                val out = pages.map { number -> renderPdfPage(renderer, name, number - 1) }
                val note = if (pages.count() < total) Res.get(R.string.di_pdf_selected, pages.first, pages.last, total) else null
                return DocumentImport(out, note)
            }
        }
    }

    private fun renderPdfPage(renderer: PdfRenderer, name: String, index: Int): Attachment =
        renderer.openPage(index).use { page ->
            // 渲染到约 1600px 长边，和图片附件同一套规格
            val scale = IMAGE_MAX_SIDE.toFloat() / max(page.width, page.height).coerceAtLeast(1)
            val w = (page.width * scale).toInt().coerceAtLeast(1)
            val h = (page.height * scale).toInt().coerceAtLeast(1)

            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            // PDF 页面本身是透明的，不铺白底会压出黑块（和图片附件同一个坑）
            Canvas(bitmap).drawColor(Color.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

            val bytes = ByteArrayOutputStream().use { buffer ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, buffer)
                buffer.toByteArray()
            }
            bitmap.recycle()

            Attachment(
                kind = Attachment.Kind.IMAGE,
                name = Res.get(R.string.pdf_page_name, name, index + 1),
                mime = "image/jpeg",
                data = Base64.encodeToString(bytes, Base64.NO_WRAP),
                width = w,
                height = h,
            )
        }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    private fun tryExtractPdfTextApi35(
        renderer: PdfRenderer,
        name: String,
        totalPages: Int,
    ): DocumentImport? {
        val scanPages = minOf(totalPages, PDF_TEXT_MAX_PAGES)
        val maxChars = DocumentTextExtractors.DOCUMENT_TEXT_MAX_CHARS
        val out = StringBuilder()
        var nonWhitespace = 0
        val imagePages = mutableListOf<Int>()
        var pagesExtracted = 0
        var truncatedByChars = false

        val ok = runCatching {
            for (index in 0 until scanPages) {
                renderer.openPage(index).use { page ->
                    val pageText = page.textContents
                        .asSequence()
                        .map { it.text.trim() }
                        .filter { it.isNotEmpty() }
                        .joinToString("\n")
                    val visibleChars = pageText.count { !it.isWhitespace() }
                    if (pdfPageNeedsImage(visibleChars)) imagePages += index
                    if (truncatedByChars) return@use
                    if (pageText.isNotEmpty()) {
                        nonWhitespace += visibleChars
                        val header = if (totalPages > 1) "--- Page ${index + 1} ---\n" else ""
                        val sep = if (out.isNotEmpty()) "\n\n" else ""
                        val remaining = maxChars - out.length
                        if (remaining <= sep.length + header.length) {
                            truncatedByChars = true
                            return@use
                        }
                        out.append(sep).append(header)
                        val bodyBudget = maxChars - out.length
                        if (pageText.length > bodyBudget) {
                            out.append(pageText, 0, bodyBudget)
                            truncatedByChars = true
                            pagesExtracted = index + 1
                            return@use
                        } else {
                            out.append(pageText)
                        }
                    }
                    pagesExtracted = index + 1
                }
            }
            true
        }.getOrDefault(false)

        if (!ok) return null
        val threshold = if (totalPages > PDF_MAX_PAGES) 10 else PDF_MIN_TEXT_NON_WHITESPACE
        if (nonWhitespace < threshold) return null

        val extracted = out.toString().trim()
        if (extracted.isEmpty()) return null

        val truncated = truncatedByChars || totalPages > scanPages
        val attachments = mutableListOf(
            Attachment(kind = Attachment.Kind.TEXT, name = name, mime = "text/plain", data = extracted, sourceTruncated = truncated),
        )
        val renderedPages = imagePages.take(PDF_MAX_PAGES)
        for (index in renderedPages) attachments += renderPdfPage(renderer, name, index)
        val notes = mutableListOf<String>()
        if (truncated) {
            notes += Res.get(R.string.warn_pdf_text_truncated, totalPages, pagesExtracted, extracted.length)
        }
        if (imagePages.isNotEmpty()) {
            notes += Res.get(R.string.note_pdf_mixed_pages, imagePages.size, renderedPages.size)
        }
        if (notes.isEmpty()) notes += Res.get(R.string.note_pdf_text_extracted, totalPages)
        return DocumentImport(attachments, notes.joinToString(" "))
    }

    // A printed page number or a short label alone does not represent a scanned page.
    internal fun pdfPageNeedsImage(nonWhitespace: Int): Boolean = nonWhitespace < 10

    private fun importZipDocument(context: Context, uri: Uri): DocumentImport {
        if (declaredSize(context, uri) > PDF_MAX_BYTES) throw AppTextException(R.string.err_docx_too_big)
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArray(8192)
            val out = ByteArrayOutputStream()
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (out.size().toLong() + count > PDF_MAX_BYTES) throw AppTextException(R.string.err_docx_too_big)
                out.write(buffer, 0, count)
            }
            out.toByteArray()
        }
            ?: throw AppTextException(R.string.err_file_read)

        val extracted = try {
            DocumentTextExtractors.extractZip(bytes)
        } catch (_: DocumentTextExtractors.ArchiveLimitExceeded) {
            throw AppTextException(R.string.err_document_archive_limit)
        } ?: throw AppTextException(R.string.err_docx_not_zip)

        val name = displayName(context, uri) ?: "document.${extracted.format.defaultExtension}"
        if (extracted.text.isBlank()) throw AppTextException(R.string.err_docx_empty)

        val note = if (extracted.truncated) {
            Res.get(R.string.warn_document_text_truncated, extracted.totalChars, extracted.text.length)
        } else {
            null
        }

        return DocumentImport(
            attachments = listOf(
                Attachment(
                    kind = Attachment.Kind.TEXT,
                    name = name,
                    mime = "text/plain",
                    data = extracted.text,
                    sourceTruncated = extracted.truncated,
                ),
            ),
            note = note,
        )
    }

    private fun readHead(context: Context, uri: Uri, count: Int): ByteArray =
        context.contentResolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArray(count)
            val read = input.read(buffer)
            if (read <= 0) ByteArray(0) else buffer.copyOf(read)
        } ?: ByteArray(0)

    private fun ByteArray.startsWithAscii(text: String): Boolean {
        if (size < text.length) return false
        return text.indices.all { this[it] == text[it].code.toByte() }
    }

    private fun ByteArray.startsWithBytes(vararg values: Int): Boolean {
        if (size < values.size) return false
        return values.indices.all { this[it] == values[it].toByte() }
    }

    // ── 公共 ─────────────────────────────────────────────

    internal fun displayName(context: Context, uri: Uri): String? =
        runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
            }
        }.getOrNull() ?: uri.lastPathSegment

    internal fun declaredSize(context: Context, uri: Uri): Long =
        runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val index = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (index >= 0 && cursor.moveToFirst()) cursor.getLong(index) else 0L
            } ?: 0L
        }.getOrElse { 0L }
}


