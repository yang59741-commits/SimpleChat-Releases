package com.simplechat.app.memory

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.jitterContours
import com.simplechat.app.ui.common.toJitteredPath
import com.simplechat.app.ui.settings.SettingsCard
import com.simplechat.app.ui.theme.LocalChatColors
import kotlin.math.min

private val MemoryCardTopShape = SketchShape(18.dp to 22.dp, 22.dp to 16.dp, 0.dp to 0.dp, 0.dp to 0.dp)
private val MemoryCardBottomShape = SketchShape(0.dp to 0.dp, 0.dp to 0.dp, 16.dp to 24.dp, 24.dp to 18.dp)
/**
 * 将原本整张 `SettingsCard` 按条目切片渲染进 `LazyColumn`：
 * 顶项画上圆角与上边、中间项画左右边与右侧硬影、末项画下圆角与下影，视觉等价且支持按需虚拟化。
 */
@Composable
internal fun MemoryGroupedCardItem(
    isFirst: Boolean,
    isLast: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalChatColors.current
    val sliceShape: Shape = when {
        isFirst -> MemoryCardTopShape
        isLast -> MemoryCardBottomShape
        else -> RectangleShape
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .memoryCardSliceChrome(
                isFirst = isFirst,
                isLast = isLast,
                sliceShape = sliceShape,
                shadowColor = colors.hardShadow,
                borderColor = colors.crayonLine.copy(alpha = 0.50f),
            )
            .clip(sliceShape)
            .background(colors.card),
        content = content,
    )
}

private fun Modifier.memoryCardSliceChrome(
    isFirst: Boolean,
    isLast: Boolean,
    sliceShape: Shape,
    shadowColor: Color,
    borderColor: Color,
): Modifier = drawWithCache {
    val dx = 3.dp.toPx()
    val dy = 4.dp.toPx()
    val strokeWidth = 1.35.dp.toPx()
    val inset = strokeWidth / 2f + 0.5.dp.toPx()
    val left = inset
    val right = (size.width - inset).coerceAtLeast(inset)
    val ltr = layoutDirection == LayoutDirection.Ltr
    val shadowOutline = if (isFirst || isLast) sliceShape.createOutline(size, layoutDirection, this) else null

    val borderSource = Path().apply {
        if (right > left && size.height > 0f) {
            when {
                isFirst -> {
                    val availW = (right - left) / 2f
                    val availH = (size.height - inset).coerceAtLeast(0f)
                    val tlx = min((if (ltr) 18.dp else 22.dp).toPx(), availW)
                    val tly = min((if (ltr) 22.dp else 16.dp).toPx(), availH)
                    val trx = min((if (ltr) 22.dp else 18.dp).toPx(), availW)
                    val tryR = min((if (ltr) 16.dp else 22.dp).toPx(), availH)
                    moveTo(left, size.height)
                    lineTo(left, inset + tly)
                    if (tlx > 0f && tly > 0f) {
                        arcTo(Rect(left, inset, left + 2f * tlx, inset + 2f * tly), 180f, 90f, false)
                    } else {
                        lineTo(left, inset)
                    }
                    lineTo(right - trx, inset)
                    if (trx > 0f && tryR > 0f) {
                        arcTo(Rect(right - 2f * trx, inset, right, inset + 2f * tryR), 270f, 90f, false)
                    } else {
                        lineTo(right, inset)
                    }
                    lineTo(right, size.height)
                }
                isLast -> {
                    val bottom = (size.height - inset).coerceAtLeast(0f)
                    val availW = (right - left) / 2f
                    val blx = min((if (ltr) 24.dp else 16.dp).toPx(), availW)
                    val bly = min((if (ltr) 18.dp else 24.dp).toPx(), bottom)
                    val brx = min((if (ltr) 16.dp else 24.dp).toPx(), availW)
                    val bry = min((if (ltr) 24.dp else 18.dp).toPx(), bottom)
                    moveTo(left, 0f)
                    lineTo(left, bottom - bly)
                    if (blx > 0f && bly > 0f) {
                        arcTo(Rect(left, bottom - 2f * bly, left + 2f * blx, bottom), 180f, -90f, false)
                    } else {
                        lineTo(left, bottom)
                    }
                    lineTo(right - brx, bottom)
                    if (brx > 0f && bry > 0f) {
                        arcTo(Rect(right - 2f * brx, bottom - 2f * bry, right, bottom), 90f, -90f, false)
                    } else {
                        lineTo(right, bottom)
                    }
                    lineTo(right, 0f)
                }
                else -> {
                    moveTo(left, 0f)
                    lineTo(left, size.height)
                    moveTo(right, 0f)
                    lineTo(right, size.height)
                }
            }
        }
    }
    val jitteredBorder = jitterContours(
        source = borderSource,
        step = 3.dp.toPx(),
        amplitude = 1.1.dp.toPx(),
        frequency = 1f / 22.dp.toPx(),
        seed = 7,
        pinEnds = true,
    ).toJitteredPath()
    val borderStroke = Stroke(width = strokeWidth, cap = StrokeCap.Butt, join = StrokeJoin.Round)

    onDrawWithContent {
        when {
            isFirst -> {
                if (shadowOutline != null) {
                    clipRect(left = 0f, top = 0f, right = size.width + dx, bottom = size.height) {
                        translate(dx, dy) { drawOutline(shadowOutline, shadowColor) }
                    }
                }
            }
            isLast -> {
                drawRect(shadowColor, topLeft = Offset(size.width, 0f), size = Size(dx, dy))
                if (shadowOutline != null) {
                    translate(dx, dy) { drawOutline(shadowOutline, shadowColor) }
                }
            }
            else -> {
                drawRect(shadowColor, topLeft = Offset(size.width, 0f), size = Size(dx, size.height))
            }
        }
        drawContent()
        drawPath(jitteredBorder, color = borderColor, style = borderStroke)
    }
}
