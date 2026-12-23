package com.simplechat.app.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.guide.LocalGuideReady
import com.simplechat.app.ui.common.DashedDivider
import com.simplechat.app.ui.common.MotionEasing
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftLineWidth
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.softLine

/** 输入栏上方的面板容器；展开时由输入区统一测高，为消息列表留出空间。 */
@Composable
fun InputPanel(
    visible: Boolean,
    modifier: Modifier = Modifier,
    scrollContent: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalChatColors.current
    val shape = SketchShapes.Card

    AnimatedVisibility(
        visible = visible,
        enter = expandVertically(tween(200, easing = MotionEasing)) + fadeIn(tween(160)),
        exit = shrinkVertically(tween(150, easing = MotionEasing)) + fadeOut(tween(120)),
        modifier = modifier,
    ) {
        val settled = visible && transition.currentState == EnterExitState.Visible &&
            transition.targetState == EnterExitState.Visible && !transition.isRunning
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // 底下留 4dp 给硬投影：展开动画会按自身边界裁切
                .padding(start = 14.dp, end = 14.dp, bottom = 4.dp)
                .hardShadow(shape, cacheMask = false)
                .background(colors.card, shape)
                .crayonBorder(shape, color = colors.softLine, width = SoftLineWidth, seed = 11, growing = true)
                .heightIn(max = 360.dp)
                .then(if (scrollContent) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                .padding(start = 12.dp, end = 12.dp, top = 14.dp, bottom = 12.dp),
        ) {
            CompositionLocalProvider(LocalGuideReady provides (LocalGuideReady.current && settled)) {
                content()
            }
        }
    }
}

/** 面板内的小节标题。 */
@Composable
fun PanelSectionTitle(
    text: String,
    modifier: Modifier = Modifier,
    trailing: @Composable (() -> Unit)? = null,
) {
    val colors = LocalChatColors.current
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = colors.processText,
            modifier = Modifier.weight(1f),
        )
        trailing?.invoke()
    }
}

/** 面板里的输入框、只读框、可选行：demo `.edit textarea` / `.mtext` 的 14dp 圆角。 */
internal val PanelFieldShape = RoundedCornerShape(14.dp)

@Composable
internal fun PanelDivider(modifier: Modifier = Modifier) {
    // demo `.opts` 的 2px dashed 上边
    DashedDivider(modifier = modifier.fillMaxWidth())
}
