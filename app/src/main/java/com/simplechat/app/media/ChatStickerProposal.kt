package com.simplechat.app.media

import com.simplechat.app.data.Attachment

/** 普通对话只提供提议能力，模型看不到素材库。选中的参考图要等用户确认后才会发送。 */
internal suspend fun prepareSuggestedSticker(
    label: String,
    action: String,
    context: Triple<String, String, String>,
    model: String,
    loadSticker: suspend (String, Boolean) -> Attachment,
    loadCharacter: (suspend () -> Attachment?)?,
    vault: VisualVaultStore?,
    imageModel: String = model,
    userRequest: String = "",
): PendingImageProposal {
    val style = ChatStickerReferences(
        "$label $action ${unquotedImageRequest(userRequest)}", loadSticker, loadCharacter, imageModel,
    )
    val options = ImageOptions.fromPreset(
        ImageAspectPreset.SQUARE_1_1,
        transparent = style.prefersTransparent && model.startsWith("doubao-seedream-5-5"),
    )
    val reward = vault?.read()?.characters?.firstOrNull { it.fromReward && it.imageFiles.isNotEmpty() }
    val candidates = if (vault != null && reward != null) listOf(
        ChatImageReferenceSlot.VaultCardSlot(reward.toolId, reward.name, reward) { vault.loadAttachments(reward) },
    ) else emptyList()
    val sources = style.prepare(emptyList(), candidates, emptyList(), emptyMap(), singlePng = false)
    return PendingImageProposal(
        prompt = action,
        userPrompt = action,
        sketchNote = action.take(60),
        options = options,
        sourceConversationId = context.first,
        sourceMessageId = context.second,
        replyMessageId = context.third,
        stickerLabel = label,
    ).prepareSticker(sources, model)
}
