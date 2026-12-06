package com.simplechat.app.ui.common

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import com.simplechat.app.ui.theme.LocalChatColors

@Composable
internal fun ChatComposerPill(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = SketchShapes.PillNeat
    Column(
        modifier = modifier.fillMaxWidth()
            .hardShadow(shape, cacheMask = false)
            .background(LocalChatColors.current.card, shape)
            .crayonBorder(shape, seed = 3, wobble = 0.4f, growing = true)
            .animateContentSize(animationSpec = tween(160, easing = MotionEasing), alignment = Alignment.BottomCenter)
            .padding(6.dp),
        content = content,
    )
}

@Composable
internal fun ComposerBottomFade(modifier: Modifier = Modifier) {
    val background = LocalChatColors.current.pageBackground
    val brush = remember(background) {
        Brush.verticalGradient(
            colorStops = arrayOf(
                0f to background.copy(alpha = 0f),
                0.35f to background.copy(alpha = 0.28f),
                0.68f to background.copy(alpha = 0.68f),
                1f to background,
            ),
        )
    }
    Box(
        modifier = modifier.fillMaxWidth().height(64.dp).background(brush),
    )
}
