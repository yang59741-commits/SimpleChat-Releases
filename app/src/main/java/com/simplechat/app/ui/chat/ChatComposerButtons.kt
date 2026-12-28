package com.simplechat.app.ui.chat

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.MotionEasing
import com.simplechat.app.ui.common.WobblyCircleShape
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.theme.LocalChatColors

@Composable
internal fun ChatComposerSendButton(stopping: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = LocalChatColors.current
    PillButton(
        icon = if (stopping) AppIcons.Stop else AppIcons.ArrowUp,
        contentDescription = stringResource(if (stopping) R.string.input_stop else R.string.input_send),
        onClick = onClick,
        enabled = enabled,
        shape = if (stopping) CircleShape else WobblyCircleShape,
        background = when {
            !enabled -> colors.fieldBackground
            stopping -> MaterialTheme.colorScheme.onBackground
            else -> MaterialTheme.colorScheme.primary
        },
        tint = if (enabled) colors.card else colors.placeholder,
        iconSize = if (stopping) 18.dp else 22.dp,
    )
}

@Composable
internal fun ChatComposerAttachButton(
    expanded: Boolean,
    enabled: Boolean = true,
    contentDescription: String = stringResource(if (expanded) R.string.input_more_collapse else R.string.input_more),
    onClick: () -> Unit,
) {
    val colors = LocalChatColors.current
    val spin = animateFloatAsState(
        targetValue = if (expanded) 45f else 0f,
        animationSpec = tween(200, easing = MotionEasing),
        label = "attachSpin",
    )
    PillButton(
        icon = AppIcons.Add,
        contentDescription = contentDescription,
        onClick = onClick,
        enabled = enabled,
        background = if (expanded) colors.capsuleSelected else Color.Transparent,
        tint = when {
            !enabled -> colors.placeholder
            expanded -> colors.sayText
            else -> MaterialTheme.colorScheme.onBackground
        },
        iconModifier = Modifier.graphicsLayer { rotationZ = spin.value },
    )
}

/** 胶囊里两颗圆钮的直径（demo `.pill .b`）。 */
internal val PillButtonSize = 44.dp

/** 胶囊里的圆钮：按下往右下压一下（[crayonPressable]），不描边、不投影。 */
@Composable
internal fun PillButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    background: Color,
    tint: Color,
    enabled: Boolean = true,
    shape: Shape = CircleShape,
    iconSize: Dp = 22.dp,
    iconModifier: Modifier = Modifier,
) {
    Box(
        modifier = Modifier
            .size(PillButtonSize)
            .crayonPressable(
                shape = shape,
                background = background,
                onClick = onClick,
                shadow = false,
                borderWidth = 0.dp,
                enabled = enabled,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = iconModifier.size(iconSize),
        )
    }
}

/** 无背景的圆形图标按钮，48dp 触控目标。等价于 [IconCircleButton] 的大尺寸预设。 */
@Composable
fun IconAction(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    tint: Color = MaterialTheme.colorScheme.onBackground,
    modifier: Modifier = Modifier,
) {
    IconCircleButton(
        icon = icon,
        contentDescription = contentDescription,
        onClick = onClick,
        modifier = modifier,
        size = 48.dp,
        iconSize = 24.dp,
        tint = tint,
    )
}
