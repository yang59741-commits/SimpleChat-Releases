package com.simplechat.app.settings.catalog

import androidx.compose.runtime.Immutable

/** 设置作用域：用于向模型和用户清晰区分影响范围，避免误把全局项当单会话项。 */
enum class SettingScope {
    /** 全局生效，跨会话共享。 */
    GLOBAL,
    /** 仅对当前会话生效。 */
    CONVERSATION,
    /** 纯内存临时态（重启后重置，例如单轮 MCP 授权）。 */
    EPHEMERAL,
}

/** 四级风险分层：L3 物理不注册任何写能力，L1/L2 一律走 Proposal-Only 二次确认。 */
enum class SettingRiskLevel {
    /** 只读诊断与健康状态。 */
    L0_DIAGNOSTIC,
    /** 低风险可逆体验项（外观、采样、展示偏好等）。 */
    L1_SAFE,
    /** 中高风险行为/成本/隐私/网络/调度项（需强确认 + 风险提示 + 回滚保护）。 */
    L2_IMPACT,
    /** 高危红线（密钥、网关 Base URL、MCP 地址、清库/导入导出、权限等），严禁模型写入。 */
    L3_FORBIDDEN,
}

/** 强类型客户端深链路由白名单；客户端渲染导航胶囊前强制校验，杜绝模型编造死链。 */
enum class AppSettingRoute(val wireName: String, val labelZh: String, val labelEn: String) {
    SETTINGS_ROOT("settings_root", "更多设置", "Settings"),
    API("api", "API 配置", "API Configuration"),
    API_KEYS("api_keys", "API 密钥池", "API Key Pool"),
    API_MODELS("api_models", "模型管理与能力覆盖", "Model Manager"),
    IMAGE_STUDIO("image_studio", "生图画室", "Image Studio"),
    SERVICES("services", "模型与多模态服务", "Models & Services"),
    NETWORK("network", "网络连接与直连路由", "Network Routing"),
    MCP("mcp", "Remote MCP 工具", "Remote MCP Tools"),
    BALANCE("balance", "余额与消费账本", "Balance & Usage"),
    PRESETS("presets", "系统提示词预设", "Prompt Presets"),
    FONT("font", "字体与排版", "Font & Typography"),
    BIRTHDAY("birthday", "生日开屏", "Birthday greeting"),
    VOICE("voice", "朗读与离线语音", "Voice & Offline ASR"),
    DATA("data", "数据备份与管理", "Data & Backup"),
    ABOUT("about", "关于 Fu chat", "About"),
    TAB_MEMORY("tab_memory", "长期记忆", "Memory"),
    STICKY_NOTES("sticky_notes", "便签板", "Sticky Notes"),
    TAB_MEDICATION("tab_medication", "每日打卡与奖励图", "Daily Check-in & Rewards"),
    ZINE_SETTINGS("zine_settings", "每周手账周刊设置", "Weekly Zine Settings"),
    CHAT_PANEL_THINKING("chat_panel_thinking", "思考与模型面板", "Thinking & Model Panel"),
    CHAT_PANEL_STATS("chat_panel_stats", "上下文与压缩面板", "Context & Compaction"),
    CHAT_PANEL_SETTINGS("chat_panel_settings", "当前对话设置面板", "Chat Settings Panel"),
    CHAT_PANEL_ATTACH("chat_panel_attach", "聊天输入框加号面板", "Chat Plus Panel"),
    ASSISTANT_PROFILE("assistant_profile", "助手名片与形象", "Assistant Profile"),
    ;

    companion object {
        fun fromWireName(raw: String?): AppSettingRoute? {
            if (raw.isNullOrBlank()) return null
            val normalized = raw.trim().lowercase()
            return entries.firstOrNull { it.wireName == normalized || it.name.lowercase() == normalized }
        }
    }
}

