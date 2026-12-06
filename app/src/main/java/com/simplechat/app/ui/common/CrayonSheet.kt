package com.simplechat.app.ui.common

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.simplechat.app.ui.theme.LocalChatColors

/** demo `.sheet` 的 `border-radius: 26px 30px 24px 28px`。 */
private val SheetShape = SketchShape(26.dp to 26.dp, 30.dp to 30.dp, 24.dp to 24.dp, 28.dp to 28.dp)

/**
 * 底部弹出的手账卡片（demo 的 `.sheet`）：离屏幕三边各留 8dp、顶上一根抓手、硬投影，从下往上滑出来。
 *
 * 点卡片外面关闭。卡片本身不描蜡笔边 —— demo 里也只有投影，大块面板描边会显得框太重。
 */
@Composable
fun CrayonSheet(
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalChatColors.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        var shown by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            // 等 Dialog 窗口完成首帧 attach 再启动入场动画，避免与窗口创建/测量撞车掉帧
            withFrameNanos { }
            shown = true
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(interactionSource = null, indication = null, onClick = onDismiss)
                .navigationBarsPadding()
                .imePadding(),
            contentAlignment = Alignment.BottomCenter,
        ) {
            AnimatedVisibility(
                visible = shown,
                enter = slideInVertically(tween(240)) { it / 2 } + fadeIn(tween(200)),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 8.dp, end = 8.dp + 3.dp, bottom = 8.dp + 4.dp)
                        .hardShadow(SheetShape, cacheMask = false)
                        .background(colors.card, SheetShape)
                        // 吃掉卡片内的点击，免得点到空白处也关掉
                        .clickable(interactionSource = null, indication = null, onClick = {})
                        .padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 16.dp),
                ) {
                    Box(
                        Modifier
                            .align(Alignment.CenterHorizontally)
                            .padding(bottom = 10.dp)
                            .width(40.dp)
                            .height(4.dp)
                            .background(colors.outline, RoundedCornerShape(3.dp)),
                    )
                    content()
                }
            }
        }
    }
}

/**
 * 弹层底部的按钮（demo 的 `.sheet .cancel`、编辑框的「保存 / 取消」）：圆角 16、无描边。
 *
 * @param primary 主操作：主题色底、纸色字；否则是浅底墨色字。
 */
@Composable
fun SheetButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    destructive: Boolean = false,
    enabled: Boolean = true,
) {
    val colors = LocalChatColors.current
    val shape = RoundedCornerShape(16.dp)
    val bg = when {
        !enabled -> colors.fieldBackground
        destructive -> colors.danger
        primary -> MaterialTheme.colorScheme.primary
        else -> colors.fieldBackground
    }
    val fg: Color = when {
        !enabled -> colors.placeholder
        primary -> MaterialTheme.colorScheme.onPrimary
        destructive -> colors.card
        else -> MaterialTheme.colorScheme.onSurface
    }
    Box(
        modifier = modifier.crayonPressable(
            shape = shape,
            background = bg,
            onClick = onClick,
            shadow = false,
            borderWidth = 0.dp,
            enabled = enabled,
        ).padding(vertical = 10.dp, horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp),
            color = fg,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
    }
}
