package com.simplechat.app.memory

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import com.simplechat.app.ui.theme.TabularNumbers
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val timelineTime = DateTimeFormatter.ofPattern("MM/dd HH:mm")
private const val BranchAspectRatio = 840f / 289f
private val MaxTimelineWidth = 448.dp
private val CappedTimelineStageWidth = MaxTimelineWidth - 6.dp

private data class LeafSlot(
    @DrawableRes val leafRes: Int,
    val leafAspect: Float,
    val leafWidthRatio: Float,
    /** Normalized attachment point on the bare branch image. */
    val attachX: Float,
    val attachY: Float,
    /** Normalized stem anchor inside the leaf sprite (where the stem meets the bark). */
    val stemX: Float,
    val stemY: Float,
    val above: Boolean,
    /** 以主叶片的中心定位图标，避开叶柄和右侧的副叶。 */
    val bladeX: Float,
    val bladeY: Float,
)

/**
 * Three botanical leaf slots along the living brown branch:
 * Slot 0 (left/oldest, yellow-green, below), Slot 1 (middle, fresh moss-green, above),
 * Slot 2 (right/newest, lush twin green sprout, below).
 */
private val BranchLeafSlots = listOf(
    LeafSlot(
        leafRes = R.drawable.memory_history_leaf_1,
        leafAspect = 220f / 257f,
        leafWidthRatio = 0.168f,
        attachX = 0.25f,
        attachY = 0.540f,
        stemX = 0.90f,
        stemY = 0.08f,
        above = false,
        bladeX = 0.44f,
        bladeY = 0.56f,
    ),
    LeafSlot(
        leafRes = R.drawable.memory_history_leaf_2,
        leafAspect = 220f / 260f,
        leafWidthRatio = 0.158f,
        attachX = 0.52f,
        attachY = 0.520f,
        stemX = 0.10f,
        stemY = 0.92f,
        above = true,
        bladeX = 0.52f,
        bladeY = 0.41f,
    ),
    LeafSlot(
        leafRes = R.drawable.memory_history_leaf_3,
        leafAspect = 220f / 241f,
        leafWidthRatio = 0.188f,
        attachX = 0.77f,
        attachY = 0.425f,
        stemX = 0.12f,
        stemY = 0.08f,
        above = false,
        bladeX = 0.66f,
        bladeY = 0.60f,
    ),
)

private data class BranchMetrics(
    val left: Dp,
    val width: Dp,
    val height: Dp,
)

private fun branchMetrics(stageWidth: Dp): BranchMetrics {
    val capped = stageWidth >= CappedTimelineStageWidth
    val left = if (capped) 0.dp else (-18).dp
    val width = (if (capped) stageWidth - 6.dp else stageWidth + 10.dp).coerceAtLeast(180.dp)
    return BranchMetrics(left = left, width = width, height = width / BranchAspectRatio)
}

internal fun memoryTimelineHeight(count: Int, stageWidth: Dp): Dp {
    val branchH = branchMetrics(stageWidth).height
    return if (count <= 0) branchH + 22.dp else branchH + 40.dp
}