/** 顶层功能分组，供渐进披露目录（settings_list_categories）与本地搜索归类使用。 */
enum class SettingCategory(
    val id: String,
    val titleZh: String,
    val titleEn: String,
    val summaryZh: String,
    val defaultRoute: AppSettingRoute,
) {
    MODELS_API(
        id = "models_api",
        titleZh = "模型、接口与通道",
        titleEn = "Models & API",
        summaryZh = "活跃连接、模型选择、单会话锁模型、协议通道、模型能力覆盖与密钥池体检",
        defaultRoute = AppSettingRoute.API,
    ),
    CHAT_SAMPLING(
        id = "chat_sampling",
        titleZh = "思考、采样与上下文",
        titleEn = "Thinking, Sampling & Context",
        summaryZh = "思考强度、温度/Top-P/输出上限、联网搜索、上下文窗口、自动压缩与跨会话摘要",
        defaultRoute = AppSettingRoute.CHAT_PANEL_SETTINGS,
    ),
    PROMPTS_PRESETS(
        id = "prompts_presets",
        titleZh = "提示词与预设",
        titleEn = "Prompts & Presets",
        summaryZh = "全局系统提示词、默认偏好、单会话补充提示词与预设挂载",
        defaultRoute = AppSettingRoute.PRESETS,
    ),
    SERVICES_MEDIA(
        id = "services_media",
        titleZh = "语音、生图与多模态",
        titleEn = "Voice, Image & Media",
        summaryZh = "联网搜索源、生图/识图/语音模型、豆包云朗读语速语气与离线 SenseVoice",
        defaultRoute = AppSettingRoute.SERVICES,
    ),
    NETWORK_MCP(
        id = "network_mcp",
        titleZh = "网络路由与 MCP",
        titleEn = "Network & MCP",
        summaryZh = "6 项服务的直连/跟随系统代理路由、Remote MCP 服务开关与本轮授权",
        defaultRoute = AppSettingRoute.NETWORK,
    ),
    MEMORY(
        id = "memory",
        titleZh = "长期记忆与语义检索",
        titleEn = "Memory & Embeddings",
        summaryZh = "记忆开关、写入策略（混合/自动/只读）、提醒、单会话暂停与向量检索",
        defaultRoute = AppSettingRoute.TAB_MEMORY,
    ),
    APPEARANCE(
        id = "appearance",
        titleZh = "外观、语言与助手形象",
        titleEn = "Appearance & Assistant",
        summaryZh = "深浅色、主题色、语言、字体倍率、助手昵称与表情包",
        defaultRoute = AppSettingRoute.SETTINGS_ROOT,
    ),
    MEDICATION_REWARD(
        id = "medication_reward",
        titleZh = "每日打卡与奖励图",
        titleEn = "Daily Check-in & Rewards",
        summaryZh = "打卡提醒时间、聊天拦截门禁、宽限时长与奖励图风格/水印/天气地点",
        defaultRoute = AppSettingRoute.TAB_MEDICATION,
    ),
    ZINE(
        id = "zine",
        titleZh = "每周手账周刊",
        titleEn = "Weekly Zine",
        summaryZh = "自动装订计划、送达时间、云端生成开关、封面、印章与默认隐私级别",
        defaultRoute = AppSettingRoute.ZINE_SETTINGS,
    ),
    BALANCE_DATA(
        id = "balance_data",
        titleZh = "余额、通知与数据管理",
        titleEn = "Balance, System & Data",
        summaryZh = "余额币种/自动刷新、实时更新通知、后台语音保活、消费统计与数据导入导出",
        defaultRoute = AppSettingRoute.BALANCE,
    ),
    ;

    companion object {
        fun fromId(raw: String?): SettingCategory? {
            if (raw.isNullOrBlank()) return null
            val normalized = raw.trim().lowercase()
            return entries.firstOrNull { it.id == normalized || it.name.lowercase() == normalized }
        }
    }
}

