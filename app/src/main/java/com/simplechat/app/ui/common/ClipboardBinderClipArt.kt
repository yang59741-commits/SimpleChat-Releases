package com.simplechat.app.ui.common

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/**
 * 聊天侧栏和周刊共用的手绘金属夹，覆盖在纸张上沿。
 */
@Composable
internal fun ClipboardBinderClipArt(
    dark: Boolean,
    inkColor: Color,
    shadowColor: Color,
    modifier: Modifier = Modifier,
) {
    val clipBody = if (dark) Color(0xFF564B41) else Color(0xFFDCD3C5)
    val clipInner = if (dark) Color(0xFF3E352D) else Color(0xFFC2B6A4)
    val clipHighlight = if (dark) Color(0xFFEDE3D3).copy(alpha = 0.22f) else Color(0xFFFFFDF8).copy(alpha = 0.72f)
    val castShadow = if (dark) Color.Black.copy(alpha = 0.40f) else shadowColor.copy(alpha = 0.28f)

    Box(
        modifier = modifier
            .size(width = 64.dp, height = 28.dp)
            .drawWithCache {
                val w = size.width
                val strokePx = 1.7.dp.toPx()

                // 顶部圆弧夹耳外廓
                val loopLeft = w * 0.34f
                val loopRight = w * 0.66f
                val loopTop = 1.2.dp.toPx()
                val loopBottom = 13.5.dp.toPx()
                val loopPath = Path().apply {
                    addRoundRect(
                        RoundRect(
                            left = loopLeft,
                            top = loopTop,
                            right = loopRight,
                            bottom = loopBottom,
                            topLeftCornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx()),
                            topRightCornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx()),
                            bottomLeftCornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                            bottomRightCornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                        ),
                    )
                }

                // 夹耳内孔
                val holeInset = 3.5.dp.toPx()
                val holeRect = Rect(
                    left = loopLeft + holeInset,
                    top = loopTop + 2.8.dp.toPx(),
                    right = loopRight - holeInset,
                    bottom = loopBottom - 3.dp.toPx(),
                )

                // 横向金属压板
                val barLeft = 4.dp.toPx()
                val barRight = w - 4.dp.toPx()
                val barTop = 10.5.dp.toPx()
                val barBottom = 23.dp.toPx()
                val barCorner = 4.5.dp.toPx()
                val barPath = Path().apply {
                    addRoundRect(
                        RoundRect(
                            left = barLeft,
                            top = barTop,
                            right = barRight,
                            bottom = barBottom,
                            cornerRadius = CornerRadius(barCorner, barCorner),
                        ),
                    )
                }

                val jitteredLoop = jitterContours(
                    source = loopPath,
                    step = 2.2.dp.toPx(),
                    amplitude = 0.55.dp.toPx(),
                    frequency = 1f / 14.dp.toPx(),
                    seed = 71,
                ).toJitteredPath()

                val jitteredBar = jitterContours(
                    source = barPath,
                    step = 2.4.dp.toPx(),
                    amplitude = 0.6.dp.toPx(),
                    frequency = 1f / 16.dp.toPx(),
                    seed = 73,
                ).toJitteredPath()

                val outlineStroke = Stroke(
                    width = strokePx,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                )
                val fineStroke = Stroke(
                    width = 1.2.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                )

                onDrawBehind {
                    // 夹板压在便签纸上的软硬阴影
                    drawRoundRect(
                        color = castShadow,
                        topLeft = Offset(barLeft - 1.dp.toPx(), barBottom - 2.dp.toPx()),
                        size = Size(barRight - barLeft + 2.dp.toPx(), 5.dp.toPx()),
                        cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                    )

                    // 顶部挂耳环
                    drawPath(path = jitteredLoop, color = clipBody)
                    drawPath(path = jitteredLoop, color = inkColor, style = outlineStroke)
                    drawOval(
                        color = clipInner,
                        topLeft = holeRect.topLeft,
                        size = holeRect.size,
                    )
                    drawOval(
                        color = inkColor.copy(alpha = 0.8f),
                        topLeft = holeRect.topLeft,
                        size = holeRect.size,
                        style = fineStroke,
                    )

                    // 横向压板
                    drawPath(path = jitteredBar, color = clipBody)
                    // 金属上沿淡高光
                    drawLine(
                        color = clipHighlight,
                        start = Offset(barLeft + 5.dp.toPx(), barTop + 2.6.dp.toPx()),
                        end = Offset(barRight - 5.dp.toPx(), barTop + 2.6.dp.toPx()),
                        strokeWidth = 1.6.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    // 压板左右金属卡扣细痕
                    drawLine(
                        color = inkColor.copy(alpha = 0.55f),
                        start = Offset(barLeft + 9.dp.toPx(), barTop + 4.dp.toPx()),
                        end = Offset(barLeft + 9.dp.toPx(), barBottom - 3.5.dp.toPx()),
                        strokeWidth = 1.2.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = inkColor.copy(alpha = 0.55f),
                        start = Offset(barRight - 9.dp.toPx(), barTop + 4.dp.toPx()),
                        end = Offset(barRight - 9.dp.toPx(), barBottom - 3.5.dp.toPx()),
                        strokeWidth = 1.2.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    drawPath(path = jitteredBar, color = inkColor, style = outlineStroke)
                }
            },
    )
}
