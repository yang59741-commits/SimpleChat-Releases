package com.simplechat.app.ui.chat

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.ProgressRing
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.crayonPressable
import androidx.compose.foundation.layout.RowScope
import androidx.compose.ui.text.TextStyle

/** demo `.chip` 的 `border-radius: 14px 12px 15px 12px`。 */
private val ChipShape = SketchShape(14.dp to 14.dp, 12.dp to 12.dp, 15.dp to 15.dp, 12.dp to 12.dp)

/**
 * 胶囊上方的小签（demo `.chip.sk`）：纸底 + 细蜡笔边；打开时换成浅柿色底、说话色字。
 * `content` 拿到当前该用的前景色。
 */
@Composable
internal fun ComposerChip(
    on: Boolean,
    onClick: () -> Unit,
    seed: Int,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    borderColor: Color = LocalChatColors.current.crayonLine,
    content: @Composable RowScope.(Color) -> Unit,
) {
    val colors = LocalChatColors.current
    Row(
        modifier = modifier
            .heightIn(min = 30.dp)
            .crayonPressable(
                shape = ChipShape,
                enabled = enabled,
                background = if (on) colors.capsuleSelected else colors.card,
                onClick = onClick,
                shadow = false,
                borderWidth = 1.6.dp,
                borderColor = borderColor,
                seed = seed,
            )
            .padding(horizontal = 11.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        content(when {
            !enabled -> colors.placeholder
            on -> colors.sayText
            else -> MaterialTheme.colorScheme.onBackground
        })
    }
}

internal val ChipTextStyle: TextStyle
    @Composable get() = MaterialTheme.typography.labelLarge.copy(fontSize = 13.5.sp)

/** Remote MCP 工具按需开关。 */
@Composable
internal fun McpToolsChip(enabled: Boolean, onClick: () -> Unit) {
    val label = stringResource(R.string.mcp_chip_label)
    ComposerChip(
        on = enabled,
        onClick = onClick,
        seed = 23,
    ) { content ->
        Icon(AppIcons.Sliders, contentDescription = null, tint = content, modifier = Modifier.size(15.dp))
        Text(text = label, style = ChipTextStyle, color = content, maxLines = 1)
    }
}

@Composable
internal fun rememberCompactingPulse(active: Boolean): State<Float>? =
    if (active && rememberMotionEnabled()) {
        rememberInfiniteTransition(label = "compactPulse").animateFloat(
            initialValue = 1f,
            targetValue = 0.35f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "compactPulseAlpha",
        )
    } else {
        null
    }

/** 输入栏只显示占用环。中心点表示已有压缩记录，压缩中沿用呼吸动效。 */
@Composable
internal fun ContextMeterRing(
    stats: ContextStats,
    compacting: Boolean,
    expanded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val primaryColor = MaterialTheme.colorScheme.primary
    val accent = when {
        stats.ratio >= 0.9f -> colors.danger
        stats.ratio >= 0.75f -> colors.warning
        else -> primaryColor
    }
    val meterDescription = stringResource(
        if (compacting) R.string.compact_running else R.string.stats_context_usage,
    )
    val compactPulse = rememberCompactingPulse(compacting)
    Box(
        modifier = modifier
            .size(30.dp)
            .guideAnchor(GuideTarget.StatsEntry)
            .semantics {
                contentDescription = meterDescription
                stateDescription = "${stats.percent}%"
                selected = expanded
            }
            .crayonPressable(
                shape = CircleShape,
                background = Color.Transparent,
                onClick = onClick,
                shadow = false,
                borderWidth = 0.dp,
            ),
        contentAlignment = Alignment.Center,
    ) {
        ProgressRing(
            progress = stats.ratio,
            color = accent,
            trackColor = colors.outline,
            size = 14.dp,
            strokeWidth = 2.dp,
            modifier = if (compactPulse != null) {
                Modifier.graphicsLayer { alpha = 0.55f + 0.45f * compactPulse.value }
            } else {
                Modifier
            },
        )
        if (stats.hasCompaction || compacting) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .then(
                        if (compactPulse != null) {
                            Modifier.graphicsLayer {
                                val pulse = compactPulse.value
                                alpha = pulse
                                val scale = 0.85f + 0.25f * pulse
                                scaleX = scale
                                scaleY = scale
                            }
                        } else {
                            Modifier
                        },
                    )
                    .background(primaryColor, CircleShape),
            )
        }
    }
}