@Immutable
data class SettingOption(
    val value: String,
    val labelZh: String,
    val labelEn: String = labelZh,
)

@Immutable
data class SettingIntOption(
    val value: Int,
    val labelZh: String,
    val labelEn: String = labelZh,
)

/** 设置值约束描述，供校验器、Schema 生成器与 UI 共同复用。 */
sealed interface SettingValueSpec {
    data object Bool : SettingValueSpec
    data class EnumChoice(val options: List<SettingOption>) : SettingValueSpec
    data class IntRange(val min: Int, val max: Int, val step: Int = 1, val unit: String = "") : SettingValueSpec
    data class FloatRange(val min: Float, val max: Float, val step: Float = 0.05f) : SettingValueSpec
    data class IntSteps(val values: List<SettingIntOption>) : SettingValueSpec
    data class Text(val maxLength: Int = 200, val allowBlank: Boolean = true, val multiline: Boolean = false) : SettingValueSpec
    data class DynamicChoice(val sourceHint: String) : SettingValueSpec
    data object ReadOnly : SettingValueSpec
    data object ActionOnly : SettingValueSpec
}

/** 单一事实源：一个设置项（或诊断维度）的完整结构化元数据。 */
@Immutable
data class SettingDescriptor(
    val key: String,
    val category: SettingCategory,
    val titleZh: String,
    val titleEn: String,
    val summaryZh: String,
    val summaryEn: String,
    val keywords: List<String>,
    val scope: SettingScope,
    val riskLevel: SettingRiskLevel,
    val valueSpec: SettingValueSpec,
    val route: AppSettingRoute,
    val couplingNotesZh: String = "",
    val impactNoteZh: String = "",
    val isConnectivityCritical: Boolean = false,
    val supportsConversationOverride: Boolean = false,
) {
    internal val concernsMedication: Boolean
        get() = category == SettingCategory.MEDICATION_REWARD || key == SettingsCatalogRegistry.Keys.ZINE_WAIT_FOR_MEDICATION

    val isWritable: Boolean
        get() = riskLevel == SettingRiskLevel.L1_SAFE || riskLevel == SettingRiskLevel.L2_IMPACT
}

/** 脱敏后的设置项实时状态快照（包含全局值、单会话覆盖与实际生效值）。 */
@Immutable
data class SettingValueSnapshot(
    val key: String,
    val title: String,
    val category: SettingCategory,
    val scope: SettingScope,
    val riskLevel: SettingRiskLevel,
    val route: AppSettingRoute,
    val globalValue: String,
    val globalDisplay: String,
    val conversationOverride: String? = null,
    val conversationOverrideDisplay: String? = null,
    val effectiveValue: String,
    val effectiveDisplay: String,
    val effectiveReason: String = "",
    val couplingNotes: String = "",
)

enum class SettingHealthSeverity { OK, INFO, WARNING, ERROR }

/** 离线配置体检条目（无 API Key / 断网冷启动时也能 0 延迟展示）。 */
@Immutable
data class SettingHealthItem(
    val id: String,
    val severity: SettingHealthSeverity,
    val title: String,
    val detail: String,
    val route: AppSettingRoute,
    val actionLabel: String,
)

@Immutable
data class SettingCatalogSearchHit(
    val descriptor: SettingDescriptor,
    val currentDisplay: String,
    val score: Float,
)

/** 模型或降级协议发出的单条修改请求（尚未通过校验）。 */
@Immutable
data class SettingChangeRequest(
    val key: String,
    val rawValue: String,
    val scope: SettingScope? = null,
    val reason: String = "",
)

@Immutable
data class SettingProfileTarget(val profileId: String, val modelId: String? = null)

