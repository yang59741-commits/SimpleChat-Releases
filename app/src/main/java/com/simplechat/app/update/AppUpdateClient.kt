package com.simplechat.app.update

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

private const val REPOSITORY = "yang59741-commits/SimpleChat-Releases"
private const val MAX_METADATA_BYTES = 1024L * 1024
private val releaseJson = Json { ignoreUnknownKeys = true }
private val versionPattern = Regex("""(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)-personal""")
private val digestPattern = Regex("sha256:([0-9a-f]{64})")

internal class UpdateFailure(val reason: Reason) : IOException(reason.name) {
    enum class Reason { RATE_LIMIT, INVALID_RELEASE, INVALID_DOWNLOAD }
}

internal data class AppRelease(
    val versionName: String,
    val notes: String,
    val size: Long,
    val sha256: String,
) {
    val fileName: String get() = "DSH-po-$versionName.apk"
    val downloadUrl: String get() = "https://github.com/$REPOSITORY/releases/download/v$versionName/$fileName"
}

@Serializable
private data class ReleaseResponse(
    @SerialName("tag_name") val tag: String,
    val draft: Boolean,
    val prerelease: Boolean,
    val body: String? = null,
    val assets: List<ReleaseAsset>,
)

@Serializable
private data class ReleaseAsset(
    val name: String,
    val state: String,
    val size: Long,
    val digest: String? = null,
    @SerialName("browser_download_url") val downloadUrl: String,
)

private fun invalidRelease(): Nothing = throw UpdateFailure(UpdateFailure.Reason.INVALID_RELEASE)
private fun invalidDownload(): Nothing = throw UpdateFailure(UpdateFailure.Reason.INVALID_DOWNLOAD)

private fun versionParts(name: String): List<Int> {
    val match = versionPattern.matchEntire(name) ?: invalidRelease()
    return match.groupValues.drop(1).map { it.toIntOrNull() ?: invalidRelease() }
}

internal fun parseAppRelease(json: String, currentVersionName: String): AppRelease? {
    val response = try {
        releaseJson.decodeFromString<ReleaseResponse>(json)
    } catch (_: SerializationException) {
        invalidRelease()
    }
    if (response.draft || response.prerelease || !response.tag.startsWith("v")) invalidRelease()
    val versionName = response.tag.substring(1)
    val latest = versionParts(versionName)
    val current = versionParts(currentVersionName)
    val asset = response.assets.singleOrNull { it.name == "DSH-po-$versionName.apk" } ?: invalidRelease()
    val digest = digestPattern.matchEntire(asset.digest.orEmpty())?.groupValues?.get(1) ?: invalidRelease()
    val release = AppRelease(versionName, response.body.orEmpty(), asset.size, digest)
    if (asset.state != "uploaded" || asset.size !in 1..2_147_483_648L || asset.downloadUrl != release.downloadUrl) {
        invalidRelease()
    }
    for (i in latest.indices) {
        if (latest[i] != current[i]) return release.takeIf { latest[i] > current[i] }
    }
    return null
}

internal object AppUpdateClient {
    private val client = OkHttpClient.Builder()
        .followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    suspend fun check(currentVersionName: String): AppRelease? {
        val request = Request.Builder().url("https://api.github.com/repos/$REPOSITORY/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .build()
        return fetch(request) { response, _ ->
            val source = response.body.source()
            if (source.request(MAX_METADATA_BYTES + 1)) invalidRelease()
            parseAppRelease(source.readUtf8(), currentVersionName)
        }
    }

    suspend fun download(release: AppRelease, directory: File, onProgress: (Int) -> Unit): File {
        val request = Request.Builder().url(release.downloadUrl).build()
        return fetch(request) { response, call ->
            val body = response.body
            if (body.contentLength() >= 0 && body.contentLength() != release.size) invalidDownload()
            storeUpdateApk(release, directory, body.byteStream(), onProgress) {
                if (call.isCanceled()) throw IOException("Download cancelled")
            }
        }
    }

    private suspend fun <T> fetch(request: Request, read: (Response, Call) -> T): T =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWith(Result.failure(e))
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val value = response.use {
                            if (it.code == 429 || (it.code == 403 && it.header("X-RateLimit-Remaining") == "0")) {
                                throw UpdateFailure(UpdateFailure.Reason.RATE_LIMIT)
                            }
                            if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
                            read(it, call)
                        }
                        continuation.resumeWith(Result.success(value))
                    } catch (e: Exception) {
                        continuation.resumeWith(Result.failure(e))
                    }
                }
            })
        }
}

internal fun storeUpdateApk(
    release: AppRelease,
    directory: File,
    input: InputStream,
    onProgress: (Int) -> Unit,
    checkCancellation: () -> Unit,
): File {
    val dir = Files.createDirectories(directory.toPath())
    val temp = Files.createTempFile(dir, "downloading-", ".part")
    val target = dir.resolve(release.fileName)
    try {
        val digest = MessageDigest.getInstance("SHA-256")
        var bytes = 0L
        var progress = 0
        onProgress(progress)
        Files.newOutputStream(temp).buffered().use { output ->
            val buffer = ByteArray(32 * 1024)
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
        Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        onProgress(100)
        return target.toFile()
    } finally {
        Files.deleteIfExists(temp)
    }
}
