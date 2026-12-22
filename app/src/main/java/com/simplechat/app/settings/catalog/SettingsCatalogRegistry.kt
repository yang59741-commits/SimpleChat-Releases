package com.simplechat.app.settings.catalog

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Fu chat 设置目录。
 *
 * 统一驱动：
 * 1. 「更多」设置页本地离线搜索与帮助说明；
 * 2. 模型首轮渐进披露的紧凑分类索引与按需拉取的完整 Schema；
 * 3. 提案校验器、作用域标示、耦合提示与强校验 Deep Link 路由；
 * 4. `SettingsCatalogCoverageTest` 字段覆盖率门禁（新增配置字段未登记即单测报错）。
 *
 * 安全红线：所有 API 密钥 / 密钥池 / Base URL / Profile 增删 / MCP 地址与令牌 /
 * JSON 导入 / 清库与备份 / 228MB 离线模型下载 / 系统权限 / 相册二进制素材一律归入
 * [SettingRiskLevel.L3_FORBIDDEN] 且仅声明 [SettingValueSpec.ActionOnly]，物理不开放写能力。
 */
object SettingsCatalogRegistry {

    object Keys {
        // ── 模型、接口与通道 (MODELS_API) ──
        const val API_ACTIVE_PROFILE = "api.active_profile"
        const val API_AUXILIARY_MODEL = "api.auxiliary_model"
        const val API_MODEL = "api.model"
        const val API_CONVERSATION_MODEL_LOCK = "api.conversation_model_lock"
        const val API_STYLE = "api.style"
        const val API_OFF_THINKING_AS_LOW = "api.off_thinking_as_low"
        const val API_MODEL_THINKING_OVERRIDE = "api.model_thinking_override"
        const val API_MODEL_CONTEXT_WINDOW_OVERRIDE = "api.model_context_window_override"
        const val API_MODEL_MAX_OUTPUT_OVERRIDE = "api.model_max_output_override"
        const val API_SHOW_IN_MODEL_PICKER = "api.show_in_model_picker"
        const val API_KEY_STRATEGY = "api.key_strategy"
        const val API_DIAG_KEY_POOL = "api.diag_key_pool"
        const val API_API_KEYS = "api.api_keys"
        const val API_BASE_URL = "api.base_url"
        const val API_PROFILE_LIFECYCLE = "api.profile_lifecycle"
        const val API_MODEL_CURATION = "api.model_curation"

        // ── 思考、采样与上下文 (CHAT_SAMPLING) ──
        const val CHAT_REASONING_LEVEL = "chat.reasoning_level"
        const val CHAT_TEMPERATURE = "chat.temperature"
        const val CHAT_TOP_P = "chat.top_p"
        const val CHAT_MAX_TOKENS = "chat.max_tokens"
        const val CHAT_WEB_SEARCH = "chat.web_search"
        const val CHAT_LOCATION_REGION = "chat.location_region"
        const val CHAT_AUTO_COLLAPSE_THINKING = "chat.auto_collapse_thinking"
        const val CHAT_CONTEXT_CAP = "chat.context_cap"
        const val CHAT_AUTO_COMPACT = "chat.auto_compact"
        const val CHAT_COMPACT_MODEL = "chat.compact_model"
        const val CHAT_COMPACTION_MODE = "chat.compaction_mode"
        const val CHAT_CONVERSATION_SUMMARIES = "chat.conversation_summaries"
        const val CHAT_RECENT_DIRECTORY = "chat.recent_directory"
        const val CHAT_CONVERSATION_TITLE = "chat.conversation_title"
        const val CHAT_DIAG_CONTEXT_BUDGET = "chat.diag_context_budget"

        // ── 提示词与预设 (PROMPTS_PRESETS) ──
        const val PROMPT_GLOBAL_SYSTEM = "prompt.global_system"
        const val PROMPT_DEFAULT_PREFERENCES = "prompt.default_preferences"
        const val PROMPT_CONVERSATION_SYSTEM = "prompt.conversation_system"
        const val PROMPT_CONVERSATION_PRESETS = "prompt.conversation_presets"
        const val PROMPT_PRESETS_MANAGE = "prompt.presets_manage"

        // ── 语音、生图与多模态 (SERVICES_MEDIA) ──
        const val MEDIA_SEARCH_PROVIDER = "media.search_provider"
        const val MEDIA_IMAGE_MODEL = "media.image_model"
        const val MEDIA_IMAGE_ACTIVE_KEY_SLOT = "media.image_active_key_slot"
        const val MEDIA_IMAGE_STUDIO_WATERMARK = "media.image_studio_watermark"
        const val MEDIA_ASR_MODEL = "media.asr_model"
        const val MEDIA_VISION_MODEL = "media.vision_model"
        const val MEDIA_TTS_MODEL = "media.tts_model"
        const val MEDIA_TTS_SPEAKER_ID = "media.tts_speaker_id"
        const val MEDIA_TTS_SPEECH_RATE = "media.tts_speech_rate"
        const val MEDIA_TTS_LOUDNESS_RATE = "media.tts_loudness_rate"
        const val MEDIA_TTS_TONE_MODE = "media.tts_tone_mode"
        const val MEDIA_TTS_FILTER_STAGE_DIRECTIONS = "media.tts_filter_stage_directions"
        const val MEDIA_TTS_SILENT_CONDENSE = "media.tts_silent_condense"
        const val VOICE_SYSTEM_TTS_RESET = "voice.system_tts_reset"
        const val VOICE_OFFLINE_ASR_ENABLED = "voice.offline_asr_enabled"
        const val VOICE_OFFLINE_ASR_HOLD = "voice.offline_asr_hold"
        const val VOICE_OFFLINE_ASR_EMOTION_HINT = "voice.offline_asr_emotion_hint"
        const val MEDIA_DIAG_SERVICES = "media.diag_services"
        const val MEDIA_CREDENTIALS_AND_URLS = "media.credentials_and_urls"
        const val MEDIA_IMPORT_CONFIG_JSON = "media.import_config_json"
        const val VOICE_OFFLINE_ASR_DOWNLOAD = "voice.offline_asr_download"

        // ── 网络路由与 MCP (NETWORK_MCP) ──
        const val NETWORK_ROUTE_SEARCH = "network.route_search"
        const val NETWORK_ROUTE_CHAT = "network.route_chat"
        const val NETWORK_ROUTE_VISION = "network.route_vision"
        const val NETWORK_ROUTE_EMBEDDING = "network.route_embedding"
        const val NETWORK_ROUTE_IMAGE = "network.route_image"
        const val NETWORK_ROUTE_ASR = "network.route_asr"
        const val NETWORK_ROUTE_TTS = "network.route_tts"
        const val MCP_SERVER_ENABLED = "mcp.server_enabled"
        const val MCP_DIAG_STATUS = "mcp.diag_status"
        const val MCP_SERVER_CREDENTIALS_AND_URL = "mcp.server_credentials_and_url"

        // ── 长期记忆与语义检索 (MEMORY) ──
        const val MEMORY_AUTO_EXTRACT_SUGGESTIONS = "memory.auto_extract_suggestions"
        const val MEMORY_ENABLED = "memory.enabled"
        const val MEMORY_WRITE_MODE = "memory.write_mode"
        const val MEMORY_REMINDERS_ENABLED = "memory.reminders_enabled"
        const val MEMORY_BACKGROUND_REMINDER_CLOUD = "memory.background_reminder_cloud"
        const val MEMORY_CONVERSATION_PAUSED = "memory.conversation_paused"
        const val EMBEDDING_ENABLED = "embedding.enabled"
        const val EMBEDDING_MODEL = "embedding.model"
        const val EMBEDDING_DIMENSIONS = "embedding.dimensions"
        const val MEMORY_DIAG_STATUS = "memory.diag_status"
        const val MEMORY_CLEAR_ALL = "memory.clear_all"

        // ── 外观、语言与助手形象 (APPEARANCE) ──
        const val APPEARANCE_COLD_START_ANIMATION = "appearance.cold_start_animation"
        const val APPEARANCE_BIRTHDAY = "appearance.birthday"
        const val APPEARANCE_THEME_MODE = "appearance.theme_mode"
        const val APPEARANCE_ACCENT_COLOR = "appearance.accent_color"
        const val APPEARANCE_LANGUAGE = "appearance.language"
        const val APPEARANCE_FOLLOW_SYSTEM_FONT = "appearance.follow_system_font"
        const val APPEARANCE_FONT_SCALE = "appearance.font_scale"
        const val APPEARANCE_ASSISTANT_NAME = "appearance.assistant_name"
        const val APPEARANCE_ASSISTANT_STICKERS_ENABLED = "appearance.assistant_stickers_enabled"
        const val CHARACTER_STUDIO = "appearance.character_studio"
        const val APPEARANCE_ASSISTANT_AVATAR = "appearance.assistant_avatar"

        // ── 每日打卡与奖励图 (MEDICATION_REWARD) ──
        const val DAILY_GOAL = "checkin.daily_goal"
        const val MEDICATION_ENABLED = "medication.enabled"
        const val MEDICATION_REMINDER_TIME = "medication.reminder_time"
        const val MEDICATION_GATE = "medication.gate"
        const val MEDICATION_GRACE_HOURS = "medication.grace_hours"
        const val REWARD_ENABLED = "reward.enabled"
        const val REWARD_CHARACTER_NOTE = "reward.character_note"
        const val REWARD_WATERMARK = "reward.watermark"
        const val MEDICATION_DIAG_STATUS = "medication.diag_status"
        const val REWARD_VISUAL_REFS_AND_PLACE = "reward.visual_refs_and_place"

        // ── 每周手账周刊 (ZINE) ──
        const val ZINE_AUTO_BIND = "zine.auto_bind"
        const val ZINE_WAIT_FOR_MEDICATION = "zine.wait_for_medication"
        const val ZINE_DELIVERY_TIME = "zine.delivery_time"
        const val ZINE_ALLOW_BACKGROUND_CLOUD = "zine.allow_background_cloud"
        const val ZINE_AUTO_COVER = "zine.auto_cover"
        const val ZINE_COVER_MODEL = "zine.cover_model"
        const val ZINE_PRIVACY_DEFAULT = "zine.privacy_default"
        const val ZINE_STAMP_MODE = "zine.stamp_mode"
        const val ZINE_STAMP_TONE = "zine.stamp_tone"
        const val ZINE_SEASON_OVERRIDE = "zine.season_override"
        const val ZINE_MODEL_ID = "zine.model_id"
        const val ZINE_DIAG_STATUS = "zine.diag_status"
        const val ZINE_CUSTOM_PAW_AND_DELETE = "zine.custom_paw_and_delete"

        // ── 余额、通知与数据管理 (BALANCE_DATA) ──
        const val BALANCE_DEEPSEEK_CURRENCY = "balance.deepseek_currency"
        const val BALANCE_AUTO_REFRESH = "balance.auto_refresh"
        const val SYSTEM_LIVE_UPDATES = "system.live_updates"
        const val SYSTEM_BACKGROUND_VOICE_CALL = "system.background_voice_call"
        const val BALANCE_DIAG_STATUS = "balance.diag_status"
        const val BALANCE_MONETWL_TOKEN = "balance.monetwl_token"
        const val SYSTEM_PERMISSIONS = "system.permissions"
        const val DATA_BACKUP_EXPORT_IMPORT = "data.backup_export_import"
        const val DATA_DELETE_ALL = "data.delete_all"
    }

    private val routeOptions = listOf(
        SettingOption("DIRECT", "直连（绕过 VPN）", "Direct (Bypass VPN)"),
        SettingOption("SYSTEM", "跟随系统网络/代理", "Follow System Network/VPN"),
    )

