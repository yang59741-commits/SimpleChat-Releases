package com.simplechat.app.zine

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.theme.LocalChatColors

internal val ZineAlieNightInk = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            .900f, .040f, .009f, 0f, 2f,
            .014f, .908f, .009f, 0f, 2f,
            .010f, .025f, .863f, 0f, 2f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)

internal val ZineCardShape = RoundedCornerShape(18.dp)
internal val ZineInnerCardShape = RoundedCornerShape(14.dp)
internal val ZineSmallCardShape = RoundedCornerShape(12.dp)
internal val ZinePillShape = RoundedCornerShape(999.dp)

/** 周刊模块专用的干净纸面卡片按下反馈：规整圆角 + 柔和纸线边框，不带粗重手绘抖动描边。 */
@Composable
internal fun Modifier.zinePressable(
    shape: androidx.compose.ui.graphics.Shape,
    background: Color,
    onClick: () -> Unit,
    shadow: Boolean = true,
    borderWidth: Dp = 1.dp,
    borderColor: Color = LocalChatColors.current.outline,
    enabled: Boolean = true,
    shadowX: Dp = 2.dp,
    shadowY: Dp = 3.dp,
): Modifier {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val nudge by animateDpAsState(
        targetValue = if (pressed) 1.5.dp else 0.dp,
        animationSpec = tween(90),
        label = "zinePress",
    )
    return this
        .offset { IntOffset(nudge.roundToPx(), nudge.roundToPx()) }
        .then(
            if (shadow) {
                Modifier.hardShadow(
                    shape = shape,
                    offset = {
                        val pressedPx = nudge.roundToPx()
                        IntOffset(
                            x = (shadowX.roundToPx() - pressedPx).coerceAtLeast(0),
                            y = (shadowY.roundToPx() - pressedPx).coerceAtLeast(0),
                        )
                    },
                )
            } else Modifier,
        )
        .clip(shape)
        .background(background, shape)
        .then(if (borderWidth > 0.dp) Modifier.border(borderWidth, borderColor, shape) else Modifier)
        .clickable(
            interactionSource = interaction,
            indication = null,
            enabled = enabled,
            role = Role.Button,
            onClick = onClick,
        )
}

@Composable
internal fun ZineSmallTag(text: String, accent: Boolean = false) {
    val colors = LocalChatColors.current
    Box(
        modifier = Modifier
            .background(if (accent) colors.capsuleSelected else colors.fieldBackground, RoundedCornerShape(7.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
            color = if (accent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}
