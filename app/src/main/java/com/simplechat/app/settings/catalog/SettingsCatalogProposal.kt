package com.simplechat.app.settings.catalog

import android.content.Context
import com.simplechat.app.R
import com.simplechat.app.media.offline.OfflineAsrModelState
import com.simplechat.app.settings.catalog.SettingsCatalogRegistry.Keys
import com.simplechat.app.ui.chat.Preset
import java.util.Locale
import java.util.UUID

internal fun buildSettingsProposal(
    requests: List<SettingChangeRequest>,
    summary: String,
    initialEnvironment: SettingsReadEnvironment,
    values: SettingsCatalogValues,
    appContext: Context,
): SettingsChangeProposal {
    val ctx = initialEnvironment.ctx
    var env = initialEnvironment
    val proposalItems = mutableListOf<SettingProposalItem>()
    val rejected = mutableListOf<SettingRejectedItem>()

    // 同一 (key, scope) 去重，保留最后一条
    val deduped = LinkedHashMap<String, SettingChangeRequest>()
    for (req in requests) {
        val cleanKey = req.key.trim()
        val scopeKey = "${cleanKey}::${req.scope?.name.orEmpty()}"
        deduped[scopeKey] = req.copy(key = cleanKey)
    }

    for (req in deduped.values.sortedBy { settingsWriteOrder(it.key) }) {
        val desc = SettingsCatalogRegistry.descriptor(req.key)
        if (env.medication.privacyEnabled && desc?.concernsMedication == true) {
            rejected += SettingRejectedItem(key = "", reason = appContext.getString(R.string.private_setting_unavailable))
            continue
        }
        if (desc == null) {
            rejected += SettingRejectedItem(
                key = req.key,
                reason = "未找到名为「${req.key}」的设置项，请先通过目录检索确认准确 key。",
                suggestedRoute = AppSettingRoute.SETTINGS_ROOT,
            )
            continue
        }
        if (desc.riskLevel == SettingRiskLevel.L3_FORBIDDEN || desc.valueSpec is SettingValueSpec.ActionOnly) {
            rejected += SettingRejectedItem(
                key = desc.key,
                reason = if (desc.key == Keys.PROMPT_IMMERSIVE_ROLEPLAY) desc.summaryZh
                    else "「${desc.titleZh}」属于高危安全项（L3），永不允许模型自动修改，请前往「${desc.route.labelZh}」手动操作。",
                suggestedRoute = desc.route,
            )
            continue
        }
        if (desc.riskLevel == SettingRiskLevel.L0_DIAGNOSTIC || desc.valueSpec is SettingValueSpec.ReadOnly) {
            rejected += SettingRejectedItem(
                key = desc.key,
                reason = "「${desc.titleZh}」是只读诊断项，不可修改。",
                suggestedRoute = desc.route,
            )
            continue
        }
        if (SettingsCatalogLogic.containsCredential(req.rawValue) || SettingsCatalogLogic.containsCredential(req.reason)) {
            rejected += SettingRejectedItem(
                key = desc.key,
                reason = "检测到疑似 API 密钥或令牌，已按安全红线拦截；密钥请在设置页手动安全填写。",
                suggestedRoute = AppSettingRoute.API_KEYS,
            )
            continue
        }

        // 作用域判定
        if (req.scope == SettingScope.CONVERSATION && !desc.supportsConversationOverride && desc.scope != SettingScope.CONVERSATION) {
            rejected += SettingRejectedItem(
                key = desc.key,
                reason = "「${desc.titleZh}」只支持全局设置，无法仅修改当前会话。",
                suggestedRoute = desc.route,
            )
            continue
        }
        val resolvedScope = when {
            req.scope == SettingScope.CONVERSATION && (desc.supportsConversationOverride || desc.scope == SettingScope.CONVERSATION) ->
                SettingScope.CONVERSATION
            desc.scope == SettingScope.CONVERSATION -> SettingScope.CONVERSATION
            else -> SettingScope.GLOBAL
        }
        if (resolvedScope == SettingScope.CONVERSATION && ctx.activeConversationId.isNullOrBlank()) {
            rejected += SettingRejectedItem(
                key = desc.key,
                reason = "「${desc.titleZh}」需要作用于已保存的当前会话，请先打开一个会话或改为全局设置。",
                suggestedRoute = desc.route,
            )
            continue
        }

        // 校验并规范化新值
        val validated = validateForEnvironment(desc, req.rawValue, resolvedScope, env)
        when (validated) {
            is SettingsCatalogLogic.ValueValidation.Invalid -> {
                rejected += SettingRejectedItem(
                    key = desc.key,
                    reason = validated.reason,
                    suggestedRoute = desc.route,
                )
            }
            is SettingsCatalogLogic.ValueValidation.Valid -> {
                val (oldRaw, oldDisplay) = values.readRawAndDisplayForScope(desc, resolvedScope, validated.normalizedRaw, env)
                if (SettingsCatalogLogic.isNoOpChange(desc.key, oldRaw, validated.normalizedRaw)) {
                    rejected += SettingRejectedItem(
                        key = desc.key,
                        reason = "「${desc.titleZh}」当前已是「$oldDisplay」，无需重复修改。",
                        suggestedRoute = desc.route,
                    )
                } else {
                    val target = env.profileTarget(desc.key, resolvedScope, validated.normalizedRaw)
                    val title = if (target != null && desc.key != Keys.API_MODEL) {
                        val profileName = env.stored.providerProfiles.first { it.id == target.profileId }.name
                        listOfNotNull(desc.titleZh, profileName, target.modelId).joinToString(" · ")
                    } else desc.titleZh
                    proposalItems += SettingProposalItem(
                        id = UUID.randomUUID().toString(),
                        key = desc.key,
                        title = title,
                        scope = resolvedScope,
                        riskLevel = desc.riskLevel,
                        route = desc.route,
                        oldValueRaw = oldRaw,
                        oldValueDisplay = oldDisplay,
                        newValueRaw = validated.normalizedRaw,
                        newValueDisplay = validated.display,
                        reason = req.reason.trim().ifBlank { desc.summaryZh },
                        impactNote = desc.impactNoteZh,
                        isConnectivityCritical = desc.isConnectivityCritical,
                        defaultSelected = true,
                        profileTarget = target,
                    )
                    env = env.afterRoutingChange(desc.key, resolvedScope, validated.normalizedRaw)
                }
            }
        }
    }

    val (enrichedItems, warnings) = SettingsCatalogLogic.attachCouplingWarnings(
        items = proposalItems,
        stored = env.stored,
        mediaConfig = env.media,
        activeModel = env.effectiveModel,
        conversationModelLocked = env.convModelLock != null,
        hasSearchKeys = SettingsCatalogLogic.searchConfiguration(env.stored, env.media).hasSearchKeys,
    )

    return SettingsChangeProposal(
        id = UUID.randomUUID().toString(),
        summary = summary.trim().ifBlank {
            if (enrichedItems.isEmpty()) "设置修改提案（无有效可写项）"
            else "建议调整 ${enrichedItems.size} 项设置"
        },
        items = enrichedItems,
        rejected = rejected,
        warnings = warnings,
        conversationId = ctx.activeConversationId,
    )
}

