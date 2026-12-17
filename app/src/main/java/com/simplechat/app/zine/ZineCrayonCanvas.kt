package com.simplechat.app.zine

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Canvas as BitmapCanvas
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.toSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

// 各层共用纸齿画刷，串行绘制也能限制同时分配的临时画布。
private val crayonDispatcher = Dispatchers.Default.limitedParallelism(1)

/** 仅用于静态笔触。按实际显示尺寸在后台合成，文字、点击和摇摆动画仍由界面处理。 */
@Composable
internal fun ZineCrayonCanvas(modifier: Modifier, onDraw: DrawScope.() -> Unit) {
    if (LocalInspectionMode.current) {
        Canvas(modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }, onDraw)
        return
    }

    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    var measured by remember { mutableStateOf(IntSize.Zero) }
    val pixels = measured
    val layer = key(pixels, density, direction, onDraw) {
        produceState<ImageBitmap?>(initialValue = null) {
            if (pixels.width == 0 || pixels.height == 0) return@produceState
            value = withContext(crayonDispatcher) {
                val bitmap = ImageBitmap(pixels.width, pixels.height)
                CanvasDrawScope().draw(density, direction, BitmapCanvas(bitmap), pixels.toSize(), onDraw)
                ensureActive()
                bitmap.prepareToDraw()
                bitmap
            }
        }
    }
    Canvas(modifier.onSizeChanged { measured = it }) {
        layer.value?.let { drawImage(it) }
    }
}
