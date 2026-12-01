package com.simplechat.app.media

import com.simplechat.app.data.Attachment

/** Gateways may prefix the model ID with a provider namespace. */
internal fun isDeepSeekModel(modelId: String): Boolean {
    val name = modelId.trim().substringAfterLast('/')
    return name.equals("deepseek", ignoreCase = true) ||
        name.startsWith("deepseek-", ignoreCase = true)
}

/** A saved description can be read by any model. Only images without one need a visual input. */
internal fun directVisionAttachments(attachments: List<Attachment>): List<Attachment> {
    if (attachments.none(VisionDescriptions::isDescription)) return attachments
    var imageIndex = 0
    return attachments.filter { !it.isImage || !VisionDescriptions.hasDescription(attachments, imageIndex++) }
}
