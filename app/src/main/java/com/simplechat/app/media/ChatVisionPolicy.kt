package com.simplechat.app.media

import com.simplechat.app.data.Attachment
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.net.ProviderKind

internal enum class ChatImageRoute {
    GATEWAY, NATIVE, DESCRIBE;

    val acceptsImages: Boolean get() = this != DESCRIBE

    // 换模型重答时，只有不能接收图片的模型才需要回看上一版答案。
    fun readCurrentTurn(hasPreviousAnswer: Boolean): Boolean = acceptsImages || !hasPreviousAnswer
}

// Custom gateways own their model names and capabilities, including names shared with built-in providers.
internal fun chatImageRoute(provider: ProviderKind, model: ModelInfo): ChatImageRoute = when {
    provider == ProviderKind.CUSTOM -> ChatImageRoute.GATEWAY
    model.supportsVision -> ChatImageRoute.NATIVE
    else -> ChatImageRoute.DESCRIBE
}

/** Gateways may prefix the model ID with a provider namespace. */
internal fun isDeepSeekModel(modelId: String): Boolean {
    val name = modelId.trim().substringAfterLast('/')
    return name.equals("deepseek", ignoreCase = true) ||
        name.startsWith("deepseek-", ignoreCase = true)
}

/** 当前轮直传有序原图，历史记录中另存的识图结果不应再作为文本文件重复发送。 */
internal fun originalImageAttachments(attachments: List<Attachment>): List<Attachment> {
    if (attachments.none(VisionDescriptions::isDescription)) return attachments
    val count = attachments.count(Attachment::isImage)
    return attachments.filterNot { VisionDescriptions.isPairedDescription(it, count) }
}

/** 原图丢失时仍能沿用其识图资料，不能让后面的图片顶替丢失图片的序号。 */
internal fun missingImageDescriptions(saved: List<Attachment>, missing: List<Int>): List<Attachment> =
    missing.mapNotNull { index -> saved.firstOrNull { VisionDescriptions.isDescriptionOf(it, index) } }

/** A saved description can be read by any model. Only images without one need a visual input. */
internal fun directVisionAttachments(attachments: List<Attachment>): List<Attachment> {
    if (attachments.none(VisionDescriptions::isDescription)) return attachments
    var imageIndex = 0
    return attachments.filter { !it.isImage || !VisionDescriptions.hasDescription(attachments, imageIndex++) }
}
