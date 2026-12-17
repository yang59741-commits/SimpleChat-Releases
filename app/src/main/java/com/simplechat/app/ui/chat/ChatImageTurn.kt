package com.simplechat.app.ui.chat

import com.simplechat.app.data.Attachment
import com.simplechat.app.media.ChatImageReferenceSlot
import com.simplechat.app.media.ImageGeneration
import com.simplechat.app.media.VaultCardKind
import com.simplechat.app.media.VisualVaultStore
import com.simplechat.app.media.hasSoftImageCue
import com.simplechat.app.media.permitsImageGeneration

internal data class ChatImageTurn(
    val hasRecentImage: Boolean,
    val slots: Map<String, ChatImageReferenceSlot>,
)

/** 只给本轮允许的生图工具建立候选图，素材卡图片延迟到实际选中时加载。 */
internal fun prepareChatImageTurn(
    userText: String,
    referenceMessages: List<UiMessage>,
    records: List<ImageGeneration>,
    vault: VisualVaultStore?,
): ChatImageTurn? {
    val recentImageMessages = referenceMessages.filter { it.attachments.any(Attachment::isImage) }.takeLast(4)
    val hasRecentImage = recentImageMessages.isNotEmpty()
    if (!permitsImageGeneration(userText, hasRecentImage) && !hasSoftImageCue(userText, hasRecentImage)) return null
    val slots = linkedMapOf<String, ChatImageReferenceSlot>()
    val recordsByReplyId = records
        .filter { it.resultMessageId.isNotBlank() }
        .associateBy { it.resultMessageId }
    val latestGeneratedMsg = recentImageMessages.lastOrNull { it.role == MessageRole.ASSISTANT }
    recentImageMessages.forEach { message ->
        val imgs = message.attachments.filter { it.isImage }
        val rec = recordsByReplyId[message.id]
        imgs.forEachIndexed { index, img ->
            val slotId = if (message.id == latestGeneratedMsg?.id && index == 0) {
                "latest_generated"
            } else {
                "${message.id}:${index + 1}"
            }
            val desc = when {
                slotId == "latest_generated" -> "最近生成的图片"
                message.role == MessageRole.ASSISTANT -> "历史生成图"
                else -> "用户发送的图片"
            }
            slots[slotId] = ChatImageReferenceSlot.SingleImage(
                id = slotId,
                description = desc,
                attachment = img,
                anchor = rec?.anchorImage ?: if (message.role == MessageRole.ASSISTANT) img else null,
            )
        }
    }
    if (vault != null) {
        vault.read().all.forEach { card ->
            val desc = when (card.kind) {
                VaultCardKind.CHARACTER -> "角色卡:${card.name}"
                VaultCardKind.STYLE -> "画风卡:${card.name}"
            }
            slots[card.toolId] = ChatImageReferenceSlot.VaultCardSlot(
                id = card.toolId,
                description = desc,
                card = card,
                loader = { vault.loadAttachments(card) },
            )
        }
    }
    return ChatImageTurn(hasRecentImage, slots)
}
