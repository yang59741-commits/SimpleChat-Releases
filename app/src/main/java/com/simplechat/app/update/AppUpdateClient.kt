package com.simplechat.app.update

import java.io.File
import java.io.IOException
import com.simplechat.app.net.NetworkRouting
import java.security.PublicKey
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

internal const val REPOSITORY = "yang59741-commits/SimpleChat-Releases"
internal const val CNB_DOWNLOAD = "https://cnb.cool/fuchat-app/releases/-/releases/download"
internal const val SITE_MANIFEST = "https://app.287471.xyz/latest-public.json"
internal const val CNB_MANIFEST = "$CNB_DOWNLOAD/public-manifest/latest-public.json"
private const val MAX_METADATA_BYTES = 1024L * 1024
private val releaseJson = Json { ignoreUnknownKeys = true }
private val versionPattern = Regex("""(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)-(?:personal|public)""")
private val digestPattern = Regex("sha256:([0-9a-f]{64})")

internal class UpdateFailure(val reason: Reason) : IOException(reason.name) {
    enum class Reason { RATE_LIMIT, INVALID_RELEASE, INVALID_SIGNATURE, INVALID_DOWNLOAD, NO_SPACE }
}

@Serializable
internal data class AppRelease(
    val versionName: String,
    val notes: String,
    val size: Long,
    val sha256: String,
    val fileName: String = "Fu-chat-$versionName.apk",
    val versionCode: Int? = null,
    val urls: List<String> = emptyList(),
) {
    val readableNotes: String get() = notes.lineSequence().map { raw ->
        val line = raw.trim().removePrefix("### ").removePrefix("## ").removePrefix("# ")
        val text = line.replace("**", "").replace("__", "")
        if (text.startsWith("- ") || text.startsWith("* ")) "• " + text.drop(2) else text
    }.joinToString("\n").trim()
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

internal fun invalidRelease(): Nothing = throw UpdateFailure(UpdateFailure.Reason.INVALID_RELEASE)
internal fun invalidDownload(): Nothing = throw UpdateFailure(UpdateFailure.Reason.INVALID_DOWNLOAD)

internal data class Version(val major: Int, val minor: Int, val patch: Int) : Comparable<Version> {
    override fun compareTo(other: Version): Int = compareValuesBy(this, other, Version::major, Version::minor, Version::patch)
}

internal fun versionOf(name: String): Version? {
    val match = versionPattern.matchEntire(name) ?: return null
    val (major, minor, patch) = match.destructured
    return Version(major.toIntOrNull() ?: return null, minor.toIntOrNull() ?: return null, patch.toIntOrNull() ?: return null)
}

private inline fun <reified T> decodeMetadata(json: String): T = try {
    releaseJson.decodeFromString<T>(json)
} catch (_: SerializationException) {
    invalidRelease()
}

private fun validatedRelease(response: ReleaseResponse): AppRelease {
    val versionName = response.tag.removePrefix("v")
    val expectedName = "Fu-chat-$versionName.apk"
    val asset = response.assets.singleOrNull { it.name == expectedName } ?: invalidRelease()
    val digest = digestPattern.matchEntire(asset.digest.orEmpty())?.groupValues?.get(1) ?: invalidRelease()
    val release = AppRelease(versionName, response.body.orEmpty(), asset.size, digest, asset.name)
    if (asset.state != "uploaded" || asset.size !in 1..2_147_483_648L || asset.downloadUrl != release.downloadUrl) {
        invalidRelease()
    }
    return release
}

// Personal installations use the single release explicitly marked latest on GitHub.
internal fun parseAppRelease(json: String, currentVersionName: String): AppRelease? {
    val current = versionOf(currentVersionName) ?: invalidRelease()
    val response = decodeMetadata<ReleaseResponse>(json)
    if (response.draft || response.prerelease || !response.tag.startsWith("v") ||
        !response.tag.endsWith("-personal") || !currentVersionName.endsWith("-personal")) invalidRelease()
    val version = versionOf(response.tag.substring(1)) ?: invalidRelease()
    return validatedRelease(response).takeIf { version > current }
}

internal data class ReleaseMetadata(val json: String, val hasNextPage: Boolean = false)

internal suspend fun findAppUpdate(
    currentVersionName: String,
    load: suspend (String) -> ReleaseMetadata,
): AppRelease? {
    if (currentVersionName.endsWith("-personal")) {
        return parseAppRelease(load("releases/latest").json, currentVersionName)
    }
    if (!currentVersionName.endsWith("-public")) invalidRelease()
    var bestVersion = versionOf(currentVersionName) ?: invalidRelease()
    var bestRelease: ReleaseResponse? = null
    var page = 1
    do {
        val metadata = load("releases?per_page=20&page=$page")
        for (release in decodeMetadata<List<ReleaseResponse>>(metadata.json)) {
            if (release.draft || release.prerelease || !release.tag.startsWith("v") || !release.tag.endsWith("-public")) continue
            val version = versionOf(release.tag.substring(1)) ?: continue
            if (version > bestVersion) {
                bestVersion = version
                bestRelease = release
            }
        }
        page++
    } while (metadata.hasNextPage)
    return bestRelease?.let(::validatedRelease)
}

internal class AppUpdateClient(
    private val base: OkHttpClient,
    private val signingKey: () -> PublicKey,
) {
    suspend fun check(currentVersionName: String, currentVersionCode: Int): AppRelease? = withContext(Dispatchers.IO) {
        if (currentVersionName.endsWith("-personal")) {
            return@withContext findAppUpdate(currentVersionName, ::githubMetadata)
        }
        val current = versionOf(currentVersionName)?.takeIf { currentVersionName.endsWith("-public") }
            ?: invalidRelease()
        val key = signingKey()
        var signatureFailure: UpdateFailure? = null
        for (url in listOf(SITE_MANIFEST, CNB_MANIFEST)) {
            try {
                val update = withUpdateRoutes(domestic = true) { direct ->
                    val release = signedManifest(url, direct, key)
                    release.newerThan(current, currentVersionCode)
                }
                // CNB 同步失败时，固定标签可能仍指向已安装版。继续查 GitHub，避免误写 24 小时冷却。
                if (url == SITE_MANIFEST || update != null) return@withContext update
            } catch (e: IOException) {
                if (e is UpdateFailure && e.reason == UpdateFailure.Reason.INVALID_SIGNATURE) signatureFailure = e
            }
        }
        // GitHub 分页仅用于发现最新正式标签。即使镜像全部失效，也不能把未验签的日志交给 UI。
        try {
            val asset = findAppUpdate(currentVersionName, ::githubMetadata) ?: return@withContext null
            val url = asset.downloadUrl.substringBeforeLast('/') + "/latest-public.json"
            val release = signedManifest(url, false, key)
            if (release.versionName != asset.versionName || release.size != asset.size || release.sha256 != asset.sha256) {
                invalidRelease()
            }
            release.newerThan(current, currentVersionCode)
        } catch (e: IOException) {
            throw signatureFailure ?: e
        }
    }

    private suspend fun signedManifest(url: String, direct: Boolean, key: PublicKey): AppRelease {
        val request = Request.Builder().url(url).header("Cache-Control", "no-cache").build()
        return fetch(request, direct) { response, _ -> verifyPublicManifest(response.metadata(), key) }
    }

    private suspend fun githubMetadata(path: String): ReleaseMetadata {
        val request = Request.Builder().url("https://api.github.com/repos/$REPOSITORY/$path")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .build()
        return fetch(request, direct = false) { response, _ ->
            val hasNext = response.headers.values("Link").any { it.contains("rel=\"next\"") }
            ReleaseMetadata(response.metadata(), hasNext)
        }
    }

    private fun Response.metadata(): String {
        val source = body.source()
        if (source.request(MAX_METADATA_BYTES + 1)) invalidRelease()
        return source.readUtf8()
    }

    suspend fun download(release: AppRelease, directory: File, onProgress: (Int) -> Unit): File =
        withContext(Dispatchers.IO) {
            downloadUpdate(release, directory, onProgress) { request, direct, read ->
                fetch(request, direct, download = true, read = read)
            }
        }

    private suspend fun <T> fetch(
        request: Request,
        direct: Boolean,
        download: Boolean = false,
        read: (Response, Call) -> T,
    ): T {
        currentCoroutineContext().ensureActive()
        val client = NetworkRouting.updateClient(base, direct).newBuilder()
            .followSslRedirects(false)
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(if (download) 30 else 10, TimeUnit.SECONDS)
            .callTimeout(if (download) 0 else 15, TimeUnit.SECONDS)
            .build()
        // 在 IO 线程上等待写入结束，取消时在后台线程中断网络，避免主线程关 socket 或与旧回调争写同一 .part。
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { base.dispatcher.executorService.execute { call.cancel() } }
            continuation.resumeWith(runCatching {
                call.execute().use {
                    if (it.code == 429 || (it.code == 403 && it.header("X-RateLimit-Remaining") == "0")) {
                        throw UpdateFailure(UpdateFailure.Reason.RATE_LIMIT)
                    }
                    if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
                    read(it, call)
                }
            })
        }
    }
}

internal suspend fun <T> withUpdateRoutes(domestic: Boolean, attempt: suspend (direct: Boolean) -> T): T {
    try {
        return attempt(false)
    } catch (e: IOException) {
        currentCoroutineContext().ensureActive()
        if (!domestic || e.isLocalFailure()) throw e
        try {
            return attempt(true)
        } catch (fallback: IOException) {
            currentCoroutineContext().ensureActive()
            if (e is UpdateFailure && e.reason == UpdateFailure.Reason.INVALID_SIGNATURE && fallback !is UpdateFailure) {
                throw e
            }
            throw fallback
        }
    }
}