internal fun settingsWriteOrder(key: String): Int = when (key) {
    Keys.API_ACTIVE_PROFILE -> 0
    Keys.API_MODEL -> 1
    Keys.API_CONVERSATION_MODEL_LOCK -> 2
    else -> 3
}

private fun validateForEnvironment(
    desc: SettingDescriptor,
    rawValue: String,
    scope: SettingScope,
    env: SettingsReadEnvironment,
): SettingsCatalogLogic.ValueValidation {
    // 先跑通用 L3 / L0 / 凭据拦截
    if (desc.riskLevel == SettingRiskLevel.L3_FORBIDDEN || desc.riskLevel == SettingRiskLevel.L0_DIAGNOSTIC || SettingsCatalogLogic.containsCredential(rawValue)) {
        return SettingsCatalogLogic.validateStaticValue(desc, rawValue)
    }

    return when (desc.key) {
        Keys.API_ACTIVE_PROFILE -> {
            val target = rawValue.trim()
            val profile = env.stored.providerProfiles.firstOrNull {
                it.id == target || it.name.equals(target, ignoreCase = true)
            } ?: return SettingsCatalogLogic.ValueValidation.Invalid(
                "未找到名为「$target」的已配置连接；已有连接：${env.stored.providerProfiles.joinToString("、") { "${it.name}(${it.id})" }}。",
            )
            SettingsCatalogLogic.ValueValidation.Valid(profile.id, "${profile.name} (${SettingsCatalogLogic.safeProviderName(profile.kind)})")
        }

        Keys.API_MODEL -> {
            val target = rawValue.trim()
            if (target.isEmpty() || target.length > 120 || target.any { it.isWhitespace() }) {
                return SettingsCatalogLogic.ValueValidation.Invalid("模型 ID 不能为空且不能包含空白字符。")
            }
            val explicitProfileId = target.substringBefore("::", missingDelimiterValue = "").trim()
            val modelPart = if ("::" in target) target.substringAfter("::").trim() else target
            if (modelPart.isEmpty()) {
                return SettingsCatalogLogic.ValueValidation.Invalid("请提供有效的模型 ID。")
            }
            val profile = if (explicitProfileId.isNotEmpty()) {
                env.stored.providerProfiles.firstOrNull {
                    it.id == explicitProfileId || it.name.equals(explicitProfileId, ignoreCase = true)
                } ?: return SettingsCatalogLogic.ValueValidation.Invalid("未找到指定连接「$explicitProfileId」。")
            } else {
                env.stored.activeProfile
            }
            if (profile != null) {
                val match = profile.catalogModels().firstOrNull { it.id.equals(modelPart, ignoreCase = true) }
                if (match != null || explicitProfileId.isNotEmpty()) {
                    val modelId = match?.id ?: modelPart
                    return SettingsCatalogLogic.ValueValidation.Valid("${profile.id}::$modelId", "${profile.name} · $modelId")
                }
            }
            // 跨连接精确匹配
            val crossMatch = env.stored.providerProfiles.mapNotNull { p ->
                p.catalogModels().firstOrNull { it.id.equals(modelPart, ignoreCase = true) }?.let { p to it }
            }
            if (crossMatch.size == 1) {
                val (p, m) = crossMatch.first()
                return SettingsCatalogLogic.ValueValidation.Valid("${p.id}::${m.id}", "${p.name} · ${m.id}")
            }
            val fallbackProfile = profile
                ?: return SettingsCatalogLogic.ValueValidation.Invalid("当前没有活跃的服务商连接。")
            SettingsCatalogLogic.ValueValidation.Valid(
                "${fallbackProfile.id}::$modelPart",
                "${fallbackProfile.name} · $modelPart",
            )
        }

        Keys.CHAT_CONTEXT_CAP -> {
            val trimmed = rawValue.trim()
            if (scope == SettingScope.CONVERSATION &&
                trimmed.lowercase(Locale.ROOT) in setOf("follow", "follow_global", "跟随全局", "null", "clear", "重置")
            ) {
                SettingsCatalogLogic.ValueValidation.Valid("FOLLOW", "跟随全局设置")
            } else {
                SettingsCatalogLogic.validateStaticValue(desc, rawValue)
            }
        }

        Keys.CHAT_COMPACTION_MODE -> {
            val trimmed = rawValue.trim()
            if (scope == SettingScope.CONVERSATION &&
                trimmed.lowercase(Locale.ROOT) in setOf("follow", "follow_global", "跟随全局", "null", "clear", "重置")
            ) {
                SettingsCatalogLogic.ValueValidation.Valid("FOLLOW", "跟随全局设置")
            } else {
                SettingsCatalogLogic.validateStaticValue(desc, rawValue)
            }
        }

        Keys.CHAT_COMPACT_MODEL -> {
            val trimmed = rawValue.trim()
            if (trimmed.isEmpty() || trimmed.lowercase(Locale.ROOT) in setOf("follow", "auto", "跟随当前", "跟随当前会话模型", "跟随辅助模型", "默认")) {
                return SettingsCatalogLogic.ValueValidation.Valid("FOLLOW", "跟随辅助模型")
            }
            val pid = if ("::" in trimmed) trimmed.substringBefore("::").trim() else env.stored.activeProfileId
            val mid = if ("::" in trimmed) trimmed.substringAfter("::").trim() else trimmed
            val profile = env.stored.providerProfiles.firstOrNull {
                it.id == pid || it.name.equals(pid, ignoreCase = true)
            } ?: return SettingsCatalogLogic.ValueValidation.Invalid("未找到压缩模型所属连接「$pid」。")
            if (mid.isEmpty() || mid.any { it.isWhitespace() }) {
                return SettingsCatalogLogic.ValueValidation.Invalid("压缩模型 ID 无效。")
            }
            SettingsCatalogLogic.ValueValidation.Valid("${profile.id}::$mid", "${profile.name} · $mid")
        }

        Keys.PROMPT_CONVERSATION_PRESETS -> {
            val trimmed = rawValue.trim()
            if (trimmed.isEmpty() || trimmed.lowercase(Locale.ROOT) in setOf("none", "clear", "清空", "无")) {
                return SettingsCatalogLogic.ValueValidation.Valid("", "不挂载任何预设")
            }
            val tokens = trimmed.split(',', '，', '\n').map(String::trim).filter(String::isNotEmpty)
            val resolved = mutableListOf<Preset>()
            for (tok in tokens) {
                val found = env.allPresets.firstOrNull {
                    it.id.equals(tok, ignoreCase = true) || it.name.equals(tok, ignoreCase = true)
                } ?: return SettingsCatalogLogic.ValueValidation.Invalid(
                    "未找到预设「$tok」；当前可用预设：${env.allPresets.joinToString("、") { it.name }.ifEmpty { "暂无" }}。",
                )
                if (resolved.none { it.id == found.id }) resolved += found
            }
            SettingsCatalogLogic.ValueValidation.Valid(
                resolved.joinToString(",") { it.id },
                resolved.joinToString(" → ") { it.name },
            )
        }

        Keys.MCP_SERVER_ENABLED -> {
            val trimmed = rawValue.trim()
            val sep = when {
                '=' in trimmed -> '='
                ':' in trimmed -> ':'
                else -> return SettingsCatalogLogic.ValueValidation.Invalid("请使用「serverId=true/false」或「服务名=true/false」格式。")
            }
            val target = trimmed.substringBefore(sep).trim()
            val boolRaw = trimmed.substringAfter(sep).trim()
            val enabled = SettingsCatalogLogic.parseBoolean(boolRaw)
                ?: return SettingsCatalogLogic.ValueValidation.Invalid("MCP 开关值无效，须为 true/false。")
            val server = env.mcp.firstOrNull {
                it.id == target || it.name.equals(target, ignoreCase = true)
            } ?: return SettingsCatalogLogic.ValueValidation.Invalid(
                "未找到已配置的 MCP 服务「$target」（不可通过助手新建 MCP 地址，请前往 MCP 页手动添加）。",
            )
            SettingsCatalogLogic.ValueValidation.Valid(
                "${server.id}=$enabled",
                "${server.name}：${SettingsCatalogLogic.formatBool(enabled)}",
            )
        }

        Keys.VOICE_OFFLINE_ASR_ENABLED -> {
            val res = SettingsCatalogLogic.validateStaticValue(desc, rawValue)
            if (res is SettingsCatalogLogic.ValueValidation.Valid && res.normalizedRaw == "true" &&
                env.offlineState !is OfflineAsrModelState.Ready
            ) {
                SettingsCatalogLogic.ValueValidation.Invalid("离线 SenseVoice 模型（约 228MB）尚未下载完成，请先前往「朗读与离线语音」页手动下载。")
            } else res
        }

        Keys.MEDIA_IMAGE_MODEL -> {
            val trimmed = rawValue.trim()
            if (trimmed.isEmpty() || trimmed.length > 120 || trimmed.any { it.isWhitespace() }) {
                SettingsCatalogLogic.ValueValidation.Invalid("生图模型 ID 不能为空且不能包含空格。")
            } else {
                SettingsCatalogLogic.ValueValidation.Valid(trimmed, trimmed)
            }
        }

        Keys.ZINE_MODEL_ID -> {
            val trimmed = rawValue.trim()
            if (trimmed.isEmpty() || trimmed.lowercase(Locale.ROOT) in setOf("auto", "自动", "默认")) {
                SettingsCatalogLogic.ValueValidation.Valid("AUTO", "跟随辅助模型")
            } else if (trimmed.length > 120 || trimmed.any { it.isWhitespace() }) {
                SettingsCatalogLogic.ValueValidation.Invalid("周刊模型 ID 不能包含空白字符且不超过 120 字。")
            } else {
                SettingsCatalogLogic.ValueValidation.Valid(trimmed, trimmed)
            }
        }

        else -> SettingsCatalogLogic.validateStaticValue(desc, rawValue)
    }
}
