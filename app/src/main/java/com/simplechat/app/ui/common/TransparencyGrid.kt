package com.simplechat.app.ui.common

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlin.math.min

internal fun Modifier.transparencyGrid(enabled: Boolean, fitRatio: Float? = null): Modifier {
    if (!enabled) return this
    return drawBehind {
        val width = fitRatio?.let { min(size.width, size.height * it) } ?: size.width
        val height = fitRatio?.let { width / it } ?: size.height
        val origin = Offset((size.width - width) / 2, (size.height - height) / 2)
        val cell = 10.dp.toPx()
        drawRect(Color.White, origin, Size(width, height))
        var y = 0f
        var row = 0
        while (y < height) {
            var x = if (row % 2 == 0) 0f else cell
            while (x < width) {
                drawRect(Color(0xFFDDDDDD), origin + Offset(x, y), Size(min(cell, width - x), min(cell, height - y)))
                x += cell * 2
            }
            y += cell
            row++
        }
    }
}
