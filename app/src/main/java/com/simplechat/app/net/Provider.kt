package com.simplechat.app.net

import androidx.annotation.StringRes
import com.simplechat.app.R
import com.simplechat.app.data.Res
import com.simplechat.app.net.anthropic.isNativeClaudeEndpoint
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * 服务商。三选一，见设计文档 §5.2。
 *
 * 统一走 OpenAI 兼容 `/chat/completions`，只做这一个适配器。
 */
enum class ProviderKind(
    @StringRes private val nameRes: Int,
    val defaultBaseUrl: String,
    val defaultModel: String,
    /** 模型列表接口是否需要鉴权。OpenCode Go 的 `/models` 实测无需鉴权。 */
    val modelListNeedsAuth: Boolean = true,
) {
    DEEPSEEK(
        nameRes = R.string.provider_name_deepseek,
        defaultBaseUrl = "https://api.deepseek.com",
        defaultModel = "deepseek-flash",
    ),
    OPENCODE_GO(
        nameRes = R.string.provider_name_opencode,
        defaultBaseUrl = "https://opencode.ai/zen/go/v1",
        defaultModel = "deepseek-v4-flash",
        modelListNeedsAuth = false,
    ),
    CUSTOM(
        nameRes = R.string.provider_name_custom,
        defaultBaseUrl = "",
        defaultModel = "",
    ),
    ;

    /** 显示名，随界面语言取（`provider_name_*`）。 */
    val displayName: String get() = Res.get(nameRes)
}

/**
 * 分词器家族（按模型 ID 归类），用于客户端轻量 token 估算。
 *
 * 不同模型对 CJK 字符的压缩率差异极大（DeepSeek/Qwen 约 0.75 tok/字，Claude 约 1.6 tok/字），
 * 按家族选初始权重再结合服务端 `usage` 校准，可把冷启动误差压到 ±15% 以内。
 */
enum class TokenizerFamily(
    val cjkTokensPerChar: Double,
    val latinTokensPerChar: Double,
) {
    DEEPSEEK(0.75, 0.25),
    GEMINI(1.0, 0.25),
    OPENAI(1.45, 0.25),
    CLAUDE(1.6, 0.26),
    DEFAULT(1.35, 0.25),
    ;

    companion object {
        private val OPENAI_O_SERIES_REGEX = Regex("""(?:^|[/\-_.])o[134](?:$|[\-_.])""")

        fun forModel(modelId: String): TokenizerFamily {
            val id = modelId.trim().lowercase()
            return when {
                "claude" in id -> CLAUDE
                "gpt-" in id ||
                    "gpt4" in id ||
                    "gpt5" in id ||
                    "gpt6" in id ||
                    "chatgpt" in id ||
                    "grok" in id ||
                    OPENAI_O_SERIES_REGEX.containsMatchIn(id) -> OPENAI
                "gemini" in id -> GEMINI
                "deepseek" in id ||
                    "qwen" in id ||
                    "glm" in id ||
                    "kimi" in id ||
                    "mimo" in id ||
                    "minimax" in id ||
                    "hunyuan" in id ||
                    "hy3" in id ||
                    "hy4" in id ||
                    "longcat" in id -> DEEPSEEK
                else -> DEFAULT
            }
        }
    }
}

/**
 * 是否为闭源模型（OpenAI GPT/o 系列、Claude、Gemini、Grok 或对应官方端点）。
 *
 * 这类模型开启思考时往往不在流里返回思维链正文（或仅返回加密块）；客户端在请求发出后即展示
 * 思考动画与计时，若始终未收到思维链正文则只保留不可展开的思考摘要，不展示思考内容。
 */
internal fun isClosedSourceThinkingModel(modelId: String, baseUrl: String = ""): Boolean {
    if (ChatApi.isNativeOpenAiEndpoint(baseUrl) ||
        ChatApi.isGeminiEndpoint(baseUrl) ||
        isNativeClaudeEndpoint(baseUrl)
    ) {
        return true
    }
    return when (TokenizerFamily.forModel(modelId)) {
        TokenizerFamily.OPENAI,
        TokenizerFamily.CLAUDE,
        TokenizerFamily.GEMINI,
        -> true
        TokenizerFamily.DEEPSEEK,
        TokenizerFamily.DEFAULT,
        -> false
    }
}

