package com.simplechat.app.ui.common

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp
import com.simplechat.app.ui.theme.ChatColors

/** 白纸底控件的浅墨线，与设置卡片一致。 */
internal val SoftLineWidth = 1.35.dp
internal val ChatColors.softLine: Color get() = crayonLine.copy(alpha = 0.50f)

/** 主题色实心按钮的同色浅边。 */
internal fun ChatColors.solidEdge(primary: Color, dark: Boolean): Color =
    if (dark) Color.White.copy(alpha = 0.35f).compositeOver(primary)
    else primary.copy(alpha = 0.45f).compositeOver(card)

/** 选中浅底的同色浅边。 */
internal fun ChatColors.selectedEdge(primary: Color): Color =
    primary.copy(alpha = 0.35f).compositeOver(capsuleSelected)

/** 危险操作浅红底的同色浅边。 */
internal val ChatColors.dangerEdge: Color get() = danger.copy(alpha = 0.40f).compositeOver(card)
