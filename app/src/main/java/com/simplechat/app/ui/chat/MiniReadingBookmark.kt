package com.simplechat.app.ui.chat

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme

// 沿用原来 30dp 画布的缩放比例，只把箭头下的纸条续到输入框背后。
internal val MiniBookmarkHeight = 30.dp
private const val MiniCollarDp = ReadingBookmarkPawHeightDp + 2f
private const val MiniCanvasHeightDp = 59f
private const val MiniStemDp = MiniCanvasHeightDp - MiniCollarDp + 8f

@Composable
internal fun MiniReadingBookmark(
    onResume: () -> Unit,
    interactive: Boolean,
    gripProvider: () -> Float,
    retractProvider: () -> Float,
) {
    val colors = LocalChatColors.current
    val density = LocalDensity.current
    val label = stringResource(R.string.chat_resume_reading)
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val motion = rememberMotionEnabled()
    val nudge by animateFloatAsState(
        targetValue = if (pressed && interactive && motion) 2f else 0f,
        animationSpec = tween(90),
        label = "miniReadingBookmarkPress",
    )
    Spacer(
        Modifier
            .padding(start = 6.dp)
            .size(ReadingBookmarkHitWidthDp.dp, MiniBookmarkHeight)
            .semantics { contentDescription = label }
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = interactive,
                role = Role.Button,
                onClickLabel = label,
                onClick = onResume,
            )
            .drawWithContent {
                clipRect(bottom = size.height + 4.dp.toPx()) { this@drawWithContent.drawContent() }
            }
            .graphicsLayer {
                val retract = retractProvider().coerceIn(0f, 1f)
                translationY = size.height * (retract + (gripProvider() * ReadingBookmarkGripTug.value + nudge) / MiniCanvasHeightDp)
                alpha = ((1f - retract) / 0.35f).coerceAtMost(1f)
            }
            .drawWithContent {
                scale(size.height / MiniCanvasHeightDp.dp.toPx(), pivot = Offset(center.x, 0f)) {
                    this@drawWithContent.drawContent()
                }
            }
            .drawReadingBookmarkPaw(
                mode = ReadingBookmarkMode.COMPACT,
                dark = LocalIsDarkTheme.current,
                pawHeightPx = with(density) { MiniCollarDp.dp.toPx() },
                drawnStripBottomFromCollarPx = with(density) { MiniStemDp.dp.toPx() },
                strokeColor = colors.crayonLine,
                textColor = MaterialTheme.colorScheme.onSurface,
                shadowColor = colors.hardShadow,
                pressedProvider = { pressed && interactive },
                pressNudgeDpProvider = { nudge },
                gripProvider = gripProvider,
            ),
    )
}