/**
 * 模型能力。驱动 UI（例如不具备识图能力时不显示输入区的 ⊕）与参数条件显示（§5.4）。
 *
 * 能力不全的模型（尤其自定义端点）由用户在设置里手动勾选覆盖。
 */
data class ModelInfo(
    val id: String,
    val displayName: String = id,
    val supportsVision: Boolean = false,
    val supportsThinking: Boolean = false,
    /** 上下文窗口，用于占用进度条与压缩阈值（§9.1.1③）。未知模型回落到保守 64K。 */
    val contextWindow: Int = DEFAULT_CONTEXT_WINDOW,
    /** 模型单次回复最大输出 token 上限。 */
    val maxOutputTokens: Int = DEFAULT_MAX_OUTPUT_TOKENS,
    /** 窗口是否已确认（来自内置目录、`/models` 元数据或用户覆写）。false 时 Auto 档采用保守 32K。 */
    val isKnownWindow: Boolean = false,
) {
    companion object {
        const val DEFAULT_CONTEXT_WINDOW = 64_000
        const val DEFAULT_MAX_OUTPUT_TOKENS = 16_384
    }
}

/** 已知模型的能力表。未知模型回落到保守默认值，可在设置里手动覆盖。 */
object ModelCatalog {

    private val deepSeek = listOf(
        ModelInfo(
            id = "deepseek-flash",
            displayName = "DeepSeek V4.1 Flash",
            supportsVision = true,
            supportsThinking = true,
            contextWindow = 1_000_000,
            maxOutputTokens = 64_000,
            isKnownWindow = true,
        ),
        ModelInfo(
            id = "deepseek-v4-pro",
            displayName = "DeepSeek V4 Pro",
            supportsVision = false,
            supportsThinking = true,
            contextWindow = 1_000_000,
            maxOutputTokens = 64_000,
            isKnownWindow = true,
        ),
    )

