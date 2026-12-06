package com.simplechat.app.media

import android.content.res.Configuration
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.ui.chat.rememberAttachmentImage
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.DashedDivider
import com.simplechat.app.ui.common.JournalImageViewer
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftShape
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.SimpleChatTheme

/*
 * 生成图片页的「参考图」界面件：输入卡里的参考图条、点开的预览弹窗、用户气泡里的缩略图。
 * 规则（上限、顺序、描述里的「图N」）在 [ReferenceImages]，这里只管画。
 */

private val ThumbSize = 56.dp

/** 缩略图所占的格子：比图本身多出 7dp，给右上角探出去的 ✕ 留位置。 */
private val ThumbCell = 63.dp

/**
 * 参考图条：标题（张数 / 上限）、「发送后保留」开关、一排带序号的缩略图和末尾的「＋」。
 *
 * 点缩略图预览，点 ✕ 直接移除；超过 [ReferenceImages.SOFT] 张给一行温和的提醒，满了就不再显示「＋」。
 */
@Composable
internal fun ReferenceStrip(
    images: List<Attachment>,
    keep: Boolean,
    enabled: Boolean,
    onKeepChange: (Boolean) -> Unit,
    onOpen: (Int) -> Unit,
    onRemove: (Int) -> Unit,
    onAdd: () -> Unit,
    onCite: ((Int) -> Unit)? = null,
) {
    val colors = LocalChatColors.current
    val count = images.size
    val full = count >= ReferenceImages.MAX
    val soft = count > ReferenceImages.SOFT
    val scroll = rememberScrollState()
    var shown by remember { mutableIntStateOf(count) }
    // 新加的图落在最右边：滚过去，免得加了却看不见
    LaunchedEffect(count) {
        if (count > shown) {
            withFrameNanos { }
            scroll.animateScrollTo(scroll.maxValue)
        }
        shown = count
    }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(
                    if (full) R.string.imagegen_reference_count_full else R.string.imagegen_reference_count,
                    count, ReferenceImages.MAX,
                ),
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = when {
                    full -> colors.dangerText
                    soft -> colors.warningText
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.weight(1f),
            )
            KeepChip(keep = keep, enabled = enabled, onChange = onKeepChange)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(scroll)
                .padding(top = 4.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            images.forEachIndexed { index, image ->
                StripThumb(
                    image = image,
                    number = index + 1,
                    enabled = enabled,
                    onOpen = { onOpen(index) },
                    onCite = onCite?.let { cite -> { cite(index) } },
                    onRemove = { onRemove(index) },
                )
            }
            if (!full) AddTile(enabled = enabled, onClick = onAdd)
        }
        if (soft) {
            Row(
                modifier = Modifier.padding(bottom = 6.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(AppIcons.Info, contentDescription = null, tint = colors.warning,
                    modifier = Modifier.padding(top = 2.dp).size(14.dp))
                Text(
                    text = stringResource(
                        if (full) R.string.imagegen_reference_soft_full else R.string.imagegen_reference_soft,
                        ReferenceImages.SOFT, ReferenceImages.MAX,
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.warningText,
                )
            }
        }
        DashedDivider(width = 1.dp)
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun KeepChip(keep: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    val colors = LocalChatColors.current
    val primary = MaterialTheme.colorScheme.primary
    val shape = SketchShapes.Chip
    val tint = when {
        !enabled -> colors.placeholder
        else -> MaterialTheme.colorScheme.onSurface
    }
    Row(
        modifier = Modifier
            .heightIn(min = 26.dp)
            .clip(shape)
            .background(if (keep && enabled) colors.capsuleSelected else colors.fieldBackground)
            .crayonBorder(
                shape,
                color = if (keep && enabled) primary else colors.outline,
                width = 1.dp,
                wobble = 0.5f,
            )
            .toggleable(value = keep, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(AppIcons.Pin, contentDescription = null, tint = tint, modifier = Modifier.size(14.dp))
        Text(
            text = stringResource(R.string.imagegen_reference_keep),
            style = MaterialTheme.typography.labelMedium,
            color = tint,
        )
    }
}

/**
 * 条里的一张缩略图：左下角序号（= 描述里的「图N」），右上角 ✕。
 *
 * ✕ 画在格子内部而不是用负偏移探出去 —— 超出父级范围的部分收不到点击。
 */
@Composable
private fun StripThumb(
    image: Attachment,
    number: Int,
    enabled: Boolean,
    onOpen: () -> Unit,
    onCite: (() -> Unit)?,
    onRemove: () -> Unit,
) {
    val colors = LocalChatColors.current
    val shape = SketchShapes.Small
    val bitmap = rememberAttachmentImage(image, 192)
    Box(Modifier.size(ThumbCell)) {
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .size(ThumbSize)
                .hardShadow(shape, offsetX = 2.dp, offsetY = 2.dp)
                .clip(shape)
                .background(colors.fieldBackground)
                .crayonBorder(shape, colors.crayonLine, width = 1.dp, wobble = 0.5f)
                .clickable(onClickLabel = stringResource(R.string.imagegen_reference_preview), onClick = onOpen),
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = stringResource(R.string.imagegen_reference_label, number),
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
            NumberBadge(
                number = number,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(3.dp)
                    .then(
                        if (onCite != null) {
                            Modifier.clickable(
                                enabled = enabled,
                                onClickLabel = stringResource(R.string.imagegen_cite_tap_hint, number),
                                onClick = onCite,
                            )
                        } else Modifier,
                    ),
                size = 20.dp,
                textSize = 11,
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .size(24.dp)
                .hardShadow(CircleShape, offsetX = 1.dp, offsetY = 2.dp)
                .clip(CircleShape)
                .background(colors.card)
                .crayonBorder(CircleShape, colors.crayonLine, width = 1.dp, wobble = 0.4f)
                .clickable(enabled = enabled, role = Role.Button, onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = AppIcons.Close,
                contentDescription = stringResource(R.string.imagegen_reference_remove),
                tint = if (enabled) colors.processText else colors.placeholder,
                modifier = Modifier.size(12.dp),
            )
        }
    }
}

@Composable
private fun NumberBadge(number: Int, modifier: Modifier, size: Dp, textSize: Int) {
    Box(
        modifier = modifier
            .heightIn(min = size)
            .widthIn(min = size)
            .background(Color(0xA814161E), RoundedCornerShape(size / 2)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = number.toString(),
            color = Color.White,
            fontSize = textSize.sp,
            fontWeight = FontWeight.SemiBold,
            lineHeight = textSize.sp,
            modifier = Modifier.padding(horizontal = size / 4),
        )
    }
}

@Composable
private fun AddTile(enabled: Boolean, onClick: () -> Unit) {
    val colors = LocalChatColors.current
    val dash = if (enabled) colors.actionText else colors.outline
    Box(Modifier.size(ThumbCell)) {
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .size(ThumbSize)
                .clip(SketchShapes.Small)
                .background(colors.fieldBackground.copy(alpha = 0.55f))
                .drawBehind {
                    val stroke = 1.5.dp.toPx()
                    drawRoundRect(
                        color = dash,
                        topLeft = Offset(stroke / 2, stroke / 2),
                        size = Size(size.width - stroke, size.height - stroke),
                        cornerRadius = CornerRadius(10.dp.toPx()),
                        style = Stroke(stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx()))),
                    )
                }
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = AppIcons.Add,
                contentDescription = stringResource(R.string.imagegen_reference_add),
                tint = if (enabled) MaterialTheme.colorScheme.onSurface else colors.placeholder,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

/**
 * 点开一张参考图：大图 + 它在描述里叫什么（图N）+ 引用 / 前移 / 后移 / 移除。
 *
 * [index] 由宿主持有 —— 前移 / 后移之后它跟着那张图走，弹窗不关。
 */
@Composable
internal fun ReferencePreviewDialog(
    images: List<Attachment>,
    index: Int,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onCite: () -> Unit,
    onMove: (Int) -> Unit,
    onRemove: () -> Unit,
) {
    val image = images.getOrNull(index)
    if (image == null) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    val bitmap = rememberAttachmentImage(image, 1080)
    val number = index + 1
    JournalImageViewer(
        title = stringResource(R.string.imagegen_reference_preview),
        subtitle = image.name,
        count = "$number/${images.size}",
        onDismiss = onDismiss,
        footer = {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ReferenceViewerAction(
                    text = stringResource(R.string.imagegen_reference_cite, number),
                    emphasized = true,
                    enabled = enabled,
                    onClick = onCite,
                )
                ReferenceViewerAction(
                    text = stringResource(R.string.imagegen_reference_move_prev),
                    icon = AppIcons.ChevronLeft,
                    enabled = enabled && index > 0,
                    onClick = { onMove(-1) },
                )
                ReferenceViewerAction(
                    text = stringResource(R.string.imagegen_reference_move_next),
                    icon = AppIcons.ChevronRight,
                    enabled = enabled && index < images.lastIndex,
                    onClick = { onMove(1) },
                )
                ReferenceViewerAction(
                    text = stringResource(R.string.imagegen_reference_drop),
                    icon = AppIcons.Trash,
                    destructive = true,
                    enabled = enabled,
                    onClick = onRemove,
                )
            }
        },
    ) { scale ->
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = stringResource(R.string.imagegen_reference_label, number),
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                },
                contentScale = ContentScale.Fit,
            )
        } else {
            Icon(
                imageVector = AppIcons.Image,
                contentDescription = stringResource(R.string.imagegen_reference_label, number),
                modifier = Modifier.align(Alignment.Center).size(28.dp),
            )
        }
    }
}

