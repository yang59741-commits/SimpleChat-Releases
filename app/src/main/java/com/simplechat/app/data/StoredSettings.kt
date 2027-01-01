package com.simplechat.app.data

import android.content.Context
import com.simplechat.app.net.ApiStyle
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.isLocalGateway

/** 持久化的全局配置。 */
data class StoredSettings(
    val providerId: String = "DEEPSEEK",
    val baseUrl: String = "https://api.deepseek.com",
    val modelId: String = "deepseek-flash",
    val apiKey: String = "",
    val providerProfiles: List<ProviderProfile> = emptyList(),
    val activeProfileId: String = "",
    val reasoningLevelId: String = "OFF",
    val temperature: Float = 1.0f,
    val topP: Float = 1.0f,
    val maxTokens: Int = 0,
    /** 外观：SYSTEM / LIGHT / DARK。 */
    val themeModeId: String = "SYSTEM",
    val coldStartAnimation: Boolean = true,
    val splashBirthday: SplashBirthday? = null,
    /** 主题色：AccentColor.name，见 settings/Appearance.kt。 */
    val accentColorId: String = "PERSIMMON",
    /** 字号倍率。 */
    val fontScale: Float = 1.0f,
    /** 字号是否跟随系统辅助功能设置。 */
    val followSystemFont: Boolean = true,
    /** 思考内容是否自动折叠（关闭则默认展开，需手动收起）。 */
    val autoCollapseThinking: Boolean = true,
    /** 是否用 flash 档模型为会话写检索摘要（跨会话检索用同义词也能找到）。 */
    val conversationSummaries: Boolean = true,
    /** 每轮把最近几个其他会话的标题与日期交给模型（默认开启精简 8 条）：让它知道有哪些背景，更常主动查证。 */
    val recentDirectory: Boolean = true,
    /** 上下文工作窗口档位：0 = 自动，-1 = 模型上限，>0 = 手动预设（见 [ContextBudget]）。 */
    val contextCapTokens: Int = ContextBudget.AUTO_CAP,
    /** 估算占用到压缩线后，回复结束时是否自动压缩。 */
    val autoCompact: Boolean = true,
    /** 持久化的 token 估算校准系数（key -> factor，见 [TokenCalibration]）。 */
    val tokenCalibrations: Map<String, Float> = emptyMap(),
    /** 可选的专用压缩模型所属连接 ID（空串 = 使用辅助模型）。 */
    val compactModelProfileId: String = "",
    /** 可选的专用压缩模型 ID（空串 = 使用辅助模型）。 */
    val compactModelId: String = "",
    /** 均为空时只使用官方 DeepSeek Flash，不跟随会话连接。 */
    val auxiliaryProfileId: String = "",
    val auxiliaryModelId: String = "",
    /** 全局压缩摘要风格：`AUTO` / `GENERAL` / `LITERARY`。 */
    val compactionModeId: String = "AUTO",
    /** 新对话默认模式：CREATIVE / ROLEPLAY。 */
    val defaultModeId: String = "CREATIVE",
    /** 界面语言：AppLanguage 的枚举名，见 data/LocaleHelper.kt。 */
    val languageId: String = "SYSTEM",
    /** 余额页里 DeepSeek 的展示币种：DeepSeekCurrencyMode 的枚举名，见 balance/DeepSeekCurrency.kt。 */
    val deepSeekCurrencyId: String = "AUTO",
    /**
     * 协议通道：`AUTO` / `OPENAI` / `ANTHROPIC`。
     *
     * `AUTO` 按端点解析 —— DeepSeek 官方走扩展通道，其余走 OpenAI 兼容（见 `ApiStyle`）。
     */
    val apiStyleId: String = "AUTO",
    /** 普通聊天默认按需搜索，沿用用户在 API 配置中保存的开关。 */
    val webSearch: Boolean = true,
    /**
     * 地区（用于「时间地点提醒」里的地点那一项），自由文本，留空则不填。
     *
     * 不做省/市二级联动：那套 13KB 的数据与三级选择器，收益远小于维护成本，
     * 而提醒里这一项本来就只是给模型一个「用户在哪儿」的粗略印象。
     */
    val locationRegion: String = "",
    /**
     * 朗读音色。
     *
     * - [ttsVoiceName]：系统 TTS 引擎里的 `Voice.name`（机器标识，用来精确选中）。
     *   空串 = 跟随系统默认（按界面语言挑一个本地音色）。
     * - [ttsVoiceLabel]：选中时给用户看的名字（地区 + 是否联网）。**单独存一份**，
     *   因为音色名是 `zh-cn-x-ccc-local` 这种机器 ID，界面不可能现算，而每次进设置页
     *   都去初始化一次 TTS 引擎只为显示一个名字也不划算。
     */
    val ttsVoiceName: String = "",
    val ttsVoiceLabel: String = "",
    val defaultPreferences: String = "",
    /**
     * 助手形象名：统一控制聊天、表情包、手账、视觉设定库、通知与语音通话身份中展示的角色名字。
     * 空串 = 使用内置默认名（字符串资源 `assistant_default_name`）。
     *
     * 详细角色人设与语气由 [globalSystemPrompt] 指定。
     */
    val assistantName: String = "",
    /**
     * 助手头像的版本号：0 = 内置默认头像；> 0 = 用户自选头像（存在 `filesDir/assistant/avatar.png`），
     * 每换一次加一，界面据此重新解码。
     */
    val assistantAvatarVersion: Long = 0L,
    val globalSystemPrompt: String = "",
    /** 仅在解析具体会话的连接时填入。全局偏好不能开启或解除会话的沉浸模式。 */
    val immersiveRoleplaySince: Long? = null,
    val assistantStickersEnabled: Boolean = true,
    val recentStickerIds: List<String> = emptyList(),
    /** Android 16 实时活动（超级岛）与流式/生图后台保活。 */
    val liveUpdatesEnabled: Boolean = true,
    /** 豆包实时语音通话在熄屏 / 切应用后保持后台通话。 */
    val backgroundVoiceCallEnabled: Boolean = true,
    val userDescription: String = "",
) {
    val immersiveRoleplay: Boolean get() = immersiveRoleplaySince != null
    val activeProfile: ProviderProfile? get() = providerProfiles.firstOrNull { it.id == activeProfileId }
    val hasKey: Boolean get() = activeProfile?.hasActiveKey ?: apiKey.isNotBlank()
    val canOmitKey: Boolean get() = activeProfile?.canOmitKey ?: (apiKey.isBlank() && isLocalGateway(baseUrl))
    val canUseChat: Boolean get() = activeProfile?.canUseChat
        ?: (apiKey.isNotBlank() || providerId == ProviderKind.OPENCODE_GO.name || canOmitKey)
    val offThinkingAsLow: Boolean get() = resolvedApiStyle == ApiStyle.OPENAI && activeProfile?.effectiveOffThinkingAsLow == true
    val offReasoningEffort: String? get() = if (offThinkingAsLow) ProviderProfile.OFF_THINKING_LOW_EFFORT else null

    fun activeCredentials(): GatewayCredentials =
        activeProfile?.credentials() ?: GatewayCredentials.single(apiKey, activeProfileId, baseUrl)

    fun credentialsFor(profileId: String): GatewayCredentials {
        providerProfiles.firstOrNull { it.id == profileId }?.let { return it.credentials() }
        return if (profileId == activeProfileId) GatewayCredentials.single(apiKey, profileId, baseUrl)
        else GatewayCredentials(profileId = profileId, keys = emptyList())
    }

    /** 请求实际使用的协议：扩展通道的服务端工具与 OpenAI 客户端工具分别调度。 */
    val resolvedApiStyle: ApiStyle
        get() = ApiStyle.resolve(
            kind = runCatching { ProviderKind.valueOf(providerId) }.getOrDefault(ProviderKind.DEEPSEEK),
            configuredId = apiStyleId,
            baseUrl = baseUrl,
        )

    /** 不同协议均可开启智能搜索。 */
    val supportsWebSearch: Boolean get() = true

    fun resolvedAssistantName(defaultName: String): String =
        assistantName.trim().ifBlank { defaultName }

    fun resolvedAssistantName(context: Context): String =
        resolvedAssistantName(
            LocaleHelper.localizedContext(context).getString(com.simplechat.app.R.string.assistant_default_name),
        )
}