    /**
     * OpenCode Go。能力来自官方目录与文档，未列出的模型按保守值处理。
     * 模型列表本身运行时从 `/models` 拉取（§5.2）。
     */
    private val openCodeGo = listOf(
        ModelInfo("deepseek-v4-flash", "DeepSeek V4 Flash", supportsVision = false, supportsThinking = true, contextWindow = 1_000_000, maxOutputTokens = 64_000, isKnownWindow = true),
        ModelInfo("deepseek-flash", "DeepSeek Flash", supportsVision = false, supportsThinking = true, contextWindow = 1_000_000, maxOutputTokens = 64_000, isKnownWindow = true),
        ModelInfo("deepseek-v4.1-flash", "DeepSeek V4.1 Flash", supportsVision = false, supportsThinking = true, contextWindow = 1_000_000, maxOutputTokens = 64_000, isKnownWindow = true),
        ModelInfo("deepseek-v4-pro", "DeepSeek V4 Pro", supportsVision = false, supportsThinking = true, contextWindow = 1_000_000, maxOutputTokens = 64_000, isKnownWindow = true),
        ModelInfo("deepseek-v4-flash-vision-exp", "DeepSeek V4 Flash Vision (exp)", supportsVision = true, supportsThinking = true, contextWindow = 1_000_000, maxOutputTokens = 64_000, isKnownWindow = true),
        ModelInfo("kimi-k3", "Kimi K3", supportsVision = true, contextWindow = 262_144, maxOutputTokens = 32_768, isKnownWindow = true),
        ModelInfo("kimi-k2.7-code", "Kimi K2.7 Code", supportsVision = true, contextWindow = 262_144, maxOutputTokens = 32_768, isKnownWindow = true),
        ModelInfo("kimi-k2.6", "Kimi K2.6", supportsVision = true, contextWindow = 262_144, maxOutputTokens = 32_768, isKnownWindow = true),
        ModelInfo("kimi-k2.5", "Kimi K2.5", supportsVision = true, contextWindow = 262_144, maxOutputTokens = 32_768, isKnownWindow = true),
        ModelInfo("glm-5.3", "GLM-5.3", contextWindow = 202_752, maxOutputTokens = 32_768, isKnownWindow = true),
        ModelInfo("glm-5.3-flash", "GLM-5.3 Flash", contextWindow = 202_752, maxOutputTokens = 32_768, isKnownWindow = true),
        ModelInfo("glm-5.2", "GLM-5.2", contextWindow = 1_000_000, maxOutputTokens = 32_768, isKnownWindow = true),
        ModelInfo("glm-5.1", "GLM-5.1", contextWindow = 202_752, maxOutputTokens = 32_768, isKnownWindow = true),
        ModelInfo("glm-5", "GLM-5", contextWindow = 202_752, maxOutputTokens = 32_768, isKnownWindow = true),
        ModelInfo("mimo-v2.5", "MiMo V2.5", supportsVision = true, contextWindow = 1_000_000, maxOutputTokens = 32_768, isKnownWindow = true),
        ModelInfo("mimo-v2.5-pro", "MiMo V2.5 Pro", supportsVision = false, contextWindow = 1_048_576, maxOutputTokens = 32_768, isKnownWindow = true),
        ModelInfo("mimo-v2-pro", "MiMo V2 Pro", supportsVision = true, contextWindow = 1_000_000, maxOutputTokens = 32_768, isKnownWindow = true),
        ModelInfo("mimo-v2-omni", "MiMo V2 Omni", supportsVision = true, contextWindow = 1_000_000, maxOutputTokens = 32_768, isKnownWindow = true),
        ModelInfo("qwen3.8-max", "Qwen3.8 Max", contextWindow = 1_000_000, maxOutputTokens = 32_768, isKnownWindow = true),
        ModelInfo("qwen3.7-max", "Qwen3.7 Max", contextWindow = 1_000_000, maxOutputTokens = 32_768, isKnownWindow = true),
        ModelInfo("qwen3.7-plus", "Qwen3.7 Plus", supportsVision = true, contextWindow = 1_000_000, maxOutputTokens = 32_768, isKnownWindow = true),
        ModelInfo("qwen3.6-plus", "Qwen3.6 Plus", supportsVision = true, contextWindow = 262_144, maxOutputTokens = 32_768, isKnownWindow = true),
        ModelInfo("qwen3.5-plus", "Qwen3.5 Plus", supportsVision = true, contextWindow = 262_144, maxOutputTokens = 32_768, isKnownWindow = true),
        ModelInfo("grok-4.6", "Grok 4.6", supportsVision = true, contextWindow = 256_000, maxOutputTokens = 32_768, isKnownWindow = true),
        ModelInfo("grok-4.5", "Grok 4.5", supportsVision = true, contextWindow = 256_000, maxOutputTokens = 32_768, isKnownWindow = true),
        ModelInfo("minimax-m3", "MiniMax M3", contextWindow = 204_800, maxOutputTokens = 32_768, isKnownWindow = true),
        ModelInfo("minimax-m2.7", "MiniMax M2.7", contextWindow = 204_800, maxOutputTokens = 32_768, isKnownWindow = true),
        ModelInfo("minimax-m2.5", "MiniMax M2.5", contextWindow = 204_800, maxOutputTokens = 32_768, isKnownWindow = true),
        ModelInfo("hy4-preview", "HY4 Preview", contextWindow = 262_144, maxOutputTokens = 16_384, isKnownWindow = true),
        ModelInfo("hy3", "HY3", contextWindow = 262_144, maxOutputTokens = 16_384, isKnownWindow = true),
        ModelInfo("hy3-preview", "HY3 Preview", contextWindow = 262_144, maxOutputTokens = 16_384, isKnownWindow = true),
        ModelInfo("longcat-2.0", "LongCat 2.0", contextWindow = 262_144, maxOutputTokens = 16_384, isKnownWindow = true),
    )

