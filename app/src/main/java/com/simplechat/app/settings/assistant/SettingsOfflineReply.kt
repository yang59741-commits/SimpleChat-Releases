package com.simplechat.app.settings.assistant

import com.simplechat.app.settings.catalog.AppSettingRoute
import com.simplechat.app.settings.catalog.SettingCatalogSearchHit
import com.simplechat.app.settings.catalog.SettingHealthItem
import com.simplechat.app.settings.catalog.SettingHealthSeverity
import com.simplechat.app.settings.catalog.SettingsNavigationAction

internal fun settingsOfflineReply(
    replyId: String,
    hits: List<SettingCatalogSearchHit>,
    health: List<SettingHealthItem>,
    uiText: (String, String) -> String,
): SettingsAssistantMessage {
    val issues = health.filter { it.severity == SettingHealthSeverity.ERROR || it.severity == SettingHealthSeverity.WARNING }

    val text = buildString {
        appendLine(uiText("辅助模型未连接，已在本地搜索设置并检查配置。", "The helper model is offline. I searched your settings and checked your configuration locally."))
        if (hits.isNotEmpty()) {
            appendLine()
            appendLine(uiText("相关设置项：", "Related settings"))
            hits.forEach { hit ->
                val descriptor = hit.descriptor
                append("• ").append(uiText(descriptor.titleZh, descriptor.titleEn))
                    .append(uiText("（当前：", " (current: ")).append(hit.currentDisplay).append(uiText("）", ")"))
                val summary = uiText(descriptor.summaryZh, descriptor.summaryEn)
                if (summary.isNotBlank()) {
                    append(" — ").append(summary)
                }
                appendLine()
            }
        }
        if (issues.isNotEmpty()) {
            appendLine()
            appendLine(uiText("配置提醒：", "Configuration alerts"))
            issues.take(3).forEach { item ->
                append("• ").append(item.title).append(uiText("：", ": ")).appendLine(item.detail)
            }
        }
        if (hits.isEmpty() && issues.isEmpty()) {
            appendLine()
            append(uiText(
                "请先在「API 密钥池」中配置密钥，配好后即可由模型诊断参数冲突并生成一键修改提案。",
                "Add an API key to the key pool and configure a helper model to diagnose conflicts and suggest changes.",
            ))
        }
    }.trim()

    val navs = buildList {
        val seen = LinkedHashSet<AppSettingRoute>()
        if (seen.add(AppSettingRoute.API_KEYS)) {
            add(SettingsNavigationAction(AppSettingRoute.API_KEYS, uiText("前往配置 API 密钥", "Configure API keys")))
        }
        hits.forEach { hit ->
            if (size < 4 && seen.add(hit.descriptor.route)) {
                add(
                    SettingsNavigationAction(
                        route = hit.descriptor.route,
                        label = uiText(hit.descriptor.route.labelZh, hit.descriptor.route.labelEn),
                        highlightKey = hit.descriptor.key,
                    ),
                )
            }
        }
    }

    return SettingsAssistantMessage(
        id = replyId,
        role = SettingsAssistantRole.ASSISTANT,
        text = text,
        navActions = navs,
    )
}
