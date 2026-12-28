package com.simplechat.app.ui.settings

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenuCheck
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftLineWidth
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.SimpleChatTheme
import com.simplechat.app.ui.theme.ThemeMode
import com.simplechat.app.ui.theme.primary

/** 显示密钥（Lucide: eye），与 AppIcons.EyeOff 成对使用。 */
internal val EyeOpenIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "EyeOpen",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(2.062f, 12.348f)
            arcToRelative(1f, 1f, 0f, false, true, 0f, -0.696f)
            arcToRelative(10.75f, 10.75f, 0f, false, true, 19.876f, 0f)
            arcToRelative(1f, 1f, 0f, false, true, 0f, 0.696f)
            arcToRelative(10.75f, 10.75f, 0f, false, true, -19.876f, 0f)
            close()
            moveTo(9f, 12f)
            arcToRelative(3f, 3f, 0f, true, true, 6f, 0f)
            arcToRelative(3f, 3f, 0f, true, true, -6f, 0f)
            close()
        }
    }.build()
}

@Composable
internal fun <T> ChoiceDialog(
    title: String,
    options: List<Pair<T, String>>,
    selected: T?,
    searchable: Boolean = false,
    onDismiss: () -> Unit,
    onSelect: (T) -> Unit,
) {
    JournalDialog(onDismissRequest = onDismiss) {
        ChoiceDialogContent(
            title = title,
            options = options,
            selected = selected,
            searchable = searchable,
            onSelect = onSelect,
        )
    }
}

@Composable
private fun <T> ChoiceDialogContent(
    title: String,
    options: List<Pair<T, String>>,
    selected: T?,
    searchable: Boolean = false,
    onSelect: (T) -> Unit,
) {
    val colors = LocalChatColors.current
    val itemShape = SketchShapes.Chip
    Column(Modifier.fillMaxWidth().heightIn(max = 480.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(bottom = 12.dp).semantics { heading() },
        )
        var query by remember { mutableStateOf("") }
        if (searchable) {
            FieldBox {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = AppIcons.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        decorationBox = { inner ->
                            Box {
                                if (query.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.sw_search_model),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colors.placeholder,
                                    )
                                }
                                inner()
                            }
                        },
                    )
                }
            }
            Spacer(Modifier.size(10.dp))
        }
        Column(
            Modifier
                .selectableGroup()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            options.filter { it.second.contains(query.trim(), true) || it.first.toString().contains(query.trim(), true) }.forEach { (item, label) ->
                val isSelected = item == selected
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(itemShape)
                        .background(if (isSelected) colors.fieldBackground else Color.Transparent, itemShape)
                        .selectable(selected = isSelected, role = Role.RadioButton, onClick = { onSelect(item) })
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    AppMenuCheck(selected = isSelected)
                }
            }
        }
    }
}

/**
 * 单行（密钥为多行遮罩）输入弹窗。
 *
 * - 打开即聚焦、光标停在**末尾**：改地址 / 模型名多半是在原值上补几个字，
 *   光标落在开头还得先手动挪过去；
 * - 键盘弹起时卡片整体上移（`decorFitsSystemWindows = false` + `imePadding`，
 *   原因见 MessageEditDialog），不会被键盘挡住按钮；
 * - [confirmText] 默认「保存」；只改草稿、还要再统一保存的场景传「确定」，
 *   免得用户以为点完就生效了。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TextInputDialog(
    title: String,
    initial: String,
    placeholder: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    secret: Boolean = false,
    confirmText: String? = null,
    multiline: Boolean = false,
    description: String? = null,
    saving: Boolean = false,
    error: String? = null,
    validate: (String) -> String? = { null },
    presets: List<Pair<String, String>> = emptyList(),
    presetsTitle: String? = null,
    onDelete: (() -> Unit)? = null,
) {
    val colors = LocalChatColors.current
    var field by remember { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }
    var revealSecret by remember { mutableStateOf(false) }
    val value = field.text
    val validation = validate(value)
    val focus = remember { FocusRequester() }

    JournalDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        properties = DialogProperties(decorFitsSystemWindows = false),
    ) {
        LaunchedEffect(Unit) {
            withFrameNanos { }
            runCatching { focus.requestFocus() }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            if (description != null) {
                Spacer(Modifier.size(8.dp))
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.size(14.dp))

            FieldBox {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    BasicTextField(
                        value = field,
                        onValueChange = { field = it },
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(focus),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        readOnly = saving,
                        singleLine = !secret && !multiline,
                        minLines = if (multiline) 3 else 1,
                        maxLines = if (multiline) 5 else Int.MAX_VALUE,
                        visualTransformation = if (secret && !revealSecret) {
                            PasswordVisualTransformation()
                        } else {
                            VisualTransformation.None
                        },
                        decorationBox = { inner ->
                            Box {
                                if (value.isEmpty()) {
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
                    if (secret) {
                        val toggleDesc = stringResource(
                            if (revealSecret) R.string.a11y_hide_secret else R.string.a11y_show_secret,
                        )
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .semantics { contentDescription = toggleDesc }
                                .clickable(enabled = !saving, role = Role.Button) {
                                    revealSecret = !revealSecret
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (revealSecret) AppIcons.EyeOff else EyeOpenIcon,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            if (presets.isNotEmpty()) {
                Spacer(Modifier.size(12.dp))
                if (!presetsTitle.isNullOrBlank()) {
                    Text(
                        text = presetsTitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.size(6.dp))
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    presets.forEach { (presetLabel, presetValue) ->
                        CapsuleButton(
                            text = presetLabel,
                            selected = value.trim().equals(presetValue, ignoreCase = true),
                            enabled = !saving,
                            onClick = { field = TextFieldValue(presetValue, TextRange(presetValue.length)) },
                        )
                    }
                }
            }

            // 空字段已有占位提示时，保留禁用状态，避免首次打开就重复显示相同的红字。
            val shownError = validation?.takeUnless { value.isEmpty() && it == placeholder } ?: error
            if (shownError != null) {
                Spacer(Modifier.size(8.dp))
                Text(
                    text = shownError,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.dangerText,
                )
            }
            Spacer(Modifier.size(18.dp))

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (onDelete != null) {
                    TextAction(stringResource(R.string.action_delete), onClick = onDelete, destructive = true, enabled = !saving)
                }
                TextAction(stringResource(R.string.action_cancel), onClick = onDismiss, enabled = !saving)
                TextAction(
                    text = confirmText ?: stringResource(R.string.action_save),
                    primary = true,
                    onClick = { onConfirm(value) },
                    enabled = !saving && validation == null,
                )
            }
        }
    }
}

@Preview(name = "Choice dialog · day", locale = "zh", widthDp = 390)
@Preview(name = "Choice dialog · night", locale = "zh", widthDp = 390, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ChoiceDialogPreview() {
    SimpleChatTheme(themeMode = ThemeMode.SYSTEM) {
        val colors = LocalChatColors.current
        val shape = SketchShapes.Card
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .paper()
                .padding(20.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .hardShadow(shape, cacheMask = false)
                    .background(colors.menuBackground, shape)
                    .crayonBorder(shape, color = colors.softLine, width = SoftLineWidth, seed = 17)
                    .padding(18.dp),
            ) {
                ChoiceDialogContent<String?>(
                    title = stringResource(R.string.sticker_group_move),
                    options = listOf(
                        null to stringResource(R.string.sticker_group_create_move),
                        "" to stringResource(R.string.sticker_group_custom),
                        "daily" to "日常可爱",
                        "work" to "摸鱼吐槽",
                    ),
                    selected = "",
                    searchable = false,
                    onSelect = {},
                )
            }
        }
    }
}