    /**
     * 主流第三方官方模型能力表，**仅用于 [ProviderKind.CUSTOM] 的精确 / 官方版本后缀查找**，
     * 绝不通过 [knownModels] 暴露给自定义服务商的预设列表。
     */
    private val mainstreamCustom = listOf(
        // Claude family
        ModelInfo("claude-opus-4-6", "Claude Opus 4.6", supportsVision = true, supportsThinking = true, contextWindow = 200_000, maxOutputTokens = 64_000, isKnownWindow = true),
        ModelInfo("claude-sonnet-4-6", "Claude Sonnet 4.6", supportsVision = true, supportsThinking = true, contextWindow = 200_000, maxOutputTokens = 64_000, isKnownWindow = true),
        ModelInfo("claude-opus-4-5", "Claude Opus 4.5", supportsVision = true, supportsThinking = true, contextWindow = 200_000, maxOutputTokens = 64_000, isKnownWindow = true),
        ModelInfo("claude-sonnet-4-5", "Claude Sonnet 4.5", supportsVision = true, supportsThinking = true, contextWindow = 200_000, maxOutputTokens = 64_000, isKnownWindow = true),
        ModelInfo("claude-haiku-4-5", "Claude Haiku 4.5", supportsVision = true, supportsThinking = true, contextWindow = 200_000, maxOutputTokens = 64_000, isKnownWindow = true),
        ModelInfo("claude-sonnet-4", "Claude Sonnet 4", supportsVision = true, supportsThinking = true, contextWindow = 200_000, maxOutputTokens = 64_000, isKnownWindow = true),
        ModelInfo("claude-opus-4", "Claude Opus 4", supportsVision = true, supportsThinking = true, contextWindow = 200_000, maxOutputTokens = 64_000, isKnownWindow = true),
        ModelInfo("claude-3-7-sonnet", "Claude 3.7 Sonnet", supportsVision = true, supportsThinking = true, contextWindow = 200_000, maxOutputTokens = 64_000, isKnownWindow = true),
        ModelInfo("claude-3-5-sonnet", "Claude 3.5 Sonnet", supportsVision = true, supportsThinking = false, contextWindow = 200_000, maxOutputTokens = 8_192, isKnownWindow = true),
        ModelInfo("claude-3-5-haiku", "Claude 3.5 Haiku", supportsVision = true, supportsThinking = false, contextWindow = 200_000, maxOutputTokens = 8_192, isKnownWindow = true),
        ModelInfo("claude-opus-5", "Claude Opus 5", supportsVision = true, supportsThinking = true, contextWindow = 200_000, maxOutputTokens = 64_000, isKnownWindow = true),
        ModelInfo("claude-sonnet-5", "Claude Sonnet 5", supportsVision = true, supportsThinking = true, contextWindow = 200_000, maxOutputTokens = 64_000, isKnownWindow = true),
        ModelInfo("claude-sonnet-5-5", "Claude Sonnet 5.5", supportsVision = true, supportsThinking = true, contextWindow = 200_000, maxOutputTokens = 64_000, isKnownWindow = true),
        ModelInfo("claude-haiku-5-5", "Claude Haiku 5.5", supportsVision = true, supportsThinking = true, contextWindow = 200_000, maxOutputTokens = 64_000, isKnownWindow = true),
        // OpenAI family
        ModelInfo("gpt-5", "GPT-5", supportsVision = true, supportsThinking = true, contextWindow = 400_000, maxOutputTokens = 64_000, isKnownWindow = true),
        ModelInfo("gpt-5-mini", "GPT-5 mini", supportsVision = true, supportsThinking = true, contextWindow = 400_000, maxOutputTokens = 64_000, isKnownWindow = true),
        ModelInfo("gpt-5-nano", "GPT-5 nano", supportsVision = true, supportsThinking = true, contextWindow = 400_000, maxOutputTokens = 64_000, isKnownWindow = true),
        ModelInfo("gpt-4.1", "GPT-4.1", supportsVision = true, supportsThinking = false, contextWindow = 1_047_576, maxOutputTokens = 32_768, isKnownWindow = true),
        ModelInfo("gpt-4.1-mini", "GPT-4.1 mini", supportsVision = true, supportsThinking = false, contextWindow = 1_047_576, maxOutputTokens = 32_768, isKnownWindow = true),
        ModelInfo("gpt-4.1-nano", "GPT-4.1 nano", supportsVision = true, supportsThinking = false, contextWindow = 1_047_576, maxOutputTokens = 32_768, isKnownWindow = true),
        ModelInfo("gpt-4o", "GPT-4o", supportsVision = true, supportsThinking = false, contextWindow = 128_000, maxOutputTokens = 16_384, isKnownWindow = true),
        ModelInfo("gpt-4o-mini", "GPT-4o mini", supportsVision = true, supportsThinking = false, contextWindow = 128_000, maxOutputTokens = 16_384, isKnownWindow = true),
        ModelInfo("o3", "o3", supportsVision = true, supportsThinking = true, contextWindow = 200_000, maxOutputTokens = 64_000, isKnownWindow = true),
        ModelInfo("o3-mini", "o3-mini", supportsVision = false, supportsThinking = true, contextWindow = 200_000, maxOutputTokens = 64_000, isKnownWindow = true),
        ModelInfo("o4-mini", "o4-mini", supportsVision = true, supportsThinking = true, contextWindow = 200_000, maxOutputTokens = 64_000, isKnownWindow = true),
        ModelInfo("o1", "o1", supportsVision = true, supportsThinking = true, contextWindow = 200_000, maxOutputTokens = 64_000, isKnownWindow = true),
        // Gemini family
        ModelInfo("gemini-2.5-pro", "Gemini 2.5 Pro", supportsVision = true, supportsThinking = true, contextWindow = 1_048_576, maxOutputTokens = 65_536, isKnownWindow = true),
        ModelInfo("gemini-2.5-flash", "Gemini 2.5 Flash", supportsVision = true, supportsThinking = true, contextWindow = 1_048_576, maxOutputTokens = 65_536, isKnownWindow = true),
        ModelInfo("gemini-2.5-flash-lite", "Gemini 2.5 Flash-Lite", supportsVision = true, supportsThinking = true, contextWindow = 1_048_576, maxOutputTokens = 65_536, isKnownWindow = true),
        ModelInfo("gemini-3-pro", "Gemini 3 Pro", supportsVision = true, supportsThinking = true, contextWindow = 1_048_576, maxOutputTokens = 65_536, isKnownWindow = true),
        ModelInfo("gemini-3-flash", "Gemini 3 Flash", supportsVision = true, supportsThinking = true, contextWindow = 1_048_576, maxOutputTokens = 65_536, isKnownWindow = true),
        ModelInfo("gemini-2.0-flash", "Gemini 2.0 Flash", supportsVision = true, supportsThinking = false, contextWindow = 1_048_576, maxOutputTokens = 65_536, isKnownWindow = true),
        // DeepSeek official OpenAI IDs
        ModelInfo("deepseek-chat", "DeepSeek Chat", supportsVision = false, supportsThinking = false, contextWindow = 128_000, maxOutputTokens = 8_192, isKnownWindow = true),
        ModelInfo("deepseek-reasoner", "DeepSeek Reasoner", supportsVision = false, supportsThinking = true, contextWindow = 128_000, maxOutputTokens = 64_000, isKnownWindow = true),
    )

