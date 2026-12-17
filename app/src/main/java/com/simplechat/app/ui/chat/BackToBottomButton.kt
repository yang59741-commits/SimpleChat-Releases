package com.simplechat.app.ui.chat

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.MotionEasing
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.theme.LocalChatColors
import kotlin.math.ceil
import kotlin.math.roundToInt

@Composable
internal fun BackToBottomButton(
    visible: Boolean,
    generating: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val primary = MaterialTheme.colorScheme.primary
    val density = LocalDensity.current.density
    val face = remember(density, colors.card, colors.outline, colors.hardShadow) {
        lazy(LazyThreadSafetyMode.NONE) { buttonFace(density, colors.card, colors.outline, colors.hardShadow) }
    }
    val ring = remember(density, primary) {
        lazy(LazyThreadSafetyMode.NONE) { generationRing(density, primary) }
    }
    val transition = updateTransition(visible, label = "backToBottom")
    if (!visible && !transition.currentState && !transition.isRunning) return
    val opacity = transition.animateFloat(
        transitionSpec = { tween(if (targetState) 120 else 90) }, label = "opacity",
    ) { if (it) 1f else 0f }
    val scale = transition.animateFloat(
        transitionSpec = { if (targetState) tween(180, easing = MotionEasing) else tween(120) }, label = "scale",
    ) { if (it) 1f else 0.85f }
    val rotation = if (generating && rememberMotionEnabled()) {
        rememberInfiniteTransition(label = "generatingRing").animateFloat(
            initialValue = 0f, targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "angle",
        )
    } else null

    Box(
        modifier.size(44.dp)
            .graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
                alpha = opacity.value
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }
            .clickable(role = Role.Button, onClick = onClick)
            .padding(6.dp)
            .drawWithContent {
                drawImage(face.value)
                drawContent()
                if (generating) {
                    val glyph = ring.value
                    rotate(rotation?.value ?: 0f) {
                        drawImage(glyph, topLeft = Offset(center.x - glyph.width / 2f, center.y - glyph.height / 2f))
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            AppIcons.ArrowDown,
            contentDescription = stringResource(R.string.chat_scroll_bottom),
            tint = colors.processText,
            modifier = Modifier.size(16.dp),
        )
    }
}

// These small, density-matched images keep the cold GPU circle/stroke pipeline off the first scroll.
private fun buttonFace(density: Float, card: Color, outline: Color, shadow: Color): ImageBitmap {
    val side = (32f * density).roundToInt()
    val radius = side / 2f
    val shadowX = 3f * density
    val shadowY = 4f * density
    val bitmap = Bitmap.createBitmap(side + ceil(shadowX).toInt(), side + ceil(shadowY).toInt(), Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.color = shadow.toArgb()
    canvas.drawCircle(radius + shadowX, radius + shadowY, radius, paint)
    paint.color = card.toArgb()
    canvas.drawCircle(radius, radius, radius, paint)
    paint.color = outline.toArgb()
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = ceil(density)
    canvas.drawCircle(radius, radius, radius - paint.strokeWidth / 2f, paint)
    return bitmap.asImageBitmap()
}

private fun generationRing(density: Float, color: Color): ImageBitmap {
    val side = (32f * density).roundToInt()
    val inset = ceil(density).toInt()
    val extent = side + 2 * inset
    val center = extent / 2f
    val radius = side / 2f
    val bitmap = Bitmap.createBitmap(extent, extent, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        this.color = color.copy(alpha = 0.18f).toArgb()
    }
    canvas.drawCircle(center, center, radius, paint)
    paint.color = color.toArgb()
    paint.strokeCap = Paint.Cap.ROUND
    canvas.drawArc(center - radius, center - radius, center + radius, center + radius, 0f, 90f, false, paint)
    return bitmap.asImageBitmap()
}
