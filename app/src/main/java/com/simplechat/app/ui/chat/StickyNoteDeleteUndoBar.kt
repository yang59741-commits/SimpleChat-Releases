package com.simplechat.app.ui.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.notes.NoteDeleteUndoBatch
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.theme.LocalChatColors
import kotlinx.coroutines.delay

internal const val STICKY_DELETE_UNDO_DURATION_MS = 8_000L
private val UndoToastShape = SketchShape(14.dp to 14.dp, 16.dp to 16.dp, 13.dp to 13.dp, 17.dp to 17.dp)
internal fun undoRemainingMillis(
    batch: NoteDeleteUndoBatch,
    nowMillis: Long = System.currentTimeMillis(),
): Long = (batch.expiresAtMillis - nowMillis).coerceAtLeast(0L)

internal fun undoProgressFraction(
    batch: NoteDeleteUndoBatch,
    nowMillis: Long = System.currentTimeMillis(),
    totalDurationMs: Long = STICKY_DELETE_UNDO_DURATION_MS,
): Float {
    val span = (batch.expiresAtMillis - batch.createdAt).takeIf { it > 0L } ?: totalDurationMs
    if (span <= 0L) return 0f
    val remaining = undoRemainingMillis(batch, nowMillis)
    return (remaining.toFloat() / span.toFloat()).coerceIn(0f, 1f)
}

internal data class StickyUndoDisplayInfo(
    val count: Int,
    val isBatch: Boolean,
    val singleTitlePreview: String,
)

internal fun buildStickyUndoDisplayInfo(
    batch: NoteDeleteUndoBatch,
    maxTitleChars: Int = 12,
): StickyUndoDisplayInfo {
    val count = batch.deletedNotes.size
    val normalized = batch.deletedNotes.firstOrNull()?.content
        ?.trim()
        ?.replace(Regex("\\s+"), " ")
        .orEmpty()
    val preview = if (normalized.length > maxTitleChars) {
        normalized.take(maxTitleChars) + "…"
    } else {
        normalized
    }
    return StickyUndoDisplayInfo(
        count = count,
        isBatch = count > 1,
        singleTitlePreview = preview,
    )
}
/**
 * 模型直接删除便签后的 8 秒限时撤回条：
 * - 锚定墙钟 `batch.expiresAtMillis`，重组不会重置倒计时；
 * - 支持单条删除（`撤回`）与同轮多条合并删除（`撤回全部`）；
 * - 底部带平滑 2dp 倒计时进度条，到期自动触发 `onExpire(batch.batchId)`（便签仍保留在回收站 14 天）。
 */
@Composable
fun StickyNoteDeleteUndoBar(
    batch: NoteDeleteUndoBatch,
    onUndo: (String) -> Unit,
    onExpire: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentOnExpire by rememberUpdatedState(onExpire)
    if (batch.deletedNotes.isEmpty()) {
        LaunchedEffect(batch.batchId) { currentOnExpire(batch.batchId) }
        return
    }

    val ink = MaterialTheme.colorScheme.onSurface
    val paper = LocalChatColors.current.card
    val accent = MaterialTheme.colorScheme.inversePrimary
    val motion = rememberMotionEnabled()

    val info = remember(batch.batchId, batch.deletedNotes) {
        buildStickyUndoDisplayInfo(batch)
    }
    val progress = remember(batch.batchId, batch.expiresAtMillis) {
        Animatable(undoProgressFraction(batch))
    }

    LaunchedEffect(batch.batchId, batch.expiresAtMillis, motion) {
        val remaining = undoRemainingMillis(batch)
        if (remaining <= 0L) {
            progress.snapTo(0f)
            currentOnExpire(batch.batchId)
            return@LaunchedEffect
        }
        val initial = undoProgressFraction(batch)
        progress.snapTo(initial)
        if (motion) {
            progress.animateTo(
                targetValue = 0f,
                animationSpec = tween(
                    durationMillis = remaining.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                    easing = LinearEasing,
                ),
            )
        } else {
            delay(remaining)
            progress.snapTo(0f)
        }
        currentOnExpire(batch.batchId)
    }

    val messageText = if (info.isBatch) {
        stringResource(R.string.sticky_undo_deleted_batch, info.count)
    } else {
        stringResource(R.string.sticky_undo_deleted_single, info.singleTitlePreview)
    }
    val undoLabel = stringResource(
        if (info.isBatch) R.string.sticky_undo_action_batch else R.string.sticky_undo_action_single,
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(UndoToastShape)
                .background(ink, UndoToastShape),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = messageText,
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.5.sp, lineHeight = 19.sp),
                    color = paper,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = 8.dp),
                )
                Row(
                    modifier = Modifier
                        .heightIn(min = 44.dp)
                        .clip(ProposalBadgeShape)
                        .clickable(role = Role.Button) { onUndo(batch.batchId) }
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = AppIcons.Undo,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = undoLabel,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = accent,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                IconCircleButton(
                    icon = AppIcons.Close,
                    contentDescription = stringResource(R.string.sticky_undo_dismiss),
                    onClick = { currentOnExpire(batch.batchId) },
                    size = 28.dp,
                    iconSize = 14.dp,
                    background = Color.Transparent,
                    tint = paper.copy(alpha = 0.72f),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(paper.copy(alpha = 0.14f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress.value.coerceIn(0f, 1f))
                        .height(2.dp)
                        .background(accent.copy(alpha = 0.65f)),
                )
            }
        }
    }
}
