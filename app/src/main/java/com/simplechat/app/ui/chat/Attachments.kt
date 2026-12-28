package com.simplechat.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import androidx.compose.ui.unit.sp
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.DashedDivider
import com.simplechat.app.data.Attachment
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.SoftLineWidth
import com.simplechat.app.ui.common.SoftShape
import com.simplechat.app.ui.common.selectedEdge
import com.simplechat.app.ui.theme.LocalChatColors
import kotlin.math.max

/**
 * 附件在界面上的三种样子。
 *
 * 全都**不引图片库**：附件就在数据库里躺着 base64，解码两步就完事，
 * 为一个"显示一张本地图"的需求拖进 Coil 不值得（设计文档 §8）。
 * 关键是**按显示尺寸采样解码** —— 直接解一张 1600×1600 的位图是 10MB 内存，
 * 在一屏聊天里滚两下就 OOM 了。
 */

/** 缩略图边长。 */
private val ThumbSize = 64.dp

/** 消息里图片的最大宽度 / 高度。 */
private val BubbleImageWidth = 220.dp
private val BubbleImageMaxHeight = 300.dp

// ══════════════════════════════════════════════════════════
//  待发送区（输入栏上方）
// ══════════════════════════════════════════════════════════

/** 待发送附件。图片是缩略图，文本文件是一条小卡片。 */
@Composable
private fun PendingAttachment(spec: Attachment, number: Int?, onRemove: () -> Unit, onOpen: () -> Unit) {
    Box {
        AttachmentSurface {
            when (spec.kind) {
                Attachment.Kind.IMAGE -> ChatImageThumb(spec, Modifier.size(ThumbSize), number, onClick = onOpen)
                Attachment.Kind.TEXT, Attachment.Kind.ORIGINAL -> FileChip(spec, onClick = onOpen)
            }
        }
        RemoveBadge(onRemove, number, Modifier.align(Alignment.TopEnd))
    }
}

/** 输入栏上方那一排：横向可滚，附件多了也不会把输入栏撑高。 */
@Composable
fun PendingAttachmentsRow(
    attachments: List<Attachment>,
    onRemove: (Int) -> Unit,
    onOpen: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (attachments.isEmpty()) return
    val slots = remember(attachments) { ChatAttachmentSlots(attachments) }
    val list = rememberLazyListState()
    var expanded by remember(slots.remaining > 0) { mutableStateOf(false) }
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LazyRow(
            state = list,
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(if (expanded) slots.images.size else slots.visible) { index ->
                val (position, image) = slots.images[index]
                PendingAttachment(
                    image, if (slots.images.size > 1) index + 1 else null,
                    onRemove = { onRemove(position) }, onOpen = { onOpen(position) },
                )
            }
            if (!expanded && slots.remaining > 0) item {
                ChatImageThumb(
                    slots.images[slots.visible].value, Modifier.size(ThumbSize),
                    number = null, remaining = slots.remaining,
                ) {
                    expanded = true
                    list.requestScrollToItem(slots.visible)
                }
            }
            items(slots.files.size) { index ->
                val (position, file) = slots.files[index]
                PendingAttachment(file, null, onRemove = { onRemove(position) }, onOpen = { onOpen(position) })
            }
        }
        if (expanded) {
            IconButton(onClick = {
                expanded = false
                list.requestScrollToItem(0)
            }) {
                Icon(AppIcons.ChevronLeft, stringResource(R.string.chat_images_collapse))
            }
        }
    }
}

/** 右上角的小 ✕。深色圆底 + 白叉，压在任何底图上都看得清。 */
@Composable
private fun RemoveBadge(onRemove: () -> Unit, number: Int?, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .padding(2.dp)
            .size(18.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.66f))
            .clickable(onClick = onRemove),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = AppIcons.Close,
            contentDescription = if (number == null) stringResource(R.string.attach_remove)
                else stringResource(R.string.chat_image_remove, number),
            tint = androidx.compose.ui.graphics.Color.White,
            modifier = Modifier.size(11.dp),
        )
    }
}

