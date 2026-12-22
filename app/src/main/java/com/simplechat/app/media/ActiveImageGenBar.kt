package com.simplechat.app.media

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.rememberElapsedSeconds
import com.simplechat.app.ui.theme.LocalChatColors
import kotlinx.coroutines.delay

/**
 * 切回主聊天页后的顶部轻浮生图进度条（复刻 `ActiveVoiceCallBar` 气质）：
 * - 生图进行中：显示 `正在画「…」… Ns`，点整条直达生图页，右侧可点停止；
 * - 刚画完时：轻震切换为 `画好啦，点击揭开`，点击直达查看并触发蜡笔揭开动画。
 */
@Composable
internal fun ActiveImageGenBar(
    onOpenRecord: (ImageGeneration) -> Unit,
    modifier: Modifier = Modifier,
    whenIdle: @Composable () -> Unit = {},
) {
    val context = LocalContext.current
    val controller = remember(context) { (context.applicationContext as App).container.imageGenerationController }
    val state by controller.state.collectAsState()
    val haptic = LocalHapticFeedback.current
    val colors = LocalChatColors.current

    val running = remember(state.records, state.pendingRequests) {
        (state.records + state.pendingRequests)
            .lastOrNull { it.status == ImageGenerationStatus.RUNNING }
    }
    var trackedRunningId by remember { mutableStateOf<String?>(null) }
    var recentlyDone by remember { mutableStateOf<ImageGeneration?>(null) }

    LaunchedEffect(running?.id, state.records) {
        if (running != null) {
            trackedRunningId = running.id
            recentlyDone = null
        } else {
            val prevId = trackedRunningId
            if (prevId != null) {
                val finished = state.records.firstOrNull { it.id == prevId && it.status in setOf(ImageGenerationStatus.SUCCEEDED, ImageGenerationStatus.FAILED) }
                trackedRunningId = null
                if (finished != null) {
                    recentlyDone = finished
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
            }
        }
    }

    val doneId = recentlyDone?.id
    LaunchedEffect(doneId) {
        if (doneId != null) {
            delay(12_000)
            if (recentlyDone?.id == doneId) recentlyDone = null
        }
    }

    val active = running ?: state.records.firstOrNull { it.id == doneId }
    if (active == null) {
        whenIdle()
        return
    }
    val isDone = running == null
    val failed = active.status == ImageGenerationStatus.FAILED
    val tint = if (failed) colors.dangerText else MaterialTheme.colorScheme.primary

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .crayonPressable(
                shape = SketchShapes.Pill,
                background = colors.card,
                borderColor = tint,
                borderWidth = 1.6.dp,
                onClick = {
                    if (isDone) recentlyDone = null
                    onOpenRecord(active)
                },
            )
            .padding(start = 14.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = if (failed) AppIcons.Info else if (isDone) AppIcons.CircleCheck else AppIcons.Image,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(18.dp),
        )
        val label = if (isDone) {
            stringResource(if (failed) R.string.studio_failed_bar else R.string.imagegen_done_bar)
        } else {
            val seconds = rememberElapsedSeconds(tickMs = 1000L, startedAt = active.createdAt)
            val snippet = if (active.isChatSticker) active.stickerLabel
            else (active.sketchNote.ifBlank { active.prompt }).trim().take(12)
            stringResource(R.string.imagegen_running_bar, snippet, seconds)
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (isDone) {
            IconCircleButton(
                icon = AppIcons.Close,
                contentDescription = stringResource(R.string.action_close),
                onClick = { recentlyDone = null },
                size = 30.dp,
                iconSize = 14.dp,
            )
        } else {
            IconCircleButton(
                icon = AppIcons.Stop,
                contentDescription = stringResource(R.string.input_stop),
                onClick = { controller.stop(active.id) },
                size = 30.dp,
                iconSize = 14.dp,
            )
        }
    }
}
