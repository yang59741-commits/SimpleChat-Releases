package com.simplechat.app.net

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.Res
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.ProtocolException
import java.util.Base64
import java.util.UUID
import okhttp3.MediaType
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink
import okio.utf8Size

/** 只接受本轮登记的文件。传给两种协议的 JSON 只含随机标记，不含本地路径。 */
class ChatUploads internal constructor() {
    private data class Upload(val token: String, val file: File, val size: Long)
    private val files = mutableListOf<Upload>()
    internal val isEmpty: Boolean get() = files.isEmpty()

    internal fun register(file: File, byteCount: Long): String {
        val token = "__original_${UUID.randomUUID()}__"
        files += Upload(token, file, byteCount)
        return token
    }

    internal fun requestBody(json: String, type: MediaType): RequestBody {
        val parts = files.map { upload ->
            val offset = json.indexOf(upload.token)
            if (offset < 0 || json.indexOf(upload.token, offset + 1) >= 0) {
                throw AppTextException(R.string.chat_original_unreadable)
            }
            offset to upload
        }.sortedBy { it.first }
        val length = json.utf8Size() + files.sumOf { (it.size + 2) / 3 * 4 - it.token.length }
        return object : RequestBody() {
            override fun contentType() = type
            override fun contentLength() = length

            override fun writeTo(sink: BufferedSink) {
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var start = 0
                for ((offset, upload) in parts) {
                    sink.writeUtf8(json, start, offset)
                    upload.writeBase64(sink, buffer)
                    start = offset + upload.token.length
                }
                sink.writeUtf8(json, start, json.length)
            }
        }
    }

    private fun Upload.writeBase64(sink: BufferedSink, buffer: ByteArray) {
        // 编码器关闭时写出最后的补位，不能连同后续 JSON 共用的 sink 一起关闭。
        val output = object : OutputStream() {
            override fun write(b: Int) { sink.writeByte(b) }
            override fun write(bytes: ByteArray, off: Int, len: Int) { sink.write(bytes, off, len) }
        }
        readLocal { file.inputStream() }.use { input ->
            if (readLocal { input.channel.size() } != size) throw UploadReadFailure()
            val encoder = Base64.getEncoder().wrap(output)
            var remaining = size
            while (remaining > 0) {
                val count = readLocal { input.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt()) }
                if (count <= 0) throw UploadReadFailure()
                encoder.write(buffer, 0, count)
                remaining -= count
            }
            if (readLocal { input.read() } != -1) throw UploadReadFailure()
            encoder.close()
        }
    }

    // 仅转换本地读取错误，网络写入失败仍沿用原有重试策略。
    private inline fun <T> readLocal(block: () -> T): T = try {
        block()
    } catch (_: IOException) {
        throw UploadReadFailure()
    } catch (_: SecurityException) {
        throw UploadReadFailure()
    }
}

// ProtocolException 禁止 OkHttp 自行重试不可恢复的本地文件错误。
internal class UploadReadFailure : ProtocolException()

internal fun Response.chatErrorBody(hasUploads: Boolean): String? = runCatching {
    if (hasUploads) peekBody(4096L).string() else body.string()
}.getOrNull()

internal fun uploadErrorText(code: Int, serverMessage: String?): String =
    if (code == 413) Res.get(R.string.chat_original_server_limit)
    else httpErrorText(code, serverMessage?.take(300))
