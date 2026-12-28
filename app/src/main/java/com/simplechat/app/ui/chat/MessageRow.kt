package com.simplechat.app.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.chat.withoutAssistantCitations
import com.simplechat.app.data.Attachment
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.markdown.LocalReadingBodyStyle
import kotlin.math.roundToInt

/**
 * 单条消息 = 内容 + 操作栏。
 *
 * 操作栏对用户消息**右对齐**、对 AI 消息左对齐，跟随内容方向，
 * 免得用户消息下面挂一排左边距对齐的图标，视觉上"跑偏"。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MessageRow(
    modifier: Modifier = Modifier,
    message: UiMessage,
    peeked: Boolean,
    isLast: Boolean,
    canContinue: Boolean,
    readOnly: Boolean,
    adventure: Boolean,
    canRegenerate: Boolean,
    canSpeak: (UiMessage) -> Boolean,
    speaking: Boolean,
    speechNote: (@Composable () -> Unit)?,
    autoCollapseThinking: Boolean,
    hideLocalCitations: Boolean = false,
    onTogglePeek: () -> Unit,
    onRegenerate: () -> Unit,
    onRewriteWithModel: (() -> Unit)?,
    onContinue: () -> Unit,
    onSpeak: () -> Unit,
    onRespeak: () -> Unit,
    onSendSticker: ((AlieSticker) -> Unit)?,
    onFork: () -> Unit,
    onDelete: () -> Unit,
    onOpenBookmark: (MessageBookmarkRequest) -> Unit,
    onVariantChange: (Int) -> Unit,
    onOpenImage: (Attachment) -> Unit,
    onOpenImageAt: ((Int) -> Unit)?,
    onRetry: () -> Unit,
    onUseForImage: () -> Unit,
    onRememberText: ((String) -> Unit)?,
    onClipText: (suspend (UiMessage, String, String, Int) -> Unit)?,
    onEditImage: (Attachment) -> Unit,
    onStopImage: (com.simplechat.app.media.ImageGeneration) -> Unit,
    onRetryImage: (com.simplechat.app.media.ImageGeneration) -> Unit,
    onCircleEditImage: ((com.simplechat.app.media.ImageGeneration, Attachment) -> Unit)? = null,
    onClipImageToZine: ((Attachment, String) -> Unit)? = null,
    onMintImageSticker: ((Attachment, String) -> Unit)? = null,
    onSaveImageToVault: ((Attachment, String) -> Unit)? = null,
    onConfirmImageProposal: () -> Unit = {},
    onDismissImageProposal: () -> Unit = {},
    onSelectImageDirection: (com.simplechat.app.media.ImageDirectionOption) -> Unit = {},
    onFoldToggle: () -> Unit,
    onOpenReference: (com.simplechat.app.net.LocalReference) -> Unit,
    onOpenMutation: (com.simplechat.app.net.MemoryMutation) -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    var selectTextOpen by remember(message.id) { mutableStateOf(false) }
    var preview by remember(message.id) { mutableStateOf<AlieSticker?>(null) }
    preview?.let { sticker ->
        StickerPreview(sticker, { preview = null }, onSendSticker?.let { send -> { send(sticker) } })
    }
    if (selectTextOpen) {
        SelectTextDialog(
            text = message.copyableText(),
            source = message.content,
            onDismiss = { selectTextOpen = false },
        )
    }
    val isUser = message.role == MessageRole.USER
    // 流式未结束时不对这条给出书签与操作栏入口，避免和落库打架
    val actionable = !message.streaming

    var excerptOpen by rememberSaveable(message.id) { mutableStateOf(false) }
    val speechEligible by remember(message, canSpeak) {
        derivedStateOf { canSpeak(message) }
    }
    if (excerptOpen && onClipText != null) {
        JournalExcerptDialog(
            text = remember(message) { message.journalExcerptText() },
            onDismiss = { excerptOpen = false },
            onSave = { excerpt, note, color ->
                onClipText(message, excerpt, note, color)
            },
        )
    }

    // 零重组记录视觉气泡边界与最近一次按压落点，供长按瞬间构造堆叠纸片书签请求
    val anchorHolder = remember(message.id) { AnchorBoundsHolder() }

    fun buildBookmarkActions(sticker: AlieSticker?): List<MessageAction> {
        val body = if (actionable && message.drawing == null && sticker == null) {
            AlieStickers.speechText(message.withoutAssistantCitations(message.visibleStickerText()))
        } else ""
        return buildList {
            if (sticker != null) {
                add(
                    MessageAction(
                        label = resources.getString(R.string.sticker_art_preview),
                        icon = AppIcons.ImageZoom,
                        shortLabel = resources.getString(R.string.bookmark_action_preview_sticker),
                        onClick = { preview = sticker },
                    ),
                )
            }
            if (body.isNotBlank()) {
                if (onClipText != null) {
                    add(TextBookmarkAction.CLIP.action(context) { excerptOpen = true })
                }
                if (onRememberText != null) {
                    add(TextBookmarkAction.REMEMBER.action(context) { onRememberText(body) })
                }
            }
            if (!readOnly && message.content.isNotBlank()) {
                add(TextBookmarkAction.DRAW.action(context, onUseForImage))
            }
        }
    }

    fun openBookmark(sticker: AlieSticker? = null) {
        if (!actionable) return
        val actions = buildBookmarkActions(sticker = sticker)
        if (actions.isEmpty()) return
        val bubbleRect = anchorHolder.rectInRoot
        val pressRootY = anchorHolder.pressRootY ?: bubbleRect.center.y
        onOpenBookmark(
            MessageBookmarkRequest(
                messageId = message.id,
                isUser = isUser,
                bubbleRectInRoot = bubbleRect,
                pressRootY = pressRootY,
                selectedSticker = sticker,
                actions = actions,
                seed = bubbleBorderSeed(message.id),
                shortBody = sticker == null && anchorHolder.bodyAnchor && anchorHolder.bodyLines.isShort,
            ),
        )
    }

    val openStickerActions: (AlieSticker) -> Unit = { sticker ->
        openBookmark(sticker)
    }

    // 专注阅读的气泡占满整行，音符改从气泡右下方抽出，避免盖住正文。
    val noteBelow = speechNote != null && LocalReadingBodyStyle.current != null
    val sideNote = if (noteBelow) null else speechNote
    Column(modifier = modifier.fillMaxWidth()) {
        val imageGeneration = message.drawing
        if (imageGeneration != null) {
            ImageGenerationCard(
                record = imageGeneration,
                onOpenImage = onOpenImage,
                onStop = { onStopImage(imageGeneration) },
                onRetry = { onRetryImage(imageGeneration) },
                onModify = onEditImage,
                onDelete = onDelete,
                onCircleEdit = onCircleEditImage,
                onClipToZine = onClipImageToZine,
                onMintSticker = onMintImageSticker,
                onSaveToVault = onSaveImageToVault,
            )
            if (!imageGeneration.managedReply) {
                Spacer(Modifier.size(MessageGap))
                AssistantBlock(
                    message = remember(message) { message.copy(attachments = emptyList()) },
                    sideNote = sideNote,
                    interactive = actionable,
                    autoCollapseThinking = autoCollapseThinking,
                    hideLocalCitations = hideLocalCitations,
                    onClick = onTogglePeek,
                    onLongClick = { openBookmark() },
                    onOpenImage = onOpenImage,
                    onRetry = if (canRegenerate) onRetry else null,
                    onStickerActions = openStickerActions,
                    onStickerPreview = { preview = it },
                    onFoldToggle = onFoldToggle,
                    onOpenReference = onOpenReference,
                    onOpenMutation = onOpenMutation,
                    anchorHolder = anchorHolder,
                )
            }
        } else when (message.role) {
            MessageRole.USER -> UserBubble(
                message = message,
                interactive = actionable,
                // 超长折叠气泡先展开；未折叠或已展开时点按切换底部快捷操作栏（无编辑入口）
                onClick = onTogglePeek,
                onLongClick = { openBookmark() },
                onOpenImage = onOpenImage,
                onOpenImageAt = onOpenImageAt,
                onStickerActions = openStickerActions,
                onStickerPreview = { preview = it },
                onFoldToggle = onFoldToggle,
                anchorHolder = anchorHolder,
            )

            MessageRole.ASSISTANT -> AssistantBlock(
                message = message,
                adventure = adventure,
                sideNote = sideNote,
                interactive = actionable,
                autoCollapseThinking = autoCollapseThinking,
                hideLocalCitations = hideLocalCitations,
                // 点一下 = 展开/收起底部快捷操作栏与模型/token 元信息
                onClick = onTogglePeek,
                onLongClick = { openBookmark() },
                onOpenImage = onOpenImage,
                onOpenImageAt = onOpenImageAt,
                onRetry = if (canRegenerate) onRetry else null,
                onStickerActions = openStickerActions,
                onStickerPreview = { preview = it },
                // 与用户气泡同一条补偿：展开思考内容时"上方固定、向下展开"
                onFoldToggle = onFoldToggle,
                onOpenReference = onOpenReference,
                onOpenMutation = onOpenMutation,
                anchorHolder = anchorHolder,
            )
        }

        message.pendingImageProposal?.takeUnless { readOnly || it.isChatSticker }?.let { proposal ->
            PendingImageConfirmCard(
                proposal = proposal,
                onConfirm = onConfirmImageProposal,
                onDismiss = onDismissImageProposal,
            )
        }
        message.imageDirectionProposal?.takeUnless { readOnly }?.let { proposal ->
            ImageDirectionsCard(
                proposal = proposal,
                enabled = actionable,
                onSelect = onSelectImageDirection,
            )
        }

        val actionsKind = when {
            isUser -> MessageActionsKind.USER
            imageGeneration?.managedReply == true -> MessageActionsKind.MANAGED_IMAGE
            else -> MessageActionsKind.ASSISTANT
        }
        // 纯贴纸、附件和托管图片的点按用于预览，没有可点开操作栏的正文气泡。
        val hasBody = actionable && remember(message) { message.hasActionBubble() }
        val showActions = actionable && (isLast || peeked || !hasBody)
        val showBottomRow = actionable && (showActions || (!readOnly && message.variantCount > 1) || (noteBelow && !speaking))
        val motionEnabled = rememberMotionEnabled()

        AnimatedVisibility(
            visible = showBottomRow,
            enter = if (motionEnabled) fadeIn(tween(160)) + expandVertically(tween(180)) else EnterTransition.None,
            exit = if (motionEnabled) fadeOut(tween(120)) + shrinkVertically(tween(140)) else ExitTransition.None,
        ) {
            Row(modifier = Modifier.fillMaxWidth().padding(top = ToolsTopGap)) {
                MessageActions(
                    modifier = Modifier.weight(1f),
                    message = message,
                    kind = actionsKind,
                    showActions = showActions,
                    peeked = peeked,
                    canContinue = canContinue,
                    readOnly = readOnly,
                    canRegenerate = canRegenerate,
                    canSpeak = speechEligible && hasBody,
                    speaking = speaking,
                    onOpenCopy = { selectTextOpen = true },
                    onRegenerate = onRegenerate,
                    onRewriteWithModel = onRewriteWithModel,
                    onContinue = onContinue,
                    onSpeak = onSpeak,
                    onRespeak = onRespeak,
                    onFork = onFork,
                    onDelete = onDelete,
                    onVariantChange = onVariantChange,
                )
                if (noteBelow) speechNote()
            }
        }
    }
}

internal val UiMessage.drawing get() = imageGeneration?.takeUnless { it.isChatSticker }

internal fun UiMessage.hasActionBubble(): Boolean {
    if (drawing?.managedReply == true || content.isBlank()) return false
    if (!AlieStickers.mayContainSticker(content)) return true
    return !AlieStickers.parse(visibleStickerText(), singleTrailing = role == MessageRole.ASSISTANT).pure
}

internal fun Modifier.maxBubbleWidth(fraction: Float): Modifier = layout { measurable, constraints ->
    val width = if (constraints.hasBoundedWidth) (constraints.maxWidth * fraction).roundToInt() else constraints.maxWidth
    val bubble = measurable.measure(constraints.copy(minWidth = 0, maxWidth = width))
    layout(bubble.width, bubble.height) { bubble.placeRelative(0, 0) }
}

/** 气泡到操作栏（demo `.tools{margin-top:-6px}` 抵掉行距后剩 8）。 */
private val ToolsTopGap = 8.dp

/**
 * 消息内部各段之间的间距：思考栏 ↔ 正文。
 */
internal val MessageGap = 12.dp