@Composable
private fun ReferenceViewerAction(
    text: String,
    enabled: Boolean,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    emphasized: Boolean = false,
    destructive: Boolean = false,
) {
    val ink = LocalContentColor.current
    val foreground = when {
        !enabled -> ink.copy(alpha = 0.5f)
        destructive -> Color(0xFFFFB3A5)
        else -> ink
    }
    val background = when {
        destructive && enabled -> Color(0xFF492C27)
        emphasized -> ink.copy(alpha = 0.15f)
        else -> ink.copy(alpha = 0.07f)
    }
    Row(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .crayonPressable(
                shape = SketchShapes.Chip,
                background = background,
                onClick = onClick,
                shadow = false,
                borderWidth = 1.dp,
                borderColor = foreground.copy(alpha = if (enabled) 0.7f else 0.32f),
                enabled = enabled,
            )
            .padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = foreground, modifier = Modifier.size(16.dp))
        }
        Text(text, style = MaterialTheme.typography.labelMedium, color = foreground)
    }
}

/**
 * 用户气泡里这一轮用过的参考图：只有一张就放大一点（64dp，不标序号），
 * 多张则排成带序号的小方块（超过 5 张的折成「+N」）。
 */
@Composable
internal fun ReferenceBubbleThumbs(
    images: List<Attachment>,
    onOpen: ((List<Attachment>, Attachment) -> Unit)? = null,
) {
    if (images.isEmpty()) return
    if (images.size == 1) {
        BubbleThumb(images[0], number = null, size = 64.dp, onClick = onOpen?.let { cb -> { cb(images, images[0]) } })
        return
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        images.take(BubbleThumbLimit).forEachIndexed { index, image ->
            BubbleThumb(image, number = index + 1, size = 42.dp, onClick = onOpen?.let { cb -> { cb(images, image) } })
        }
        val more = images.size - BubbleThumbLimit
        if (more > 0) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(SoftShape)
                    .background(LocalChatColors.current.onUserBubble.copy(alpha = 0.16f))
                    .then(
                        if (onOpen != null) Modifier.clickable { onOpen(images, images[BubbleThumbLimit]) } else Modifier,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "+$more",
                    style = MaterialTheme.typography.labelMedium,
                    color = LocalChatColors.current.onUserBubble,
                )
            }
        }
    }
}

