package com.simplechat.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.data.Res
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.JournalDialogAction
import com.simplechat.app.ui.common.SegmentedSwitch
import com.simplechat.app.ui.theme.LocalChatColors

private enum class ThinkingOverrideChoice { AUTO, FORCE_ON, FORCE_OFF }

private val OverrideWindowPresets = listOf(32_000, 64_000, 128_000, 200_000, 256_000, 512_000, 1_000_000)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ModelCapabilityOverrideDialog(
    model: ModelInfo,
    thinkingOverride: Boolean?,
    windowOverride: Int?,
    maxOutput: Int?,
    onSetDefault: (() -> Unit)?,
    onMaxOutputChange: (Int?) -> Unit,
    onThinkingChange: (Boolean?) -> Unit,
    onWindowChange: (Int?) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalChatColors.current
    val currentThinkingChoice = when (thinkingOverride) {
        null -> ThinkingOverrideChoice.AUTO
        true -> ThinkingOverrideChoice.FORCE_ON
        false -> ThinkingOverrideChoice.FORCE_OFF
    }

    JournalDialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                text = stringResource(R.string.api_models_override_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.size(4.dp))
            Text(
                text = model.id,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = colors.processText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            Spacer(Modifier.size(14.dp))
            Text(
                text = stringResource(R.string.api_models_override_thinking),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.size(6.dp))
            SegmentedSwitch(
                options = listOf(
                    ThinkingOverrideChoice.AUTO,
                    ThinkingOverrideChoice.FORCE_ON,
                    ThinkingOverrideChoice.FORCE_OFF,
                ),
                selected = currentThinkingChoice,
                onSelect = { choice ->
                    val value = when (choice) {
                        ThinkingOverrideChoice.AUTO -> null
                        ThinkingOverrideChoice.FORCE_ON -> true
                        ThinkingOverrideChoice.FORCE_OFF -> false
                    }
                    onThinkingChange(value)
                },
                label = { choice ->
                    when (choice) {
                        ThinkingOverrideChoice.AUTO -> Res.get(R.string.api_models_override_thinking_auto)
                        ThinkingOverrideChoice.FORCE_ON -> Res.get(R.string.api_models_override_thinking_on)
                        ThinkingOverrideChoice.FORCE_OFF -> Res.get(R.string.api_models_override_thinking_off)
                    }
                },
                height = 36.dp,
            )

            Spacer(Modifier.size(16.dp))
            Text(
                text = stringResource(R.string.api_models_override_window),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.size(4.dp))
            Text(
                text = stringResource(R.string.context_model_window_hint, model.displayName),
                style = MaterialTheme.typography.bodySmall,
                color = colors.processText,
            )
            Spacer(Modifier.size(10.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OverrideWindowPresets.forEach { preset ->
                    val label = if (preset >= 1_000_000) "1M" else "${preset / 1_000}K"
                    val selected = (windowOverride != null && windowOverride == preset) ||
                        (windowOverride == null && model.isKnownWindow && model.contextWindow == preset)
                    CapsuleButton(
                        text = label,
                        selected = selected,
                        onClick = { onWindowChange(preset) },
                    )
                }
            }

            var window by remember(model.id, windowOverride) { mutableStateOf(windowOverride?.toString().orEmpty()) }
            var output by remember(model.id, maxOutput) { mutableStateOf(maxOutput?.toString().orEmpty()) }
            val numbersValid = (window.isBlank() || (window.toIntOrNull() ?: 0) > 0) &&
                (output.isBlank() || (output.toIntOrNull() ?: 0) > 0)
            val numbersDirty = window.toIntOrNull() != windowOverride || output.toIntOrNull() != maxOutput

            Spacer(Modifier.size(14.dp))
            Text(
                text = stringResource(R.string.sw_custom_window),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.size(6.dp))
            FieldBox {
                BasicTextField(
                    value = window,
                    onValueChange = { window = it.filter(Char::isDigit) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                        fontFamily = FontFamily.Monospace,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    decorationBox = { inner ->
                        Box {
                            if (window.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.sw_token_reset),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.placeholder,
                                )
                            }
                            inner()
                        }
                    },
                )
            }

            Spacer(Modifier.size(12.dp))
            Text(
                text = stringResource(R.string.sw_max_out),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.size(6.dp))
            FieldBox {
                BasicTextField(
                    value = output,
                    onValueChange = { output = it.filter(Char::isDigit) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                        fontFamily = FontFamily.Monospace,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    decorationBox = { inner ->
                        Box {
                            if (output.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.sw_token_reset),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.placeholder,
                                )
                            }
                            inner()
                        }
                    },
                )
            }

            Spacer(Modifier.size(16.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (onSetDefault != null) {
                    JournalDialogAction(
                        text = stringResource(R.string.sw_default_model),
                        onClick = onSetDefault,
                    )
                }
                JournalDialogAction(
                    text = stringResource(R.string.context_model_window_reset),
                    onClick = {
                        onWindowChange(null)
                        onMaxOutputChange(null)
                    },
                )
                if (numbersDirty) {
                    JournalDialogAction(
                        text = stringResource(R.string.action_save),
                        primary = true,
                        enabled = numbersValid,
                        onClick = {
                            onWindowChange(window.toIntOrNull())
                            onMaxOutputChange(output.toIntOrNull())
                        },
                    )
                } else {
                    JournalDialogAction(
                        text = stringResource(R.string.action_close),
                        primary = true,
                        onClick = onDismiss,
                    )
                }
            }
        }
    }
}

/**
 * 模型管理卡片内 2×2 等宽手账动作键：
 * - 第一行（`emphasized = false`）用于批量筛选操作，柔和纸面底色、轻描边，视觉不抢主操作；
 * - 第二行（`emphasized = true`）用于拉取/添加模型来源，带手账微硬影，主次分明且与上方分段开关左右齐平。
 */
