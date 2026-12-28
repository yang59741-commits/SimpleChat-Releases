package com.simplechat.app.ui.adventure

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.ui.chat.ChatViewModel
import com.simplechat.app.ui.chat.ReasoningLevel
import com.simplechat.app.ui.common.AppSwitch
import com.simplechat.app.ui.common.DashedDivider
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftLineWidth
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.performToggle
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.theme.LocalChatColors

@Composable
internal fun AdventurePlusPanel(
    vm: ChatViewModel,
    stored: StoredSettings,
    onToggleStickers: (Boolean) -> Unit,
) {
    val colors = LocalChatColors.current
    val haptic = LocalHapticFeedback.current
    val stats = vm.contextStats
    val ratio = stats.ratio.coerceIn(0f, 1f)
    val ringColor = when {
        ratio >= 0.9f -> colors.danger
        ratio >= 0.75f -> colors.warning
        else -> MaterialTheme.colorScheme.primary
    }
    val supportsThinking = vm.settings.model.supportsThinking
    val currentLevel = vm.settings.reasoningLevel

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 2.dp)
            .hardShadow(SketchShapes.Card, offsetX = 2.dp, offsetY = 3.dp, cacheMask = false)
            .background(colors.card, SketchShapes.Card)
            .crayonBorder(SketchShapes.Card, color = colors.softLine, width = SoftLineWidth, seed = 13)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 1) 上下文占用圆环行
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.adventure_plus_context),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "${stats.percent}%",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = if (ratio >= 0.75f) ringColor else colors.processText,
                )
            }
            AdventureContextRing(
                ratio = ratio,
                color = ringColor,
                trackColor = colors.outline,
                size = 26.dp,
            )
        }

        DashedDivider()

        // 2) 思考程度 4 档行
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.adventure_plus_thinking),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Row(
                modifier = Modifier
                    .weight(1f)
                    .alpha(if (supportsThinking) 1f else 0.45f),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val options = remember {
                    listOf(
                        ReasoningLevel.OFF to R.string.adventure_think_off,
                        ReasoningLevel.LOW to R.string.adventure_think_low,
                        ReasoningLevel.MEDIUM to R.string.adventure_think_medium,
                        ReasoningLevel.HIGH to R.string.adventure_think_high,
                    )
                }
                options.forEach { (level, labelRes) ->
                    val selected = currentLevel == level
                    val primary = MaterialTheme.colorScheme.primary
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 40.dp)
                            .clickable(
                                enabled = supportsThinking,
                                role = Role.Button,
                                onClick = {
                                    vm.updateSettings(vm.settings.copy(reasoningLevel = level))
                                },
                            )
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(labelRes),
                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.5.sp),
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            color = if (selected) colors.sayText else colors.processText,
                            maxLines = 1,
                            textAlign = TextAlign.Center,
                        )
                        if (selected) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .width(22.dp)
                                    .height(3.dp)
                                    .rotate(-2f)
                                    .background(primary, RoundedCornerShape(3.dp)),
                            )
                        }
                    }
                }
            }
        }

        DashedDivider()

        // 3) 主动发表情开关行
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(
                    value = stored.assistantStickersEnabled,
                    role = Role.Switch,
                    onValueChange = { next ->
                        haptic.performToggle(next)
                        onToggleStickers(next)
                    },
                )
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.adventure_plus_sticker),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            AppSwitch(
                checked = stored.assistantStickersEnabled,
                onCheckedChange = null,
            )
        }
    }
}

@Composable
private fun AdventureContextRing(
    ratio: Float,
    color: Color,
    trackColor: Color,
    size: Dp,
) {
    Canvas(modifier = Modifier.size(size)) {
        val strokePx = 3.dp.toPx()
        val inset = strokePx / 2f
        val arcSize = Size(this.size.width - strokePx, this.size.height - strokePx)
        drawArc(
            color = trackColor,
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(width = strokePx, cap = StrokeCap.Round),
        )
        val sweep = ratio.coerceIn(0f, 1f) * 360f
        if (sweep > 0f) {
            drawArc(
                color = color,
                startAngle = -90f,
                sweepAngle = sweep,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round),
            )
        }
    }
}
