package com.simplechat.app.media

import androidx.compose.runtime.Immutable
import com.simplechat.app.data.Attachment
import java.util.UUID

/** 一次聊天内生图请求的完整结构化载荷。 */
@Immutable
data class ChatImageRequest(
    val prompt: String,
    val references: List<Attachment> = emptyList(),
    val options: ImageOptions = ImageOptions(),
    val anchorImage: Attachment? = null,
    val sketchNote: String = "",
    val vaultLabels: List<String> = emptyList(),
    val userPrompt: String = prompt,
)

/** 非阻塞「手账确认便签卡」载荷（用户点「落笔开画」才调付费 API）。 */
@Immutable
data class PendingImageProposal(
    val id: String = UUID.randomUUID().toString(),
    val prompt: String,
    val sketchNote: String = "",
    val options: ImageOptions = ImageOptions(),
    val references: List<Attachment> = emptyList(),
    val anchorImage: Attachment? = null,
    val vaultLabels: List<String> = emptyList(),
    val estimatedCostFen: Int = -1,
    val sourceConversationId: String = "",
    val sourceMessageId: String = "",
    val replyMessageId: String = "",
    val userPrompt: String = prompt,
    val stickerLabel: String = "",
    val stickerPlan: StickerPlan? = null,
    internal val removeStickerBackground: Boolean = false,
    internal val stickerTarget: DrawingTarget? = null,
) {
    val isChatSticker: Boolean get() = stickerLabel.isNotBlank()
}

/** 模糊意图时主 LLM 给出的单张可点选构图方向便签。 */
@Immutable
data class ImageDirectionOption(
    val title: String,
    val summary: String,
    val prompt: String,
    val aspectRatio: String = "",
    val transparent: Boolean = false,
)

/** 2–3 张手账方向便签集合（挂在助手回复下方，点一张即 2K 出图）。 */
@Immutable
data class ImageDirectionProposal(
    val id: String = UUID.randomUUID().toString(),
    val options: List<ImageDirectionOption>,
    val references: List<Attachment> = emptyList(),
    val vaultLabels: List<String> = emptyList(),
    val sourceConversationId: String = "",
    val sourceMessageId: String = "",
)

/** 聊天内生图工具可读的参考源：单张历史图或一张 VisualVault 角色/画风卡。 */
sealed interface ChatImageReferenceSlot {
    val id: String
    val description: String

    data class SingleImage(
        override val id: String,
        override val description: String,
        val attachment: Attachment,
        val anchor: Attachment? = null,
    ) : ChatImageReferenceSlot

    data class VaultCardSlot(
        override val id: String,
        override val description: String,
        val card: VaultCard,
        val loader: suspend () -> List<Attachment>,
    ) : ChatImageReferenceSlot
}
