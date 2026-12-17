package com.simplechat.app.ui.common

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.simplechat.app.R
import com.simplechat.app.ui.theme.LocalIsDarkTheme

/** 只在插画后面铺一小片暖光，避免改变正文和输入控件的底色。 */
@Composable
internal fun Modifier.lampGlow(): Modifier {
    if (!LocalIsDarkTheme.current) return this
    return drawBehind {
        if (size.minDimension <= 0f) return@drawBehind
        // 横向题字用椭圆光晕，颜色在画布边缘前完全淡出。
        scale(scaleX = (size.width / size.height).coerceIn(1f, 2.3f), scaleY = 1f) {
            drawCircle(Brush.radialGradient(
                listOf(Color(0x30FFBC68), Color.Transparent),
                center = center, radius = size.minDimension * .49f,
            ), radius = size.minDimension * .49f)
        }
    }
}

/** 记忆库空状态专用的手账插画：捧着笔记本、拿着铅笔等第一条记录的阿烈。 */
@Composable
internal fun MemoryEmptyAlie(modifier: Modifier = Modifier) {
    val dark = LocalIsDarkTheme.current
    Image(
        painter = painterResource(R.drawable.memory_empty_alie),
        contentDescription = null,
        colorFilter = if (dark) DarkAvatarFilterSoft else null,
        modifier = modifier.lampGlow(),
    )
}

/** 一枚小红图钉。针尖、软影、高光合在一张小画布里，便于列表复用。 */
@Composable
internal fun JournalPin(modifier: Modifier) {
    val label = stringResource(R.string.a11y_pinned)
    val dark = LocalIsDarkTheme.current
    Canvas(modifier.semantics { contentDescription = label }) {
        scale(size.minDimension / 24f, pivot = Offset.Zero) {
            drawLine(if (dark) Color(0xFFF1D9BB) else Color(0xFF725341), Offset(5f, 21f), Offset(14f, 8f), 2.4f, StrokeCap.Round)
            drawCircle(Color(0x422F190F), 7.7f, Offset(15f, 10f))
            drawCircle(if (dark) Color(0xFFFF8970) else Color(0xFFCB503D), 7.6f, Offset(14f, 8.5f))
            drawCircle(Color(0xFFFFC4A4), 2.4f, Offset(12f, 6f))
        }
    }
}
