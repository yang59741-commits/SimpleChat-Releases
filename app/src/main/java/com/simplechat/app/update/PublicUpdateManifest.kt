package com.simplechat.app.update

import java.security.GeneralSecurityException
import java.security.PublicKey
import java.security.Signature
import java.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private val manifestJson = Json { ignoreUnknownKeys = true }

@Serializable
private data class SignedManifest(val payload: String, val signature: String)

@Serializable
private data class PublicManifest(
    val packageName: String,
    val versionName: String,
    val versionCode: Int,
    val publishedAt: String,
    val notes: String,
    val fileName: String,
    val size: Long,
    val sha256: String,
    val urls: List<String>,
)

internal fun verifyPublicManifest(json: String, signingKey: PublicKey): AppRelease {
    val envelope = try {
        manifestJson.decodeFromString<SignedManifest>(json)
    } catch (_: IllegalArgumentException) {
        invalidRelease()
    }
    // 签名覆盖原始 UTF-8 字节。解析前先验签，避免不同平台重排 JSON 键或转义换行。
    val bytes = try {
        val payload = Base64.getDecoder().decode(envelope.payload)
        val verifier = Signature.getInstance("SHA256withRSA")
        verifier.initVerify(signingKey)
        verifier.update(payload)
        if (!verifier.verify(Base64.getDecoder().decode(envelope.signature))) {
            throw UpdateFailure(UpdateFailure.Reason.INVALID_SIGNATURE)
        }
        payload
    } catch (_: GeneralSecurityException) {
        throw UpdateFailure(UpdateFailure.Reason.INVALID_SIGNATURE)
    } catch (_: IllegalArgumentException) {
        throw UpdateFailure(UpdateFailure.Reason.INVALID_SIGNATURE)
    }
    val info = try {
        manifestJson.decodeFromString<PublicManifest>(bytes.toString(Charsets.UTF_8))
    } catch (_: IllegalArgumentException) {
        invalidRelease()
    }
    val version = info.versionName
    val path = "v$version/Fu-chat-$version.apk"
    if (info.packageName != "com.simplechat.app.publicedition" || !version.endsWith("-public") ||
        versionOf(version) == null || info.versionCode <= 0 || info.fileName != "Fu-chat-$version.apk" ||
        info.size !in 1..2_147_483_648L || !info.sha256.matches(Regex("[0-9a-f]{64}")) ||
        info.urls != listOf(
            "$CNB_DOWNLOAD/$path",
            "https://dl.287471.xyz/$path",
            "https://github.com/$REPOSITORY/releases/download/$path",
        )
    ) invalidRelease()
    return AppRelease(version, info.notes, info.size, info.sha256, info.fileName, info.versionCode, info.urls)
}

internal fun AppRelease.newerThan(current: Version, currentCode: Int): AppRelease? {
    val version = versionOf(versionName) ?: invalidRelease()
    if (version == current && versionCode == currentCode) return null
    // 过期镜像和版本号冲突不能被缓存成“已是最新”。
    if (version <= current || versionCode == null || versionCode <= currentCode) invalidRelease()
    return this
}