@Composable
private fun FileChip(spec: Attachment, onClick: () -> Unit) {
    val colors = LocalChatColors.current
    val surface = LocalAttachmentSurface.current
    Row(
        modifier = Modifier
            .heightIn(min = ThumbSize)
            .widthIn(max = 200.dp)
            .clip(SoftShape)
            .background(surface.background)
            .border(1.dp, surface.border, SoftShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = when {
                spec.isOriginal && spec.mime.startsWith("audio/") -> AppIcons.Volume
                spec.isOriginal && spec.mime.startsWith("video/") -> AppIcons.Play
                else -> AppIcons.FileText
            },
            contentDescription = null,
            tint = colors.processText,
            modifier = Modifier.size(18.dp),
        )
        Column {
            Text(
                text = spec.name,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (spec.isOriginal) originalFileSummary(spec)
                    else stringResource(R.string.attach_char_count, spec.data.length),
                style = MaterialTheme.typography.labelSmall,
                color = colors.placeholder,
                maxLines = 1,
            )
        }
    }
}

// ══════════════════════════════════════════════════════════
//  消息里
// ══════════════════════════════════════════════════════════

/**
 * 用户附件独立放在文字上方，助手附件留在原有消息内部。
 *
 * 已发送的用户图片与文档按原顺序共用书架。预览页码按图片计，不含文件。
 */