    val all: List<SettingDescriptor> = listOf(
        // ═══════════════════════════════════════════════════════
        //  1. 模型、接口与通道 (MODELS_API)
        // ═══════════════════════════════════════════════════════
        SettingDescriptor(
            key = Keys.API_ACTIVE_PROFILE,
            category = SettingCategory.MODELS_API,
            titleZh = "活跃服务商连接",
            titleEn = "Active Provider Connection",
            summaryZh = "切换当前默认使用的已配置 API 服务商连接（仅允许切换到已有连接）。",
            summaryEn = "Switch the active pre-configured API provider profile.",
            keywords = listOf("服务商", "连接", "渠道", "网关", "provider", "profile", "切换连接", "猫猫站", "deepseek", "opencode"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.DynamicChoice("已配置的服务商连接 ID 或名称（见只读诊断）"),
            route = AppSettingRoute.API,
            couplingNotesZh = "若当前会话开启了「记住本会话模型」锁定，切换全局连接不会影响本会话，需先解除锁定或单独切本会话模型。",
            impactNoteZh = "切换渠道会影响费率、可用模型与搜索通道，若目标连接无可用密钥将无法对话。",
            isConnectivityCritical = true,
        ),
        SettingDescriptor(
            key = Keys.API_MODEL,
            category = SettingCategory.MODELS_API,
            titleZh = "聊天模型",
            titleEn = "Chat Model",
            summaryZh = "设置默认对话模型，或指定 scope=CONVERSATION 为当前会话单独锁定模型。",
            summaryEn = "Select the default chat model, or lock a model for the current conversation.",
            keywords = listOf("模型", "切换模型", "model", "flash", "reasoner", "claude", "gemini", "gpt", "deepseek", "省钱"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.DynamicChoice("模型 ID，支持 profileId::modelId 或当前连接下的 modelId"),
            route = AppSettingRoute.CHAT_PANEL_THINKING,
            couplingNotesZh = "若当前会话开启了「记住本会话模型」锁定，修改全局模型不会改变当前会话实际使用的模型；切换模型也会影响是否支持思考与上下文窗口大小。",
            impactNoteZh = "更换模型会直接改变回复质量、速度、上下文上限与每轮费用。",
            isConnectivityCritical = true,
            supportsConversationOverride = true,
        ),
        SettingDescriptor(
            key = Keys.API_CONVERSATION_MODEL_LOCK,
            category = SettingCategory.MODELS_API,
            titleZh = "记住本会话模型",
            titleEn = "Lock Model for This Chat",
            summaryZh = "开启后当前会话锁定所选连接与模型，下次重进自动恢复，不随全局切模型变化。",
            summaryEn = "Pin the current provider and model to this conversation.",
            keywords = listOf("锁定模型", "记住本会话模型", "单会话模型", "model lock", "conversation model"),
            scope = SettingScope.CONVERSATION,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.Bool,
            route = AppSettingRoute.CHAT_PANEL_THINKING,
            couplingNotesZh = "锁定期间全局切模型不会影响本会话。",
            impactNoteZh = "仅影响当前已落库的会话。",
        ),
        SettingDescriptor(
            key = Keys.API_STYLE,
            category = SettingCategory.MODELS_API,
            titleZh = "API 协议通道",
            titleEn = "API Protocol Style",
            summaryZh = "选择当前连接走自动解析、OpenAI 兼容（/chat/completions）或 Anthropic 兼容（/anthropic/v1/messages）。",
            summaryEn = "Choose AUTO, OpenAI-compatible, or Anthropic-compatible API protocol.",
            keywords = listOf("协议", "通道", "api style", "openai", "anthropic", "兼容", "404", "400", "搜索通道"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.EnumChoice(
                listOf(
                    SettingOption("AUTO", "自动（按端点识别）", "Auto"),
                    SettingOption("OPENAI", "OpenAI 兼容", "OpenAI Compatible"),
                    SettingOption("ANTHROPIC", "Anthropic 扩展通道", "Anthropic Compatible"),
                ),
            ),
            route = AppSettingRoute.API,
            couplingNotesZh = "AUTO 对 DeepSeek 官方和原生 Claude 端点走 Anthropic 通道，其余走 OpenAI 兼容；联网搜索路径与关闭思考降级选项依赖解析后的通道。",
            impactNoteZh = "选错协议通道会导致接口报 404/400，确认前请核对网关支持情况。",
            isConnectivityCritical = true,
        ),
        SettingDescriptor(
            key = Keys.API_OFF_THINKING_AS_LOW,
            category = SettingCategory.MODELS_API,
            titleZh = "关闭思考时改发 low 档",
            titleEn = "Send reasoning_effort=low When Thinking Off",
            summaryZh = "关闭思考时改发 reasoning_effort=\"low\" 而不发 thinking.type=\"disabled\"，适配Monetwl（猫猫站）等聚合端点。",
            summaryEn = "Send reasoning_effort=low instead of disabling thinking for aggregator gateways.",
            keywords = listOf("关闭思考", "low", "reasoning_effort", "猫猫站", "monetwl", "聚合网关", "思考报错"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.Bool,
            route = AppSettingRoute.API,
            couplingNotesZh = "仅在解析协议为 OpenAI 兼容通道时实际生效；Monetwl（猫猫站）默认自动开启。",
            impactNoteZh = "会影响关闭思考时的服务端参数格式，部分不支持 reasoning_effort 的中转可能报错。",
            isConnectivityCritical = true,
        ),
        SettingDescriptor(
            key = Keys.API_MODEL_THINKING_OVERRIDE,
            category = SettingCategory.MODELS_API,
            titleZh = "当前模型思考能力手动覆盖",
            titleEn = "Model Thinking Capability Override",
            summaryZh = "手动声明当前模型是否支持深度思考，解锁或禁用输入栏思考档位。",
            summaryEn = "Manually override whether the current model supports thinking mode.",
            keywords = listOf("支持思考", "思考置灰", "解锁思考", "thinking override", "能力覆盖", "不能开思考"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.EnumChoice(
                listOf(
                    SettingOption("AUTO", "跟随内置能力表", "Auto (Catalog)"),
                    SettingOption("ON", "强制支持思考", "Force Supported"),
                    SettingOption("OFF", "强制不支持思考", "Force Unsupported"),
                ),
            ),
            route = AppSettingRoute.API_MODELS,
            couplingNotesZh = "能力表不认识的自定义模型默认不支持思考；强制开启后若模型本身不兼容可能引发 400 错误。",
            impactNoteZh = "改变当前连接下该模型的思考能力判定。",
        ),
        SettingDescriptor(
            key = Keys.API_MODEL_CONTEXT_WINDOW_OVERRIDE,
            category = SettingCategory.MODELS_API,
            titleZh = "当前模型上下文窗口覆盖",
            titleEn = "Model Context Window Override",
            summaryZh = "手动覆盖当前模型的标称上下文窗口（传 0 表示清除覆盖、恢复元数据/目录值）。",
            summaryEn = "Override the nominal context window size of the current model (0 resets to auto).",
            keywords = listOf("模型窗口", "上下文大小", "未知窗口", "context window", "128k", "200k", "1m"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.IntRange(min = 0, max = 2_000_000, step = 1_000, unit = "tokens"),
            route = AppSettingRoute.CHAT_PANEL_STATS,
            couplingNotesZh = "优先级高于服务端 /models 元数据与内置能力表；直接影响上下文预算和自动压缩线。",
            impactNoteZh = "设得高于模型真实上限会导致发送时被服务端拒绝（400）。",
        ),
        SettingDescriptor(
            key = Keys.API_MODEL_MAX_OUTPUT_OVERRIDE,
            category = SettingCategory.MODELS_API,
            titleZh = "当前模型最大输出上限覆盖",
            titleEn = "Model Max Output Override",
            summaryZh = "手动覆盖当前模型允许的最大输出 token（传 0 表示清除覆盖）。",
            summaryEn = "Override the current model's max output token ceiling (0 resets to auto).",
            keywords = listOf("最大输出", "max output", "输出上限覆盖", "截断"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.IntRange(min = 0, max = 256_000, step = 1_024, unit = "tokens"),
            route = AppSettingRoute.API_MODELS,
            couplingNotesZh = "会作为 chat.max_tokens 的上限封顶。",
            impactNoteZh = "设得高于模型实际支持值可能导致请求失败。",
        ),
        SettingDescriptor(
            key = Keys.API_SHOW_IN_MODEL_PICKER,
            category = SettingCategory.MODELS_API,
            titleZh = "在聊天模型选择器显示当前连接",
            titleEn = "Show Current Connection in Model Picker",
            summaryZh = "控制当前服务商连接是否出现在聊天页快捷模型分组列表中。",
            summaryEn = "Toggle whether the active provider profile appears in the chat model picker.",
            keywords = listOf("模型选择器", "显示连接", "隐藏连接", "picker", "show in picker"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L1_SAFE,
            valueSpec = SettingValueSpec.Bool,
            route = AppSettingRoute.API,
        ),
        SettingDescriptor(
            key = Keys.API_KEY_STRATEGY,
            category = SettingCategory.MODELS_API,
            titleZh = "多密钥池调度策略",
            titleEn = "Key Pool Dispatch Strategy",
            summaryZh = "在当前服务商配置了多把 API Key 时，选择故障切换或轮询策略。",
            summaryEn = "Choose failover or round-robin strategy when multiple API keys are configured.",
            keywords = listOf("密钥策略", "轮询", "故障切换", "key strategy", "failover", "round robin", "多key"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.EnumChoice(
                listOf(
                    SettingOption("PRIORITY_FAILOVER", "顺位主备", "Priority failover"),
                    SettingOption("STICKY_FAILOVER", "粘性主备", "Sticky failover"),
                    SettingOption("ROUND_ROBIN", "轮询均衡", "Round-robin"),
                ),
            ),
            route = AppSettingRoute.API_KEYS,
            impactNoteZh = "仅调整调度策略，不会修改或查看任何密钥明文。",
        ),
        SettingDescriptor(
            key = Keys.API_DIAG_KEY_POOL,
            category = SettingCategory.MODELS_API,
            titleZh = "密钥池健康与冷却诊断",
            titleEn = "Key Pool Health & Cooldown Diagnostics",
            summaryZh = "只读查看当前连接各密钥（掩码脱敏）的健康态、限流/鉴权冷却倒计时与成败计数。",
            summaryEn = "Read-only masked health, cooldown timers, and failure counts of API key pool.",
            keywords = listOf("密钥状态", "冷却", "429", "401", "限流", "key pool", "健康", "诊断"),
            scope = SettingScope.EPHEMERAL,
            riskLevel = SettingRiskLevel.L0_DIAGNOSTIC,
            valueSpec = SettingValueSpec.ReadOnly,
            route = AppSettingRoute.API_KEYS,
        ),
        SettingDescriptor(
            key = Keys.API_API_KEYS,
            category = SettingCategory.MODELS_API,
            titleZh = "API Key 与密钥池管理",
            titleEn = "API Keys & Key Pool Management",
            summaryZh = "添加、编辑、删除或批量导入 API Key（受 Android Keystore AES-256-GCM 保护，严禁在对话中输入或让模型修改）。",
            summaryEn = "Add, edit, remove, or batch-import API keys manually on the secure screen.",
            keywords = listOf("api key", "apikey", "密钥", "token", "sk-", "填key", "没配key", "换key", "密钥池"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L3_FORBIDDEN,
            valueSpec = SettingValueSpec.ActionOnly,
            route = AppSettingRoute.API_KEYS,
            impactNoteZh = "高危安全项：永不允许模型读取明文或自动修改，请前往「API 密钥池」手动操作。",
        ),
        SettingDescriptor(
            key = Keys.API_BASE_URL,
            category = SettingCategory.MODELS_API,
            titleZh = "网关 Base URL 与服务商类型",
            titleEn = "Gateway Base URL & Provider Type",
            summaryZh = "配置 API 网关端点地址与服务商类型（严禁模型修改，防止密钥被重定向至第三方）。",
            summaryEn = "Configure gateway Base URL and provider kind manually.",
            keywords = listOf("base url", "baseurl", "网关", "地址", "中转", "接口地址", "端点", "endpoint", "url"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L3_FORBIDDEN,
            valueSpec = SettingValueSpec.ActionOnly,
            route = AppSettingRoute.API,
            impactNoteZh = "高危安全项：修改网关地址存在密钥外泄风险，仅允许用户手动前往 API 配置页编辑。",
        ),
        SettingDescriptor(
            key = Keys.API_PROFILE_LIFECYCLE,
            category = SettingCategory.MODELS_API,
            titleZh = "新建 / 重命名 / 删除服务商连接",
            titleEn = "Add / Rename / Delete Provider Profiles",
            summaryZh = "在 API 配置页管理多个服务商连接档案。",
            summaryEn = "Create, rename, or remove provider profiles manually.",
            keywords = listOf("新建连接", "删除连接", "添加服务商", "重命名连接", "add profile", "remove profile"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L3_FORBIDDEN,
            valueSpec = SettingValueSpec.ActionOnly,
            route = AppSettingRoute.API,
            impactNoteZh = "连接档案增删需人工在 API 配置页操作。",
        ),
        SettingDescriptor(
            key = Keys.API_AUXILIARY_MODEL,
            category = SettingCategory.MODELS_API,
            titleZh = "辅助模型",
            titleEn = "Helper model",
            summaryZh = "标题、摘要、记忆整理、朗读精简、设置助手和周刊文稿默认直连 DeepSeek Flash。可在设置中手动指定其他连接与模型。",
            summaryEn = "Titles, summaries, memory, speech summaries, settings help and journal writing use DeepSeek Flash directly unless another provider and model are selected.",
            keywords = listOf("辅助模型", "后台模型", "底层模型", "直连", "deepseek", "helper model", "background model"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L3_FORBIDDEN,
            valueSpec = SettingValueSpec.ActionOnly,
            route = AppSettingRoute.SETTINGS_ROOT,
        ),
        SettingDescriptor(
            key = Keys.API_MODEL_CURATION,
            category = SettingCategory.MODELS_API,
            titleZh = "模型列表筛选、隐藏、置顶与自定义模型",
            titleEn = "Model Visibility, Pinning & Custom Models",
            summaryZh = "精简远程拉取的大量模型、隐藏非对话模型、置顶常用模型或手动添加自定义模型 ID。",
            summaryEn = "Curate visible/hidden models, pin favorites, or add custom model IDs.",
            keywords = listOf("隐藏模型", "置顶模型", "模型太多", "精简模型", "自定义模型", "模型管理", "curate", "pin model"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L3_FORBIDDEN,
            valueSpec = SettingValueSpec.ActionOnly,
            route = AppSettingRoute.API_MODELS,
            impactNoteZh = "模型批量勾选与自定义列表请在「模型管理」页可视化操作。",
        ),

        // ═══════════════════════════════════════════════════════
        //  2. 思考、采样与上下文 (CHAT_SAMPLING)
        // ═══════════════════════════════════════════════════════
        SettingDescriptor(
            key = Keys.CHAT_REASONING_LEVEL,
            category = SettingCategory.CHAT_SAMPLING,
            titleZh = "深度思考档位",
            titleEn = "Reasoning / Thinking Level",
            summaryZh = "切换关闭思考（OFF）、高强度思考（HIGH）或最高强度（MAX），跨会话全局生效。",
            summaryEn = "Set thinking level to OFF, HIGH, or MAX (global across chats).",
            keywords = listOf("思考", "深度思考", "推理", "reasoning", "thinking", "high", "max", "关闭思考", "思考强度"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L1_SAFE,
            valueSpec = SettingValueSpec.EnumChoice(
                listOf(
                    SettingOption("OFF", "关闭思考", "Off"),
                    SettingOption("HIGH", "高强度（high）", "High"),
                    SettingOption("MAX", "最高强度（max）", "Max"),
                ),
            ),
            route = AppSettingRoute.CHAT_PANEL_THINKING,
            couplingNotesZh = "仅当当前模型支持思考时生效；开启思考后 temperature 会静默失效、改为 top_p 生效，且会增加思考输出预留与延迟。",
        ),
        SettingDescriptor(
            key = Keys.CHAT_TEMPERATURE,
            category = SettingCategory.CHAT_SAMPLING,
            titleZh = "采样温度（Temperature）",
            titleEn = "Temperature",
            summaryZh = "控制回复的随机性与创造力（0.0 更严谨稳定，1.0 默认均衡，最高 2.0），全局生效。",
            summaryEn = "Control response randomness (0.0 to 2.0, global).",
            keywords = listOf("温度", "temperature", "随机性", "发散", "严谨", "创意", "采样"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L1_SAFE,
            valueSpec = SettingValueSpec.FloatRange(min = 0.0f, max = 2.0f, step = 0.05f),
            route = AppSettingRoute.CHAT_PANEL_SETTINGS,
            couplingNotesZh = "重要：仅在关闭思考（reasoningLevel = OFF）时生效；思考开启期间服务端会静默忽略 temperature。",
        ),
        SettingDescriptor(
            key = Keys.CHAT_TOP_P,
            category = SettingCategory.CHAT_SAMPLING,
            titleZh = "核采样（Top-P）",
            titleEn = "Top-P",
            summaryZh = "思考模式下的核采样概率阈值（0.95–1.0），全局生效。",
            summaryEn = "Nucleus sampling threshold for thinking mode (0.95–1.0, global).",
            keywords = listOf("top_p", "topp", "top p", "核采样", "采样参数"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L1_SAFE,
            valueSpec = SettingValueSpec.FloatRange(min = 0.95f, max = 1.0f, step = 0.01f),
            route = AppSettingRoute.CHAT_PANEL_SETTINGS,
            couplingNotesZh = "重要：仅在思考模式实际开启时生效；关闭思考时置灰不生效。",
        ),
        SettingDescriptor(
            key = Keys.CHAT_MAX_TOKENS,
            category = SettingCategory.CHAT_SAMPLING,
            titleZh = "最大输出 Token 上限",
            titleEn = "Max Output Tokens",
            summaryZh = "限制单次回复的最大输出长度（0 = 自动按模型与窗口分配），全局生效。",
            summaryEn = "Maximum output tokens per reply (0 = Auto, global).",
            keywords = listOf("最大输出", "输出长度", "回复截断", "max_tokens", "max tokens", "字数上限"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L1_SAFE,
            valueSpec = SettingValueSpec.IntSteps(
                listOf(
                    SettingIntOption(0, "自动", "Auto"),
                    SettingIntOption(4_096, "4K", "4K"),
                    SettingIntOption(8_192, "8K", "8K"),
                    SettingIntOption(16_384, "16K", "16K"),
                    SettingIntOption(32_768, "32K", "32K"),
                    SettingIntOption(65_536, "64K", "64K"),
                ),
            ),
            route = AppSettingRoute.CHAT_PANEL_SETTINGS,
            couplingNotesZh = "超过当前模型标称最大输出时会自动封顶至模型上限。",
        ),
        SettingDescriptor(
            key = Keys.CHAT_WEB_SEARCH,
            category = SettingCategory.CHAT_SAMPLING,
            titleZh = "联网搜索（智能搜索）",
            titleEn = "Web Search",
            summaryZh = "全局允许模型按需检索网页。仅在模型调用联网搜索工具时发起搜索。",
            summaryEn = "Allow the model to search the web on demand. Searches run only when it calls the search tool.",
            keywords = listOf("联网", "搜索", "联网搜索", "智能搜索", "web search", "查资料", "实时信息"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.Bool,
            route = AppSettingRoute.CHAT_PANEL_THINKING,
            couplingNotesZh = "扩展通道使用服务端搜索。OpenAI 兼容通道先用首选服务，缺密钥、密钥被拒、额度耗尽或限流时依次尝试另一家和已配置的 DeepSeek 官方搜索。",
            impactNoteZh = "搜索可能增加响应时间和输入 Token 用量。兼容通道可能将关键词发给 Tavily、博查和 DeepSeek。DeepSeek 官方 Search API 只接收关键词，单独按量计费。",
        ),
        SettingDescriptor(
            key = Keys.CHAT_LOCATION_REGION,
            category = SettingCategory.CHAT_SAMPLING,
            titleZh = "所在地区（时间地点提醒）",
            titleEn = "Region / Location Hint",
            summaryZh = "提供粗略地区给模型用于时间地点与本地化回答（留空则不发送）。",
            summaryEn = "Optional rough region text for time/location context.",
            keywords = listOf("地区", "城市", "位置", "location", "region", "本地化"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L1_SAFE,
            valueSpec = SettingValueSpec.Text(maxLength = 40, allowBlank = true),
            route = AppSettingRoute.API,
        ),
        SettingDescriptor(
            key = Keys.CHAT_AUTO_COLLAPSE_THINKING,
            category = SettingCategory.CHAT_SAMPLING,
            titleZh = "自动折叠思考过程",
            titleEn = "Auto-Collapse Thinking",
            summaryZh = "开启后，正文开始输出或回复完成时自动把思维链收起为单行摘要。",
            summaryEn = "Automatically collapse reasoning blocks once answer text starts.",
            keywords = listOf("折叠思考", "收起思考", "思考栏", "auto collapse", "collapse thinking", "展开思考"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L1_SAFE,
            valueSpec = SettingValueSpec.Bool,
            route = AppSettingRoute.SETTINGS_ROOT,
        ),
        SettingDescriptor(
            key = Keys.CHAT_CONTEXT_CAP,
            category = SettingCategory.CHAT_SAMPLING,
            titleZh = "上下文工作窗口档位",
            titleEn = "Context Window Cap",
            summaryZh = "控制工作窗口大小与压缩触发线（0=智能推荐，-1=模型上限，或 16K~192K 手动档）；支持单会话覆盖。",
            summaryEn = "Control working context window (0=Auto, -1=Model Max, or 16K–192K; supports per-chat override).",
            keywords = listOf("上下文", "窗口", "上限", "省钱", "省token", "context cap", "压缩线", "长对话", "200k"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.IntSteps(
                listOf(
                    SettingIntOption(0, "智能推荐", "Auto"),
                    SettingIntOption(16_000, "16K", "16K"),
                    SettingIntOption(32_000, "32K", "32K"),
                    SettingIntOption(64_000, "64K", "64K"),
                    SettingIntOption(96_000, "96K", "96K"),
                    SettingIntOption(128_000, "128K", "128K"),
                    SettingIntOption(192_000, "192K", "192K"),
                    SettingIntOption(-1, "模型上限", "Model Max"),
                ),
            ),
            route = AppSettingRoute.SETTINGS_ROOT,
            couplingNotesZh = "软压缩线为可用输入上限的 78%，硬保护线为 95%；若当前会话设了单会话覆写，则会优先于全局设置。",
            impactNoteZh = "窗口越大单轮输入费用越高；设为模型上限且模型 >200K 时可能触发阶梯高价。",
            supportsConversationOverride = true,
        ),
        SettingDescriptor(
            key = Keys.CHAT_AUTO_COMPACT,
            category = SettingCategory.CHAT_SAMPLING,
            titleZh = "自动上下文压缩",
            titleEn = "Auto Context Compaction",
            summaryZh = "对话占用达到压缩线（78%）后，在回复结束时自动在后台生成前情摘要，本地消息永不删除。",
            summaryEn = "Automatically summarize older turns in the background once reaching 78% input budget.",
            keywords = listOf("自动压缩", "上下文压缩", "摘要", "auto compact", "compaction", "超长对话"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.Bool,
            route = AppSettingRoute.SETTINGS_ROOT,
            impactNoteZh = "开启会在长对话时触发一次摘要请求；关闭后逼近窗口极限将直接丢弃早期消息。",
        ),
        SettingDescriptor(
            key = Keys.CHAT_COMPACT_MODEL,
            category = SettingCategory.CHAT_SAMPLING,
            titleZh = "专用上下文压缩模型",
            titleEn = "Dedicated Compaction Model",
            summaryZh = "指定单独的低价/高速模型执行上下文压缩（填 FOLLOW 或留空表示跟随辅助模型）。",
            summaryEn = "Optional dedicated model for compaction (FOLLOW or blank uses the helper model).",
            keywords = listOf("压缩模型", "专用压缩", "compact model", "省钱压缩"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.DynamicChoice("FOLLOW（跟随辅助模型）或 profileId::modelId"),
            route = AppSettingRoute.SETTINGS_ROOT,
            impactNoteZh = "改用廉价 Flash 模型可显著降低长对话压缩费用。",
        ),
        SettingDescriptor(
            key = Keys.CHAT_COMPACTION_MODE,
            category = SettingCategory.CHAT_SAMPLING,
            titleZh = "压缩摘要风格",
            titleEn = "Compaction Summary Style",
            summaryZh = "选择前情摘要模板：自动识别（AUTO）、通用对话（GENERAL）或文学创作（LITERARY）；支持单会话覆盖。",
            summaryEn = "Compaction summary prompt style: AUTO, GENERAL, or LITERARY (supports per-chat override).",
            keywords = listOf("压缩风格", "文学压缩", "通用压缩", "compaction mode", "摘要模式", "小说", "创作"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L1_SAFE,
            valueSpec = SettingValueSpec.EnumChoice(
                listOf(
                    SettingOption("AUTO", "自动识别", "Auto"),
                    SettingOption("GENERAL", "通用对话", "General"),
                    SettingOption("LITERARY", "文学创作", "Literary"),
                ),
            ),
            route = AppSettingRoute.SETTINGS_ROOT,
            supportsConversationOverride = true,
        ),
        SettingDescriptor(
            key = Keys.CHAT_CONVERSATION_SUMMARIES,
            category = SettingCategory.CHAT_SAMPLING,
            titleZh = "会话检索摘要",
            titleEn = "Cross-Chat Search Summaries",
            summaryZh = "自动用轻量模型为会话生成一句话摘要与同义关键词，提升跨会话历史检索召回率。",
            summaryEn = "Generate concise summaries and synonym keywords for cross-chat search.",
            keywords = listOf("会话摘要", "检索摘要", "跨会话检索", "conversation summaries", "同义词"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.Bool,
            route = AppSettingRoute.SETTINGS_ROOT,
            impactNoteZh = "开启后会在对话告一段落时额外调用一次轻量模型消耗少量 Token。",
        ),
        SettingDescriptor(
            key = Keys.CHAT_RECENT_DIRECTORY,
            category = SettingCategory.CHAT_SAMPLING,
            titleZh = "注入近期其他会话目录",
            titleEn = "Recent Conversations Directory",
            summaryZh = "每轮向模型提供最近 8 条其他会话的标题与日期，帮助它更准确决定何时查历史。",
            summaryEn = "Provide titles and dates of 8 recent chats to help the model look up history.",
            keywords = listOf("近期目录", "会话目录", "recent directory", "跨会话", "历史联动"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.Bool,
            route = AppSettingRoute.SETTINGS_ROOT,
            impactNoteZh = "开启会增加少量输入 Token，并让当前会话模型知道其他会话标题。",
        ),
        SettingDescriptor(
            key = Keys.CHAT_CONVERSATION_TITLE,
            category = SettingCategory.CHAT_SAMPLING,
            titleZh = "当前会话名称",
            titleEn = "Current Conversation Title",
            summaryZh = "重命名当前正在打开的对话标题。",
            summaryEn = "Rename the active conversation.",
            keywords = listOf("改名", "重命名", "会话标题", "对话名称", "title", "rename"),
            scope = SettingScope.CONVERSATION,
            riskLevel = SettingRiskLevel.L1_SAFE,
            valueSpec = SettingValueSpec.Text(maxLength = 60, allowBlank = false),
            route = AppSettingRoute.CHAT_PANEL_SETTINGS,
        ),
        SettingDescriptor(
            key = Keys.CHAT_DIAG_CONTEXT_BUDGET,
            category = SettingCategory.CHAT_SAMPLING,
            titleZh = "当前上下文预算与压缩线诊断",
            titleEn = "Context Budget & Threshold Diagnostics",
            summaryZh = "只读查看当前生效窗口、输出预留、软压缩线（78%）、硬保护线（95%）及是否触及 200K 阶梯价。",
            summaryEn = "Read-only diagnostics for effective context budget and compaction thresholds.",
            keywords = listOf("上下文占用", "预算", "压缩线", "budget", "token诊断"),
            scope = SettingScope.CONVERSATION,
            riskLevel = SettingRiskLevel.L0_DIAGNOSTIC,
            valueSpec = SettingValueSpec.ReadOnly,
            route = AppSettingRoute.CHAT_PANEL_STATS,
        ),

        // ═══════════════════════════════════════════════════════
        //  3. 提示词与预设 (PROMPTS_PRESETS)
        // ═══════════════════════════════════════════════════════
        SettingDescriptor(
            key = Keys.PROMPT_GLOBAL_SYSTEM,
            category = SettingCategory.PROMPTS_PRESETS,
            titleZh = "全局助手人设（系统提示词）",
            titleEn = "Global System Prompt",
            summaryZh = "所有对话最顶层的全局角色设定与语气指令（拼在默认偏好、预设和单会话补充提示词之前）。",
            summaryEn = "Global system prompt applied at the top of every conversation.",
            keywords = listOf("全局系统提示词", "人设", "system prompt", "global prompt", "角色设定", "语气"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.Text(maxLength = 4_000, allowBlank = true, multiline = true),
            route = AppSettingRoute.ASSISTANT_PROFILE,
            couplingNotesZh = "最终系统提示词拼接顺序：全局人设 → 默认偏好 → 已启用预设（按序）→ 当前会话补充提示词。",
            impactNoteZh = "影响全部对话的回复风格与行为规范，请仔细核对修改内容。",
        ),
        SettingDescriptor(
            key = Keys.PROMPT_DEFAULT_PREFERENCES,
            category = SettingCategory.PROMPTS_PRESETS,
            titleZh = "全局默认回复偏好",
            titleEn = "Default Preferences",
            summaryZh = "长期生效的默认回答风格与格式偏好，优先级高于长期记忆但低于预设与单会话要求。",
            summaryEn = "Default response preferences across all chats.",
            keywords = listOf("默认偏好", "回答风格", "preferences", "default preferences", "全局偏好"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.Text(maxLength = 2_000, allowBlank = true, multiline = true),
            route = AppSettingRoute.SETTINGS_ROOT,
            impactNoteZh = "会对所有后续对话轮次生效。",
        ),
        SettingDescriptor(
            key = Keys.PROMPT_CONVERSATION_SYSTEM,
            category = SettingCategory.PROMPTS_PRESETS,
            titleZh = "当前会话补充提示词",
            titleEn = "Conversation System Prompt",
            summaryZh = "仅对当前会话生效的额外系统提示词补充。",
            summaryEn = "Additional system prompt scoped only to the current conversation.",
            keywords = listOf("补充提示词", "会话提示词", "当前对话提示词", "conversation prompt", "extra prompt"),
            scope = SettingScope.CONVERSATION,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.Text(maxLength = 4_000, allowBlank = true, multiline = true),
            route = AppSettingRoute.CHAT_PANEL_SETTINGS,
            impactNoteZh = "仅影响当前已创建会话的后续回复。",
        ),
        SettingDescriptor(
            key = Keys.PROMPT_CONVERSATION_PRESETS,
            category = SettingCategory.PROMPTS_PRESETS,
            titleZh = "当前会话挂载预设",
            titleEn = "Conversation Enabled Presets",
            summaryZh = "勾选或取消当前会话启用的预设列表（按逗号分隔顺序拼接，留空表示取消全部挂载）。",
            summaryEn = "Select ordered presets enabled for the current conversation.",
            keywords = listOf("挂载预设", "启用预设", "切换预设", "conversation presets", "preset"),
            scope = SettingScope.CONVERSATION,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.DynamicChoice("逗号分隔的预设 ID 或名称（留空表示清空）"),
            route = AppSettingRoute.CHAT_PANEL_SETTINGS,
            impactNoteZh = "仅调整当前会话启用的预设，不修改或删除全局预设库内容。",
        ),
        SettingDescriptor(
            key = Keys.PROMPT_PRESETS_MANAGE,
            category = SettingCategory.PROMPTS_PRESETS,
            titleZh = "全局预设库管理（新建 / 编辑 / 删除）",
            titleEn = "Global Presets Library Management",
            summaryZh = "在预设页新建、编辑正文或删除可复用的系统提示词预设。",
            summaryEn = "Create, edit, or delete reusable prompt presets manually.",
            keywords = listOf("预设库", "新建预设", "删除预设", "编辑预设", "presets"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L3_FORBIDDEN,
            valueSpec = SettingValueSpec.ActionOnly,
            route = AppSettingRoute.PRESETS,
            impactNoteZh = "为防误删长段创作预设，全局预设库增删改请前往「系统提示词预设」页操作。",
        ),

        // ═══════════════════════════════════════════════════════
        //  4. 语音、生图与多模态 (SERVICES_MEDIA)
        // ═══════════════════════════════════════════════════════
        SettingDescriptor(
            key = Keys.MEDIA_SEARCH_PROVIDER,
            category = SettingCategory.SERVICES_MEDIA,
            titleZh = "客户端联网搜索首选服务商",
            titleEn = "Preferred Web Search Provider",
            summaryZh = "选择 OpenAI 兼容通道优先使用的搜索服务（Tavily 或博查 Bocha）。两家的密钥分开保存。",
            summaryEn = "Choose Tavily or Bocha as the preferred search provider on OpenAI-compatible channels. Keys are stored separately for each provider.",
            keywords = listOf("搜索服务商", "tavily", "bocha", "博查", "search provider"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.EnumChoice(
                listOf(
                    SettingOption("TAVILY", "Tavily", "Tavily"),
                    SettingOption("BOCHA", "博查（Bocha）", "Bocha"),
                ),
            ),
            route = AppSettingRoute.SERVICES,
            couplingNotesZh = "仅在兼容通道开启联网且模型调用搜索工具时生效。缺密钥、密钥被拒、额度耗尽或限流时先尝试另一家，再尝试已配置的 DeepSeek 官方搜索。扩展通道仍使用服务端搜索。",
            impactNoteZh = "切换首选服务会改变关键词发送顺序。DeepSeek 官方 Search API 只接收关键词，单独按量计费。",
        ),
        SettingDescriptor(
            key = Keys.MEDIA_IMAGE_MODEL,
            category = SettingCategory.SERVICES_MEDIA,
            titleZh = "生图模型",
            titleEn = "Image Generation Model",
            summaryZh = "设置画室、聊天生图、周刊封面与奖励图使用的图像生成模型 ID。",
            summaryEn = "Model ID for image generation (Seedream, etc.).",
            keywords = listOf("生图模型", "画画模型", "seedream", "image model", "画室"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.DynamicChoice("例如 doubao-seedream-5-5-261028 / doubao-seedream-5-0-pro-260628"),
            route = AppSettingRoute.SERVICES,
            impactNoteZh = "不同生图模型单张价格与出图效果不同。",
        ),
        SettingDescriptor(
            key = Keys.MEDIA_IMAGE_ACTIVE_KEY_SLOT,
            category = SettingCategory.SERVICES_MEDIA,
            titleZh = "生图优先账号槽位",
            titleEn = "Preferred Image Account Slot",
            summaryZh = "配置了两把生图 API Key 时，选择优先使用账号 1 还是账号 2（失败自动回退另一槽）。",
            summaryEn = "Choose preferred slot (0=Account 1, 1=Account 2) for image generation.",
            keywords = listOf("生图账号", "生图槽位", "image slot", "image key slot", "切换生图key"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.EnumChoice(
                listOf(
                    SettingOption("0", "账号 1 优先", "Account 1"),
                    SettingOption("1", "账号 2 优先", "Account 2"),
                ),
            ),
            route = AppSettingRoute.SERVICES,
            impactNoteZh = "仅切换优先槽位，不暴露或修改任何密钥内容。",
        ),
        SettingDescriptor(
            key = Keys.MEDIA_IMAGE_STUDIO_WATERMARK,
            category = SettingCategory.SERVICES_MEDIA,
            titleZh = "生图画室默认保留水印",
            titleEn = "Image Studio Watermark",
            summaryZh = "控制生图画室新生成图片时是否默认保留 AI 水印。",
            summaryEn = "Whether new Image Studio generations include watermark by default.",
            keywords = listOf("画室水印", "去水印", "生图水印", "studio watermark"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L1_SAFE,
            valueSpec = SettingValueSpec.Bool,
            route = AppSettingRoute.IMAGE_STUDIO,
        ),
        SettingDescriptor(
            key = Keys.MEDIA_ASR_MODEL,
            category = SettingCategory.SERVICES_MEDIA,
            titleZh = "云端语音识别模型（ASR）",
            titleEn = "Cloud ASR Model",
            summaryZh = "设置云端语音转文字使用的模型 ID。",
            summaryEn = "Model ID for cloud speech-to-text.",
            keywords = listOf("语音识别模型", "asr", "asr model", "转文字"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.Text(maxLength = 120, allowBlank = false),
            route = AppSettingRoute.SERVICES,
        ),
        SettingDescriptor(
            key = Keys.MEDIA_VISION_MODEL,
            category = SettingCategory.SERVICES_MEDIA,
            titleZh = "云端识图辅助模型（Vision）",
            titleEn = "Cloud Vision Model",
            summaryZh = "主聊天模型不支持原生识图时，用于先提取图片描述的辅助视觉模型 ID。",
            summaryEn = "Fallback vision model when the active chat model lacks native vision.",
            keywords = listOf("识图模型", "视觉模型", "vision", "看图", "图片识别"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.Text(maxLength = 120, allowBlank = false),
            route = AppSettingRoute.SERVICES,
        ),
        SettingDescriptor(
            key = Keys.MEDIA_TTS_MODEL,
            category = SettingCategory.SERVICES_MEDIA,
            titleZh = "云端朗读模型（豆包 TTS）",
            titleEn = "Cloud TTS Model",
            summaryZh = "选择标准版（seed-tts-2.0-standard）或表现力增强版（seed-tts-2.0-expressive）。",
            summaryEn = "Select Standard or Expressive Seed-TTS 2.0 model.",
            keywords = listOf("朗读模型", "云端tts", "豆包tts", "tts model", "表现力", "语音合成"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.EnumChoice(
                listOf(
                    SettingOption("seed-tts-2.0-standard", "标准版（seed-tts-2.0-standard）", "Standard"),
                    SettingOption("seed-tts-2.0-expressive", "表现力增强版（seed-tts-2.0-expressive）", "Expressive"),
                ),
            ),
            route = AppSettingRoute.SERVICES,
            couplingNotesZh = "仅表现力增强版支持语气指令（media.tts_tone_mode）。",
        ),
        SettingDescriptor(
            key = Keys.MEDIA_TTS_SPEAKER_ID,
            category = SettingCategory.SERVICES_MEDIA,
            titleZh = "云端朗读音色 ID（Speaker ID）",
            titleEn = "Cloud TTS Speaker ID",
            summaryZh = "豆包云端朗读与语音复刻所使用的发音人标识。",
            summaryEn = "Speaker ID used by cloud TTS synthesis.",
            keywords = listOf("发音人", "音色id", "speaker", "speaker_id", "声音克隆", "复刻音色"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.Text(maxLength = 120, allowBlank = true),
            route = AppSettingRoute.SERVICES,
        ),
        SettingDescriptor(
            key = Keys.MEDIA_TTS_SPEECH_RATE,
            category = SettingCategory.SERVICES_MEDIA,
            titleZh = "云端朗读语速",
            titleEn = "Cloud TTS Speech Rate",
            summaryZh = "调节云端朗读快慢，范围 -50 到 +100（步长 5，0 为标准语速）。",
            summaryEn = "Adjust cloud TTS speech rate from -50 to +100 (step 5).",
            keywords = listOf("语速", "朗读速度", "说话快慢", "speech rate", "tts rate"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L1_SAFE,
            valueSpec = SettingValueSpec.IntRange(min = -50, max = 100, step = 5),
            route = AppSettingRoute.SERVICES,
        ),
        SettingDescriptor(
            key = Keys.MEDIA_TTS_LOUDNESS_RATE,
            category = SettingCategory.SERVICES_MEDIA,
            titleZh = "云端朗读响度",
            titleEn = "Cloud TTS Loudness",
            summaryZh = "调节云端朗读音量增益，范围 -50 到 +100（步长 5，0 为默认）。",
            summaryEn = "Adjust cloud TTS loudness rate from -50 to +100 (step 5).",
            keywords = listOf("音量", "响度", "声音小", "声音大", "loudness", "tts volume"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L1_SAFE,
            valueSpec = SettingValueSpec.IntRange(min = -50, max = 100, step = 5),
            route = AppSettingRoute.SERVICES,
        ),
        SettingDescriptor(
            key = Keys.MEDIA_TTS_TONE_MODE,
            category = SettingCategory.SERVICES_MEDIA,
            titleZh = "云端朗读语气风格",
            titleEn = "Cloud TTS Tone Mode",
            summaryZh = "选择稳定清晰（STEADY）、温柔自然（WARM）或自由发挥（OFF）。",
            summaryEn = "Set cloud TTS tone mode: STEADY, WARM, or OFF.",
            keywords = listOf("语气", "耳语", "气声", "温柔", "朗读风格", "tone mode"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L1_SAFE,
            valueSpec = SettingValueSpec.EnumChoice(
                listOf(
                    SettingOption("STEADY", "稳定清晰（抑制耳语气声）", "Steady"),
                    SettingOption("WARM", "温柔自然", "Warm"),
                    SettingOption("OFF", "自由发挥（无语气指令）", "Off"),
                ),
            ),
            route = AppSettingRoute.SERVICES,
            couplingNotesZh = "仅当云端朗读模型设为 seed-tts-2.0-expressive 时生效。",
        ),
        SettingDescriptor(
            key = Keys.MEDIA_TTS_FILTER_STAGE_DIRECTIONS,
            category = SettingCategory.SERVICES_MEDIA,
            titleZh = "朗读过滤舞台动作指示",
            titleEn = "Filter Stage Directions in TTS",
            summaryZh = "开启后朗读时自动跳过括号/星号中的动作与旁白标注，只念对白与正文。",
            summaryEn = "Skip bracketed/asterisked stage directions during read-aloud.",
            keywords = listOf("过滤动作", "舞台指示", "跳过括号", "旁白", "stage directions", "朗读过滤"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L1_SAFE,
            valueSpec = SettingValueSpec.Bool,
            route = AppSettingRoute.SERVICES,
        ),
        SettingDescriptor(
            key = Keys.MEDIA_TTS_SILENT_CONDENSE,
            category = SettingCategory.SERVICES_MEDIA,
            titleZh = "语音自动口语精简",
            titleEn = "Silent Spoken Summary for TTS",
            summaryZh = "回复正文满 300 字（不含括号）时，后台用辅助模型生成口语版。朗读时只合成精简内容。",
            summaryEn = "Use the helper model to shorten replies of 300 or more characters outside parentheses for speech playback.",
            keywords = listOf("口语精简", "语音精简", "静默精简", "长回复朗读", "silent condense", "tts condense", "口语化"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L1_SAFE,
            valueSpec = SettingValueSpec.Bool,
            route = AppSettingRoute.SERVICES,
        ),
        SettingDescriptor(
            key = Keys.VOICE_SYSTEM_TTS_RESET,
            category = SettingCategory.SERVICES_MEDIA,
            titleZh = "系统本地朗读音色（恢复默认）",
            titleEn = "System TTS Voice (Reset to Default)",
            summaryZh = "重置系统 TTS 音色为跟随系统默认；试听与挑选具体本地音色请前往「朗读与离线语音」页。",
            summaryEn = "Reset system TTS voice to default; browse and preview voices on the Voice page.",
            keywords = listOf("系统音色", "本地朗读", "tts音色", "tts voice", "音色试听"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L1_SAFE,
            valueSpec = SettingValueSpec.EnumChoice(
                listOf(SettingOption("DEFAULT", "跟随系统默认音色", "System Default")),
            ),
            route = AppSettingRoute.VOICE,
            couplingNotesZh = "选择特定本地音色需在「朗读与离线语音」页试听确认，此处仅支持重置为系统默认。",
        ),
        SettingDescriptor(
            key = Keys.VOICE_OFFLINE_ASR_ENABLED,
            category = SettingCategory.SERVICES_MEDIA,
            titleZh = "端侧离线语音输入（SenseVoice）",
            titleEn = "Offline Voice Input (SenseVoice)",
            summaryZh = "使用本机已下载的 SenseVoice INT8 模型离线转文字，无需联网与云端 ASR 费用。",
            summaryEn = "Use downloaded on-device SenseVoice INT8 model for voice input.",
            keywords = listOf("离线语音", "sensevoice", "本地识别", "offline asr", "端侧语音"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.Bool,
            route = AppSettingRoute.VOICE,
            couplingNotesZh = "需先在「朗读与离线语音」页下载约 228MB 模型权重，未下载时无法开启。",
            impactNoteZh = "开启后语音输入改走本地 CPU 推理。",
        ),
        SettingDescriptor(
            key = Keys.VOICE_OFFLINE_ASR_HOLD,
            category = SettingCategory.SERVICES_MEDIA,
            titleZh = "按住离线说话", titleEn = "Hold to dictate offline",
            summaryZh = "按住录音，松开后在本机转写。", summaryEn = "Hold to record and release to transcribe locally.",
            keywords = listOf("按住", "离线语音", "hold to speak"),
            scope = SettingScope.GLOBAL, riskLevel = SettingRiskLevel.L1_SAFE,
            valueSpec = SettingValueSpec.Bool, route = AppSettingRoute.VOICE,
        ),
        SettingDescriptor(
            key = Keys.VOICE_OFFLINE_ASR_EMOTION_HINT,
            category = SettingCategory.SERVICES_MEDIA,
            titleZh = "离线语音情绪与语境标签",
            titleEn = "Offline Voice Emotion Hint",
            summaryZh = "离线识别时保留说话情绪/笑声等轻量语境标注。",
            summaryEn = "Include SenseVoice emotion/event hints in recognized text.",
            keywords = listOf("情绪标签", "语气识别", "emotion hint", "离线情绪"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L1_SAFE,
            valueSpec = SettingValueSpec.Bool,
            route = AppSettingRoute.VOICE,
            couplingNotesZh = "仅在离线语音输入已下载并启用时生效。",
        ),
        SettingDescriptor(
            key = Keys.MEDIA_DIAG_SERVICES,
            category = SettingCategory.SERVICES_MEDIA,
            titleZh = "多模态与语音服务就绪诊断",
            titleEn = "Media & Voice Services Diagnostics",
            summaryZh = "只读查看搜索/生图/识图/语音/向量服务是否已配密钥及离线 ASR 下载状态（全脱敏）。",
            summaryEn = "Read-only readiness check of search, image, vision, ASR, TTS, embedding, and offline ASR.",
            keywords = listOf("多模态状态", "服务诊断", "生图报错", "识图报错", "语音报错", "media status"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L0_DIAGNOSTIC,
            valueSpec = SettingValueSpec.ReadOnly,
            route = AppSettingRoute.SERVICES,
        ),
        SettingDescriptor(
            key = Keys.MEDIA_CREDENTIALS_AND_URLS,
            category = SettingCategory.SERVICES_MEDIA,
            titleZh = "多模态 / 搜索 / 语音服务密钥与地址",
            titleEn = "Media / Search / Speech API Keys & URLs",
            summaryZh = "填写生图、联网搜索（Tavily 和博查各最多 5 把密钥）、语音识别、识图、Embedding、豆包语音的 API Key 与 Base URL。",
            summaryEn = "Configure API keys and base URLs for image, search, ASR, vision, embedding, and TTS manually.",
            keywords = listOf("搜索key", "tavily key", "bocha key", "生图key", "豆包key", "语音key", "embedding key", "服务地址"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L3_FORBIDDEN,
            valueSpec = SettingValueSpec.ActionOnly,
            route = AppSettingRoute.SERVICES,
            impactNoteZh = "高危安全项：所有服务密钥与 Base URL 禁止模型写入，请前往「模型与多模态服务」手动保存。",
        ),
        SettingDescriptor(
            key = Keys.MEDIA_IMPORT_CONFIG_JSON,
            category = SettingCategory.SERVICES_MEDIA,
            titleZh = "导入服务配置 JSON 文件",
            titleEn = "Import Services Config JSON",
            summaryZh = "从本机文件选择器导入一体化服务配置 JSON。",
            summaryEn = "Import services configuration JSON via system file picker.",
            keywords = listOf("导入配置", "服务json", "一键导入", "import json", "配置文件"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L3_FORBIDDEN,
            valueSpec = SettingValueSpec.ActionOnly,
            route = AppSettingRoute.SERVICES,
            impactNoteZh = "会批量覆写多项密钥与地址，仅允许用户手动导入。",
        ),
        SettingDescriptor(
            key = Keys.VOICE_OFFLINE_ASR_DOWNLOAD,
            category = SettingCategory.SERVICES_MEDIA,
            titleZh = "离线 SenseVoice 模型下载与删除",
            titleEn = "Download / Delete Offline SenseVoice Model",
            summaryZh = "在语音设置页下载或删除约 228MB 的 SenseVoice INT8 权重文件。",
            summaryEn = "Download or remove the ~228MB SenseVoice INT8 weights on the Voice page.",
            keywords = listOf("下载离线语音", "删除离线模型", "228mb", "权重下载"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L3_FORBIDDEN,
            valueSpec = SettingValueSpec.ActionOnly,
            route = AppSettingRoute.VOICE,
            impactNoteZh = "涉及 228MB 大文件流量下载或本地删除，请前往语音页手动操作。",
        ),

        // ═══════════════════════════════════════════════════════
        //  5. 网络路由与 MCP (NETWORK_MCP)
        // ═══════════════════════════════════════════════════════
        SettingDescriptor(
            key = Keys.NETWORK_ROUTE_SEARCH, category = SettingCategory.NETWORK_MCP,
            titleZh = "搜索服务网络路由", titleEn = "Search network route",
            summaryZh = "为客户端联网搜索选择直连物理网络或跟随系统。", summaryEn = "Set client web searches to use the physical network or system routing.",
            keywords = listOf("搜索代理", "搜索路由", "search routing", "VPN"), scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT, valueSpec = SettingValueSpec.EnumChoice(routeOptions),
            route = AppSettingRoute.NETWORK, isConnectivityCritical = true,
        ),
        SettingDescriptor(
            key = Keys.NETWORK_ROUTE_CHAT,
            category = SettingCategory.NETWORK_MCP,
            titleZh = "聊天服务网络路由",
            titleEn = "Chat Network Route",
            summaryZh = "设置主聊天走直连物理网络（DIRECT，绕过 VPN）或跟随系统代理（SYSTEM）。",
            summaryEn = "Route chat traffic via DIRECT physical network or SYSTEM proxy/VPN.",
            keywords = listOf("聊天网络", "直连", "代理", "vpn", "network chat", "连不上", "超时"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.EnumChoice(routeOptions),
            route = AppSettingRoute.NETWORK,
            impactNoteZh = "路由配置不当可能立即导致无法访问当前聊天网关，应用后支持一键回退。",
            isConnectivityCritical = true,
        ),
        SettingDescriptor(
            key = Keys.NETWORK_ROUTE_VISION,
            category = SettingCategory.NETWORK_MCP,
            titleZh = "识图服务网络路由",
            titleEn = "Vision Network Route",
            summaryZh = "设置云端识图请求走直连（DIRECT）还是跟随系统代理（SYSTEM）。",
            summaryEn = "Route cloud vision requests via DIRECT or SYSTEM.",
            keywords = listOf("识图网络", "视觉代理", "network vision"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.EnumChoice(routeOptions),
            route = AppSettingRoute.NETWORK,
            isConnectivityCritical = true,
        ),
        SettingDescriptor(
            key = Keys.NETWORK_ROUTE_EMBEDDING,
            category = SettingCategory.NETWORK_MCP,
            titleZh = "向量 Embedding 网络路由",
            titleEn = "Embedding Network Route",
            summaryZh = "设置语义向量索引请求走直连（DIRECT）还是跟随系统代理（SYSTEM）。",
            summaryEn = "Route embedding API requests via DIRECT or SYSTEM.",
            keywords = listOf("向量网络", "embedding代理", "network embedding"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.EnumChoice(routeOptions),
            route = AppSettingRoute.NETWORK,
            isConnectivityCritical = true,
        ),
        SettingDescriptor(
            key = Keys.NETWORK_ROUTE_IMAGE,
            category = SettingCategory.NETWORK_MCP,
            titleZh = "生图服务网络路由",
            titleEn = "Image Service Network Route",
            summaryZh = "设置图像生成请求走直连（DIRECT）还是跟随系统代理（SYSTEM）。",
            summaryEn = "Route image generation requests via DIRECT or SYSTEM.",
            keywords = listOf("生图网络", "画画代理", "network image"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.EnumChoice(routeOptions),
            route = AppSettingRoute.NETWORK,
            isConnectivityCritical = true,
        ),
        SettingDescriptor(
            key = Keys.NETWORK_ROUTE_ASR,
            category = SettingCategory.NETWORK_MCP,
            titleZh = "云端语音识别网络路由",
            titleEn = "ASR Network Route",
            summaryZh = "设置云端语音识别请求走直连（DIRECT）还是跟随系统代理（SYSTEM）。",
            summaryEn = "Route cloud ASR requests via DIRECT or SYSTEM.",
            keywords = listOf("语音识别网络", "asr代理", "network asr"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.EnumChoice(routeOptions),
            route = AppSettingRoute.NETWORK,
            isConnectivityCritical = true,
        ),
        SettingDescriptor(
            key = Keys.NETWORK_ROUTE_TTS,
            category = SettingCategory.NETWORK_MCP,
            titleZh = "云端朗读与实时语音网络路由",
            titleEn = "TTS Network Route",
            summaryZh = "设置豆包云端朗读与实时语音请求走直连（DIRECT）还是跟随系统代理（SYSTEM）。",
            summaryEn = "Route cloud TTS / voice call requests via DIRECT or SYSTEM.",
            keywords = listOf("朗读网络", "tts代理", "语音通话网络", "network tts"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.EnumChoice(routeOptions),
            route = AppSettingRoute.NETWORK,
            isConnectivityCritical = true,
        ),
        SettingDescriptor(
            key = Keys.MCP_SERVER_ENABLED,
            category = SettingCategory.NETWORK_MCP,
            titleZh = "启停已配置的 Remote MCP 服务",
            titleEn = "Toggle Configured Remote MCP Server",
            summaryZh = "开启或关闭已存在的某个 Remote MCP 工具服务（格式：serverId=true/false 或 serverName=true/false）。",
            summaryEn = "Enable or disable an already-configured MCP server (serverId=true/false).",
            keywords = listOf("mcp", "mcp开关", "启用mcp", "关闭mcp", "外部工具", "remote mcp"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.DynamicChoice("格式：serverId=true/false 或 serverName=true/false"),
            route = AppSettingRoute.MCP,
            couplingNotesZh = "聊天时还需在输入栏手动点亮 MCP 胶囊才会把工具暴露给当轮模型；仅能启停已添加的服务。",
            impactNoteZh = "启用外部 MCP 后，授权轮次可向对应远端工具发送参数。",
        ),
        SettingDescriptor(
            key = Keys.MCP_DIAG_STATUS,
            category = SettingCategory.NETWORK_MCP,
            titleZh = "Remote MCP 服务与工具状态诊断",
            titleEn = "Remote MCP Status Diagnostics",
            summaryZh = "只读查看已配置的 MCP 服务名、启用态、已同步工具数及令牌异常标记（不含令牌与敏感地址参数）。",
            summaryEn = "Read-only summary of MCP servers, enabled status, and synced tool counts.",
            keywords = listOf("mcp状态", "mcp工具", "mcp诊断", "mcp不可用"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L0_DIAGNOSTIC,
            valueSpec = SettingValueSpec.ReadOnly,
            route = AppSettingRoute.MCP,
        ),
        SettingDescriptor(
            key = Keys.MCP_SERVER_CREDENTIALS_AND_URL,
            category = SettingCategory.NETWORK_MCP,
            titleZh = "Remote MCP 地址、令牌增删改",
            titleEn = "Add / Edit / Remove Remote MCP Endpoints",
            summaryZh = "新增、删除或修改 MCP 服务地址与鉴权 Token（防 SSRF 与恶意工具注入，严禁模型操作）。",
            summaryEn = "Add, edit, or delete MCP server URLs and tokens manually.",
            keywords = listOf("添加mcp", "mcp地址", "mcp url", "mcp token", "删除mcp"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L3_FORBIDDEN,
            valueSpec = SettingValueSpec.ActionOnly,
            route = AppSettingRoute.MCP,
            impactNoteZh = "高危安全项：MCP 端点地址与鉴权令牌只能由用户手动前往「Remote MCP 工具」页配置。",
        ),

        // ═══════════════════════════════════════════════════════
        //  6. 长期记忆与语义检索 (MEMORY)
        // ═══════════════════════════════════════════════════════
        SettingDescriptor(
            key = Keys.MEMORY_AUTO_EXTRACT_SUGGESTIONS,
            category = SettingCategory.MEMORY,
            titleZh = "自动提取记忆建议", titleEn = "Automatic memory suggestions",
            summaryZh = "允许从聊天和语音内容生成待审核的记忆建议。", summaryEn = "Create memory suggestions from chats and voice calls for review.",
            keywords = listOf("自动提取", "记忆建议", "memory suggestions"),
            scope = SettingScope.GLOBAL, riskLevel = SettingRiskLevel.L1_SAFE,
            valueSpec = SettingValueSpec.Bool, route = AppSettingRoute.TAB_MEMORY,
        ),
        SettingDescriptor(
            key = Keys.MEMORY_ENABLED,
            category = SettingCategory.MEMORY,
            titleZh = "长期记忆总开关",
            titleEn = "Long-Term Memory Enabled",
            summaryZh = "控制是否在对话中读取并积累跨会话长期记忆。",
            summaryEn = "Master toggle for reading and saving long-term memories.",
            keywords = listOf("长期记忆", "记忆开关", "memory", "记住我", "关闭记忆"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.Bool,
            route = AppSettingRoute.TAB_MEMORY,
            impactNoteZh = "关闭后所有对话不再注入记忆，也不会触发记忆提醒与提取。",
        ),
        SettingDescriptor(
            key = Keys.MEMORY_WRITE_MODE,
            category = SettingCategory.MEMORY,
            titleZh = "长期记忆写入策略",
            titleEn = "Memory Write Mode",
            summaryZh = "选择混合确认（hybrid）、自动写入（auto）或只读不写（read_only）。",
            summaryEn = "Choose hybrid (suggest & confirm), auto, or read_only memory write mode.",
            keywords = listOf("记忆模式", "写入策略", "自动记忆", "混合模式", "只读记忆", "write mode", "hybrid", "auto", "read_only"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.EnumChoice(
                listOf(
                    SettingOption("hybrid", "混合模式（明确指令直写 + 其余弹窗建议）", "Hybrid"),
                    SettingOption("auto", "自动模式（允许模型自主写入记忆）", "Auto"),
                    SettingOption("read_only", "只读模式（仅参考不新增修改）", "Read Only"),
                ),
            ),
            route = AppSettingRoute.TAB_MEMORY,
            impactNoteZh = "切为 auto 后模型可自主落盘长期记忆，隐私敏感场景建议保持 hybrid 或 read_only。",
        ),
        SettingDescriptor(
            key = Keys.MEMORY_REMINDERS_ENABLED,
            category = SettingCategory.MEMORY,
            titleZh = "记忆主动轻提醒",
            titleEn = "Memory Gentle Reminders",
            summaryZh = "开启后带时间点的约定类记忆会在到期时发出本地提醒通知。",
            summaryEn = "Schedule local notifications for time-bound memories.",
            keywords = listOf("记忆提醒", "主动提醒", "定时提醒", "memory reminders"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.Bool,
            route = AppSettingRoute.TAB_MEMORY,
            impactNoteZh = "开关变更会立即重排或取消待触达的记忆通知闹钟。",
        ),
        SettingDescriptor(
            key = Keys.MEMORY_BACKGROUND_REMINDER_CLOUD,
            category = SettingCategory.MEMORY,
            titleZh = "后台云端润色记忆提醒",
            titleEn = "Cloud Polish for Background Reminders",
            summaryZh = "记忆提醒到点时允许后台调一次云端轻量模型润色提醒语句。",
            summaryEn = "Allow background cloud LLM calls to phrase memory reminder notifications.",
            keywords = listOf("提醒润色", "后台云端", "background reminder cloud", "云端提醒"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.Bool,
            route = AppSettingRoute.TAB_MEMORY,
            impactNoteZh = "开启会在后台发起云端请求并发送对应记忆内容。",
        ),
        SettingDescriptor(
            key = Keys.MEMORY_CONVERSATION_PAUSED,
            category = SettingCategory.MEMORY,
            titleZh = "当前会话暂停长期记忆",
            titleEn = "Pause Memory for This Chat",
            summaryZh = "仅对当前会话暂时关闭记忆读取与写入（无痕对话），不影响其他会话。",
            summaryEn = "Temporarily pause memory reads and writes for the active conversation only.",
            keywords = listOf("暂停记忆", "本会话暂停", "无痕", "隐私对话", "pause memory"),
            scope = SettingScope.CONVERSATION,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.Bool,
            route = AppSettingRoute.CHAT_PANEL_SETTINGS,
            impactNoteZh = "仅对当前已落库的会话生效。",
        ),
        SettingDescriptor(
            key = Keys.EMBEDDING_ENABLED,
            category = SettingCategory.MEMORY,
            titleZh = "语义向量混合检索开关",
            titleEn = "Semantic Embedding Search Enabled",
            summaryZh = "开启后结合本地向量索引增强记忆与跨会话历史语义召回。",
            summaryEn = "Enable semantic vector indexing for memory and cross-chat retrieval.",
            keywords = listOf("向量", "语义检索", "embedding", "混合召回"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.Bool,
            route = AppSettingRoute.SERVICES,
            couplingNotesZh = "需已配置 Embedding Base URL 与 API Key 才会实际工作；未配时自动回落本地全文检索。",
            impactNoteZh = "开启后会按内容哈希增量调用 Embedding 接口消耗少量费用。",
        ),
        SettingDescriptor(
            key = Keys.EMBEDDING_MODEL,
            category = SettingCategory.MEMORY,
            titleZh = "Embedding 向量模型",
            titleEn = "Embedding Model",
            summaryZh = "配置语义检索使用的文本向量化模型 ID。",
            summaryEn = "Model ID used to compute semantic vectors.",
            keywords = listOf("embedding模型", "向量模型", "qwen embedding"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.Text(maxLength = 120, allowBlank = false),
            route = AppSettingRoute.SERVICES,
            impactNoteZh = "更换模型会生成新的向量签名并重新计算缓存向量，产生 Embedding 调用费用。",
        ),
        SettingDescriptor(
            key = Keys.EMBEDDING_DIMENSIONS,
            category = SettingCategory.MEMORY,
            titleZh = "Embedding 向量维度",
            titleEn = "Embedding Dimensions",
            summaryZh = "选择向量输出维度（512 更省空间与更快，1024 精度更高）。",
            summaryEn = "Vector output dimensions (512 or 1024).",
            keywords = listOf("向量维度", "dimensions", "512", "1024"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.IntSteps(
                listOf(
                    SettingIntOption(512, "512 维（均衡推荐）", "512 dims"),
                    SettingIntOption(1024, "1024 维（高精度）", "1024 dims"),
                ),
            ),
            route = AppSettingRoute.SERVICES,
            impactNoteZh = "更改维度会触发重建本地语义向量索引。",
        ),
        SettingDescriptor(
            key = Keys.MEMORY_DIAG_STATUS,
            category = SettingCategory.MEMORY,
            titleZh = "长期记忆与向量索引状态诊断",
            titleEn = "Memory & Vector Index Diagnostics",
            summaryZh = "只读查看已存记忆条数（上限 80）、待提醒数、向量缓存条数与当前模式。",
            summaryEn = "Read-only summary of memory entries count, pending reminders, and cached vectors.",
            keywords = listOf("记忆状态", "多少条记忆", "向量数量", "memory status"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L0_DIAGNOSTIC,
            valueSpec = SettingValueSpec.ReadOnly,
            route = AppSettingRoute.TAB_MEMORY,
        ),
        SettingDescriptor(
            key = Keys.MEMORY_CLEAR_ALL,
            category = SettingCategory.MEMORY,
            titleZh = "清空全部长期记忆",
            titleEn = "Clear All Memories",
            summaryZh = "不可逆删除全部已保存长期记忆条目（请前往记忆页手动确认）。",
            summaryEn = "Permanently clear all saved memories on the Memory screen.",
            keywords = listOf("清空记忆", "删除全部记忆", "clear memory"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L3_FORBIDDEN,
            valueSpec = SettingValueSpec.ActionOnly,
            route = AppSettingRoute.TAB_MEMORY,
            impactNoteZh = "高危破坏性操作，永不允许模型触发。",
        ),

        // ═══════════════════════════════════════════════════════
        //  7. 外观、语言与助手形象 (APPEARANCE)
        // ═══════════════════════════════════════════════════════
        SettingDescriptor(
            key = Keys.APPEARANCE_COLD_START_ANIMATION,
            category = SettingCategory.APPEARANCE,
            titleZh = "冷启动时播放开屏动画",
            titleEn = "Play intro animation on cold start",
            summaryZh = "从桌面冷启动时，阿烈会按季节和节日换装迎接你。轻点即可跳过。",
            summaryEn = "On a cold start from the home screen, Alie greets you in seasonal and holiday outfits. Tap to skip.",
            keywords = listOf("开屏", "启动动画", "cold start", "splash", "intro"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L1_SAFE,
            valueSpec = SettingValueSpec.Bool,
            route = AppSettingRoute.SETTINGS_ROOT,
        ),
        SettingDescriptor(
            key = Keys.APPEARANCE_BIRTHDAY,
            category = SettingCategory.APPEARANCE,
            titleZh = "生日开屏",
            titleEn = "Birthday greeting",
            summaryZh = "选择公历或农历生日并预览开屏。开启记忆且当前会话未暂停记忆时，文字与语音模型会收到生日信息。",
            summaryEn = "Preview your birthday greeting. Chat and voice models receive the birthday when memory is enabled for the conversation.",
            keywords = listOf("生日", "生日动画", "生日快乐", "生日开屏", "出生日期", "公历", "农历", "阴历", "闰月", "birthday", "birthday splash", "lunar"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L3_FORBIDDEN,
            valueSpec = SettingValueSpec.ActionOnly,
            route = AppSettingRoute.BIRTHDAY,
            impactNoteZh = "请在生日开屏页手动设置或清除，设置助手不读取生日。",
        ),
        SettingDescriptor(
            key = Keys.APPEARANCE_THEME_MODE,
            category = SettingCategory.APPEARANCE,
            titleZh = "外观主题（深浅色）",
            titleEn = "Appearance / Theme Mode",
            summaryZh = "切换跟随系统（SYSTEM）、浅色纸面（LIGHT）或夜间深色（DARK）。",
            summaryEn = "Switch between SYSTEM, LIGHT, and DARK themes.",
            keywords = listOf("深色", "浅色", "暗黑模式", "夜间模式", "主题", "外观", "theme", "dark", "light"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L1_SAFE,
            valueSpec = SettingValueSpec.EnumChoice(
                listOf(
                    SettingOption("SYSTEM", "跟随系统", "Follow System"),
                    SettingOption("LIGHT", "浅色日间", "Light"),
                    SettingOption("DARK", "深色夜间", "Dark"),
                ),
            ),
            route = AppSettingRoute.SETTINGS_ROOT,
        ),
        SettingDescriptor(
            key = Keys.APPEARANCE_ACCENT_COLOR,
            category = SettingCategory.APPEARANCE,
            titleZh = "主题色蜡笔",
            titleEn = "Accent Color",
            summaryZh = "切换品牌强调色：柿子橙（PERSIMMON）、晴空蓝（SKY）、苔藓绿（MOSS）或葡萄紫（GRAPE）。",
            summaryEn = "Choose brand accent color: PERSIMMON, SKY, MOSS, or GRAPE.",
            keywords = listOf("主题色", "配色", "颜色", "柿子橙", "蓝色", "绿色", "紫色", "accent", "color"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L1_SAFE,
            valueSpec = SettingValueSpec.EnumChoice(
                listOf(
                    SettingOption("PERSIMMON", "柿子橙", "Persimmon"),
                    SettingOption("SKY", "晴空蓝", "Sky"),
                    SettingOption("MOSS", "苔藓绿", "Moss"),
                    SettingOption("GRAPE", "葡萄紫", "Grape"),
                ),
            ),
            route = AppSettingRoute.SETTINGS_ROOT,
        ),
        SettingDescriptor(
            key = Keys.APPEARANCE_LANGUAGE,
            category = SettingCategory.APPEARANCE,
            titleZh = "界面语言",
            titleEn = "App Language",
            summaryZh = "切换界面语言为跟随系统（SYSTEM）、简体中文（ZH）或英文（EN）。",
            summaryEn = "Switch UI language between SYSTEM, ZH, and EN.",
            keywords = listOf("语言", "中文", "英文", "english", "language", "切换语言"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L1_SAFE,
            valueSpec = SettingValueSpec.EnumChoice(
                listOf(
                    SettingOption("SYSTEM", "跟随系统", "Follow System"),
                    SettingOption("ZH", "简体中文", "Chinese"),
                    SettingOption("EN", "English", "English"),
                ),
            ),
            route = AppSettingRoute.SETTINGS_ROOT,
            impactNoteZh = "切换后会实时热重组界面文案并更新本地语言镜像。",
        ),
        SettingDescriptor(
            key = Keys.APPEARANCE_FOLLOW_SYSTEM_FONT,
            category = SettingCategory.APPEARANCE,
            titleZh = "字号跟随系统设置",
            titleEn = "Follow System Font Scale",
            summaryZh = "开启后使用系统辅助功能字号；关闭后由手动字号倍率（appearance.font_scale）控制。",
            summaryEn = "Follow Android system font scaling instead of manual multiplier.",
            keywords = listOf("跟随系统字体", "系统字号", "follow system font"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L1_SAFE,
            valueSpec = SettingValueSpec.Bool,
            route = AppSettingRoute.FONT,
            couplingNotesZh = "开启时会忽略手动字号档位；若想手动调大字号需同时关闭此项。",
        ),
        SettingDescriptor(
            key = Keys.APPEARANCE_FONT_SCALE,
            category = SettingCategory.APPEARANCE,
            titleZh = "手动字号大小",
            titleEn = "Manual Font Size",
            summaryZh = "在 6 个预设档位中调整文字大小（0.85 小 ~ 1.30 特大）。",
            summaryEn = "Choose one of 6 manual font scale presets (0.85 to 1.30).",
            keywords = listOf("字号", "字体大小", "调大字体", "调小字体", "font", "font size", "font scale"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L1_SAFE,
            valueSpec = SettingValueSpec.EnumChoice(
                listOf(
                    SettingOption("0.85", "小（0.85×）", "Small (0.85x)"),
                    SettingOption("0.925", "较小（0.925×）", "Smaller (0.925x)"),
                    SettingOption("1.0", "标准（1.0×）", "Standard (1.0x)"),
                    SettingOption("1.1", "较大（1.1×）", "Larger (1.1x)"),
                    SettingOption("1.2", "大（1.2×）", "Large (1.2x)"),
                    SettingOption("1.3", "特大（1.3×）", "Largest (1.3x)"),
                ),
            ),
            route = AppSettingRoute.FONT,
            couplingNotesZh = "仅当「字号跟随系统设置」关闭时才实际生效。",
        ),
        SettingDescriptor(
            key = Keys.APPEARANCE_ASSISTANT_NAME,
            category = SettingCategory.APPEARANCE,
            titleZh = "助手形象名字",
            titleEn = "Assistant Display Name",
            summaryZh = "修改聊天顶栏、周刊、通知与通话中展示的助手名字（最多 24 字，留空恢复默认「阿烈」）。",
            summaryEn = "Customize the assistant's display name (max 24 chars, blank resets to default).",
            keywords = listOf("助手名字", "昵称", "阿烈", "改名", "assistant name"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L1_SAFE,
            valueSpec = SettingValueSpec.Text(maxLength = 24, allowBlank = true),
            route = AppSettingRoute.ASSISTANT_PROFILE,
        ),
        SettingDescriptor(
            key = Keys.APPEARANCE_ASSISTANT_STICKERS_ENABLED,
            category = SettingCategory.APPEARANCE,
            titleZh = "助手回复使用表情包",
            titleEn = "Assistant Stickers in Replies",
            summaryZh = "允许助手在聊天回复中穿插内置与自制手账表情贴纸。",
            summaryEn = "Allow the assistant to include stickers in replies.",
            keywords = listOf("表情包", "贴纸", "stickers", "助手表情", "关闭表情"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L1_SAFE,
            valueSpec = SettingValueSpec.Bool,
            route = AppSettingRoute.ASSISTANT_PROFILE,
        ),
        SettingDescriptor(
            key = Keys.CHARACTER_STUDIO,
            category = SettingCategory.APPEARANCE,
            titleZh = "角色形象与画风工坊",
            titleEn = "Character Studio",
            summaryZh = "在本机预览并一键切换聊天头像、开屏、侧边栏与内置贴纸，也可恢复分项显示。",
            summaryEn = "Preview and switch the avatar, splash, drawer and built-in stickers or restore separate images.",
            keywords = listOf("角色工坊", "换角色", "一键换角色", "一键更换角色", "开屏", "角色形象", "character studio"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L3_FORBIDDEN,
            valueSpec = SettingValueSpec.ActionOnly,
            route = AppSettingRoute.SETTINGS_ROOT,
            impactNoteZh = "前往角色工坊选择并确认要使用的图片。",
        ),
        SettingDescriptor(
            key = Keys.APPEARANCE_ASSISTANT_AVATAR,
            category = SettingCategory.APPEARANCE,
            titleZh = "自定义助手头像",
            titleEn = "Assistant Avatar Image",
            summaryZh = "从系统相册挑选并裁切自定义助手头像，或恢复内置小狼头像。",
            summaryEn = "Pick and crop a custom assistant avatar from photo library.",
            keywords = listOf("头像", "换头像", "avatar", "助手头像"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L3_FORBIDDEN,
            valueSpec = SettingValueSpec.ActionOnly,
            route = AppSettingRoute.ASSISTANT_PROFILE,
            impactNoteZh = "需调用系统相册选图并裁切，请前往「助手名片与形象」手动操作。",
        ),

        // ═══════════════════════════════════════════════════════
        //  8. 每日打卡与奖励图 (MEDICATION_REWARD)
        // ═══════════════════════════════════════════════════════
        SettingDescriptor(
            key = Keys.DAILY_GOAL,
            category = SettingCategory.MEDICATION_REWARD,
            titleZh = "每日目标设置",
            titleEn = "Daily Goal",
            summaryZh = "前往每日打卡，设置或更换自己的目标。修改目标会保留以往记录。",
            summaryEn = "Set or change your daily goal in Check-in without removing earlier entries.",
            keywords = listOf("每日目标", "设置目标", "修改目标", "打卡项目", "daily goal"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L3_FORBIDDEN,
            valueSpec = SettingValueSpec.ActionOnly,
            route = AppSettingRoute.TAB_MEDICATION,
            impactNoteZh = "请在每日打卡页手动设置目标。",
        ),
        SettingDescriptor(
            key = Keys.MEDICATION_ENABLED,
            category = SettingCategory.MEDICATION_REWARD,
            titleZh = "每日打卡提醒开关",
            titleEn = "Daily Check-in Reminder",
            summaryZh = "开启或关闭每日定时打卡提醒与聊天逾期联动。",
            summaryEn = "Enable or disable daily check-in reminder and chat nudge.",
            keywords = listOf("每日目标", "打卡", "目标提醒", "打卡提醒", "check-in"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.Bool,
            route = AppSettingRoute.TAB_MEDICATION,
            impactNoteZh = "会立即增删系统每日闹钟，并同步调整奖励图预生成与周刊周日出刊计划。",
        ),
        SettingDescriptor(
            key = Keys.MEDICATION_REMINDER_TIME,
            category = SettingCategory.MEDICATION_REWARD,
            titleZh = "每日打卡提醒时刻",
            titleEn = "Check-in Reminder Time",
            summaryZh = "设置每日打卡提醒与开放打卡时间（24 小时制 HH:mm，如 20:00）。",
            summaryEn = "Daily reminder time in 24-hour HH:mm format.",
            keywords = listOf("打卡时间", "提醒时间", "闹钟时间", "reminder time"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.Text(maxLength = 5, allowBlank = false),
            route = AppSettingRoute.TAB_MEDICATION,
            impactNoteZh = "会立即按新时刻重排每日闹钟、奖励图预生成与周刊出刊兜底时刻。",
        ),
        SettingDescriptor(
            key = Keys.MEDICATION_GATE,
            category = SettingCategory.MEDICATION_REWARD,
            titleZh = "未打卡聊天联动拦截强度",
            titleEn = "Overdue Check-in Chat Gate",
            summaryZh = "逾期未每日打卡时聊天页的配合方式：关闭（OFF）、提醒（REMIND）或严格拦截（STRICT）。",
            summaryEn = "How chat behaves when daily check-in is overdue: OFF, REMIND, or STRICT.",
            keywords = listOf("打卡拦截", "聊天门禁", "严格模式", "催打卡", "check-in gate", "strict"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.EnumChoice(
                listOf(
                    SettingOption("OFF", "关闭联动（聊天不管打卡）", "Off"),
                    SettingOption("REMIND", "温和提醒（横幅与回复顺口提醒）", "Remind"),
                    SettingOption("STRICT", "严格拦截（发消息前先弹窗催打卡）", "Strict"),
                ),
            ),
            route = AppSettingRoute.TAB_MEDICATION,
            impactNoteZh = "设为 STRICT 后在逾期未打卡期间发消息会先弹打卡拦截窗。",
        ),
        SettingDescriptor(
            key = Keys.MEDICATION_GRACE_HOURS,
            category = SettingCategory.MEDICATION_REWARD,
            titleZh = "补打卡时限（小时）",
            titleEn = "Check-in Grace Window (Hours)",
            summaryZh = "超过提醒时刻后允许补打卡的小时数（1–24 小时，默认 12 小时）。",
            summaryEn = "Grace period in hours after reminder time before a check-in counts as missed.",
            keywords = listOf("补打卡", "宽限", "时限", "漏打卡", "grace hours"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.IntSteps(
                listOf(1, 2, 3, 4, 6, 8, 10, 12, 16, 20, 24).map { h ->
                    SettingIntOption(h, "${h} 小时", "${h}h")
                },
            ),
            route = AppSettingRoute.TAB_MEDICATION,
            impactNoteZh = "会同步影响逾期判定窗口与周日周刊等待补签的兜底时刻。",
        ),
        SettingDescriptor(
            key = Keys.REWARD_ENABLED,
            category = SettingCategory.MEDICATION_REWARD,
            titleZh = "每日打卡奖励图开关",
            titleEn = "Daily Check-in Reward Image",
            summaryZh = "开启后每天按提醒时间预生成一张专属奖励插画，打卡后揭晓。",
            summaryEn = "Generate a daily reward artwork unlocked upon daily check-in.",
            keywords = listOf("奖励图", "打卡奖励", "reward", "每日画作"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.Bool,
            route = AppSettingRoute.TAB_MEDICATION,
            impactNoteZh = "开启后每日会调用生图接口产生少量生图费用。",
        ),
        SettingDescriptor(
            key = Keys.REWARD_CHARACTER_NOTE,
            category = SettingCategory.MEDICATION_REWARD,
            titleZh = "奖励图角色补充描述",
            titleEn = "Reward Character Note",
            summaryZh = "补充描述奖励图主角的外貌特征与氛围（留空则仅靠参考图）。",
            summaryEn = "Optional character description for daily reward image generation.",
            keywords = listOf("奖励角色", "角色描述", "character note"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.Text(maxLength = 300, allowBlank = true, multiline = true),
            route = AppSettingRoute.TAB_MEDICATION,
        ),
        SettingDescriptor(
            key = Keys.REWARD_WATERMARK,
            category = SettingCategory.MEDICATION_REWARD,
            titleZh = "奖励图保留水印",
            titleEn = "Reward Image Watermark",
            summaryZh = "控制每日奖励图生成时是否保留平台水印。",
            summaryEn = "Whether daily reward artworks include AI watermark.",
            keywords = listOf("奖励水印", "reward watermark"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L1_SAFE,
            valueSpec = SettingValueSpec.Bool,
            route = AppSettingRoute.TAB_MEDICATION,
        ),
        SettingDescriptor(
            key = Keys.MEDICATION_DIAG_STATUS,
            category = SettingCategory.MEDICATION_REWARD,
            titleZh = "打卡状态与连续天数诊断",
            titleEn = "Check-in Streak & Status Diagnostics",
            summaryZh = "只读查看今日是否已打卡、连续天数、是否逾期与奖励图开启状态。",
            summaryEn = "Read-only summary of today's check-in, streak, and reward settings.",
            keywords = listOf("打卡状态", "连续天数", "今天打卡了吗", "check-in status"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L0_DIAGNOSTIC,
            valueSpec = SettingValueSpec.ReadOnly,
            route = AppSettingRoute.TAB_MEDICATION,
        ),
        SettingDescriptor(
            key = Keys.REWARD_VISUAL_REFS_AND_PLACE,
            category = SettingCategory.MEDICATION_REWARD,
            titleZh = "奖励图参考图、画风库与天气城市",
            titleEn = "Reward Reference Photos, Styles & Weather City",
            summaryZh = "上传角色参考图、配置多套画风或搜索选择天气预报城市。",
            summaryEn = "Manage character/style reference images and weather city manually.",
            keywords = listOf("参考图", "画风", "天气城市", "weather place", "reward refs"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L3_FORBIDDEN,
            valueSpec = SettingValueSpec.ActionOnly,
            route = AppSettingRoute.TAB_MEDICATION,
            impactNoteZh = "涉及相册图片上传与经纬度城市检索，请前往「每日打卡」页操作。",
        ),

        // ═══════════════════════════════════════════════════════
        //  9. 每周手账周刊 (ZINE)
        // ═══════════════════════════════════════════════════════
        SettingDescriptor(
            key = Keys.ZINE_AUTO_BIND,
            category = SettingCategory.ZINE,
            titleZh = "每周自动装订手账周刊",
            titleEn = "Weekly Zine Auto-Bind",
            summaryZh = "开启后每周末按计划自动整理本周对话、记忆与打卡装订为新一期周刊。",
            summaryEn = "Automatically compile and bind the weekly journal issue.",
            keywords = listOf("周刊", "手账周刊", "自动装订", "zine", "auto bind", "周报"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.Bool,
            route = AppSettingRoute.ZINE_SETTINGS,
            impactNoteZh = "会同步调度或取消系统周刊定时任务。",
        ),
        SettingDescriptor(
            key = Keys.ZINE_WAIT_FOR_MEDICATION,
            category = SettingCategory.ZINE,
            titleZh = "周日打卡后再出刊",
            titleEn = "Wait for Sunday Check-in Before Binding",
            summaryZh = "开启打卡提醒时，周日晚等完成周日打卡再装订，避免漏掉周日满勤印章。",
            summaryEn = "Delay Sunday issue binding until Sunday daily check-in finishes.",
            keywords = listOf("周日打卡", "等打卡", "满勤印章", "wait for check-in"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.Bool,
            route = AppSettingRoute.ZINE_SETTINGS,
            couplingNotesZh = "仅在每日打卡提醒开启时生效。",
        ),
        SettingDescriptor(
            key = Keys.ZINE_DELIVERY_TIME,
            category = SettingCategory.ZINE,
            titleZh = "周刊出刊 / 兜底时刻",
            titleEn = "Weekly Zine Delivery Time",
            summaryZh = "设置周刊定时装订时刻：周日 21:00、周日 23:00 或周一 08:00。",
            summaryEn = "Choose Sunday 21:00, Sunday 23:00, or Monday 08:00.",
            keywords = listOf("出刊时间", "周刊时间", "delivery time", "周日", "周一"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.EnumChoice(
                listOf(
                    SettingOption("21:00", "周日晚 21:00", "Sun 21:00"),
                    SettingOption("23:00", "周日晚 23:00", "Sun 23:00"),
                    SettingOption("mon_08:00", "周一早 08:00", "Mon 08:00"),
                ),
            ),
            route = AppSettingRoute.ZINE_SETTINGS,
            impactNoteZh = "会立即按新时刻重排下一次周刊闹钟。",
        ),
        SettingDescriptor(
            key = Keys.ZINE_ALLOW_BACKGROUND_CLOUD,
            category = SettingCategory.ZINE,
            titleZh = "周刊允许后台云端生成",
            titleEn = "Allow Background Cloud Zine Generation",
            summaryZh = "允许定时装订在后台调用云端对话模型与生图模型撰写周刊。",
            summaryEn = "Allow scheduled background zine builds to call cloud LLM and image APIs.",
            keywords = listOf("后台云端", "周刊云端", "allow background cloud"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.Bool,
            route = AppSettingRoute.ZINE_SETTINGS,
            impactNoteZh = "开启后定时出刊会在后台消耗云端模型与生图额度。",
        ),
        SettingDescriptor(
            key = Keys.ZINE_AUTO_COVER,
            category = SettingCategory.ZINE,
            titleZh = "自动生成周刊封面图",
            titleEn = "Auto-Generate Zine Cover",
            summaryZh = "装订周刊时自动绘制封面，绘图参考图取自打卡奖励或角色工坊。",
            summaryEn = "Automatically draw weekly covers with references from Check-in Rewards or Character Studio.",
            keywords = listOf("周刊封面", "自动封面", "auto cover"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.Bool,
            route = AppSettingRoute.ZINE_SETTINGS,
            impactNoteZh = "绘图参考图会发给生图服务，绘制插画和杂志封面可能分别收费。",
        ),
        SettingDescriptor(
            key = Keys.ZINE_COVER_MODEL,
            category = SettingCategory.ZINE,
            titleZh = "月份栏杂志封面",
            titleEn = "Monthly shelf magazine covers",
            summaryZh = "在周刊设置中选择生图模型。启用的绘图服务会收到原封面插画、排版参考图、期号、日期、标题、题记、话题名和心情标签。应用会过滤打卡相关词和明显的敏感标识，不发送打卡实拍、邮戳地点或话题原话。杂志封面按量另计费，自动装订时需开启「允许后台使用云端模型」。",
            summaryEn = "Choose an image model in the journal settings. The enabled drawing service receives the original illustration, layout reference, issue number, dates, title, epigraph, topic names and mood tags. The app filters check-in terms and obvious sensitive identifiers, and excludes check-in photos, the postmark location and direct topic quotes. Magazine covers are billed separately per use. Scheduled draws require “Allow cloud services for scheduled issues”.",
            keywords = listOf("周刊封面", "豆包", "Seedream", "猫猫站", "Monetwl", "封面模型", "zine cover"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L3_FORBIDDEN,
            valueSpec = SettingValueSpec.ActionOnly,
            route = AppSettingRoute.ZINE_SETTINGS,
        ),
        SettingDescriptor(
            key = Keys.ZINE_PRIVACY_DEFAULT,
            category = SettingCategory.ZINE,
            titleZh = "周刊导出默认隐私模式",
            titleEn = "Zine Default Privacy Mode",
            summaryZh = "导出分享长图时默认隐藏或脱敏隐私细节。",
            summaryEn = "Default to privacy mode when exporting weekly zine posters.",
            keywords = listOf("周刊隐私", "导出脱敏", "privacy default", "海报隐私"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L1_SAFE,
            valueSpec = SettingValueSpec.Bool,
            route = AppSettingRoute.ZINE_SETTINGS,
        ),
        SettingDescriptor(
            key = Keys.ZINE_STAMP_MODE,
            category = SettingCategory.ZINE,
            titleZh = "周刊印章排布模式",
            titleEn = "Zine Stamp Mode",
            summaryZh = "选择当季主题印章（SEASON）或混搭印章（MIX）。",
            summaryEn = "Choose seasonal (SEASON) or mixed (MIX) stamp layout.",
            keywords = listOf("印章模式", "季节印章", "stamp mode"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L1_SAFE,
            valueSpec = SettingValueSpec.EnumChoice(
                listOf(
                    SettingOption("SEASON", "当季主题", "Seasonal"),
                    SettingOption("MIX", "四季混搭", "Mixed"),
                ),
            ),
            route = AppSettingRoute.ZINE_SETTINGS,
        ),
        SettingDescriptor(
            key = Keys.ZINE_STAMP_TONE,
            category = SettingCategory.ZINE,
            titleZh = "周刊印章色调",
            titleEn = "Zine Stamp Tone",
            summaryZh = "选择印章墨色风格：自动（AUTO）、复古（VINTAGE）或明快（BRIGHT）。",
            summaryEn = "Stamp color tone: AUTO, VINTAGE, or BRIGHT.",
            keywords = listOf("印章色调", "复古", "明快", "stamp tone"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L1_SAFE,
            valueSpec = SettingValueSpec.EnumChoice(
                listOf(
                    SettingOption("AUTO", "自动跟随主题", "Auto"),
                    SettingOption("VINTAGE", "复古墨色", "Vintage"),
                    SettingOption("BRIGHT", "明快彩墨", "Bright"),
                ),
            ),
            route = AppSettingRoute.ZINE_SETTINGS,
        ),
        SettingDescriptor(
            key = Keys.ZINE_SEASON_OVERRIDE,
            category = SettingCategory.ZINE,
            titleZh = "周刊季节动物印章固定",
            titleEn = "Zine Season Animal Override",
            summaryZh = "固定全部期刊使用某一种季节动物印章，或设为 AUTO 跟随当月季节。",
            summaryEn = "Override seasonal animal stamp (AUTO, dog, tiger, bear, wolf).",
            keywords = listOf("季节印章", "动物印章", "小狗", "老虎", "小熊", "小狼", "season override"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L1_SAFE,
            valueSpec = SettingValueSpec.EnumChoice(
                listOf(
                    SettingOption("AUTO", "跟随每期季节", "Follow Season"),
                    SettingOption("dog", "春季小狗", "Spring Dog"),
                    SettingOption("tiger", "夏季老虎", "Summer Tiger"),
                    SettingOption("bear", "秋季小熊", "Autumn Bear"),
                    SettingOption("wolf", "冬季小狼", "Winter Wolf"),
                ),
            ),
            route = AppSettingRoute.ZINE_SETTINGS,
        ),
        SettingDescriptor(
            key = Keys.ZINE_MODEL_ID,
            category = SettingCategory.ZINE,
            titleZh = "周刊撰写指定模型",
            titleEn = "Zine Writer Model",
            summaryZh = "指定撰写周刊正文所用的模型 ID（填 AUTO 或留空表示跟随辅助模型）。",
            summaryEn = "Optional model ID for zine writing (AUTO or blank uses the helper model).",
            keywords = listOf("周刊模型", "zine model"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.DynamicChoice("AUTO（跟随辅助模型）或模型 ID"),
            route = AppSettingRoute.ZINE_SETTINGS,
        ),
        SettingDescriptor(
            key = Keys.ZINE_DIAG_STATUS,
            category = SettingCategory.ZINE,
            titleZh = "每周手账周刊状态诊断",
            titleEn = "Weekly Zine Diagnostics",
            summaryZh = "只读查看已装订期刊数、最新一期及自动装订计划状态。",
            summaryEn = "Read-only summary of bound zine issues and auto-bind schedule.",
            keywords = listOf("周刊状态", "几期周刊", "zine status"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L0_DIAGNOSTIC,
            valueSpec = SettingValueSpec.ReadOnly,
            route = AppSettingRoute.ZINE_SETTINGS,
        ),
        SettingDescriptor(
            key = Keys.ZINE_CUSTOM_PAW_AND_DELETE,
            category = SettingCategory.ZINE,
            titleZh = "自定义满勤爪印与删除期刊",
            titleEn = "Custom Zine Paw Stamp & Delete Issues",
            summaryZh = "设置满勤爪印、四季印章与徽章提示词，或手动删除指定周刊。",
            summaryEn = "Edit paw stamps, seasonal stamps and badge prompts or delete past issues manually.",
            keywords = listOf("爪印", "自定义印章", "四季印章", "徽章提示词", "删除周刊", "custom paw"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L3_FORBIDDEN,
            valueSpec = SettingValueSpec.ActionOnly,
            route = AppSettingRoute.ZINE_SETTINGS,
            impactNoteZh = "涉及相册图片导入与删除历史周刊，请前往「每周手账周刊设置」页手动操作。",
        ),

        // ═══════════════════════════════════════════════════════
        //  10. 余额、通知与数据管理 (BALANCE_DATA)
        // ═══════════════════════════════════════════════════════
        SettingDescriptor(
            key = Keys.BALANCE_DEEPSEEK_CURRENCY,
            category = SettingCategory.BALANCE_DATA,
            titleZh = "DeepSeek 余额展示币种",
            titleEn = "DeepSeek Balance Display Currency",
            summaryZh = "选择余额页展示人民币（CNY）、美元（USD）或跟随界面语言（AUTO）。",
            summaryEn = "Choose AUTO, CNY, or USD when showing DeepSeek balance.",
            keywords = listOf("币种", "人民币", "美元", "deepseek余额", "currency"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L1_SAFE,
            valueSpec = SettingValueSpec.EnumChoice(
                listOf(
                    SettingOption("AUTO", "跟随界面语言", "Auto"),
                    SettingOption("CNY", "人民币（CNY）", "CNY"),
                    SettingOption("USD", "美元（USD）", "USD"),
                ),
            ),
            route = AppSettingRoute.BALANCE,
        ),
        SettingDescriptor(
            key = Keys.BALANCE_AUTO_REFRESH,
            category = SettingCategory.BALANCE_DATA,
            titleZh = "余额前台自动刷新",
            titleEn = "Auto-Refresh Balance",
            summaryZh = "应用在前台时每 5 分钟自动查询一次Monetwl（猫猫站）与 DeepSeek 余额。",
            summaryEn = "Automatically poll balance every 5 minutes while app is in foreground.",
            keywords = listOf("自动刷新余额", "余额轮询", "auto refresh balance"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L1_SAFE,
            valueSpec = SettingValueSpec.Bool,
            route = AppSettingRoute.BALANCE,
        ),
        SettingDescriptor(
            key = Keys.SYSTEM_LIVE_UPDATES,
            category = SettingCategory.BALANCE_DATA,
            titleZh = "实时活动（超级岛）与后台流式保活",
            titleEn = "Live Updates & Background Streaming Keep-Alive",
            summaryZh = "开启 Android 16 实时活动胶囊及切后台时保持长流式回复/生图不断连。",
            summaryEn = "Enable Android 16 Live Updates and foreground service keep-alive for streaming/image tasks.",
            keywords = listOf("超级岛", "实时活动", "live updates", "后台保活", "切后台断流", "前台服务"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.Bool,
            route = AppSettingRoute.SETTINGS_ROOT,
            couplingNotesZh = "需授予通知权限（Android 16 超级岛还需实时更新提升权限）。",
            impactNoteZh = "任务进行期间会展示常驻进度通知并保持前台服务活跃。",
        ),
        SettingDescriptor(
            key = Keys.SYSTEM_BACKGROUND_VOICE_CALL,
            category = SettingCategory.BALANCE_DATA,
            titleZh = "熄屏 / 切后台保持实时语音通话",
            titleEn = "Keep Voice Call Alive in Background",
            summaryZh = "允许实时语音通话在熄屏或切应用时继续保持全双工连接。",
            summaryEn = "Keep realtime voice call connected when screen is off or app is backgrounded.",
            keywords = listOf("后台通话", "熄屏通话", "语音保活", "background voice call"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L2_IMPACT,
            valueSpec = SettingValueSpec.Bool,
            route = AppSettingRoute.SETTINGS_ROOT,
            impactNoteZh = "通话期间会使用麦克风前台服务与限时唤醒锁。",
        ),
        SettingDescriptor(
            key = Keys.BALANCE_DIAG_STATUS,
            category = SettingCategory.BALANCE_DATA,
            titleZh = "余额、消费账本与版本权限诊断",
            titleEn = "Balance, Ledger, Version & Permissions Diagnostics",
            summaryZh = "查看账户余额、近期 Token 和生图消耗、应用版本和通知权限。可在余额页手动关联共用余额的 DeepSeek 账号。",
            summaryEn = "Read-only summary of balances, recent usage ledger, app version, and permissions.",
            keywords = listOf("余额", "账本", "花了多少", "版本", "权限状态", "token统计", "balance", "version"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L0_DIAGNOSTIC,
            valueSpec = SettingValueSpec.ReadOnly,
            route = AppSettingRoute.BALANCE,
        ),
        SettingDescriptor(
            key = Keys.BALANCE_MONETWL_TOKEN,
            category = SettingCategory.BALANCE_DATA,
            titleZh = "Monetwl（猫猫站）余额查询令牌管理",
            titleEn = "Monetwl Balance Query Token",
            summaryZh = "添加、替换或移除Monetwl（猫猫站） mqb_ 查询令牌（受 Keystore 加密保护）。",
            summaryEn = "Add, replace, or remove Monetwl balance token manually.",
            keywords = listOf("余额token", "查询令牌", "mqb_", "猫猫站余额"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L3_FORBIDDEN,
            valueSpec = SettingValueSpec.ActionOnly,
            route = AppSettingRoute.BALANCE,
            impactNoteZh = "高危安全项：查询令牌仅允许在余额页手动填写或移除。",
        ),
        SettingDescriptor(
            key = Keys.SYSTEM_PERMISSIONS,
            category = SettingCategory.BALANCE_DATA,
            titleZh = "系统通知 / 超级岛 / 局域网权限",
            titleEn = "System Notification, Live Updates & LAN Permissions",
            summaryZh = "申请或前往系统设置授予通知、精确闹钟、实时更新与局域网权限。",
            summaryEn = "Grant notification, alarm, live updates, or local network permissions in Android settings.",
            keywords = listOf("权限", "通知权限", "超级岛权限", "局域网权限", "permission"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L3_FORBIDDEN,
            valueSpec = SettingValueSpec.ActionOnly,
            route = AppSettingRoute.SETTINGS_ROOT,
            impactNoteZh = "系统权限必须由用户手动在系统授权弹窗中授予。",
        ),
        SettingDescriptor(
            key = Keys.DATA_BACKUP_EXPORT_IMPORT,
            category = SettingCategory.BALANCE_DATA,
            titleZh = "数据导出 / ZIP 归档 / 导入备份",
            titleEn = "Export JSON / ZIP Archive / Import Backup",
            summaryZh = "导出 JSON 或含 Markdown/照片的完整 ZIP 归档，或导入历史备份。",
            summaryEn = "Export or import backups via Android system file picker.",
            keywords = listOf("导出", "导入", "备份", "迁移", "归档", "zip", "backup", "export", "import"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L3_FORBIDDEN,
            valueSpec = SettingValueSpec.ActionOnly,
            route = AppSettingRoute.DATA,
            impactNoteZh = "涉及完整聊天数据读写与文件选择器，仅允许用户前往「数据备份与管理」页手动执行。",
        ),
        SettingDescriptor(
            key = Keys.DATA_DELETE_ALL,
            category = SettingCategory.BALANCE_DATA,
            titleZh = "清空所有历史对话",
            titleEn = "Delete All Conversations",
            summaryZh = "不可逆清空本地全部历史会话与消息（严禁模型触发）。",
            summaryEn = "Permanently delete all local conversations (manual only).",
            keywords = listOf("清空", "删除所有", "清库", "重置", "delete all", "wipe"),
            scope = SettingScope.GLOBAL,
            riskLevel = SettingRiskLevel.L3_FORBIDDEN,
            valueSpec = SettingValueSpec.ActionOnly,
            route = AppSettingRoute.DATA,
            impactNoteZh = "高危不可逆操作：永不允许模型执行，请前往「数据备份与管理」手动二次确认。",
        ),
    )

    private val byKeyMap: Map<String, SettingDescriptor> = all.associateBy { it.key }
    private val byCategoryMap: Map<SettingCategory, List<SettingDescriptor>> = all.groupBy { it.category }

    /**
     * 核心持久化数据类字段到设置目录 Key 的显式映射表（格式：`SimpleClassName.fieldName -> catalogKey`）。
     * 供 `SettingsCatalogCoverageTest` 在 JVM 单测期做全量反射覆盖门禁，杜绝新增字段遗忘同步给设置助手。
     */
    val fieldBindings: Map<String, String> = mapOf(
        // StoredSettings
        "StoredSettings.providerId" to Keys.API_BASE_URL,
        "StoredSettings.baseUrl" to Keys.API_BASE_URL,
        "StoredSettings.modelId" to Keys.API_MODEL,
        "StoredSettings.apiKey" to Keys.API_API_KEYS,
        "StoredSettings.providerProfiles" to Keys.API_PROFILE_LIFECYCLE,
        "StoredSettings.auxiliaryProfileId" to Keys.API_AUXILIARY_MODEL,
        "StoredSettings.auxiliaryModelId" to Keys.API_AUXILIARY_MODEL,
        "StoredSettings.activeProfileId" to Keys.API_ACTIVE_PROFILE,
        "StoredSettings.reasoningLevelId" to Keys.CHAT_REASONING_LEVEL,
        "StoredSettings.temperature" to Keys.CHAT_TEMPERATURE,
        "StoredSettings.topP" to Keys.CHAT_TOP_P,
        "StoredSettings.maxTokens" to Keys.CHAT_MAX_TOKENS,
        "StoredSettings.coldStartAnimation" to Keys.APPEARANCE_COLD_START_ANIMATION,
        "StoredSettings.splashBirthday" to Keys.APPEARANCE_BIRTHDAY,
        "StoredSettings.themeModeId" to Keys.APPEARANCE_THEME_MODE,
        "StoredSettings.accentColorId" to Keys.APPEARANCE_ACCENT_COLOR,
        "StoredSettings.fontScale" to Keys.APPEARANCE_FONT_SCALE,
        "StoredSettings.followSystemFont" to Keys.APPEARANCE_FOLLOW_SYSTEM_FONT,
        "StoredSettings.autoCollapseThinking" to Keys.CHAT_AUTO_COLLAPSE_THINKING,
        "StoredSettings.conversationSummaries" to Keys.CHAT_CONVERSATION_SUMMARIES,
        "StoredSettings.recentDirectory" to Keys.CHAT_RECENT_DIRECTORY,
        "StoredSettings.contextCapTokens" to Keys.CHAT_CONTEXT_CAP,
        "StoredSettings.autoCompact" to Keys.CHAT_AUTO_COMPACT,
        "StoredSettings.compactModelProfileId" to Keys.CHAT_COMPACT_MODEL,
        "StoredSettings.compactModelId" to Keys.CHAT_COMPACT_MODEL,
        "StoredSettings.compactionModeId" to Keys.CHAT_COMPACTION_MODE,
        "StoredSettings.languageId" to Keys.APPEARANCE_LANGUAGE,
        "StoredSettings.deepSeekCurrencyId" to Keys.BALANCE_DEEPSEEK_CURRENCY,
        "StoredSettings.apiStyleId" to Keys.API_STYLE,
        "StoredSettings.webSearch" to Keys.CHAT_WEB_SEARCH,
        "StoredSettings.locationRegion" to Keys.CHAT_LOCATION_REGION,
        "StoredSettings.ttsVoiceName" to Keys.VOICE_SYSTEM_TTS_RESET,
        "StoredSettings.ttsVoiceLabel" to Keys.VOICE_SYSTEM_TTS_RESET,
        "StoredSettings.defaultPreferences" to Keys.PROMPT_DEFAULT_PREFERENCES,
        "StoredSettings.assistantName" to Keys.APPEARANCE_ASSISTANT_NAME,
        "StoredSettings.assistantAvatarVersion" to Keys.APPEARANCE_ASSISTANT_AVATAR,
        "StoredSettings.globalSystemPrompt" to Keys.PROMPT_GLOBAL_SYSTEM,
        "StoredSettings.assistantStickersEnabled" to Keys.APPEARANCE_ASSISTANT_STICKERS_ENABLED,
        "StoredSettings.liveUpdatesEnabled" to Keys.SYSTEM_LIVE_UPDATES,
        "StoredSettings.backgroundVoiceCallEnabled" to Keys.SYSTEM_BACKGROUND_VOICE_CALL,

        // ProviderProfile
        "ProviderProfile.deepSeekBalanceGroup" to Keys.BALANCE_DIAG_STATUS,
        "ProviderProfile.id" to Keys.API_PROFILE_LIFECYCLE,
        "ProviderProfile.name" to Keys.API_PROFILE_LIFECYCLE,
        "ProviderProfile.providerId" to Keys.API_BASE_URL,
        "ProviderProfile.baseUrl" to Keys.API_BASE_URL,
        "ProviderProfile.modelId" to Keys.API_MODEL,
        "ProviderProfile.apiKey" to Keys.API_API_KEYS,
        "ProviderProfile.apiKeys" to Keys.API_API_KEYS,
        "ProviderProfile.keyStrategy" to Keys.API_KEY_STRATEGY,
        "ProviderProfile.apiStyleId" to Keys.API_STYLE,
        "ProviderProfile.thinkingOverrides" to Keys.API_MODEL_THINKING_OVERRIDE,
        "ProviderProfile.offThinkingAsLow" to Keys.API_OFF_THINKING_AS_LOW,
        "ProviderProfile.contextWindowOverrides" to Keys.API_MODEL_CONTEXT_WINDOW_OVERRIDE,
        "ProviderProfile.maxOutputOverrides" to Keys.API_MODEL_MAX_OUTPUT_OVERRIDE,
        "ProviderProfile.modelVisibilityMode" to Keys.API_MODEL_CURATION,
        "ProviderProfile.hiddenModelIds" to Keys.API_MODEL_CURATION,
        "ProviderProfile.visibleModelIds" to Keys.API_MODEL_CURATION,
        "ProviderProfile.customModelIds" to Keys.API_MODEL_CURATION,
        "ProviderProfile.pinnedModelIds" to Keys.API_MODEL_CURATION,
        "ProviderProfile.showInModelPicker" to Keys.API_SHOW_IN_MODEL_PICKER,

        // MediaConfig
        "MediaConfig.imageBaseUrl" to Keys.MEDIA_CREDENTIALS_AND_URLS,
        "MediaConfig.imageApiKey" to Keys.MEDIA_CREDENTIALS_AND_URLS,
        "MediaConfig.imageApiKey2" to Keys.MEDIA_CREDENTIALS_AND_URLS,
        "MediaConfig.imageActiveKeySlot" to Keys.MEDIA_IMAGE_ACTIVE_KEY_SLOT,
        "MediaConfig.imageModel" to Keys.MEDIA_IMAGE_MODEL,
        "MediaConfig.seedreamMagazineCover" to Keys.ZINE_COVER_MODEL,
        "MediaConfig.monetwlCover" to Keys.ZINE_COVER_MODEL,
        "MediaConfig.asrBaseUrl" to Keys.MEDIA_CREDENTIALS_AND_URLS,
        "MediaConfig.asrApiKey" to Keys.MEDIA_CREDENTIALS_AND_URLS,
        "MediaConfig.asrModel" to Keys.MEDIA_ASR_MODEL,
        "MediaConfig.visionBaseUrl" to Keys.MEDIA_CREDENTIALS_AND_URLS,
        "MediaConfig.visionApiKey" to Keys.MEDIA_CREDENTIALS_AND_URLS,
        "MediaConfig.visionModel" to Keys.MEDIA_VISION_MODEL,
        "MediaConfig.embeddingEnabled" to Keys.EMBEDDING_ENABLED,
        "MediaConfig.embeddingBaseUrl" to Keys.MEDIA_CREDENTIALS_AND_URLS,
        "MediaConfig.embeddingApiKey" to Keys.MEDIA_CREDENTIALS_AND_URLS,
        "MediaConfig.embeddingModel" to Keys.EMBEDDING_MODEL,
        "MediaConfig.embeddingDimensions" to Keys.EMBEDDING_DIMENSIONS,
        "MediaConfig.speechApiKey" to Keys.MEDIA_CREDENTIALS_AND_URLS,
        "MediaConfig.speakerId" to Keys.MEDIA_TTS_SPEAKER_ID,
        "MediaConfig.ttsModel" to Keys.MEDIA_TTS_MODEL,
        "MediaConfig.speechRate" to Keys.MEDIA_TTS_SPEECH_RATE,
        "MediaConfig.ttsLoudnessRate" to Keys.MEDIA_TTS_LOUDNESS_RATE,
        "MediaConfig.ttsToneMode" to Keys.MEDIA_TTS_TONE_MODE,
        "MediaConfig.ttsFilterStageDirections" to Keys.MEDIA_TTS_FILTER_STAGE_DIRECTIONS,
        "MediaConfig.ttsSilentCondense" to Keys.MEDIA_TTS_SILENT_CONDENSE,
        "MediaConfig.chatBaseUrl" to Keys.MEDIA_CREDENTIALS_AND_URLS,
        "MediaConfig.chatApiKey" to Keys.MEDIA_CREDENTIALS_AND_URLS,
        "MediaConfig.chatModel" to Keys.API_MODEL,
        "MediaConfig.searchApiKey" to Keys.MEDIA_CREDENTIALS_AND_URLS,
        "MediaConfig.searchProvider" to Keys.MEDIA_SEARCH_PROVIDER,
        "MediaConfig.searchApiKeys" to Keys.MEDIA_CREDENTIALS_AND_URLS,
        "MediaConfig.otherSearchApiKeys" to Keys.MEDIA_CREDENTIALS_AND_URLS,
        "MediaConfig.chatApiKeys" to Keys.MEDIA_CREDENTIALS_AND_URLS,

        // MemoryState
        "MemoryState.autoExtractSuggestions" to Keys.MEMORY_AUTO_EXTRACT_SUGGESTIONS,
        "MemoryState.enabled" to Keys.MEMORY_ENABLED,
        "MemoryState.entries" to Keys.MEMORY_DIAG_STATUS,
        "MemoryState.writeMode" to Keys.MEMORY_WRITE_MODE,
        "MemoryState.remindersEnabled" to Keys.MEMORY_REMINDERS_ENABLED,
        "MemoryState.backgroundReminderCloud" to Keys.MEMORY_BACKGROUND_REMINDER_CLOUD,
        "MemoryState.pausedConversationIds" to Keys.MEMORY_CONVERSATION_PAUSED,

        // NetworkPreferences
        "NetworkPreferences.search" to Keys.NETWORK_ROUTE_SEARCH,
        "NetworkPreferences.chat" to Keys.NETWORK_ROUTE_CHAT,
        "NetworkPreferences.vision" to Keys.NETWORK_ROUTE_VISION,
        "NetworkPreferences.embedding" to Keys.NETWORK_ROUTE_EMBEDDING,
        "NetworkPreferences.image" to Keys.NETWORK_ROUTE_IMAGE,
        "NetworkPreferences.asr" to Keys.NETWORK_ROUTE_ASR,
        "NetworkPreferences.tts" to Keys.NETWORK_ROUTE_TTS,

        // MedicationState
        "MedicationState.projectName" to Keys.DAILY_GOAL,
        "MedicationState.enabled" to Keys.MEDICATION_ENABLED,
        "MedicationState.reminderTime" to Keys.MEDICATION_REMINDER_TIME,
        "MedicationState.gate" to Keys.MEDICATION_GATE,
        "MedicationState.graceHours" to Keys.MEDICATION_GRACE_HOURS,

        // RewardSettings
        "RewardSettings.enabled" to Keys.REWARD_ENABLED,
        "RewardSettings.characterRefs" to Keys.REWARD_VISUAL_REFS_AND_PLACE,
        "RewardSettings.characterNote" to Keys.REWARD_CHARACTER_NOTE,
        "RewardSettings.styles" to Keys.REWARD_VISUAL_REFS_AND_PLACE,
        "RewardSettings.watermark" to Keys.REWARD_WATERMARK,
        "RewardSettings.place" to Keys.REWARD_VISUAL_REFS_AND_PLACE,

        // ZineSettings
        "ZineSettings.autoBind" to Keys.ZINE_AUTO_BIND,
        "ZineSettings.waitForMedication" to Keys.ZINE_WAIT_FOR_MEDICATION,
        "ZineSettings.deliveryTime" to Keys.ZINE_DELIVERY_TIME,
        "ZineSettings.autoCover" to Keys.ZINE_AUTO_COVER,
        "ZineSettings.privacyDefault" to Keys.ZINE_PRIVACY_DEFAULT,
        "ZineSettings.stampMode" to Keys.ZINE_STAMP_MODE,
        "ZineSettings.stampTone" to Keys.ZINE_STAMP_TONE,
        "ZineSettings.seasonOverride" to Keys.ZINE_SEASON_OVERRIDE,
        "ZineSettings.customPawFile" to Keys.ZINE_CUSTOM_PAW_AND_DELETE,
        "ZineSettings.customSeasonStamps" to Keys.ZINE_CUSTOM_PAW_AND_DELETE,
        "ZineSettings.customBadgePrompt" to Keys.ZINE_CUSTOM_PAW_AND_DELETE,
        "ZineSettings.modelId" to Keys.ZINE_MODEL_ID,
        "ZineSettings.allowBackgroundCloud" to Keys.ZINE_ALLOW_BACKGROUND_CLOUD,

        // OfflineAsrPrefs
        "OfflineAsrPrefs.enabled" to Keys.VOICE_OFFLINE_ASR_ENABLED,
        "OfflineAsrPrefs.holdToSpeak" to Keys.VOICE_OFFLINE_ASR_HOLD,
        "OfflineAsrPrefs.includeEmotionHint" to Keys.VOICE_OFFLINE_ASR_EMOTION_HINT,
    )

    /** 显式豁免的内部技术/运行时/流水记录字段（不暴露为面向用户的设置项）。 */
    val excludedInternalFields: Map<String, String> = mapOf(
        "StoredSettings.tokenCalibrations" to "服务端 usage 自动学习的本地分词校准系数，非用户手调配置",
        "StoredSettings.defaultModeId" to "扮演模式 UI 暂隐，当前保留兼容默认值",
        "StoredSettings.recentStickerIds" to "最近使用贴纸的 LRU 交互缓存",
        "ProviderProfile.modelIds" to "从服务端 /models 拉取的模型列表缓存",
        "ProviderProfile.fetchedContextWindows" to "从服务端 /models 拉取的模型上下文窗口缓存",
        "ProviderProfile.fetchedMaxOutputs" to "从服务端 /models 拉取的模型最大输出缓存",
        "MemoryState.chatSuggestionQueue" to "按会话保存的待审核记忆内容，由记忆库逐条接受或忽略，不是配置项",
        "MemoryState.voiceSuggestionQueue" to "语音通话产生的待审核记忆快照，由记忆库负责审核并清理",
        "MemoryState.archivedGoals" to "用户归档的目标记录，由记忆库恢复或删除，设置提案无权改写",
        "MemoryState.lastError" to "内部错误提示态",
        "MemoryState.undoOperations" to "工具写入撤销收据索引",
        "MemoryState.consolidationUndoEntries" to "记忆整理批量撤销快照",
        "MemoryState.consolidationUndoHistory" to "记忆库近三次可撤回操作历史快照（内部运行时状态）",
        "MemoryState.globalTurnCounter" to "分层记忆活跃度衰减与主动冷迁的单调回合计数（内部运行时状态）",
        "MedicationState.privacyEnabled" to "仅通过本机手势切换，不由设置助手读取或修改",
        "MedicationState.records" to "每日打卡流水数据（非配置项）",
    )

    fun descriptor(key: String): SettingDescriptor? = byKeyMap[key.trim()]

    fun byCategory(category: SettingCategory): List<SettingDescriptor> =
        byCategoryMap[category].orEmpty()

    fun writableDescriptors(): List<SettingDescriptor> =
        all.filter { it.isWritable }

    /**
     * 供模型首轮渐进披露的紧凑目录索引（低 Token 占空，约 600–850 tokens）。
     * 列出 10 大分类及各分类下的 setting keys（带可写/只读/禁写短标记），详情按需用工具查询。
     */
    fun compactCategoryIndexText(): String = buildString {
        appendLine("Fu chat 设置目录索引（共 ${all.size} 项；标记：[L0只读] [L1可逆] [L2影响/费用] [L3禁写仅跳转]）：")
        for (cat in SettingCategory.entries) {
            val items = byCategory(cat)
            append("- ${cat.id} (${cat.titleZh}): ")
            appendLine(
                items.joinToString(", ") { d ->
                    val tag = when (d.riskLevel) {
                        SettingRiskLevel.L0_DIAGNOSTIC -> "L0"
                        SettingRiskLevel.L1_SAFE -> "L1"
                        SettingRiskLevel.L2_IMPACT -> "L2"
                        SettingRiskLevel.L3_FORBIDDEN -> "L3"
                    }
                    "${d.key}[$tag]"
                },
            )
        }
    }.trimEnd()

    /** 将单个描述符序列化为给模型阅读的结构化 JSON（供按需展开）。 */
    fun descriptorDetailJson(descriptor: SettingDescriptor): JsonObject = buildJsonObject {
        put("key", descriptor.key)
        put("category", descriptor.category.id)
        put("title", descriptor.titleZh)
        put("title_en", descriptor.titleEn)
        put("summary", descriptor.summaryZh)
        put("scope", descriptor.scope.name)
        put("supports_conversation_override", descriptor.supportsConversationOverride)
        put("risk_level", descriptor.riskLevel.name)
        put("writable", descriptor.isWritable)
        put("route", descriptor.route.wireName)
        put("route_label", descriptor.route.labelZh)
        if (descriptor.couplingNotesZh.isNotBlank()) put("coupling_notes", descriptor.couplingNotesZh)
        if (descriptor.impactNoteZh.isNotBlank()) put("impact_note", descriptor.impactNoteZh)
        if (descriptor.isConnectivityCritical) put("connectivity_critical", true)
        put("value_spec", valueSpecJson(descriptor.valueSpec))
    }

    private fun valueSpecJson(spec: SettingValueSpec): JsonObject = buildJsonObject {
        when (spec) {
            SettingValueSpec.Bool -> put("type", "boolean")
            is SettingValueSpec.EnumChoice -> {
                put("type", "enum")
                put(
                    "options",
                    buildJsonArray {
                        spec.options.forEach { opt ->
                            add(
                                buildJsonObject {
                                    put("value", opt.value)
                                    put("label", opt.labelZh)
                                },
                            )
                        }
                    },
                )
            }
            is SettingValueSpec.IntRange -> {
                put("type", "int_range")
                put("min", spec.min)
                put("max", spec.max)
                put("step", spec.step)
                if (spec.unit.isNotBlank()) put("unit", spec.unit)
            }
            is SettingValueSpec.FloatRange -> {
                put("type", "float_range")
                put("min", spec.min)
                put("max", spec.max)
                put("step", spec.step)
            }
            is SettingValueSpec.IntSteps -> {
                put("type", "int_steps")
                put(
                    "options",
                    buildJsonArray {
                        spec.values.forEach { opt ->
                            add(
                                buildJsonObject {
                                    put("value", opt.value)
                                    put("label", opt.labelZh)
                                },
                            )
                        }
                    },
                )
            }
            is SettingValueSpec.Text -> {
                put("type", "text")
                put("max_length", spec.maxLength)
                put("allow_blank", spec.allowBlank)
                put("multiline", spec.multiline)
            }
            is SettingValueSpec.DynamicChoice -> {
                put("type", "dynamic_choice")
                put("hint", spec.sourceHint)
            }
            SettingValueSpec.ReadOnly -> put("type", "read_only")
            SettingValueSpec.ActionOnly -> put("type", "action_only_forbidden")
        }
    }
}