@Composable
internal fun MemoryHistoryTimeline(
    history: List<MemoryUndoSnapshot>,
    enabled: Boolean,
    onUndo: (MemoryUndoSnapshot) -> Unit,
    modifier: Modifier = Modifier,
    artwork: MemoryArtwork = rememberMemoryArtwork(),
) {
    // 存储按撤回顺序排列，显示为左旧右新，最多 3 片叶子节点。
    val nodes = history.take(MemoryRules.MAX_UNDO_HISTORY).asReversed()
    var confirmFrom by remember(history) { mutableIntStateOf(-1) }
    val dark = LocalIsDarkTheme.current
    val artworkFilter = memoryNightArtworkFilter(dark)
    val shadowColor = if (dark) Color.Black else Color(0xFF2D2119)
    val shadowAlpha = if (dark) 0.40f else 0.16f

    // 右侧永远承载最新一次操作，较早操作依次向左展开：1 -> [右]，2 -> [中, 右]，3 -> [左, 中, 右]。
    val activeSlots = BranchLeafSlots.takeLast(nodes.size)

    BoxWithConstraints(
        modifier = Modifier
            .widthIn(max = MaxTimelineWidth)
            .then(modifier)
            .fillMaxWidth(),
    ) {
        val stageW = maxWidth
        val stageH = memoryTimelineHeight(nodes.size, stageW)
        val branch = branchMetrics(stageW)
        val branchLeft = branch.left
        val branchW = branch.width
        val branchH = branch.height
        val branchTop = if (nodes.isEmpty()) 0.dp else 28.dp

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(stageH)
                .clipToBounds(),
        ) {
            // Subtle branch shadow + bare hand-drawn storybook tree branch emerging from left margin
            val branchPainter = artwork[R.drawable.memory_history_branch]
            Image(
                painter = branchPainter,
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                colorFilter = ColorFilter.tint(shadowColor),
                modifier = Modifier
                    .align(AbsoluteAlignment.TopLeft)
                    .absoluteOffset(x = branchLeft, y = branchTop)
                    .wrapContentSize(align = AbsoluteAlignment.TopLeft, unbounded = true)
                    .size(branchW, branchH)
                    .graphicsLayer {
                        translationX = 1.5.dp.toPx()
                        translationY = 3.5.dp.toPx()
                        alpha = shadowAlpha
                    },
            )
            Image(
                painter = branchPainter,
                contentDescription = stringResource(R.string.memory_undo_history_btn),
                contentScale = ContentScale.FillBounds,
                colorFilter = artworkFilter,
                modifier = Modifier
                    .align(AbsoluteAlignment.TopLeft)
                    .absoluteOffset(x = branchLeft, y = branchTop)
                    .wrapContentSize(align = AbsoluteAlignment.TopLeft, unbounded = true)
                    .size(branchW, branchH)
                    .zIndex(1f),
            )

            if (nodes.isEmpty()) {
                Text(
                    text = stringResource(R.string.memory_timeline_empty_short),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 0.dp),
                )
            } else {
                nodes.forEachIndexed { index, step ->
                    val slot = activeSlots[index]
                    val leafW = (branchW * slot.leafWidthRatio).coerceIn(48.dp, 74.dp)
                    val leafH = leafW / slot.leafAspect
                    val leafLeft = (branchLeft + branchW * slot.attachX - leafW * slot.stemX)
                        .coerceIn(4.dp, (stageW - leafW - 4.dp).coerceAtLeast(4.dp))
                    val leafTop = (branchTop + branchH * slot.attachY - leafH * slot.stemY)
                        .coerceIn(2.dp, (stageH - leafH - 2.dp).coerceAtLeast(2.dp))
                    val leafPainter = artwork[slot.leafRes]

                    // Cutout generated green / yellow-green leaf attached directly to the branch bark
                    Image(
                        painter = leafPainter,
                        contentDescription = null,
                        contentScale = ContentScale.FillBounds,
                        colorFilter = ColorFilter.tint(shadowColor),
                        modifier = Modifier
                            .align(AbsoluteAlignment.TopLeft)
                            .absolutePadding(left = leafLeft, top = leafTop)
                            .size(leafW, leafH)
                            .zIndex(if (slot.above) 0.5f else 1.5f)
                            .graphicsLayer {
                                translationX = 1.dp.toPx()
                                translationY = 2.5.dp.toPx()
                                alpha = shadowAlpha
                            },
                    )
                    Image(
                        painter = leafPainter,
                        contentDescription = null,
                        contentScale = ContentScale.FillBounds,
                        colorFilter = artworkFilter,
                        modifier = Modifier
                            .align(AbsoluteAlignment.TopLeft)
                            .absolutePadding(left = leafLeft, top = leafTop)
                            .size(leafW, leafH)
                            .zIndex(if (slot.above) 0.8f else 2f),
                    )

                    val hitSize = (leafW * 0.8f).coerceIn(48.dp, 56.dp)
                    HistoryLeafButton(
                        step = step,
                        enabled = enabled,
                        dark = dark,
                        onClick = { confirmFrom = index },
                        modifier = Modifier
                            .align(AbsoluteAlignment.TopLeft)
                            .absolutePadding(
                                left = leafLeft + leafW * slot.bladeX - hitSize / 2,
                                top = leafTop + leafH * slot.bladeY - hitSize / 2,
                            )
                            .size(hitSize)
                            .zIndex(3f),
                    )
                }
            }
        }
    }

    if (confirmFrom >= 0 && confirmFrom < nodes.size) {
        val selected = nodes[confirmFrom]
        val count = nodes.size - confirmFrom
        val dismiss = { confirmFrom = -1 }
        JournalDialog(onDismissRequest = dismiss, modifier = Modifier.widthIn(max = 272.dp)) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconCircleButton(
                        icon = AppIcons.Close,
                        contentDescription = stringResource(R.string.action_cancel),
                        onClick = dismiss,
                        size = 44.dp,
                        outlined = true,
                    )
                    Text(
                        text = if (count == 1) stringResource(R.string.memory_timeline_confirm_one)
                        else stringResource(R.string.memory_timeline_confirm, count),
                        modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    IconCircleButton(
                        icon = AppIcons.Check,
                        contentDescription = stringResource(R.string.action_ok),
                        enabled = enabled,
                        onClick = {
                            dismiss()
                            onUndo(selected)
                        },
                        size = 44.dp,
                        background = MaterialTheme.colorScheme.primary,
                        tint = MaterialTheme.colorScheme.onPrimary,
                    )
                }
                Text(
                    text = leafDescription(selected),
                    style = MaterialTheme.typography.labelSmall.merge(TabularNumbers),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun shortLeafLabel(step: MemoryUndoSnapshot): String {
    val changed = step.changesAfter.size
    return when (step.kind) {
        MemoryUndoSnapshot.KIND_DELETE -> if (changed > 1) {
            stringResource(R.string.memory_timeline_delete_n, changed)
        } else {
            stringResource(R.string.memory_timeline_delete)
        }
        MemoryUndoSnapshot.KIND_ARCHIVE -> if (changed > 1) {
            stringResource(R.string.memory_timeline_archive_n, changed)
        } else {
            stringResource(R.string.memory_timeline_archive)
        }
        else -> stringResource(R.string.memory_timeline_consolidate)
    }
}

@Composable
private fun leafDescription(step: MemoryUndoSnapshot): String {
    val shortLabel = shortLeafLabel(step)
    val suffix = step.summary.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
    val time = if (step.createdAt > 0L) {
        " · " + timelineTime.format(Instant.ofEpochMilli(step.createdAt).atZone(ZoneId.systemDefault()))
    } else ""
    return "$shortLabel$suffix$time"
}

@Composable
private fun HistoryLeafButton(
    step: MemoryUndoSnapshot,
    enabled: Boolean,
    dark: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val description = leafDescription(step)
    val ink = Color(0xFF323A23)
    val wash = Color(0xFFE6F2AD).applyMemoryNightDim(dark)
    Box(
        modifier = modifier
            .clip(CircleShape)
            .semantics { contentDescription = description }
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClickLabel = stringResource(R.string.memory_undo_action),
                onClick = onClick,
            )
            .drawWithCache {
                // 仅在笔画下淡化叶脉，保留叶片本身的轮廓和颜色。
                val radius = 15.dp.toPx()
                val light = Brush.radialGradient(
                    0f to wash.copy(alpha = 0.90f),
                    0.52f to wash.copy(alpha = 0.80f),
                    1f to wash.copy(alpha = 0f),
                    radius = radius,
                )
                onDrawBehind { drawCircle(light, radius) }
            },
        contentAlignment = Alignment.Center,
    ) {
        when (step.kind) {
            MemoryUndoSnapshot.KIND_ARCHIVE -> MemoryZoneIcon(MemoryZone.WAREHOUSE, Modifier.size(22.dp))
            MemoryUndoSnapshot.KIND_DELETE -> Icon(AppIcons.Trash, null, Modifier.size(17.dp), tint = ink)
            else -> Icon(AppIcons.NotePen, null, Modifier.size(18.dp), tint = ink)
        }
    }
}
