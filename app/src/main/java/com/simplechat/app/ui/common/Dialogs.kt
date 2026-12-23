package com.simplechat.app.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.simplechat.app.R
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import com.simplechat.app.ui.theme.SimpleChatTheme
import com.simplechat.app.ui.theme.ThemeMode

@Composable
internal fun JournalDialog(
    onDismissRequest: () -> Unit,
    properties: DialogProperties = DialogProperties(),
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(onDismissRequest = onDismissRequest, properties = properties) {
        ApplyDialogSystemBars()
        val colors = LocalChatColors.current
        val shape = SketchShapes.Card
        Column(
            modifier = modifier
                .imePadding()
                .widthIn(max = 428.dp)
                .fillMaxWidth()
                .padding(5.dp)
                .hardShadow(shape, cacheMask = false)
                .background(colors.menuBackground, shape)
                .crayonBorder(shape, color = colors.softLine, width = SoftLineWidth, seed = 17, growing = true)
                .padding(18.dp),
            content = content,
        )
    }
}

/** 通用文本输入弹窗（重命名 / 编辑等）。 */
@Composable
fun AppTextInputDialog(
    title: String,
    initial: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    placeholder: String = "",
) {
    val colors = LocalChatColors.current
    // 光标放在末尾：改名多半是在原标题后面补几个字。默认的光标在开头，得先拖到最后
    var value by remember { mutableStateOf(TextFieldValue(initial, selection = TextRange(initial.length))) }
    val focusRequester = remember { FocusRequester() }
    val shape = SketchShapes.Small

    JournalDialog(
        onDismissRequest = onDismiss,
        // 见 AiEditDialog 里同一处的注释：不吃掉 inset，imePadding() 才有值
        properties = DialogProperties(decorFitsSystemWindows = false),
    ) {
        LaunchedEffect(Unit) {
            withFrameNanos { }
            runCatching { focusRequester.requestFocus() }
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.size(14.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.fieldBackground, shape)
                .crayonBorder(shape, colors.outline, width = 1.dp, seed = 3)
                .padding(start = 12.dp, end = 4.dp),
        ) {
            BasicTextField(
                value = value,
                onValueChange = { value = it },
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 12.dp)
                    .focusRequester(focusRequester),
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                singleLine = true,
                // 键盘上的「完成」= 保存，不必再伸手去点按钮
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (value.text.isNotBlank()) onConfirm(value.text) }),
                decorationBox = { inner ->
                    Box {
                        if (value.text.isEmpty() && placeholder.isNotEmpty()) {
                            Text(
                                text = placeholder,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        inner()
                    }
                },
            )
            if (value.text.isNotEmpty()) {
                Box(
                    Modifier.size(40.dp).clip(CircleShape).clickable(role = Role.Button) {
                        value = TextFieldValue("")
                        focusRequester.requestFocus()
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(AppIcons.Close, stringResource(R.string.action_clear), modifier = Modifier.size(18.dp))
                }
            }
        }

        Spacer(Modifier.size(18.dp))

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            JournalDialogAction(stringResource(R.string.action_cancel), onClick = onDismiss)
            JournalDialogAction(
                stringResource(R.string.action_save),
                primary = true,
                enabled = value.text.isNotBlank(),
                onClick = { onConfirm(value.text) },
            )
        }
    }
}

/** 通用确认弹窗（删除等破坏性操作）。 */
@Composable
fun AppConfirmDialog(
    title: String,
    message: String? = null,
    confirmText: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    destructive: Boolean = false,
    icon: ImageVector? = null,
) {
    JournalDialog(onDismissRequest = onDismiss) {
        JournalConfirmContents(title, message, confirmText, destructive, onDismiss, onConfirm, icon)
    }
}

/**
 * 轻量圆圈问号「?」说明按钮：视觉保持克制（18dp 圆圈），点击热区 40dp，
 * 点击后弹出手账风说明弹窗，避免大段说明文字直接堆在页面上造成认知负担。
 */
