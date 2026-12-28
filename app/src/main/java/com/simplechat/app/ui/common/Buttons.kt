package com.simplechat.app.ui.common

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.remember
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.simplechat.app.ui.theme.LocalChatColors

// ══════════════════════════════════════════════════════════
//  按钮：只有两种形状
// ══════════════════════════════════════════════════════════

/**
 * **纯图标按钮 = 圆形。**
 *
 * 全应用只有这一种圆形按钮实现。此前的毛病是圆形 / 胶囊 / 圆角矩形混用，
 * 界面上同一行里三种形状并存，很乱。
 */
@Composable
fun IconCircleButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    iconSize: Dp = 18.dp,
    enabled: Boolean = true,
    /** 非空则铺一层底色。 */
    background: Color? = null,
    tint: Color? = null,
    /** 描边。与「图标 + 箭头」的胶囊入口保持同一套视觉语言。 */
    outlined: Boolean = false,
    outlineColor: Color? = null,
    /** 形状。默认圆形；配合更宽的 [width] 传 `PillShape` 就是胶囊。 */
    shape: Shape = CircleShape,
    /** 宽。默认与 [size] 相同（正方形/圆）；胶囊形要显式给一个更宽的值。 */
    width: Dp = size,
    painter: Painter? = null,
) {
    val colors = LocalChatColors.current
    val interaction = remember { MutableInteractionSource() }
    val resolvedTint = tint ?: when {
        !enabled -> colors.placeholder
        else -> MaterialTheme.colorScheme.onSurface
    }
    Box(
        modifier = modifier
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .minimumInteractiveComponentSize()
            .width(width)
            .height(size)
            .clip(shape)
            .indication(interaction, LocalIndication.current)
            .then(if (background != null) Modifier.background(background) else Modifier)
            .then(
                if (outlined) {
                    Modifier.border(
                        width = 1.dp,
                        color = outlineColor ?: colors.outline,
                        shape = shape,
                    )
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painter ?: rememberVectorPainter(icon),
            contentDescription = contentDescription,
            tint = resolvedTint,
            modifier = Modifier.size(iconSize),
        )
    }
}

/**
 * 顶栏蜡笔圆钮（demo `.circ.sk`）：44dp 微微不圆的纸片，带蜡笔描边与右下硬投影，按下往右下压。
 *
 * 主界面顶栏、长期记忆与每日打卡右上角统一共用，切页时位置、尺寸与按压手感保持一致。
 */
@Composable
fun TopBarCircleButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    seed: Int = 7,
) {
    val colors = LocalChatColors.current
    Box(
        modifier = modifier
            .crayonPressable(
                shape = WobblyCircleShape,
                surfaceModifier = Modifier.minimumInteractiveComponentSize().size(44.dp),
                background = colors.card,
                onClick = onClick,
                borderWidth = SoftLineWidth,
                borderColor = if (enabled) colors.softLine else colors.outline,
                seed = seed,
                enabled = enabled,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) MaterialTheme.colorScheme.onBackground else colors.placeholder,
            modifier = Modifier.size(22.dp),
        )
    }
}

/**
 * **带文字的按钮 = 胶囊。**
 *
 * 用于「深度思考」「创作模式」这类标签，以及各处确认按钮。
 */
@Composable
fun CapsuleButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
    selected: Boolean = false,
    enabled: Boolean = true,
    /** true = 描边（默认）；false = 无边框的裸胶囊。 */
    outlined: Boolean = true,
    tintedPaper: Boolean = false,
) {
    val colors = LocalChatColors.current
    val contentColor = when {
        !enabled -> colors.processText
        selected -> colors.sayText
        else -> MaterialTheme.colorScheme.onSurface
    }

    // demo `.chip`：手绘小胶囊 + 细蜡笔边；选中时铺淡品牌色（`.on`），按下往右下压一点
    val borderColor = when {
        !enabled -> colors.divider
        selected || tintedPaper -> colors.selectedEdge(MaterialTheme.colorScheme.primary)
        else -> colors.softLine
    }

    Row(
        modifier = modifier
            .crayonPressable(
                shape = SketchShapes.Chip,
                surfaceModifier = Modifier.minimumInteractiveComponentSize(),
                background = if (selected || (enabled && tintedPaper)) colors.capsuleSelected else colors.card,
                onClick = onClick,
                shadow = false,
                borderWidth = if (outlined) SoftLineWidth else 0.dp,
                borderColor = borderColor,
                seed = 17,
                enabled = enabled,
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(16.dp),
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = contentColor,
            maxLines = 1,
        )
        if (trailingIcon != null) {
            Icon(
                imageVector = trailingIcon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

/**
 * **整行宽的主操作**：一页只有一个的提交动作（如「保存配置」）。
 *
 * 仍是胶囊（带文字的按钮 = 胶囊），只是实心铺主色 —— 与 [AppConfirmDialog]
 * 的确认键同形同字号。不可用时退成分隔线色底 + 占位色字：一眼看出"现在点不了"，
 * 而不是点了没反应。
 */
@Composable
fun PrimaryPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = LocalChatColors.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            // demo `.btns .pri`：品牌色实心、手绘大圆角、硬投影 —— 底部那颗唯一的主按钮
            .crayonPressable(
                shape = SketchShapes.Pill,
                surfaceModifier = Modifier.minimumInteractiveComponentSize(),
                background = if (enabled) MaterialTheme.colorScheme.primary else colors.divider,
                onClick = onClick,
                shadow = enabled,
                borderWidth = 0.dp,
                enabled = enabled,
            )
            .padding(vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleSmall,
            color = if (enabled) MaterialTheme.colorScheme.onPrimary else colors.placeholder,
        )
    }
}