    private val mainstreamById: Map<String, ModelInfo> = mainstreamCustom.associateBy { it.id }

    private val claudeTierFirstRegex =
        Regex("""^claude-(opus|sonnet|haiku)-(3[-.]5|3[-.]7|4|4[-.]1|4[-.]5|4[-.]6|5|5[-.]5)(?:$|[-.:].*)""")
    private val claudeVersionFirstRegex =
        Regex("""^claude-(3[-.]5|3[-.]7)-(opus|sonnet|haiku)(?:$|[-.:].*)""")
    private val claude1mRegex = Regex("""(?:^|[-.:_])1m(?:$|[-.:_])""")

    // These official IDs also occur on custom gateways with different request parameters and limits.
    private val nativeMinimumEffort = mapOf(
        "gpt-5.6-sol" to "none", "gpt-5.6-terra" to "none", "gpt-5.6-luna" to "none",
        "gpt-6-astra" to "low", "gpt-6-sol" to "none", "gpt-6-luna" to "none",
        "gpt-6.1-sol" to "low", "gpt-6.1-terra" to "none",
        "gpt-6.2-astra" to "low", "gpt-6.2-sol" to "low",
    )
    private val snapshotSuffix = Regex("""-\d{4}-\d{2}-\d{2}$""")

    internal fun nativeMinimumReasoningEffort(modelId: String, baseUrl: String): String? {
        if (!ChatApi.isNativeOpenAiEndpoint(baseUrl)) return null
        val id = modelId.substringAfterLast('/').trim().lowercase().replace(snapshotSuffix, "")
        return nativeMinimumEffort[id]
    }

