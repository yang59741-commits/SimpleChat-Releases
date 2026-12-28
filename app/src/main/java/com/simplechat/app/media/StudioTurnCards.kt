package com.simplechat.app.media

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.ui.chat.rememberAttachmentImage
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.CrayonImageWaiting
import com.simplechat.app.ui.common.CrayonReveal
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.favoritePop
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.transparencyGrid
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.TabularNumbers

private val StudioPolaroidMaxHeight = 320.dp
/**
 * 用户本轮生图提示气泡：复用主聊天同款团扇蓝手账气泡，并在气泡内整齐呈现画幅/透明/素材卡小签；
 * 过往轮次轻点气泡展开/收起下方作品操作栏，与主聊天历史消息一致，气泡下方不再单挂快捷行。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StudioUserTurnBubble(
    text: String,
    options: ImageOptions,
    vaultLabels: List<String>,
    referenceNote: String?,
    referenceImages: List<Attachment>,
    onOpenReferences: (List<Attachment>, Attachment) -> Unit,
    isLatest: Boolean = true,
    peeked: Boolean = false,
    onTogglePeek: (() -> Unit)? = null,
) {
    val colors = LocalChatColors.current
    val shape = SketchShapes.UserBubble
    val canToggle = !isLatest && onTogglePeek != null
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val fill = if (canToggle && pressed) lerp(colors.userBubble, colors.onUserBubble, 0.07f) else colors.userBubble
    val toggleLabel = if (canToggle) {
        stringResource(if (peeked) R.string.studio_hide_actions else R.string.studio_show_actions)
    } else {
        null
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .wrapContentWidth()
            .widthIn(max = Space.ContentMaxWidth)
            .fillMaxWidth(),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = maxWidth * 0.82f)
                .hardShadow(shape)
                .background(fill, shape)
                .crayonBorder(shape, colors.userBubbleLine)
                .then(
                    if (canToggle) {
                        Modifier.clickable(
                            interactionSource = interaction,
                            indication = null,
                            role = Role.Button,
                            onClickLabel = toggleLabel,
                            onClick = onTogglePeek,
                        )
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (text.isNotEmpty()) {
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onUserBubble,
                )
            }
            val pills = buildList {
                if (options.aspectRatio.isNotBlank()) add(options.aspectRatio)
                if (options.transparent) add("PNG")
                vaultLabels.forEach { add("#$it") }
            }
            if (pills.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    pills.forEach { label ->
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onUserBubble.copy(alpha = 0.78f),
                            modifier = Modifier
                                .clip(SketchShapes.Chip)
                                .background(colors.onUserBubble.copy(alpha = 0.10f))
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            if (referenceImages.isNotEmpty()) {
                if (!referenceNote.isNullOrBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = AppIcons.Image,
                            contentDescription = null,
                            tint = colors.onUserBubble.copy(alpha = 0.62f),
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = referenceNote,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onUserBubble.copy(alpha = 0.68f),
                        )
                    }
                }
                ReferenceBubbleThumbs(
                    images = referenceImages,
                    onOpen = onOpenReferences,
                )
            }
        }
    }
}

/**
 * 统一后的 V3 手账拍立得作品卡：
 * - 与主聊天页 `PolaroidGeneratedCard` 共用同款纸卡白边、手绘不对称圆角、硬投影与蜡笔细边；
 * - 画面保持干净，仅在已收藏时于右上角展示一枚静默星标；
 * - 拍立得下留白区左置画幅/格式与耗时（及素材卡标签），右置手势轻提示（仅最新一轮展示）。
 */
