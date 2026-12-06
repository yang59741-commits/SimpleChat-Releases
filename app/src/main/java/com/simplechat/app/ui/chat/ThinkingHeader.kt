package com.simplechat.app.ui.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.data.Res
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.PillShape
import com.simplechat.app.ui.common.CrayonScribble
import com.simplechat.app.ui.common.rememberElapsedSeconds
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.common.textShimmer
import com.simplechat.app.ui.theme.LocalChatColors

/**
 * 思考栏的**唯一**标题行 —— 两个协议通道共用。
 *
 * ### 为什么要有这个文件
 *
 * 同一件事（"思考过没有、用了多久"）原先在两个面板里各写了一套：
 * 扩展通道（`TimelinePanel`）是「🧠 已思考（用时 3 秒）」，OpenAI 通道
 * （`ProcessPanel`）是「已深度思考 · 3 秒」且没有图标、左边还差 8dp。
 * 同一个 App 里同一行信息两种长相，看起来像两个功能。
 *
 * 现在措辞、图标、间距、点击热区只有一份（[thinkingLabel] 管措辞）。
 * 两个面板各自的**差异**只留在该留的地方：扩展通道多出搜索/浏览步骤，
 * OpenAI 通道只有纯思维链。
 *
 * @param label    标题文案，用 [thinkingLabel] 生成。
 * @param running  还在思考 / 处理中：蜡笔线一笔笔画出来、文字流光。
 * @param enabled  能否点开折叠区。联网思考允许在流式期间手动展开。
 */
@Composable
internal fun ThinkingHeader(
    label: String,
    expanded: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
    running: Boolean = !enabled,
    settled: Boolean = !running,
    modifier: Modifier = Modifier,
    reasoningTimerStartedAt: Long? = null,
) {
    val colors = LocalChatColors.current
    val motion = rememberMotionEnabled()

    // demo `.proc.sum.fresh`：只在最终收口（非中间搜索切换）时轻柔淡入一次，避免反复 0→1 闪烁。
    val fade = remember { Animatable(1f) }
    var sawRunning by remember { mutableStateOf(running) }
    var fadedOnSettle by remember { mutableStateOf(false) }
    LaunchedEffect(running, settled, motion) {
        if (running) {
            sawRunning = true
            if (fade.value != 1f) fade.snapTo(1f)
        } else if (sawRunning && settled && !fadedOnSettle) {
            fadedOnSettle = true
            if (motion) {
                fade.snapTo(0.35f)
                fade.animateTo(1f, tween(320))
            } else {
                fade.snapTo(1f)
            }
        }
    }

    /*
     * demo 的过程线：
     * - 进行中（`.thk .h`）：一根一笔画出来的蜡笔波浪线 + 13.5sp 过程色文字，文字上扫一道主题色流光；
     * - 结束后（`.proc.sum`）：收成一行更浅的 12.5sp 小字「✦ 已思考 3 秒 ⌄」，点开看思考内容。
     */
    Row(
        modifier = modifier
            .clip(PillShape)
            .clickable(enabled = enabled, onClick = onToggle)
            .padding(horizontal = 8.dp, vertical = 4.dp)
            // 往左顶回 8dp：让**图标**的左缘与正文左边界对齐。
            // （只是视觉左移，不改变布局宽度 —— 用 offset 而不是负 padding）
            .offset(x = (-8).dp)
            .graphicsLayer { alpha = fade.value },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (running) 6.dp else 4.dp),
    ) {
        if (running) {
            CrayonScribble(color = colors.processText)
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.5.sp),
                color = colors.processText,
                modifier = Modifier.textShimmer(color = MaterialTheme.colorScheme.primary, active = true),
            )
            if (reasoningTimerStartedAt != null) {
                ThinkingElapsedText(startedAt = reasoningTimerStartedAt, color = colors.placeholder)
            }
        } else {
            val quiet = colors.placeholder
            Icon(
                imageVector = AppIcons.Brain,
                contentDescription = null,
                tint = quiet,
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.5.sp),
                color = quiet,
            )
            // Show the arrow whenever the panel supports manual folding, including search streams.
            if (enabled) {
                Icon(
                    imageVector = AppIcons.ChevronDown,
                    contentDescription = stringResource(
                        if (expanded) R.string.process_collapse else R.string.process_expand,
                    ),
                    tint = quiet,
                    modifier = Modifier
                        .size(13.dp)
                        .rotate(if (expanded) 180f else 0f),
                )
            }
        }
        if (running && enabled) {
            Icon(
                imageVector = if (expanded) AppIcons.ChevronUp else AppIcons.ChevronDown,
                contentDescription = stringResource(
                    if (expanded) R.string.process_collapse else R.string.process_expand,
                ),
                tint = colors.processText,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

/** 独立秒表重组作用域：仅在整秒递增时重绘这一小段文字，不触发整行与流光/涂鸦重组。 */
@Composable
private fun ThinkingElapsedText(startedAt: Long, color: Color) {
    val seconds = rememberElapsedSeconds(startedAt = startedAt)
    Text(
        text = "· ${seconds}s",
        style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.5.sp, fontFeatureSettings = "tnum"),
        color = color,
    )
}

/**
 * 思考栏标题文案 —— **两个通道共用这一套措辞**。
 *
 * 改为 `Res.get` 而不是 `stringResource`：调用点要传字符串给 [ThinkingHeader]，
 * 而在组合外取字符串更省事（[Res.get] 内部走 `LocalContext`，见它的实现）。
 */
internal fun thinkingLabel(
    running: Boolean,
    seconds: Long?,
    stopped: Boolean = false,
): String = when {
    running -> Res.get(R.string.thinking_running)
    stopped -> Res.get(R.string.thinking_stopped)
    seconds != null -> Res.get(R.string.thinking_done_seconds, seconds)
    else -> Res.get(R.string.thinking_done)
}
