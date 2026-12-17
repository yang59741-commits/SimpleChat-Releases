package com.simplechat.app.ui.chat

import kotlin.math.cos
import kotlin.math.sin

internal data class StickyClipboardDimensions(
    val widthDp: Float,
    val heightDp: Float,
    val tiltDegrees: Float,
    val offsetXDp: Float,
    val contentEndDp: Float,
    val footerEndDp: Float,
)

// 输入尺寸已经扣掉顶栏、输入框和键盘。夹板以消息区的右边中点为基准，板高包含夹环。
internal fun computeStickyClipboardDimensions(
    screenWidthDp: Float,
    screenHeightDp: Float,
    fontScale: Float = 1f,
): StickyClipboardDimensions {
    val fontAllowance = 32f * (fontScale - 1f).coerceIn(0f, 1f)
    val width = ((screenWidthDp * .35f).coerceIn(140f, 164f) + fontAllowance)
        .coerceAtMost((screenWidthDp - 8f).coerceAtLeast(0f))
    // 键盘挤压消息区时逐渐收正，给上下边和投影留出空间。
    val tilt = -14f * ((screenHeightDp - 156f) / 88f).coerceIn(0f, 1f)
    val angle = Math.toRadians(-tilt.toDouble())
    val sine = sin(angle).toFloat()
    val cosine = cos(angle).toFloat()
    val height = minOf(
        width * 1.65f,
        (screenHeightDp * .46f).coerceAtLeast(196f),
        (screenHeightDp - 12f - width * sine).coerceAtLeast(0f),
    )

    // 旋转中心在板心。把右上角锚定在屏内 8dp，让纸板右下角自然探出屏幕。
    val edge = 8f
    val offset = (height * sine + width * (1f - cosine)) / 2f - edge
    // 底部操作栏至少高 37dp，列表可以比它更靠右。两处内容都离屏幕边缘至少 4dp。
    fun endInset(y: Float) = ((y * sine - edge + 4f) / cosine).coerceAtLeast(9f)
    return StickyClipboardDimensions(
        widthDp = width,
        heightDp = height,
        tiltDegrees = tilt,
        offsetXDp = offset,
        contentEndDp = endInset(height - 37f),
        footerEndDp = endInset(height),
    )
}
