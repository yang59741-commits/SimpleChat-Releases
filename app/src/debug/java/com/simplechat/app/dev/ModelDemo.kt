package com.simplechat.app.dev

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import com.simplechat.app.media.*
import com.simplechat.app.ui.settings.SettingsCard
import com.simplechat.app.zine.CoverModelDialog
import java.math.BigDecimal

private fun fixtureModels(service: MediaService): List<ServiceModel> {
    val ids = when (service) {
        MediaService.IMAGE -> listOf("gpt-image-1-mini", "Qwen/Qwen-Image-Edit", Seedream55Model)
        MediaService.VISION -> listOf("Qwen/Qwen2.5-VL-7B-Instruct", "gpt-4o-mini", "qwen-vl-plus")
        MediaService.TTS -> listOf("cosyvoice-v2", "tts-1", "gpt-4o-mini-tts")
        MediaService.EMBEDDING -> listOf("BAAI/bge-m3", "text-embedding-v3", "text-embedding-3-small")
    }
    val unit = when (service) {
        MediaService.IMAGE -> "image"
        MediaService.TTS -> "1k chars"
        else -> "1M tokens"
    }
    return ids.mapIndexed { i, id ->
        ServiceModel(id, rate = ServiceRate(BigDecimal(listOf("0.20", "0.12", "0.30")[i]), "CNY", unit))
    } + ServiceModel("reranker-demo")
}

@Composable
internal fun ModelDemo() {
    var service by remember { mutableStateOf(MediaService.IMAGE) }
    val site = remember { MonetwlCoverRoute("demo", "Demo", "https://example.test/demo/v1") }
    val initial = remember {
        MonetwlCoverConfig("sk-demo-local-only", MonetwlCoverConfig.DEFAULT_MODEL, site.profileId, site.baseUrl)
    }
    var cover by remember { mutableStateOf<MonetwlCoverConfig?>(initial) }
    var fallback by remember { mutableStateOf(false) }
    var chooseCover by remember { mutableStateOf(false) }
    var manage by remember { mutableStateOf(false) }
    DemoCard {
        DemoHint(wording("使用虚拟站点和样例报价。切换站点只在本页生效，不需要输入密钥。",
            "Demo sites and sample rates. Changes last only on this page. No API key needed."))
        Actions {
            Action(wording("生图", "Image"), service == MediaService.IMAGE) { service = MediaService.IMAGE }
            Action(wording("朗读", "Speech"), service == MediaService.TTS) { service = MediaService.TTS }
            Action(wording("向量", "Embedding"), service == MediaService.EMBEDDING) { service = MediaService.EMBEDDING }
            Action(wording("视觉", "Vision"), service == MediaService.VISION) { service = MediaService.VISION }
        }
    }
    key(service) {
        var url by remember { mutableStateOf(site.baseUrl) }
        var selected by remember(url) { mutableStateOf("") }
        var choosing by remember(url) { mutableStateOf(false) }
        SettingsCard {
            ServiceSiteRow(service, url, listOf(ServiceSite(site.name, site.baseUrl)), true) { url = it }
        }
        DemoCard {
            Text(selected.ifBlank { wording("尚未选择模型", "No model selected") }, style = MaterialTheme.typography.titleSmall)
            Action(wording("拉取样例模型", "Load sample models"), true) { choosing = true }
        }
        if (choosing) {
            val choices = remember(service, url) { rankServiceModels(service, fixtureModels(service), url) }
            ServiceModelPicker(service, choices, selected, onDismiss = { choosing = false }) {
                selected = it
                choosing = false
            }
        }
    }
    DemoCard {
        Text(wording("周刊封面", "Weekly cover"), style = MaterialTheme.typography.titleMedium)
        DemoHint(cover?.model ?: wording("未绑定站点", "No site selected"))
        Actions {
            Action(wording("服务设置", "Service settings")) { manage = true; chooseCover = true }
            Action(wording("周刊选模型", "Choose cover model"), enabled = cover != null) { manage = false; chooseCover = true }
            if (cover == null) Action(wording("恢复样例", "Restore sample")) { cover = initial; fallback = false }
        }
    }
    if (chooseCover) {
        CoverModelDialog(
            config = MediaConfig(monetwlCover = cover, seedreamMagazineCover = fallback),
            routes = listOf(site), savedRoute = site.takeIf { cover != null }, manageConnections = manage,
            fetchModels = { _, _ -> Result.success(listOf(MonetwlCoverConfig.DEFAULT_MODEL, "gpt-image-2-official", "gpt-image-1-mini-azure")) },
            saveCover = { config, useFallback -> cover = config?.copy(apiKey = initial.apiKey); fallback = useFallback },
            onDismiss = { chooseCover = false },
        )
    }
}
