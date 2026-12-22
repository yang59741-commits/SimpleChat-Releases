package com.simplechat.app.ui.chat

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.media.VisionDescriptions
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.LoadedImage
import com.simplechat.app.ui.common.SoftShape
import com.simplechat.app.ui.theme.LocalChatColors

// 图片页码不含文件，删除和打开待发附件则必须保留原始位置，包括内容完全相同的图片。
internal class ChatAttachmentSlots(attachments: List<Attachment>) {
    val images = attachments.withIndex().filter { it.value.isImage }
    val shelf = attachments.withIndex().filterNot {
        VisionDescriptions.isPairedDescription(it.value, images.size)
    }
    val files = shelf.filterNot { it.value.isImage }
    val visible = minOf(3, images.size)
    val remaining = images.size - visible
}

private val TileSize = 64.dp
private val TileGap = 6.dp
private val BadgeInk = Color(0xC014161E)

@Composable
internal fun ChatImageStrip(slots: ChatAttachmentSlots, onLongClick: (() -> Unit)? = null, onOpen: (Int) -> Unit) {
    val cells = slots.visible + if (slots.remaining > 0) 1 else 0
    Row(
        modifier = Modifier.widthIn(max = TileSize * cells + TileGap * (cells - 1)),
        horizontalArrangement = Arrangement.spacedBy(TileGap),
    ) {
        repeat(cells) { index ->
            val extra = index == slots.visible
            ChatImageThumb(
                image = slots.images[index].value,
                modifier = Modifier.weight(1f).aspectRatio(1f),
                number = if (extra) null else index + 1,
                remaining = if (extra) slots.remaining else 0,
                onLongClick = onLongClick,
                onClick = { onOpen(index) },
            )
        }
    }
}

@Composable
internal fun ChatImageThumb(
    image: Attachment,
    modifier: Modifier,
    number: Int?,
    remaining: Int = 0,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val colors = LocalChatColors.current
    val description = number?.let { stringResource(R.string.chat_image_position, it, image.name) }
    val target = with(LocalDensity.current) { TileSize.roundToPx() }
    Box(
        modifier = modifier.clip(SoftShape)
            .combinedClickable(role = Role.Button, onLongClick = onLongClick, onClick = onClick)
            .semantics { if (description != null) contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        // 只对第四张小图做透明渐变。计数独立绘制，在亮图、暗图和夜间模式下保持可读。
        val fade = if (remaining == 0) Modifier else Modifier
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithCache {
                val mask = Brush.horizontalGradient(listOf(Color.Black, Color.Transparent))
                onDrawWithContent {
                    drawContent()
                    drawRect(mask, blendMode = BlendMode.DstIn)
                }
            }
        Box(
            Modifier.fillMaxSize().then(fade)
                .background(colors.fieldBackground)
                .border(1.dp, colors.outline, SoftShape),
            contentAlignment = Alignment.Center,
        ) {
            ChatImageContent(image, target, ContentScale.Crop, if (remaining == 0 && number == null) image.name else null)
        }
        if (remaining > 0) {
            BasicText(
                text = stringResource(R.string.chat_images_more, remaining),
                style = MaterialTheme.typography.labelMedium.copy(color = Color.White),
                maxLines = 1,
                autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 13.sp),
                modifier = Modifier.background(BadgeInk, CircleShape).padding(horizontal = 5.dp, vertical = 3.dp),
            )
        } else if (number != null) {
            Text(
                text = number.toString(),
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                modifier = Modifier.align(Alignment.BottomStart).padding(3.dp)
                    .background(BadgeInk, CircleShape).padding(horizontal = 5.dp)
                    .clearAndSetSemantics {},
            )
        }
    }
}

@Composable
internal fun ChatImageContent(image: Attachment, target: Int, scale: ContentScale, label: String?) {
    val colors = LocalChatColors.current
    when (val state = rememberAttachmentImageState(image, target)) {
        LoadedImage.Loading -> Icon(AppIcons.Image, label, Modifier.size(20.dp), tint = colors.placeholder)
        LoadedImage.Missing -> Icon(
            AppIcons.Info, stringResource(R.string.viewer_image_missing), Modifier.size(20.dp), tint = colors.dangerText,
        )
        is LoadedImage.Ready -> Image(state.bitmap, label, Modifier.fillMaxSize(), contentScale = scale)
    }
}