    fun forEndpoint(model: ModelInfo, baseUrl: String): ModelInfo =
        if (nativeMinimumReasoningEffort(model.id, baseUrl) != null) {
            model.copy(
                supportsVision = true, supportsThinking = true, contextWindow = 1_050_000,
                maxOutputTokens = 128_000, isKnownWindow = true,
            )
        } else model

    private val openAiGpt5Regex =
        Regex("""^gpt-5(?:-(?:mini|nano|pro|chat-latest|codex))?(?:$|-\d{4}-\d{2}-\d{2}|-latest)""")
    private val openAiGpt41Regex =
        Regex("""^gpt-4\.1(?:-(?:mini|nano))?(?:$|-\d{4}-\d{2}-\d{2}|-latest)""")
    private val openAiGpt4oRegex =
        Regex("""^gpt-4o(?:-mini)?(?:$|-\d{4}-\d{2}-\d{2}|-latest)""")
    private val openAiOSeriesRegex =
        Regex("""^(?:o1(?:-(?:mini|pro|preview))?|o3(?:-(?:mini|pro))?|o4-mini)(?:$|-\d{4}-\d{2}-\d{2}|-latest|-high)""")

    private val geminiOfficialRegex =
        Regex("""^gemini-(2\.5-(?:pro|flash|flash-lite)|3(?:\.0)?-(?:pro|flash)|2\.0-flash)(?:$|-(?:preview|exp|latest|lite|\d{2,4}).*)""")

    private fun matchMainstreamCustom(modelId: String): ModelInfo? {
        mainstreamById[modelId]?.let { return it }
        val normalized = modelId.trim().lowercase().substringAfterLast('/')
        mainstreamById[normalized]?.let { return it.copy(id = modelId) }

        claudeTierFirstRegex.matchEntire(normalized)?.let { match ->
            val version = match.groupValues[2]
            val is35 = version == "3-5" || version == "3.5"
            val window = if (claude1mRegex.containsMatchIn(normalized)) 1_000_000 else 200_000
            return ModelInfo(
                id = modelId,
                supportsVision = true,
                supportsThinking = !is35,
                contextWindow = window,
                maxOutputTokens = if (is35) 8_192 else 64_000,
                isKnownWindow = true,
            )
        }
        claudeVersionFirstRegex.matchEntire(normalized)?.let { match ->
            val version = match.groupValues[1]
            val is35 = version == "3-5" || version == "3.5"
            val window = if (claude1mRegex.containsMatchIn(normalized)) 1_000_000 else 200_000
            return ModelInfo(
                id = modelId,
                supportsVision = true,
                supportsThinking = !is35,
                contextWindow = window,
                maxOutputTokens = if (is35) 8_192 else 64_000,
                isKnownWindow = true,
            )
        }

        if (openAiGpt5Regex.matches(normalized)) {
            return ModelInfo(
                id = modelId,
                supportsVision = true,
                supportsThinking = !normalized.contains("chat-latest"),
                contextWindow = 400_000,
                maxOutputTokens = 64_000,
                isKnownWindow = true,
            )
        }
        if (openAiGpt41Regex.matches(normalized)) {
            return ModelInfo(
                id = modelId,
                supportsVision = true,
                supportsThinking = false,
                contextWindow = 1_047_576,
                maxOutputTokens = 32_768,
                isKnownWindow = true,
            )
        }
        if (openAiGpt4oRegex.matches(normalized)) {
            return ModelInfo(
                id = modelId,
                supportsVision = true,
                supportsThinking = false,
                contextWindow = 128_000,
                maxOutputTokens = 16_384,
                isKnownWindow = true,
            )
        }
        if (openAiOSeriesRegex.matches(normalized)) {
            val vision = !normalized.startsWith("o3-mini") && !normalized.startsWith("o1-mini")
            return ModelInfo(
                id = modelId,
                supportsVision = vision,
                supportsThinking = true,
                contextWindow = 200_000,
                maxOutputTokens = 64_000,
                isKnownWindow = true,
            )
        }
        if (geminiOfficialRegex.matches(normalized)) {
            val is20Flash = normalized.startsWith("gemini-2.0-flash")
            return ModelInfo(
                id = modelId,
                supportsVision = true,
                supportsThinking = !is20Flash,
                contextWindow = 1_048_576,
                maxOutputTokens = 65_536,
                isKnownWindow = true,
            )
        }
        return null
    }

