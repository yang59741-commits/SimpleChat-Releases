package com.simplechat.app.update

import com.simplechat.app.data.isStorageFull
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.Call
import okhttp3.Request
import okhttp3.Response

internal fun IOException.isLocalFailure(): Boolean =
    isStorageFull() || (this is UpdateFailure && reason == UpdateFailure.Reason.NO_SPACE)

internal suspend fun downloadUpdate(
    release: AppRelease,
    directory: File,
    onProgress: (Int) -> Unit,
    fetch: suspend (Request, Boolean, (Response, Call) -> File) -> File,
): File {
    val context = currentCoroutineContext()
    val part = File(directory, "${release.fileName}.part")
    Files.createDirectories(directory.toPath())
    val urls = release.urls.ifEmpty { listOf(release.downloadUrl) }
    var failure: IOException? = null
    for (url in urls) {
        try {
            return withUpdateRoutes(domestic = url != release.downloadUrl) { direct ->
                context.ensureActive()
                if (part.length() >= release.size) Files.deleteIfExists(part.toPath())
                val offset = part.length()
                if (directory.usableSpace < release.size - offset) throw UpdateFailure(UpdateFailure.Reason.NO_SPACE)
                val request = Request.Builder().url(url).header("Accept-Encoding", "identity").apply {
                    if (offset > 0) header("Range", "bytes=$offset-")
                }.build()
                fetch(request, direct) { response, call ->
                    val encoding = response.header("Content-Encoding") ?: "identity"
                    if (!encoding.equals("identity", ignoreCase = true)) invalidDownload()
                    val start = when (response.code) {
                        200 -> 0L // 不支持 Range 的源从零覆盖，不能将整包追加到断点。
                        206 -> {
                            val range = response.header("Content-Range")
                            if (range != "bytes $offset-${release.size - 1}/${release.size}") invalidDownload()
                            offset
                        }
                        else -> invalidDownload()
                    }
                    val length = response.body.contentLength()
                    if (length != -1L && length != release.size - start) invalidDownload()
                    storeUpdateApk(release, directory, response.body.byteStream(), onProgress, {
                        context.ensureActive()
                        if (call.isCanceled()) throw IOException("Download cancelled")
                    }, start)
                }
            }
        } catch (e: IOException) {
            context.ensureActive()
            if (e.isLocalFailure()) throw e
            failure = e
        }
    }
    throw failure ?: UpdateFailure(UpdateFailure.Reason.INVALID_DOWNLOAD)
}

internal fun storeUpdateApk(
    release: AppRelease,
    directory: File,
    input: InputStream,
    onProgress: (Int) -> Unit,
    checkCancellation: () -> Unit,
    offset: Long = 0,
): File {
    val dir = Files.createDirectories(directory.toPath())
    val part = File(directory, "${release.fileName}.part")
    val target = dir.resolve(release.fileName)
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    try {
        // 前缀可能来自另一个源或上次进程，必须与本次响应一并纳入签名清单的摘要校验。
        if (offset > 0) {
            if (part.length() != offset) invalidDownload()
            part.inputStream().use { prefix ->
                while (true) {
                    checkCancellation()
                    val count = prefix.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
        }
        var bytes = offset
        var progress = (bytes * 100 / release.size).toInt()
        onProgress(progress)
        FileOutputStream(part, offset > 0).buffered().use { output ->
            while (true) {
                checkCancellation()
                val count = input.read(buffer)
                if (count < 0) break
                bytes += count
                if (bytes > release.size) invalidDownload()
                digest.update(buffer, 0, count)
                output.write(buffer, 0, count)
                val percent = (bytes * 100 / release.size).toInt()
                if (percent > progress && percent < 100) {
                    progress = percent
                    onProgress(percent)
                }
            }
        }
        if (bytes != release.size || digest.digest().joinToString("") { "%02x".format(it) } != release.sha256) {
            invalidDownload()
        }
        checkCancellation()
        Files.move(part.toPath(), target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        onProgress(100)
        return target.toFile()
    } finally {
        // 仅保留有签名清单约束的未完成前缀。完整但摘要不符的文件绝不能继续复用。
        if (release.urls.isEmpty() || part.length() >= release.size) Files.deleteIfExists(part.toPath())
    }
}
