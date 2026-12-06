package com.simplechat.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.common.CrayonSheet
import com.simplechat.app.ui.common.SheetButton
import com.simplechat.app.ui.theme.LocalChatColors

/** demo `.edit textarea` 的 14px 圆角。 */
private val EditFieldShape = RoundedCornerShape(14.dp)

/**
 * 编辑 AI 回复（demo `editHTML`）：底部手账面板，抓手 → 浅底多行输入 → 一排平分的按钮。
 *
 * 只有**这里**需要区分两个出口：
 * - 「保存」——该位置新增一个版本，后面照旧
 * - 「保存并发送」——新增版本后，据此继续往下生成
 *
 * 所以按钮是「取消 · 保存 · 保存并发送」三个（demo 只有两个），主操作仍是最右那个主题色。
 *
 * 用户消息不弹这个 —— 它走输入栏的「修改输入」，一个发送键就够。
 *
 * 键盘：[CrayonSheet] 的窗口是边到边的（`decorFitsSystemWindows = false`），
 * 面板自带 `imePadding()`，键盘弹起时按钮会被顶上来，不会被盖住。
 */
@Composable
fun AiEditDialog(
    value: String,
    onValueChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    onSaveAndSend: (String) -> Unit,
) {
    val colors = LocalChatColors.current
    val focusRequester = remember { FocusRequester() }

    CrayonSheet(onDismiss = onDismiss) {
        LaunchedEffect(Unit) {
            withFrameNanos { }
            runCatching { focusRequester.requestFocus() }
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.fieldBackground, EditFieldShape)
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .heightIn(min = 90.dp, max = 300.dp)
                .focusRequester(focusRequester),
            textStyle = MaterialTheme.typography.bodyMedium.copy(
                fontSize = 15.sp,
                color = MaterialTheme.colorScheme.onSurface,
            ),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SheetButton(
                text = stringResource(R.string.action_cancel),
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
            )
            SheetButton(
                text = stringResource(R.string.action_save),
                onClick = { onSave(value) },
                enabled = value.isNotBlank(),
                modifier = Modifier.weight(1f),
            )
            SheetButton(
                text = stringResource(R.string.msg_save_and_send),
                onClick = { onSaveAndSend(value) },
                primary = true,
                enabled = value.isNotBlank(),
                modifier = Modifier.weight(1.3f),
            )
        }
    }
}
