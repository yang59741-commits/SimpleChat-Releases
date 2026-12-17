package com.simplechat.app.ui.settings

import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.theme.LocalChatColors
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 图上与读数里的日期：坐标轴用短格式（11/23），读数与标签用带月份名的格式（11月23日 / Nov 23）。 */
internal class QuotaDateFormats(locale: Locale, private val zone: ZoneId) {
    private val short = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "Md"), locale)
    private val long = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "MMMd"), locale)

    private val clock = DateTimeFormatter.ofPattern("HH:mm", locale)
    fun axis(millis: Long, shortSpan: Boolean = false): String = (if (shortSpan) clock else short).format(Instant.ofEpochMilli(millis).atZone(zone))
    fun day(millis: Long): String = long.format(Instant.ofEpochMilli(millis).atZone(zone))
    fun day(date: LocalDate): String = long.format(date)
}

// 画布固定高度（dp）：A = 余额面板，B = 日消耗条带；条带为空时整块收起。
private val PadRight = 10.dp
private val BalanceTop = 10.dp
private val BalanceBottom = 140.dp
private val SpendTop = 164.dp
private val SpendBottom = 204.dp
private val AxisLabelRoom = 24.dp
private val MaxColumnWidth = 24.dp

/**
 * 余额走势：折线（充值处断开）+ 预测虚线 + 注意 / 危险底色 + 日消耗柱。
 * 只给两处加标签（最近一次充值、预计用尽日），其余靠点按 / 拖动读数与表格视图，避免标签互相压住。
 */