/** 已通过客户端白名单与约束校验的变更提案条目。 */
@Immutable
data class SettingProposalItem(
    val id: String,
    val key: String,
    val title: String,
    val scope: SettingScope,
    val riskLevel: SettingRiskLevel,
    val route: AppSettingRoute,
    val oldValueRaw: String,
    val oldValueDisplay: String,
    val newValueRaw: String,
    val newValueDisplay: String,
    val reason: String,
    val impactNote: String = "",
    val warningNote: String = "",
    val isConnectivityCritical: Boolean = false,
    val defaultSelected: Boolean = true,
    val profileTarget: SettingProfileTarget? = null,
)

@Immutable
data class SettingRejectedItem(
    val key: String,
    val reason: String,
    val suggestedRoute: AppSettingRoute? = null,
)

/** 一组结构化变更提案：模型只能产出此对象，绝不直接落盘。 */
@Immutable
data class SettingsChangeProposal(
    val id: String,
    val summary: String,
    val items: List<SettingProposalItem>,
    val rejected: List<SettingRejectedItem> = emptyList(),
    val warnings: List<String> = emptyList(),
    val conversationId: String? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
)

@Immutable
data class SettingRollbackEntry(
    val key: String,
    val scope: SettingScope,
    val conversationId: String?,
    val previousRawValue: String,
    val title: String,
    val previousDisplay: String,
    val profileTarget: SettingProfileTarget? = null,
    val previousActiveProfileId: String? = null,
)

/** 应用变更前拍摄的本地事务快照，断网/无模型也能原地一键恢复。 */
@Immutable
data class SettingsUndoSnapshot(
    val id: String,
    val summary: String,
    val entries: List<SettingRollbackEntry>,
    val isConnectivityCritical: Boolean,
    val appliedAtMs: Long = System.currentTimeMillis(),
)

@Immutable
data class SettingsProposalApplyResult(
    val appliedCount: Int,
    val skippedReasons: List<String> = emptyList(),
    val undoSnapshot: SettingsUndoSnapshot? = null,
)

/** 经过客户端强枚举校验的深链跳转胶囊动作。 */
@Immutable
data class SettingsNavigationAction(
    val route: AppSettingRoute,
    val label: String,
    val highlightKey: String? = null,
)

/** 调用设置助手时附带的脱敏上下文（当前会话 ID/标题、可选最近报错信息）。 */
@Immutable
data class SettingsAssistantContext(
    val activeConversationId: String? = null,
    val activeConversationTitle: String? = null,
    val lastErrorMessage: String? = null,
)

/** 统一的设置目录、诊断、提案校验与事务执行引擎契约。 */
interface SettingsCatalogEngine {
    val medicationPrivacyEnabled: Boolean get() = false

    fun allDescriptors(): List<SettingDescriptor>
    fun descriptor(key: String): SettingDescriptor?
    fun search(
        query: String,
        category: SettingCategory? = null,
        limit: Int = 8,
        ctx: SettingsAssistantContext = SettingsAssistantContext(),
    ): List<SettingCatalogSearchHit>

    suspend fun readSnapshots(
        keys: List<String>? = null,
        categories: List<SettingCategory>? = null,
        ctx: SettingsAssistantContext = SettingsAssistantContext(),
    ): List<SettingValueSnapshot>

    suspend fun readDiagnosticsJson(ctx: SettingsAssistantContext = SettingsAssistantContext()): String
    suspend fun runHealthCheck(ctx: SettingsAssistantContext = SettingsAssistantContext()): List<SettingHealthItem>

    suspend fun buildProposal(
        requests: List<SettingChangeRequest>,
        summary: String,
        ctx: SettingsAssistantContext = SettingsAssistantContext(),
    ): SettingsChangeProposal

    suspend fun applyProposal(
        proposal: SettingsChangeProposal,
        selectedItemIds: Set<String>,
    ): SettingsProposalApplyResult

    suspend fun undo(snapshot: SettingsUndoSnapshot): Boolean

    fun containsCredential(text: String): Boolean
    fun lastConnectivityUndo(): SettingsUndoSnapshot?
    fun clearLastConnectivityUndo()
}
