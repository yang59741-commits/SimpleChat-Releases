package com.simplechat.app.data

import com.simplechat.app.R
import com.simplechat.app.data.archive.ArchiveEncryption
import com.simplechat.app.data.archive.StreamingChatArchive
import com.simplechat.app.data.import.ExternalBackup
import java.io.File
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** 会话序列只能在 ZIP 打开期间消费。DeepSeek 的丢图数和解析失败项也在遍历期间产生。 */
internal class ImportSource(
    val parsed: ExternalBackup.Parsed,
    val conversations: Sequence<BackupConversation> = parsed.file.conversations.asSequence(),
    val zip: ZipFile? = null,
    val streamingImages: Boolean = false,
    val droppedImages: () -> Int = { parsed.droppedImages },
) {
    val reader = zip?.let { archive ->
        val media = ImportBudget()
        ArchiveEntryReader { name ->
            archive.getEntry(name)?.takeIf { !it.isDirectory && it.size in 1L..media.remaining }
                ?.let(archive::getInputStream)
                ?.limitedImport(OriginalFileImport.MAX_BYTES, media)
        }
    }
}

/** 预览、正式导入都等口令校验完成后再读内容。临时明文不跨越确认弹窗。 */
internal suspend fun <T> withImportSource(
    file: File,
    scratchDir: File,
    password: CharArray?,
    naming: ExternalBackup.ImportNaming,
    onProgress: (Float) -> Unit,
    consume: suspend (ImportSource) -> T,
): T = try {
    withContext(Dispatchers.IO) {
        val task = currentCoroutineContext()
        suspend fun read(input: File) = readImportSource(input, scratchDir, naming, { progress ->
            task.ensureActive()
            onProgress(progress)
        }, consume)
        if (!ArchiveEncryption.isEncrypted(file)) return@withContext read(file)
        if (password == null || password.isEmpty()) throw AppTextException(R.string.backup_password_required)
        val verified = File.createTempFile("import-verified-", ".bak", scratchDir)
        try {
            file.inputStream().use { input ->
                val plain = ArchiveEncryption.decrypt(input, password)
                verified.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    plain.use {
                        while (true) {
                            task.ensureActive()
                            val read = try { it.read(buffer) } catch (_: java.io.IOException) {
                                throw AppTextException(R.string.backup_password_invalid)
                            }
                            if (read < 0) break
                            output.write(buffer, 0, read)
                        }
                    }
                }
            }
            read(verified)
        } finally {
            verified.delete()
        }
    }
} catch (_: java.util.zip.ZipException) {
    throw AppTextException(R.string.err_archive_damaged)
} catch (_: java.io.EOFException) {
    throw AppTextException(R.string.err_archive_damaged)
}

private suspend fun <T> readImportSource(
    file: File,
    scratchDir: File,
    naming: ExternalBackup.ImportNaming,
    onProgress: (Float) -> Unit,
    consume: suspend (ImportSource) -> T,
): T {
    val zipFile = try { ZipFile(file) } catch (_: java.util.zip.ZipException) { null }
    return zipFile.use { zip ->
        if (zip != null) {
            val metadata = StreamingChatArchive.metadata(zip)
            if (metadata != null) {
                return@use consume(ImportSource(
                    ExternalBackup.Parsed(ExternalBackup.Source.SIMPLE_CHAT, metadata, expected = metadata.conversationEntries.size),
                    StreamingChatArchive.conversations(zip, metadata), zip, streamingImages = true,
                ))
            }
            val source = ExternalBackup.openArchive(zip, naming, onProgress)
            if (source.parsed.source == ExternalBackup.Source.DEEPSEEK && source.parsed.expected == 0) {
                throw AppTextException(R.string.err_no_sessions)
            }
            return@use consume(source)
        }
        consume(ImportSource(ExternalBackup.parse(file, scratchDir, naming, onProgress)))
    }
}