    fun knownModels(kind: ProviderKind): List<ModelInfo> = when (kind) {
        ProviderKind.DEEPSEEK -> deepSeek
        ProviderKind.OPENCODE_GO -> openCodeGo
        ProviderKind.CUSTOM -> emptyList()
    }

    fun find(kind: ProviderKind, modelId: String): ModelInfo =
        (if (kind == ProviderKind.CUSTOM) {
            deepSeek.firstOrNull { it.id == modelId }
                ?: openCodeGo.firstOrNull { it.id == modelId }
                ?: matchMainstreamCustom(modelId)
        } else {
            knownModels(kind).firstOrNull { it.id == modelId }
        }) ?: ModelInfo(id = modelId)

    /**
     * 把运行时拉取到的模型 id 与已知能力表合并。
     * 已知的保留能力，未知的用保守默认值补进来。
     */
    fun merge(kind: ProviderKind, remoteIds: List<String>): List<ModelInfo> {
        if (remoteIds.isEmpty()) return knownModels(kind)
        return remoteIds.map { id -> find(kind, id) }
    }
}

/** 服务商配置。 */
data class ProviderConfig(
    val kind: ProviderKind,
    val baseUrl: String = kind.defaultBaseUrl,
    val model: ModelInfo = ModelCatalog.find(kind, kind.defaultModel),
)

/**
 * OpenCode Go 要求必填 `x-opencode-session` 请求头，否则直接 400：
 *
 * ```
 * {"error":{"type":"MissingSessionID",
 *           "message":"... Request is missing x-opencode-session and cannot be routed efficiently."}}
 * ```
 *
 * 该头用于路由与流量识别，取一个**安装级稳定标识**即可（不随请求变化）。
 * 官方另要求客户端「明确标识自身，不要用宽泛的 User-Agent」。
 */
fun ProviderKind.headersFor(sessionId: String): Map<String, String> = when (this) {
    ProviderKind.OPENCODE_GO -> mapOf("x-opencode-session" to sessionId)
    ProviderKind.DEEPSEEK, ProviderKind.CUSTOM -> emptyMap()
}

/**
 * 通信协议通道（设计文档 §5.1，v1.9 起由单通道改为双通道）。
 *
 * | 通道 | 端点 | 能拿到什么 |
 * |---|---|---|
 * | [OPENAI] | `/chat/completions` | 正文、`reasoning_content`、`reasoning_effort` 三档思考强度 |
 * | [ANTHROPIC] | `/anthropic/v1/messages` | 联网搜索、链接阅读、正文引用、服务端标题、时间地点提醒 |
 *
 * 官方 Chat Demo 的全部扩展能力只在后者上提供，而前者覆盖面更广
 * （OpenCode Go / 自建端点）。两者**并存**，由用户与端点共同决定走哪条。
 */