@Composable
fun MessageAttachments(
    attachments: List<Attachment>,
    onOpenImage: (Attachment) -> Unit,
    modifier: Modifier = Modifier,
    inUserBubble: Boolean = false,
    onOpenImageAt: ((Int) -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
) {
    if (attachments.isEmpty()) return
    val slots = remember(attachments) { ChatAttachmentSlots(attachments) }
    fun open(index: Int) {
        if (onOpenImageAt != null) onOpenImageAt(index) else onOpenImage(slots.images[index].value)
    }

    Column(
        modifier = if (inUserBubble) modifier else modifier.fillMaxWidth(),
        horizontalAlignment = if (inUserBubble) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (inUserBubble) {
            if (slots.shelf.isNotEmpty()) MessageFileShelf(slots, onOpenImage, ::open, onLongClick)
            return@Column
        }
        if (slots.images.size == 1) {
            AttachmentSurface {
                BubbleImage(slots.images.first().value, onLongClick = onLongClick, onClick = { open(0) })
            }
        } else if (slots.images.isNotEmpty()) {
            ChatImageStrip(slots, onLongClick = onLongClick, onOpen = ::open)
        }
        slots.files.forEach { (_, spec) ->
            MessageFileAttachment(spec, onClick = { onOpenImage(spec) })
        }
    }
}

/** 单张图片和待发送文件共用的底板。用户图片已独立于正文气泡。 */
@Composable
private fun AttachmentSurface(content: @Composable () -> Unit) {
    val colors = LocalChatColors.current
    CompositionLocalProvider(LocalAttachmentSurface provides AttachmentSurfaceColors(colors.fieldBackground, colors.outline)) {
        content()
    }
}

private data class AttachmentSurfaceColors(val background: Color, val border: Color)

private val LocalAttachmentSurface = staticCompositionLocalOf {
    AttachmentSurfaceColors(Color.Unspecified, Color.Unspecified)
}

@Composable
private fun BubbleImage(spec: Attachment, onLongClick: (() -> Unit)?, onClick: () -> Unit) {
    val surface = LocalAttachmentSurface.current
    val density = LocalDensity.current
    val target = with(density) { BubbleImageWidth.roundToPx() }

    val ratio = if (spec.width > 0 && spec.height > 0) {
        spec.width.toFloat() / spec.height.toFloat()
    } else {
        1f
    }

    Box(
        modifier = Modifier
            .widthIn(max = BubbleImageWidth)
            .heightIn(max = BubbleImageMaxHeight)
            .aspectRatio(ratio)
            .clip(SoftShape)
            .background(surface.background)
            .combinedClickable(onLongClick = onLongClick, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        ChatImageContent(spec, target, ContentScale.Fit, spec.name)
    }
}

// ══════════════════════════════════════════════════════════
//  附件面板
// ══════════════════════════════════════════════════════════

/**
 * 点 `＋` 展开的更多面板：附件入口与对话设置。
 *
 * ⚠️ 它**不是** `ModalBottomSheet`，而是和思考档位 / 统计 / 对话设置
 * 完全同一个容器（`InputPanel`）：浮在输入栏上方的一块圆角卡片，
 * 左右留 16dp、和输入栏同宽、共用同一层阴影与点击外部关闭。
 *
 * 一开始用了 Material 的 `ModalBottomSheet` —— 它自带满宽、自带蒙版、自带
 * 拖拽把手，摆在应用里像个外来的东西：左右顶到屏幕边、和输入栏对不齐，
 * 与下面那几个面板是两套语言。**同一件事只该有一套容器。**
 */
@Composable
fun AttachmentPanelContent(
    onCapture: () -> Unit,
    onPickImage: () -> Unit,
    onPickFile: () -> Unit,
    onOpenSettings: () -> Unit,
    onGenerateImage: () -> Unit = {},
    onPickOriginal: () -> Unit = {},
) {
    val colors = LocalChatColors.current
    Column(modifier = Modifier.fillMaxWidth()) {
        // 三格等宽：拍照 / 相册 / 文件（生图入口统一收敛至头像三键、底栏画室与消息书签）
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AttachmentTile(
                label = stringResource(R.string.attach_camera),
                icon = AppIcons.Camera,
                onClick = onCapture,
                seed = 31,
                modifier = Modifier.weight(1f),
            )
            AttachmentTile(
                label = stringResource(R.string.attach_gallery),
                icon = AppIcons.Image,
                onClick = onPickImage,
                seed = 32,
                modifier = Modifier.weight(1f),
            )
            AttachmentTile(
                label = stringResource(R.string.attach_file),
                icon = AppIcons.FileText,
                onClick = onPickFile,
                seed = 33,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(10.dp))
        OriginalFilePickerRow(onPickOriginal)
        // demo `.opts`：虚线隔开的一行设置
        Spacer(Modifier.height(10.dp))
        DashedDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp)
                .crayonPressable(
                    shape = SketchShapes.Small,
                    background = Color.Transparent,
                    onClick = onOpenSettings,
                    shadow = false,
                    borderWidth = 0.dp,
                )
                .padding(horizontal = 4.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(AppIcons.Sliders, null, tint = colors.processText, modifier = Modifier.size(18.dp))
            Text(
                text = stringResource(R.string.input_settings),
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(R.string.input_system_prompt),
                style = MaterialTheme.typography.labelMedium,
                color = colors.processText,
            )
            Icon(AppIcons.ChevronRight, null, tint = colors.processText, modifier = Modifier.size(16.dp))
        }
    }
}

/** demo `.tile .ic` 的 `border-radius: 16px 19px 15px 18px`。 */
private val TileIconShape = SketchShape(16.dp to 16.dp, 19.dp to 19.dp, 15.dp to 15.dp, 18.dp to 18.dp)

/** 加号面板里的一格（demo `.tile`）：52dp 的描边图标底 + 下面一行小字。整格可点，按下一起往下压。 */
@Composable
private fun AttachmentTile(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    seed: Int,
    modifier: Modifier = Modifier,
    hot: Boolean = false,
) {
    val colors = LocalChatColors.current
    val tint = if (hot) colors.sayText else MaterialTheme.colorScheme.onBackground
    Column(
        modifier = modifier
            .crayonPressable(
                shape = SketchShapes.Small,
                background = Color.Transparent,
                onClick = onClick,
                shadow = false,
                borderWidth = 0.dp,
            )
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .background(if (hot) colors.capsuleSelected else colors.fieldBackground, TileIconShape)
                .crayonBorder(
                    shape = TileIconShape,
                    color = if (hot) colors.selectedEdge(MaterialTheme.colorScheme.primary) else colors.outline,
                    width = if (hot) SoftLineWidth else 1.2.dp,
                    seed = seed,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp),
            color = if (hot) colors.sayText else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
    }
}