private const val BubbleThumbLimit = 5

@Composable
private fun BubbleThumb(image: Attachment, number: Int?, size: Dp, onClick: (() -> Unit)? = null) {
    val bitmap = rememberAttachmentImage(image, 192)
    Box(
        Modifier
            .size(size)
            .clip(SoftShape)
            .background(LocalChatColors.current.fieldBackground)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = stringResource(R.string.imagegen_reference_preview),
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
        if (number != null) NumberBadge(number, Modifier.align(Alignment.BottomStart).padding(3.dp), size = 16.dp, textSize = 10)
    }
}

@Preview(name = "Reference strip · day", locale = "zh", widthDp = 390)
@Preview(name = "Reference strip · night", locale = "zh", widthDp = 390, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ReferenceStripPreview() {
    val samples = remember {
        listOf(0xFFE7D6C4.toInt(), 0xFFD9E3D8.toInt(), 0xFFD7DEE8.toInt())
            .mapIndexed { index, color ->
                val bmp = android.graphics.Bitmap.createBitmap(16, 16, android.graphics.Bitmap.Config.ARGB_8888).apply {
                    eraseColor(color)
                }
                val bytes = java.io.ByteArrayOutputStream().use { out ->
                    bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
                    out.toByteArray()
                }
                Attachment(
                    kind = Attachment.Kind.IMAGE,
                    name = "sample-${index + 1}.png",
                    mime = "image/png",
                    data = Base64.encodeToString(bytes, Base64.NO_WRAP),
                )
            }
    }
    SimpleChatTheme {
        Box(Modifier.paper().padding(16.dp)) {
            ReferenceStrip(samples, keep = true, enabled = true, onKeepChange = {}, onOpen = {}, onRemove = {}, onAdd = {})
        }
    }
}
