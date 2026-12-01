package com.simplechat.app.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.balance.QuotaStatus
import com.simplechat.app.ui.common.PillShape
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.theme.ChatColors
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.TabularNumbers

/**
 * 状态色只表示「状态」，序列（余额折线、日消耗柱）永远是主色；ok 跟随主题色，warn / danger 不随主题变。
 * 琥珀色用于轨道和图标，文字使用单独的高对比墨色。芯片与提示条同时呈现图形与文字。
 */
internal fun QuotaStatus.tone(colors: ChatColors, primary: Color): Color = when (this) {
    QuotaStatus.OK -> primary
    QuotaStatus.WARN -> colors.warning
    QuotaStatus.DANGER, QuotaStatus.EMPTY -> colors.danger
    QuotaStatus.STALE, QuotaStatus.BASE -> colors.actionText
}

@Composable
internal fun QuotaStatus.chipText(): String = stringResource(
    when (this) {
        QuotaStatus.OK -> R.string.quota_chip_ok
        QuotaStatus.WARN -> R.string.quota_chip_warn
        QuotaStatus.DANGER -> R.string.quota_chip_danger
        QuotaStatus.EMPTY -> R.string.quota_chip_empty
        QuotaStatus.STALE -> R.string.quota_chip_stale
        QuotaStatus.BASE -> R.string.quota_chip_base
    },
)

/** 16×16 网格上的状态图标：形状本身区分状态，不只靠颜色。 */
@Composable
internal fun QuotaStatusIcon(status: QuotaStatus, tone: Color, size: Dp = 14.dp) {
    Canvas(Modifier.size(size)) {
        val u = this.size.minDimension / 16f
        fun p(x: Float, y: Float) = Offset(x * u, y * u)
        fun line(w: Float) = Stroke(width = w * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val ink = Color.White
        when (status) {
            QuotaStatus.OK -> {
                drawCircle(tone, 7f * u, p(8f, 8f))
                val check = Path().apply { moveTo(4.8f * u, 8.2f * u); lineTo(7f * u, 10.4f * u); lineTo(11.2f * u, 6f * u) }
                drawPath(check, ink, style = line(1.6f))
            }
            QuotaStatus.WARN -> {
                val triangle = Path().apply {
                    moveTo(8f * u, 1.6f * u); lineTo(14.8f * u, 13.6f * u); lineTo(1.2f * u, 13.6f * u); close()
                }
                drawPath(triangle, tone, style = Fill)
                drawPath(triangle, tone, style = line(1.4f))
                // 琥珀底配深色符号，对比度够。
                val dark = Color(0xFF1A1A1A)
                drawLine(dark, p(8f, 6.2f), p(8f, 9.6f), 1.6f * u, StrokeCap.Round)
                drawLine(dark, p(8f, 11.6f), p(8f, 11.7f), 1.6f * u, StrokeCap.Round)
            }
            QuotaStatus.DANGER -> {
                drawCircle(tone, 7f * u, p(8f, 8f))
                drawLine(ink, p(8f, 4.6f), p(8f, 8.6f), 1.7f * u, StrokeCap.Round)
                drawLine(ink, p(8f, 11.2f), p(8f, 11.3f), 1.7f * u, StrokeCap.Round)
            }
            QuotaStatus.EMPTY -> {
                drawCircle(tone, 7f * u, p(8f, 8f))
                drawLine(ink, p(5.4f, 5.4f), p(10.6f, 10.6f), 1.6f * u, StrokeCap.Round)
                drawLine(ink, p(10.6f, 5.4f), p(5.4f, 10.6f), 1.6f * u, StrokeCap.Round)
            }
            QuotaStatus.STALE, QuotaStatus.BASE -> {
                drawCircle(tone, 6.2f * u, p(8f, 8f), style = line(1.5f))
                val hands = Path().apply { moveTo(8f * u, 4.6f * u); lineTo(8f * u, 8f * u); lineTo(10.2f * u, 9.4f * u) }
                drawPath(hands, tone, style = line(1.5f))
            }
        }
    }
}

@Composable
internal fun QuotaChip(status: QuotaStatus, text: String, modifier: Modifier = Modifier) {
    val colors = LocalChatColors.current
    val tone = status.tone(colors, MaterialTheme.colorScheme.primary)
    Row(
        modifier.clip(PillShape).background(lerp(colors.card, tone, 0.14f))
            .padding(start = 7.dp, end = 9.dp, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        QuotaStatusIcon(status, tone)
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = if (status == QuotaStatus.WARN) colors.warningText else MaterialTheme.colorScheme.onSurface,
        )
    }
}

/**
 * 一行额度仪表：名称 + 状态芯片；条（填充 = 已用）；大号剩余 + 「剩余 / 本轮总额」+ 已用 %；一句话说明。
 * [used] 为 null（基准未建立）时不画比例，避免给出假进度。
 */
@Composable
internal fun QuotaMeterRow(
    name: String,
    status: QuotaStatus,
    chip: String,
    used: Float?,
    big: String,
    unit: String,
    pct: String,
    note: String?,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val tone = status.tone(colors, MaterialTheme.colorScheme.primary)
    val description = stringResource(R.string.quota_meter_description, name, chip, "$big $unit", pct)
    Column(
        modifier.fillMaxWidth()
            .semantics(mergeDescendants = true) {
                contentDescription = description
                if (used != null) progressBarRangeInfo = ProgressBarRangeInfo(used, 0f..1f)
            }
            .padding(vertical = 14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                name,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            QuotaChip(status, chip)
        }
        Spacer(Modifier.height(10.dp))
        QuotaMeterBar(used, tone, lerp(colors.card, tone, 0.18f))
        Spacer(Modifier.height(9.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                big,
                style = MaterialTheme.typography.titleMedium.merge(TabularNumbers),
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.alignByBaseline(),
            )
            Text(
                unit,
                style = MaterialTheme.typography.bodySmall.merge(TabularNumbers),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f).alignByBaseline(),
            )
            Text(
                pct,
                style = MaterialTheme.typography.labelLarge.merge(TabularNumbers),
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.alignByBaseline(),
            )
        }
        if (note != null) {
            Text(
                note,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 5.dp),
            )
        }
    }
}

@Composable
private fun QuotaMeterBar(used: Float?, tone: Color, track: Color) {
    Box(Modifier.fillMaxWidth().height(8.dp).clip(PillShape).background(track)) {
        if (used != null && used > 0f) {
            Box(
                Modifier.widthIn(min = 8.dp).fillMaxWidth(used.coerceIn(0f, 1f)).fillMaxHeight()
                    .clip(PillShape).background(tone),
            )
        }
    }
}

/** 提示条：只在需要行动时出现，平静措辞，不拦截；live region 让读屏在状态变化时播报。 */
@Composable
internal fun QuotaBanner(status: QuotaStatus, title: String, text: String, modifier: Modifier = Modifier) {
    val colors = LocalChatColors.current
    val tone = status.tone(colors, MaterialTheme.colorScheme.primary)
    Row(
        modifier.fillMaxWidth()
            .background(lerp(colors.card, tone, 0.12f), SketchShapes.Chip)
            .crayonBorder(SketchShapes.Chip, color = tone.copy(alpha = 0.72f), width = 1.dp)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.padding(top = 1.dp)) { QuotaStatusIcon(status, tone, 18.dp) }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (status == QuotaStatus.WARN) colors.warningText else MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text,
                style = MaterialTheme.typography.bodySmall,
                color = if (status == QuotaStatus.WARN) colors.warningText else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