@Composable
internal fun StudioPolaroidCard(
    image: Attachment,
    options: ImageOptions,
    seconds: Int,
    vaultLabels: List<String>,
    favorite: Boolean,
    hasOriginal: Boolean,
    reveal: Boolean,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    isLatest: Boolean = true,
    variantGroup: StudioTurnGroup? = null,
    variantIndex: Int = 0,
    onVariantChange: (Int) -> Unit = {},
) {
    val colors = LocalChatColors.current
    val bitmap = rememberAttachmentImage(image, 1024)
    val versions = variantGroup?.takeIf { it.variants.size > 1 }
    val previousIndex = versions?.let { group ->
        (variantIndex - 1 downTo 0).firstOrNull {
            val record = group.variants[it]
            record.status == ImageGenerationStatus.SUCCEEDED && record.image != null
        }
    }
    val ratio = when {
        bitmap != null && bitmap.height > 0 -> bitmap.width.toFloat() / bitmap.height
        image.width > 0 && image.height > 0 -> image.width.toFloat() / image.height
        else -> options.placeholderAspectRatio
    }.coerceIn(0.46f, 2.2f)
    val cardWidthFraction = if (ratio < 0.72f) 0.70f else 0.80f
    val shape = SketchShapes.CardNeat
    val starPop = Modifier.favoritePop(favorite)

    CrayonReveal(play = reveal) {
        Column(
            modifier = modifier
                .fillMaxWidth(cardWidthFraction)
                .hardShadow(shape, offsetX = 2.dp, offsetY = 3.dp)
                .clip(shape)
                .background(colors.card)
                .crayonBorder(shape, colors.crayonLine.copy(alpha = 0.55f), width = 1.4.dp, seed = 19)
                .clickable(
                    enabled = bitmap != null,
                    onClickLabel = stringResource(R.string.imagegen_view),
                    onClick = onOpen,
                )
                .padding(start = 7.dp, top = 7.dp, end = 7.dp, bottom = 9.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = StudioPolaroidMaxHeight)
                    .aspectRatio(ratio)
                    .clip(SketchShapes.Small)
                    .background(colors.fieldBackground)
                    .transparencyGrid(options.transparent || bitmap?.asAndroidBitmap()?.hasAlpha() == true),
            ) {
                if (bitmap != null && versions != null) {
                    StudioVariantArtwork(bitmap, versions, variantIndex, previousIndex, onVariantChange)
                } else if (bitmap != null) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = stringResource(R.string.imagegen_image_a11y),
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                }
                if (favorite) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                            .size(26.dp)
                            .background(Color(0x9914161E), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = AppIcons.StarFilled,
                            contentDescription = stringResource(R.string.gallery_unfavorite),
                            tint = Color(0xFFFFD166),
                            modifier = Modifier
                                .size(15.dp)
                                .then(starPop),
                        )
                    }
                }
            }

            // 拍立得下白边留白区：左画幅/格式与耗时（及素材卡），右轻提示仅在最新一轮显示
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val secondsText = if (seconds > 0) stringResource(R.string.studio_seconds, seconds) else null
                val leftMeta = buildList {
                    when {
                        options.transparent -> add("PNG")
                        options.aspectRatio.isNotBlank() -> add(options.aspectRatio)
                        else -> add("2K")
                    }
                    if (secondsText != null) add(secondsText)
                    if (vaultLabels.isNotEmpty()) add(vaultLabels.joinToString(" ") { "#$it" })
                }.joinToString(" · ")
                Text(
                    text = leftMeta,
                    style = MaterialTheme.typography.labelSmall.merge(TabularNumbers),
                    color = colors.processText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (isLatest) {
                    Text(
                        text = when {
                            previousIndex != null -> stringResource(R.string.studio_variant_hold, previousIndex + 1)
                            versions != null -> stringResource(R.string.studio_variant_swipe)
                            hasOriginal -> stringResource(R.string.studio_peek_hint)
                            else -> stringResource(R.string.imagegen_polaroid_tap_hint)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.placeholder,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** 生成中排线占位卡（停止入口收拢到输入栏发送位或上方状态条，与主聊天一致）。 */
@Composable
internal fun StudioGeneratingCard(
    startedAt: Long,
    aspectRatio: Float,
    sketchNote: String?,
    modifier: Modifier = Modifier,
) {
    CrayonImageWaiting(
        startedAt = startedAt,
        sketchNote = sketchNote,
        modifier = modifier
            .fillMaxWidth(0.76f)
            .heightIn(max = StudioPolaroidMaxHeight)
            .aspectRatio(aspectRatio.coerceIn(0.5f, 2.0f)),
    )
}