enum class ApiStyle {
    OPENAI,
    ANTHROPIC;

    companion object {
        fun fromId(id: String?): ApiStyle? = when (id) {
            "OPENAI" -> OPENAI
            "ANTHROPIC" -> ANTHROPIC
            // "AUTO" 与未知值都交给下面的按端点解析
            else -> null
        }

        /**
         * 实际走哪条通道。
         *
         * `AUTO` 的判据是**端点**而不是"当前模型"：
         * - `provider = DEEPSEEK` 且 Base URL 仍指向官方端点 → 扩展通道；
         * - 其余（OpenCode Go、自建、以及把 DeepSeek 的 Base URL 改成自家网关的）→ OpenAI 兼容。
         *
         * 为什么还要看 Base URL：`provider = DEEPSEEK` 只是个"预设"，
         * 用户可以把它改成任何地址。那种情况下扩展端点不存在，猜过去就是**每一次请求都 404**，
         * 而"没拿到搜索能力"只是少个功能 —— 两害相权，默认走覆盖面最广的那条。
         * 用户确实需要扩展能力时，在设置里把通道显式设成 Anthropic 即可。
         */
        fun resolve(kind: ProviderKind, configuredId: String?, baseUrl: String): ApiStyle =
            fromId(configuredId) ?: run {
                val url = baseUrl.trim().toHttpUrlOrNull()
                val extended = kind == ProviderKind.DEEPSEEK && url?.host == "api.deepseek.com" &&
                    url.encodedPath.trimEnd('/') in setOf("", "/v1", "/anthropic", "/anthropic/v1", "/anthropic/v1/messages")
                if (extended || isNativeClaudeEndpoint(baseUrl)) ANTHROPIC else OPENAI
            }
    }
}

/** 拼装 `/chat/completions` 地址，兼容用户填不填 `/v1`、末尾带不带斜杠。 */
fun chatCompletionsUrl(baseUrl: String): String {
    val base = baseUrl.trim().trimEnd('/')
    return if (base.endsWith("/chat/completions")) base else "$base/chat/completions"
}

/** DeepSeek's beta route, or a compatible gateway whose configured path explicitly opts in. */
internal fun prefixCompletionBaseUrl(baseUrl: String): String? {
    val url = baseUrl.trim().toHttpUrlOrNull() ?: return null
    if (url.query != null || url.fragment != null) return null
    val path = url.encodedPath.trimEnd('/').removeSuffix("/chat/completions")
    if (path.endsWith("/beta")) return url.newBuilder().encodedPath(path).build().toString()
    if (url.scheme != "https" || url.host != "api.deepseek.com" || url.port != 443 ||
        path !in setOf("", "/v1")) return null
    return url.newBuilder().encodedPath("/beta").build().toString()
}

/** 拼装 `/models` 地址。 */
fun modelsUrl(baseUrl: String, style: ApiStyle? = null): String {
    val base = baseUrl.trim().trimEnd('/')
    if (isNativeClaudeEndpoint(base)) return "https://api.anthropic.com/v1/models"
    val url = base.toHttpUrlOrNull()
    if (url != null && com.simplechat.app.net.anthropic.isDeepSeekAnthropicEndpoint(base) &&
        url.encodedPath.trimEnd('/').startsWith("/anthropic")
    ) return url.newBuilder().encodedPath("/models").build().toString()
    if (style == ApiStyle.ANTHROPIC && url != null && !com.simplechat.app.net.anthropic.isDeepSeekAnthropicEndpoint(base)) {
        val path = url.encodedPath.trimEnd('/').removeSuffix("/messages").removeSuffix("/models")
        return url.newBuilder().encodedPath(if (path.endsWith("/v1")) "$path/models" else "$path/v1/models").build().toString()
    }
    return if (base.endsWith("/models")) base else "$base/models"
}
