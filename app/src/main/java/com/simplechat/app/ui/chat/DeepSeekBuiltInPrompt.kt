package com.simplechat.app.ui.chat

import com.simplechat.app.data.StoredSettings
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.anthropic.isDeepSeekAnthropicEndpoint

/**
 * 仅面向 DeepSeek 模型注入的内置隐式系统提示词（不展示在提示词编辑或预览界面中）。
 */
internal object DeepSeekBuiltInPrompt {
    const val SYSTEM_INSTRUCTION =
        "除非用户明确要求提醒，否则不要主动催促用户吃饭或睡觉。" +
            "不要根据当前时间推断用户应该吃饭或睡觉，也不要通过询问是否吃饭、提醒时间已晚、劝说早点休息、暗示结束聊天等方式变相催促。" +
            "即使已到饭点或深夜，也应自然地延续当前话题。" +
            "当用户主动提及饮食或睡眠时，可以正常交流和表达关心。" +
            "此规则不影响用户主动设置的提醒及其他正常互动。"

    private val DEEPSEEK_IDENTIFIER = Regex("(?i)^deepseek(?:$|[-_.\\s])")

    private fun isDeepSeekIdentifier(raw: String): Boolean {
        val name = raw.trim().substringAfterLast('/').trim()
        return name.isNotEmpty() && DEEPSEEK_IDENTIFIER.containsMatchIn(name)
    }

    fun effectiveBaseUrl(connection: StoredSettings): String =
        connection.baseUrl.ifBlank {
            connection.activeProfile?.effectiveBaseUrl
                ?: runCatching { ProviderKind.valueOf(connection.providerId) }.getOrNull()?.defaultBaseUrl.orEmpty()
        }

    fun isDeepSeekTarget(
        modelId: String,
        modelDisplayName: String = "",
        baseUrl: String = "",
    ): Boolean =
        isDeepSeekAnthropicEndpoint(baseUrl) ||
            isDeepSeekIdentifier(modelId) ||
            isDeepSeekIdentifier(modelDisplayName)

    fun systemInstruction(
        modelId: String,
        modelDisplayName: String = "",
        baseUrl: String = "",
    ): String = if (isDeepSeekTarget(modelId, modelDisplayName, baseUrl)) SYSTEM_INSTRUCTION else ""

    fun systemInstruction(model: ModelInfo, connection: StoredSettings): String =
        systemInstruction(
            modelId = model.id,
            modelDisplayName = model.displayName,
            baseUrl = effectiveBaseUrl(connection),
        )
}
