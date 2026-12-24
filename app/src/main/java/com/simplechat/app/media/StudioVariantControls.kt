package com.simplechat.app.media

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.chat.rememberAttachmentImageState
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.LoadedImage
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.TabularNumbers
import kotlin.math.abs

/** 安静的内联版本切换器 `‹ n/m ›`，点击页码直接展开/收起下方缩略图条。 */
@Composable
internal fun StudioInlineVariantSwitcher(
    index: Int,
    count: Int,
    expanded: Boolean,
    onChange: (Int) -> Unit,
    onToggleExpanded: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (count < 2) return
    val colors = LocalChatColors.current
    val label = stringResource(R.string.studio_variant_position, index + 1, count)
    val toggleLabel = stringResource(if (expanded) R.string.studio_variant_close else R.string.studio_variant_open)
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(StudioToolGap),
    ) {
        StudioToolButton(
            icon = AppIcons.ChevronLeft,
            description = stringResource(R.string.msg_variant_prev),
            enabled = index > 0,
            onClick = { onChange(index - 1) },
        )
        Box(
            modifier = Modifier
                .widthIn(min = 34.dp)
                .height(40.dp)
                .background(if (pressed) colors.fieldBackground else Color.Transparent, StudioToolShape)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    role = Role.Button,
                    onClickLabel = toggleLabel,
                    onClick = onToggleExpanded,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "${index + 1}/$count",
                modifier = Modifier.clearAndSetSemantics { contentDescription = label },
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp).merge(TabularNumbers),
                color = colors.processText,
                maxLines = 1,
                textAlign = TextAlign.Center,
            )
        }
        StudioToolButton(
            icon = AppIcons.ChevronRight,
            description = stringResource(R.string.msg_variant_next),
            enabled = index < count - 1,
            onClick = { onChange(index + 1) },
        )
    }
}

@Composable
internal fun StudioVariantThumbnailStrip(
    variants: List<ImageGeneration>,
    index: Int,
    onChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val strip = rememberLazyListState(initialFirstVisibleItemIndex = index)
    LaunchedEffect(index, variants.size) {
        val layout = strip.layoutInfo
        val item = layout.visibleItemsInfo.firstOrNull { it.index == index }
        if (item == null || item.offset < 0 || item.offset + item.size > layout.viewportEndOffset) {
            strip.scrollToItem(index)
        }
    }
    LazyRow(
        modifier = modifier.selectableGroup(),
        state = strip,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(variants, key = { _, record -> record.id }) { i, record ->
            StudioVariantThumbnail(record, i + 1, i == index) { if (i != index) onChange(i) }
        }
    }
}

@Composable
private fun StudioVariantThumbnail(record: ImageGeneration, number: Int, selected: Boolean, onClick: () -> Unit) {
    val colors = LocalChatColors.current
    val state = record.image?.let { rememberAttachmentImageState(it, 160) } ?: LoadedImage.Missing
    val status = stringResource(when (record.status) {
        ImageGenerationStatus.RUNNING -> R.string.studio_variant_running
        ImageGenerationStatus.FAILED -> R.string.studio_variant_failed
        ImageGenerationStatus.STOPPED -> R.string.studio_variant_stopped
        ImageGenerationStatus.INTERRUPTED -> R.string.studio_variant_interrupted
        ImageGenerationStatus.SUCCEEDED -> when (state) {
            LoadedImage.Loading -> R.string.studio_variant_loading
            LoadedImage.Missing -> R.string.studio_variant_missing
            is LoadedImage.Ready -> R.string.studio_variant_ready
        }
    })
    val description = stringResource(R.string.studio_variant_description, number, status)
    val shape = SketchShapes.Small
    Box(
        modifier = Modifier
            .size(60.dp)
            .clip(shape)
            .background(colors.fieldBackground)
            .crayonBorder(shape, if (selected) colors.sayText else colors.outline, if (selected) 2.dp else 1.4.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.fillMaxSize().clearAndSetSemantics { contentDescription = description }, contentAlignment = Alignment.Center) {
            if (state is LoadedImage.Ready) {
                Image(state.bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Text(
                    status,
                    color = if (record.status == ImageGenerationStatus.FAILED) colors.dangerText else colors.processText,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(bottom = 16.dp),
                )
            }
            Text(
                text = number.toString(),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp).merge(TabularNumbers),
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(4.dp)
                    .background(Color(0xB3121212), RoundedCornerShape(9.dp))
                    .padding(horizontal = 6.dp, vertical = 1.dp),
            )
        }
    }
}

@Composable
internal fun StudioVariantArtwork(
    bitmap: ImageBitmap,
    group: StudioTurnGroup,
    index: Int,
    previousIndex: Int?,
    onChange: (Int) -> Unit,
) {
    val current = group.variants[index]
    val previous = previousIndex?.let { group.variants[it] }
    val changeVersion by rememberUpdatedState(onChange)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var holding by remember(current.id, previous?.id) { mutableStateOf(false) }
    // 只在长按期间读取上一版的采样图。松手即回到原图，不修改当前版本。
    val comparison = if (holding) previous?.image?.let { rememberAttachmentImageState(it, 768) } else null
    Image(
        bitmap = comparison?.bitmapOrNull ?: bitmap,
        contentDescription = stringResource(R.string.imagegen_image_a11y),
        contentScale = if (comparison is LoadedImage.Ready) ContentScale.Fit else ContentScale.Crop,
        // 手势放在星标下方的图片上。轻点仍交给外层卡片，纵向拖动交给列表。
        modifier = Modifier.fillMaxSize()
            .pointerInput(current.id, index, group.variants.size, rtl) {
                var distance = 0f
                detectHorizontalDragGestures(
                    onDragStart = { distance = 0f },
                    onDragEnd = {
                        val next = if ((distance < 0f) != rtl) index + 1 else index - 1
                        if (abs(distance) >= 32.dp.toPx() && next in group.variants.indices) changeVersion(next)
                    },
                ) { _, delta -> distance += delta }
            }
            .pointerInput(current.id, previous?.id) {
                if (previous == null) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val press = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                    holding = true
                    try {
                        do {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == press.id } ?: break
                            if (change.isConsumed) break
                            change.consume()
                        } while (change.pressed)
                    } finally {
                        holding = false
                    }
                }
            },
    )
    if (comparison != null) {
        Text(
            text = when (comparison) {
                LoadedImage.Loading -> stringResource(R.string.studio_variant_loading)
                LoadedImage.Missing -> stringResource(R.string.studio_variant_missing)
                is LoadedImage.Ready -> stringResource(R.string.studio_variant_peeking, checkNotNull(previousIndex) + 1)
            },
            color = Color.White,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(7.dp).background(Color(0xB3121212), SketchShapes.Chip)
                .padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}
