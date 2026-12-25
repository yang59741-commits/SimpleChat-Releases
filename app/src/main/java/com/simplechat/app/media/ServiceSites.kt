package com.simplechat.app.media

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.simplechat.app.R
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.net.ProviderKind
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal data class ServiceSite(val name: String, val url: String)

internal const val SiliconFlowBase = "https://api.siliconflow.cn/v1"
internal const val DashScopeBase = "https://dashscope.aliyuncs.com/compatible-mode/v1"
internal const val OpenAiBase = "https://api.openai.com/v1"
internal const val AiHubMixBase = "https://aihubmix.com/v1"
private const val BigModelBase = "https://open.bigmodel.cn/api/paas/v4"

@Composable
internal fun servicePresets(service: MediaService): List<ServiceSite> = buildList {
    if (service == MediaService.TTS) {
        add(ServiceSite(stringResource(R.string.service_native_speech), ""))
    }
    if (service == MediaService.IMAGE || service == MediaService.VISION) {
        add(ServiceSite(stringResource(R.string.service_provider_ark), ArkImageBaseUrl))
    }
    if (service != MediaService.TTS) {
        add(ServiceSite(stringResource(R.string.service_provider_bailian), DashScopeBase))
    }
    add(ServiceSite(stringResource(R.string.service_provider_siliconflow), SiliconFlowBase))
    if (service == MediaService.EMBEDDING || service == MediaService.VISION) {
        add(ServiceSite(stringResource(R.string.service_provider_bigmodel), BigModelBase))
    }
    add(ServiceSite("AIHubMix", AiHubMixBase))
    add(ServiceSite("OpenAI", OpenAiBase))
}

/** 仅复用自定义连接的地址，绝不把聊天密钥自动交给其他服务。 */
internal fun StoredSettings.mediaSites(): List<ServiceSite> = providerProfiles.mapNotNull { profile ->
    if (profile.kind != ProviderKind.CUSTOM) return@mapNotNull null
    val url = profile.effectiveBaseUrl.trim().toHttpUrlOrNull() ?: return@mapNotNull null
    if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() ||
        url.query != null || url.fragment != null || url.host == "api.anthropic.com"
    ) return@mapNotNull null
    val path = url.encodedPath.trimEnd('/').removeSuffix("/chat/completions")
        .removeSuffix("/messages").removeSuffix("/models").ifEmpty { "/v1" }
    val base = url.newBuilder().encodedPath(path).build().toString()
    if (base in setOf(ArkImageBaseUrl, SiliconFlowBase, DashScopeBase, OpenAiBase, AiHubMixBase, BigModelBase)) {
        return@mapNotNull null
    }
    ServiceSite(profile.name, base)
}.distinctBy { it.url }

/** 接受粘贴的完整接口地址，保留中转站的路径前缀，目录与实际请求使用同一前缀。 */
internal fun serviceBase(value: String, service: String): String {
    val raw = value.trim().trimEnd('/')
    val url = raw.toHttpUrlOrNull() ?: return raw
    val path = url.encodedPath
    val base = when {
        path.endsWith("/models") -> path.removeSuffix("/models")
        service == "image" -> path.removeSuffix("/images/generations").removeSuffix("/images/edits")
        service == "vision" -> path.removeSuffix("/chat/completions")
        service == "embedding" -> path.removeSuffix("/embeddings")
        service == "tts" -> path.removeSuffix("/audio/speech")
        else -> path
    }
    return url.newBuilder().encodedPath(base.ifEmpty { "/" }).build().toString().trimEnd('/')
}

internal fun MediaConfig.withServiceBaseUrl(service: MediaService, value: String): MediaConfig {
    val url = serviceBase(value, service.route)
    fun same(old: String) = serviceBase(old, service.route) == url
    return when (service) {
        MediaService.IMAGE -> if (same(imageBaseUrl)) copy(imageBaseUrl = url) else copy(
            imageBaseUrl = url, imageApiKey = "", imageApiKey2 = "", imageActiveKeySlot = 0,
            imageModel = if (url == ArkImageBaseUrl) Seedream55Model else "",
        )
        MediaService.VISION -> if (same(visionBaseUrl)) copy(visionBaseUrl = url)
            else copy(visionBaseUrl = url, visionApiKey = "", visionModel = "")
        MediaService.EMBEDDING -> if (same(embeddingBaseUrl)) copy(embeddingBaseUrl = url)
            else copy(embeddingBaseUrl = url, embeddingApiKey = "", embeddingModel = "", embeddingDimensions = 0)
        MediaService.TTS -> withTtsBaseUrl(url)
    }
}
