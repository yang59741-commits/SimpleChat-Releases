package com.simplechat.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.simplechat.app.R
import com.simplechat.app.data.GatewayKeyEntry
import com.simplechat.app.net.GatewayKeyHealthStatus
import com.simplechat.app.net.GatewayKeyRuntimeHealth
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppSwitch
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.theme.LocalChatColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GatewayKeyEntryRow(
    index: Int,
    totalCount: Int,
    entry: GatewayKeyEntry,
    displayLabel: String,
    health: GatewayKeyRuntimeHealth?,
    nowEpochMs: Long,
    healthyColor: Color,
    testing: Boolean,
    canTest: Boolean,
    testResult: SingleKeyTestResult?,
    onToggleEnabled: (Boolean) -> Unit,
    onTest: () -> Unit,
    onEdit: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = LocalChatColors.current
    val cooling = health != null && health.isCoolingAt(nowEpochMs)
    val remainingMs = if (cooling) (health.cooldownUntilEpochMs - nowEpochMs).coerceAtLeast(0L) else 0L

    val statusText: String
    val statusColor: Color
    when {
        !entry.enabled -> {
            statusText = stringResource(R.string.api_keys_status_disabled)
            statusColor = colors.placeholder
        }
        cooling && health.status == GatewayKeyHealthStatus.COOLING_RATE_LIMIT -> {
            statusText = stringResource(R.string.api_keys_status_rate_limit, formatCooldownRemaining(remainingMs))
            statusColor = colors.warningText
        }
        cooling && health.status == GatewayKeyHealthStatus.COOLING_AUTH_OR_QUOTA -> {
            statusText = stringResource(R.string.api_keys_status_auth_quota_cd, formatCooldownRemaining(remainingMs))
            statusColor = colors.dangerText
        }
        cooling && health.status == GatewayKeyHealthStatus.COOLING_TRANSIENT -> {
            statusText = stringResource(R.string.api_keys_status_transient, formatCooldownRemaining(remainingMs))
            statusColor = colors.warningText
        }
        health?.status == GatewayKeyHealthStatus.COOLING_AUTH_OR_QUOTA -> {
            statusText = stringResource(R.string.api_keys_status_auth_quota)
            statusColor = colors.dangerText
        }
        else -> {
            statusText = stringResource(R.string.api_keys_status_healthy)
            statusColor = healthyColor
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "#${index + 1}",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                ),
                color = if (entry.enabled) MaterialTheme.colorScheme.primary else colors.placeholder,
                modifier = Modifier
                    .background(
                        if (entry.enabled) colors.capsuleSelected else colors.fieldBackground,
                        RoundedCornerShape(6.dp),
                    )
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = displayLabel,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (entry.enabled) MaterialTheme.colorScheme.onSurface else colors.placeholder,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                        color = statusColor,
                        modifier = Modifier
                            .background(statusColor.copy(alpha = 0.13f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                }
                Text(
                    text = maskKey(entry.key),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            AppSwitch(
                checked = entry.enabled,
                onCheckedChange = onToggleEnabled,
            )
        }

        if (testResult != null) {
            Text(
                text = testResult.message,
                style = MaterialTheme.typography.labelSmall,
                color = if (testResult.ok) healthyColor else colors.dangerText,
            )
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            KeyActionPill(
                text = stringResource(if (testing) R.string.api_keys_action_testing else R.string.api_keys_action_test),
                enabled = canTest && entry.enabled && entry.key.isNotBlank() && !testing,
                onClick = onTest,
            )
            KeyActionPill(
                text = stringResource(R.string.api_keys_action_edit),
                onClick = onEdit,
            )
            if (totalCount > 1) {
                KeyActionPill(
                    text = stringResource(R.string.api_keys_action_move_up),
                    enabled = index > 0,
                    onClick = onMoveUp,
                )
                KeyActionPill(
                    text = stringResource(R.string.api_keys_action_move_down),
                    enabled = index < totalCount - 1,
                    onClick = onMoveDown,
                )
            }
            KeyActionPill(
                text = stringResource(R.string.action_delete),
                destructive = true,
                onClick = onDelete,
            )
        }
    }
}

@Composable
private fun KeyActionPill(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    destructive: Boolean = false,
) {
    val colors = LocalChatColors.current
    val ink = when {
        !enabled -> colors.placeholder
        destructive -> colors.dangerText
        else -> MaterialTheme.colorScheme.onSurface
    }
    val bg = when {
        !enabled -> colors.fieldBackground.copy(alpha = 0.55f)
        destructive -> colors.danger.copy(alpha = 0.10f)
        else -> colors.fieldBackground
    }
    val border = when {
        !enabled -> colors.divider
        destructive -> colors.danger.copy(alpha = 0.45f)
        else -> colors.outline
    }
    Box(
        modifier = Modifier
            .crayonPressable(
                shape = SketchShapes.Small,
                background = bg,
                onClick = onClick,
                shadow = false,
                borderWidth = 1.dp,
                borderColor = border,
                enabled = enabled,
            )
            .padding(horizontal = 10.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
            color = ink,
            maxLines = 1,
        )
    }
}

@Composable
internal fun KeyEditorDialog(
    title: String,
    initialLabel: String,
    initialKey: String,
    existingKeys: List<GatewayKeyEntry>,
    editingId: String?,
    onDismiss: () -> Unit,
    onConfirm: (label: String, key: String) -> Unit,
) {
    val colors = LocalChatColors.current
    var labelField by remember {
        mutableStateOf(TextFieldValue(initialLabel, TextRange(initialLabel.length)))
    }
    var keyField by remember {
        mutableStateOf(TextFieldValue(initialKey, TextRange(initialKey.length)))
    }
    var revealKey by remember { mutableStateOf(false) }
    var errorRes by remember { mutableStateOf<Int?>(null) }
    val keyFocus = remember { FocusRequester() }

    JournalDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(decorFitsSystemWindows = false),
    ) {
        LaunchedEffect(Unit) {
            withFrameNanos { }
            runCatching { keyFocus.requestFocus() }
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
            Spacer(Modifier.size(14.dp))

            Text(
                text = stringResource(R.string.api_keys_label_field),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.size(6.dp))
            FieldBox {
                BasicTextField(
                    value = labelField,
                    onValueChange = { labelField = it },
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    singleLine = true,
                    decorationBox = { inner ->
                        Box {
                            if (labelField.text.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.api_keys_label_placeholder),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            inner()
                        }
                    },
                )
            }

            Spacer(Modifier.size(12.dp))
            Text(
                text = "API Key",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.size(6.dp))
            FieldBox {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    BasicTextField(
                        value = keyField,
                        onValueChange = {
                            keyField = it
                            errorRes = null
                        },
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(keyFocus),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                            fontFamily = FontFamily.Monospace,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        singleLine = false,
                        maxLines = 4,
                        visualTransformation = if (revealKey) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        decorationBox = { inner ->
                            Box {
                                if (keyField.text.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.api_keys_secret_placeholder),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                inner()
                            }
                        },
                    )
                    val toggleDesc = stringResource(
                        if (revealKey) R.string.a11y_hide_secret else R.string.a11y_show_secret,
                    )
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .semantics { contentDescription = toggleDesc }
                            .clickable(role = Role.Button) { revealKey = !revealKey },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (revealKey) AppIcons.EyeOff else EyeOpenIcon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            errorRes?.let { resId ->
                Spacer(Modifier.size(8.dp))
                Text(
                    text = stringResource(resId),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.dangerText,
                )
            }

            Spacer(Modifier.size(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextAction(stringResource(R.string.action_cancel), onClick = onDismiss)
                Spacer(Modifier.size(8.dp))
                TextAction(
                    text = stringResource(R.string.action_save),
                    primary = true,
                    onClick = {
                        val trimmedKey = keyField.text.trim()
                        if (trimmedKey.isEmpty()) {
                            errorRes = R.string.api_keys_error_empty
                            return@TextAction
                        }
                        if (!trimmedKey.all { it.code in 33..126 }) {
                            errorRes = R.string.media_err_key_format
                            return@TextAction
                        }
                        val duplicate = existingKeys.any { it.id != editingId && it.key == trimmedKey }
                        if (duplicate) {
                            errorRes = R.string.api_keys_error_duplicate
                            return@TextAction
                        }
                        onConfirm(labelField.text.trim(), trimmedKey)
                    },
                )
            }
        }
    }
}
