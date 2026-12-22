package com.simplechat.app.data

import com.simplechat.app.R
import java.io.File
import java.io.OutputStream
import java.util.Base64
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.encodeToStream
import kotlinx.serialization.json.jsonObject

/** 保持 v2 的内联 JSON 格式，单次只持有一个会话，原图和文件直接从磁盘编码到输出流。 */
@OptIn(ExperimentalSerializationApi::class)
internal object StreamingBackupJson {
    suspend fun write(
        metadata: BackupFile,
        count: Int,
        out: OutputStream,
        load: suspend (Int) -> BackupConversation,
        resolve: (Attachment) -> File?,
        progress: (Float) -> Unit = {},
    ) {
        val stream = out.buffered()
        val writer = Writer(stream, resolve)
        require(metadata.conversations.isEmpty())
        stream.writeObject(backupJson.encodeToJsonElement(metadata).jsonObject, "conversations") {
            stream.write('['.code)
            repeat(count) { index ->
                if (index > 0) stream.write(','.code)
                writer.writeConversation(load(index))
                progress((index + 1f) / count)
            }
            stream.write(']'.code)
        }
        stream.flush()
    }

    // 字段名、顺序和默认值由各自的序列化器生成，只接管需要分段写入的大字段。
    private inline fun OutputStream.writeObject(fields: JsonObject, streamed: String, value: () -> Unit) {
        check(streamed in fields)
        write('{'.code)
        fields.entries.forEachIndexed { i, (key, item) ->
            if (i != 0) write(','.code)
            write('\n'.code)
            backupJson.encodeToStream(key, this)
            write(':'.code)
            if (key == streamed) value() else backupJson.encodeToStream(item, this)
        }
        write('}'.code)
    }

    private class Writer(private val stream: OutputStream, private val resolve: (Attachment) -> File?) {
        private var originalBytes = 0L

        fun writeConversation(conversation: BackupConversation) {
            val header = backupJson.encodeToJsonElement(conversation.copy(messages = emptyList())).jsonObject
            stream.writeObject(header, "messages") {
                stream.write('['.code)
                conversation.messages.forEachIndexed { i, message ->
                    if (i != 0) stream.write(','.code)
                    if (message.attachments.isEmpty()) {
                        backupJson.encodeToStream(message, stream)
                    } else {
                        val fields = backupJson.encodeToJsonElement(message.copy(attachments = emptyList())).jsonObject
                        stream.writeObject(fields, "attachments") {
                            stream.write('['.code)
                            message.attachments.forEachIndexed { index, item ->
                                if (index != 0) stream.write(','.code)
                                writeAttachment(item)
                            }
                            stream.write(']'.code)
                        }
                    }
                }
                stream.write(']'.code)
            }
        }

        private fun writeAttachment(item: Attachment) {
            val file = if (item.isStored) {
                resolve(item)?.takeIf { it.isFile } ?: throw AppTextException(R.string.backup_missing_attachment, item.name)
            } else null
            val size = file?.length() ?: item.sizeBytes.toLong()
            if (item.isOriginal) {
                if (size <= 0) throw AppTextException(R.string.backup_missing_attachment, item.name)
                originalBytes += size
                if (originalBytes > OriginalFileImport.MAX_INLINE_BYTES) throw AppTextException(R.string.chat_original_json_limit)
            }
            if (file == null) {
                backupJson.encodeToStream(item, stream)
                return
            }
            val inline = item.copy(path = null, data = "", byteCount = if (item.isOriginal) size.toInt() else item.byteCount)
            stream.writeObject(backupJson.encodeToJsonElement(inline).jsonObject, "data") {
                // 标准 Base64 不含 JSON 引号或换行。每个附件独立收尾，不能关闭外层流。
                stream.write('"'.code)
                val target = object : OutputStream() {
                    override fun write(b: Int) = stream.write(b)
                    override fun write(b: ByteArray, off: Int, len: Int) = stream.write(b, off, len)
                }
                file.inputStream().use { input ->
                    Base64.getEncoder().wrap(target).use { encoded -> input.copyTo(encoded) }
                }
                stream.write('"'.code)
            }
        }
    }
}