@Composable
internal fun QuotaChartCanvas(
    model: QuotaChartModel,
    projectionTone: Color,
    selected: Int?,
    onSelect: (Int?) -> Unit,
    dates: QuotaDateFormats,
    money: (Double) -> String,
    description: String,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val primary = MaterialTheme.colorScheme.primary
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val density = androidx.compose.ui.platform.LocalDensity.current
    val leftPx = with(density) { maxOf(32.dp.toPx(), measurer.measure(axisNumber(maxOf(model.yMax, model.maxSpend)), labelStyle).size.width + 12.dp.toPx()) }
    val spendCaption = stringResource(R.string.quota_axis_spend)
    val topUpLabel = model.points.lastOrNull { it.topUp > 0 }?.let { stringResource(R.string.quota_label_topup, money(it.topUp)) }
    val runOutLabel = model.projection?.takeIf { it.runsOut }
        ?.let { stringResource(R.string.quota_label_runout, dates.day(it.toMillis)) }
    val previous = stringResource(R.string.quota_action_previous)
    val next = stringResource(R.string.quota_action_next)
    val showSpend = model.columns.isNotEmpty()
    val height = (if (showSpend) SpendBottom else BalanceBottom) + AxisLabelRoom

    val currentModel by rememberUpdatedState(model)
    val currentSelected by rememberUpdatedState(selected)
    val currentOnSelect by rememberUpdatedState(onSelect)

    Canvas(
        modifier
            .fillMaxWidth()
            .height(height)
            .semantics {
                contentDescription = description
                customActions = listOf(
                    CustomAccessibilityAction(previous) {
                        val count = currentModel.readingCount()
                        currentOnSelect(((currentSelected ?: count) - 1).coerceAtLeast(0)); true
                    },
                    CustomAccessibilityAction(next) {
                        val count = currentModel.readingCount()
                        currentOnSelect(((currentSelected ?: -1) + 1).coerceAtMost(count - 1)); true
                    },
                )
            }
            // 点按与拖动分成两个 pointerInput：竖向滚动页面里，只有明显的横向拖动才会被图表接走。
            .pointerInput(model, leftPx) {
                detectTapGestures { currentOnSelect(readingAt(model, it.x, leftPx)) }
            }
            .pointerInput(model, leftPx) {
                detectHorizontalDragGestures(
                    onDragStart = { currentOnSelect(readingAt(model, it.x, leftPx)) },
                    onHorizontalDrag = { change, _ ->
                        currentOnSelect(readingAt(model, change.position.x, leftPx))
                        change.consume()
                    },
                )
            },
    ) {
        val left = leftPx.coerceAtMost(size.width * 0.4f)
        val right = size.width - PadRight.toPx()
        val plotWidth = right - left
        val a0 = BalanceTop.toPx()
        val a1 = BalanceBottom.toPx()
        val b0 = SpendTop.toPx()
        val b1 = SpendBottom.toPx()
        val span = (model.endMillis - model.startMillis).toFloat().coerceAtLeast(1f)
        fun x(millis: Long) = left + (millis - model.startMillis) / span * plotWidth
        fun y(value: Double) = a1 - (value / model.yMax).toFloat().coerceIn(0f, 1f) * (a1 - a0)

        // 注意 / 危险底色：只铺在读数区内，透明度低到不抢折线。
        val warn = model.warnLine
        val danger = model.dangerLine
        if (warn != null && danger != null) {
            drawRect(colors.warning.copy(alpha = 0.10f), Offset(left, y(warn)), Size(plotWidth, y(danger) - y(warn)))
            drawRect(colors.danger.copy(alpha = 0.12f), Offset(left, y(danger)), Size(plotWidth, a1 - y(danger)))
        }

        // 网格：0.5 与 1.0 倍纵轴上限 + 基线，标签右对齐在左侧留白里。
        val hairline = 1.dp.toPx()
        for (fraction in listOf(0.5, 1.0)) {
            val gy = y(model.yMax * fraction)
            drawLine(colors.divider, Offset(left, gy), Offset(right, gy), hairline)
            axisLabel(measurer, axisNumber(model.yMax * fraction), labelStyle, left, gy)
        }
        drawLine(colors.outline, Offset(left, a1), Offset(right, a1), hairline)
        axisLabel(measurer, "0", labelStyle, left, a1)

        // 日消耗柱：宽度随时间轴缩放但不超过 24dp，顶部 4dp 圆角、底部贴基线。
        if (showSpend) {
            val slot = plotWidth * DAY_MILLIS / span
            val columnWidth = minOf(MaxColumnWidth.toPx(), slot * 0.6f)
            val spendDivider = if (model.maxSpend > 0) model.maxSpend else 1.0
            val selectedColumn = selected?.takeIf { it < model.points.size }?.let { model.columnFor(model.points[it].atMillis) }
            for (column in model.columns) {
                val h = maxOf(2.dp.toPx(), (column.spend / spendDivider).toFloat() * (b1 - b0))
                val cx = x(column.centerMillis)
                val isSelected = selectedColumn == column
                val top = b1 - if (column.spend > 0) h else 0f
                val path = Path().apply {
                    addRoundRect(
                        RoundRect(
                            cx - columnWidth / 2, top, cx + columnWidth / 2, b1,
                            topLeftCornerRadius = CornerRadius(4.dp.toPx()),
                            topRightCornerRadius = CornerRadius(4.dp.toPx()),
                            bottomLeftCornerRadius = CornerRadius.Zero,
                            bottomRightCornerRadius = CornerRadius.Zero,
                        ),
                    )
                }
                if (column.spend > 0) drawPath(path, primary.copy(alpha = if (isSelected) 1f else 0.5f))
            }
            drawLine(colors.outline, Offset(left, b1), Offset(right, b1), hairline)
            axisLabel(measurer, axisNumber(model.maxSpend), labelStyle, left, b0)
            drawText(measurer, spendCaption, Offset(left, a1 + 6.dp.toPx()), labelStyle)
        }

        // 余额折线：2dp，每段在充值处断开；单点的段画成一个小圆点。
        val lineStroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        for (segment in model.segments()) {
            if (segment.size == 1) {
                drawCircle(primary, 2.dp.toPx(), Offset(x(segment[0].atMillis), y(segment[0].value)))
            } else {
                val path = Path()
                segment.forEachIndexed { i, p ->
                    if (i == 0) path.moveTo(x(p.atMillis), y(p.value)) else path.lineTo(x(p.atMillis), y(p.value))
                }
                drawPath(path, primary, style = lineStroke)
            }
        }

        // 预测：用状态色的点线，一眼与实测折线区分；走到零则在末端画空心圈并标注日期。
        val projection = model.projection
        if (projection != null) {
            drawLine(
                projectionTone,
                Offset(x(projection.fromMillis), y(projection.fromValue)),
                Offset(x(projection.toMillis), y(projection.toValue)),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(0.1f, 5.dp.toPx())),
            )
            if (projection.runsOut) {
                val end = Offset(x(projection.toMillis), y(projection.toValue))
                drawCircle(colors.card, 5.dp.toPx(), end)
                drawCircle(projectionTone, 5.dp.toPx(), end, style = Stroke(width = 2.dp.toPx()))
                if (runOutLabel != null) {
                    haloLabel(measurer, runOutLabel, labelStyle, colors.card, end.x, end.y - 24.dp.toPx(), size.width)
                }
            }
        }

        // 最近一次充值：标出新一轮的起点与金额。
        val lastTopUp = model.points.lastOrNull { it.topUp > 0 }
        if (lastTopUp != null && topUpLabel != null) {
            val tx = x(lastTopUp.atMillis)
            val ty = y(lastTopUp.value)
            dot(primary, colors.card, Offset(tx, ty))
            val heightPx = measurer.measure(topUpLabel, labelStyle).size.height
            val projectedY = projection?.takeIf { it.runsOut }?.let { y(it.toValue) - 24.dp.toPx() }
            var labelTop = maxOf(0f, ty - 22.dp.toPx())
            if (projectedY != null && kotlin.math.abs(labelTop - projectedY) < heightPx + 4.dp.toPx()) labelTop = projectedY + heightPx + 4.dp.toPx()
            haloLabel(measurer, topUpLabel, labelStyle, colors.card, tx, labelTop, size.width)
        }

        // 最新一个点永远标出；选中点叠一根竖线。
        val latest = model.points.last()
        dot(primary, colors.card, Offset(x(latest.atMillis), y(latest.value)))
        val sel = selected
        val ruleBottom = if (showSpend) b1 else a1
        if (sel != null && sel < model.points.size) {
            val p = model.points[sel]
            val sx = x(p.atMillis)
            drawLine(colors.outline, Offset(sx, a0), Offset(sx, ruleBottom), hairline)
            dot(primary, colors.card, Offset(sx, y(p.value)))
        } else if (sel != null && projection != null) {
            val sx = x(projection.toMillis)
            drawLine(colors.outline, Offset(sx, a0), Offset(sx, ruleBottom), hairline)
            dot(projectionTone, colors.card, Offset(sx, y(projection.toValue)))
        }

        // 横轴：4 个刻度，两端的标签向内收，不会被裁掉。
        val labelY = (if (showSpend) b1 else a1) + 6.dp.toPx()
        var lastLabel = ""
        var labelRight = -1f
        for (i in 0..3) {
            val millis = model.startMillis + ((model.endMillis - model.startMillis) * i / 3)
            val text = dates.axis(millis, model.endMillis - model.startMillis < 86_400_000L)
            val width = measurer.measure(text, labelStyle).size.width
            val cx = (x(millis) - width / 2f).coerceIn(0f, size.width - width)
            if (text != lastLabel && cx >= labelRight) {
                drawText(measurer, text, Offset(cx, labelY), labelStyle)
                labelRight = cx + width + 3.dp.toPx()
                lastLabel = text
            }
        }
    }
}