@Composable
fun HelpInfoButton(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    var open by remember { mutableStateOf(false) }
    val desc = stringResource(R.string.action_help_info, title)

    Box(
        modifier = modifier
            .size(40.dp)
            .clip(CircleShape)
            .semantics { contentDescription = desc }
            .clickable(role = Role.Button) { open = true },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(18.dp)
                .background(colors.fieldBackground, CircleShape)
                .border(1.2.dp, colors.outline, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "?",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.Bold,
                    lineHeight = MaterialTheme.typography.labelSmall.fontSize,
                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (open) {
        JournalDialog(onDismissRequest = { open = false }) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .background(colors.capsuleSelected, CircleShape)
                        .border(1.3.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "?",
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.Bold,
                            platformStyle = PlatformTextStyle(includeFontPadding = false),
                        ),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
            }
            Spacer(Modifier.size(12.dp))
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.size(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                JournalDialogAction(
                    text = stringResource(R.string.action_got_it),
                    primary = true,
                    onClick = { open = false },
                )
            }
        }
    }
}

@Composable
private fun ColumnScope.JournalConfirmContents(
    title: String,
    message: String?,
    confirmText: String,
    destructive: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    icon: ImageVector? = null,
) {
    val colors = LocalChatColors.current
    val tint = if (destructive) colors.dangerText else MaterialTheme.colorScheme.onSurface
    Box(
        modifier = Modifier
            .size(40.dp)
            .background(if (destructive) colors.danger.copy(alpha = 0.14f) else colors.capsuleSelected, SketchShapes.Small),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon ?: if (destructive) AppIcons.Trash else AppIcons.Check, contentDescription = null, tint = tint)
    }
    Text(
        text = title,
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(top = 8.dp).semantics { heading() },
    )
    if (message != null) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f, fill = false).padding(top = 6.dp).verticalScroll(rememberScrollState()),
        )
    }
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        JournalDialogAction(stringResource(R.string.action_cancel), onClick = onDismiss)
        JournalDialogAction(confirmText, onConfirm, primary = !destructive, destructive = destructive)
    }
}

@Composable
internal fun JournalDialogAction(
    text: String,
    onClick: () -> Unit,
    primary: Boolean = false,
    destructive: Boolean = false,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) {
    val colors = LocalChatColors.current
    val scheme = MaterialTheme.colorScheme
    val shape = SketchShapes.PillNeat
    val ink = when {
        !enabled -> colors.placeholder
        destructive -> colors.dangerText
        primary -> scheme.onPrimary
        else -> scheme.onSurface
    }
    val button = if (destructive || primary) {
        val background = when {
            !enabled -> colors.divider
            destructive -> colors.danger.copy(alpha = 0.14f)
            else -> scheme.primary
        }
        Modifier.crayonPressable(
            shape = shape,
            background = background,
            onClick = onClick,
            enabled = enabled,
            shadow = enabled,
            borderColor = if (destructive) colors.dangerEdge else colors.solidEdge(scheme.primary, LocalIsDarkTheme.current),
            borderWidth = if (enabled) SoftLineWidth else 0.dp,
            shadowX = 2.dp,
            shadowY = 3.dp,
        )
    } else {
        Modifier.clip(shape).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    }
    Row(
        modifier = button.heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(18.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.titleSmall,
            color = ink,
        )
    }
}

@Preview(name = "Journal confirmation · day", locale = "zh", widthDp = 360)
@Preview(name = "Journal confirmation · night", locale = "zh", widthDp = 360, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun JournalConfirmPreview() {
    SimpleChatTheme(themeMode = ThemeMode.SYSTEM) {
        Column(Modifier.paper().padding(24.dp).background(LocalChatColors.current.card, SketchShapes.Card).padding(18.dp)) {
            JournalConfirmContents(
                title = stringResource(R.string.memory_clear_title),
                message = stringResource(R.string.memory_clear_body),
                confirmText = stringResource(R.string.memory_clear_confirm),
                destructive = true,
                onDismiss = {},
                onConfirm = {},
            )
        }
    }
}
