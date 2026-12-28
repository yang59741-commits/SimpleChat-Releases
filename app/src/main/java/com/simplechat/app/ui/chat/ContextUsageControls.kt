package com.simplechat.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.JournalDialogAction
import com.simplechat.app.ui.common.SoftLineWidth
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.theme.LocalChatColors

internal data class UsageSegment(
    val label: String,
    val tokens: Int,
    val color: Color,
)

private val ModelWindowPresets = listOf(32_000, 64_000, 128_000, 200_000, 256_000, 512_000, 1_000_000)

@Composable
internal fun ModelWindowEditDialog(
    model: ModelInfo,
    onSelect: (Int?) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalChatColors.current
    JournalDialog(onDismissRequest = onDismiss) {
        Text(
            text = stringResource(R.string.context_model_window_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.size(6.dp))
        Text(
            text = stringResource(R.string.context_model_window_hint, model.displayName),
            style = MaterialTheme.typography.bodySmall,
            color = colors.processText,
        )
        Spacer(Modifier.size(12.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ModelWindowPresets.forEach { preset ->
                val label = if (preset >= 1_000_000) "1M" else "${preset / 1_000}K"
                CapsuleButton(
                    text = label,
                    selected = model.isKnownWindow && model.contextWindow == preset,
                    onClick = { onSelect(preset) },
                )
            }
        }
        Spacer(Modifier.size(14.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            JournalDialogAction(
                text = stringResource(R.string.context_model_window_reset),
                onClick = { onSelect(null) },
            )
            JournalDialogAction(
                text = stringResource(R.string.action_close),
                onClick = onDismiss,
            )
        }
    }
}

/** 线性分段占用条。只读，不可拖。 */
@Composable
internal fun UsageBar(
    ratio: Float,
    segments: List<UsageSegment> = emptyList(),
    markRatio: Float? = null,
) {
    val colors = LocalChatColors.current
    val accent = when {
        ratio >= 0.9f -> colors.danger
        ratio >= 0.75f -> colors.warning
        else -> MaterialTheme.colorScheme.primary
    }
    val fillRatio = ratio.coerceIn(0f, 1f)
    val positiveSegments = segments.filter { it.tokens > 0 }
    // 手账风的进度条：输入框底色的浅槽 + 一圈细蜡笔边，里面一段实心/分段色（demo `.rpill` 那种纸条感）
    val track = RoundedCornerShape(6.dp)
    Box(modifier = Modifier.fillMaxWidth().height(12.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(12.dp)
                .clip(track)
                .background(colors.fieldBackground),
        ) {
            if (fillRatio > 0f) {
                if (positiveSegments.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth(fillRatio)
                            .fillMaxHeight(),
                    ) {
                        positiveSegments.forEach { segment ->
                            Box(
                                modifier = Modifier
                                    .weight(segment.tokens.toFloat())
                                    .fillMaxHeight()
                                    .background(segment.color),
                            )
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fillRatio)
                            .fillMaxHeight()
                            .background(accent),
                    )
                }
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(12.dp)
                .crayonBorder(track, color = colors.softLine, width = SoftLineWidth, seed = 21),
        )
        // 自动压缩线：一道细竖线，用户一眼看出离压缩还有多远
        if (markRatio != null && markRatio > 0f) {
            Box(modifier = Modifier.fillMaxWidth(markRatio.coerceIn(0f, 1f)).height(12.dp)) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .width(2.dp)
                        .height(12.dp)
                        .background(colors.crayonLine.copy(alpha = 0.65f)),
                )
            }
        }
    }
}

@Composable
internal fun ContextSettingRow(
    label: String,
    value: String,
    trailingIcon: ImageVector,
    onClick: () -> Unit,
    highlighted: Boolean = false,
    warning: Boolean = false,
) {
    val colors = LocalChatColors.current
    val valueColor = when {
        warning -> colors.warningText
        highlighted -> colors.sayText
        else -> MaterialTheme.colorScheme.onSurface
    }
    val iconColor = when {
        warning -> colors.warningText
        highlighted -> MaterialTheme.colorScheme.primary
        else -> colors.placeholder
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = colors.processText,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(
            imageVector = trailingIcon,
            contentDescription = null,
            tint = iconColor,
            modifier = Modifier.size(14.dp),
        )
    }
}

@Composable
internal fun StatRow(label: String, value: String) {
    val colors = LocalChatColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = colors.processText,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