/** 手指横坐标 → 最近的读数下标（时间轴上线性换算，两端钳在绘图区内）。 */
private fun PointerInputScope.readingAt(model: QuotaChartModel, x: Float, leftPx: Float): Int {
    val left = leftPx.coerceAtMost(size.width * 0.4f)
    val plotWidth = (size.width - left - PadRight.toPx()).coerceAtLeast(1f)
    val fraction = ((x - left) / plotWidth).coerceIn(0f, 1f)
    return model.nearestReading(model.startMillis + (fraction * (model.endMillis - model.startMillis)).toLong())
}

/** 实心点 + 2dp 表面色外圈：压在折线或柱上也看得清。 */
private fun DrawScope.dot(fill: Color, surface: Color, center: Offset) {
    drawCircle(surface, 6.dp.toPx(), center)
    drawCircle(fill, 4.dp.toPx(), center)
}

private fun DrawScope.axisLabel(measurer: TextMeasurer, text: String, style: TextStyle, left: Float, centerY: Float) {
    val measured = measurer.measure(text, style)
    drawText(measurer, text, Offset(left - 6.dp.toPx() - measured.size.width, centerY - measured.size.height / 2f), style)
}

/** 带表面色描边的标签：压在折线或底色上也不会糊。以 [centerX] 居中并限制在画布内。 */
private fun DrawScope.haloLabel(
    measurer: TextMeasurer,
    text: String,
    style: TextStyle,
    halo: Color,
    centerX: Float,
    top: Float,
    canvasWidth: Float,
) {
    val width = measurer.measure(text, style).size.width
    val at = Offset((centerX - width / 2f).coerceIn(0f, canvasWidth - width), top)
    drawText(measurer, text, at, style.copy(color = halo, drawStyle = Stroke(width = 3.dp.toPx(), join = StrokeJoin.Round)))
    drawText(measurer, text, at, style)
}
