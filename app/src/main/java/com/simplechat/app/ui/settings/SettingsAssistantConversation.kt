package com.simplechat.app.ui.settings

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.settings.assistant.ProposalCardStatus
import com.simplechat.app.settings.assistant.SettingsAssistantMessage
import com.simplechat.app.settings.assistant.SettingsAssistantRole
import com.simplechat.app.settings.catalog.AppSettingRoute
import com.simplechat.app.settings.catalog.SettingsChangeProposal
import com.simplechat.app.settings.catalog.SettingsNavigationAction
import com.simplechat.app.settings.catalog.SettingsUndoSnapshot
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftShape
import com.simplechat.app.ui.common.WobblyCircleShape
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.theme.LocalChatColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AssistantMessageBlock(
    message: SettingsAssistantMessage,
    onRetry: () -> Unit,
    isCjk: Boolean,
    proposalStatuses: Map<String, ProposalCardStatus>,
    proposalUndoSnapshots: Map<String, SettingsUndoSnapshot>,
    proposalFeedback: Map<String, String>,
    onApplyProposal: (SettingsChangeProposal, Set<String>) -> Unit,
    onDismissProposal: (String) -> Unit,
    onUndoProposal: (String, SettingsUndoSnapshot) -> Unit,
    onNavigate: (AppSettingRoute, String?) -> Unit,
) {
    val colors = LocalChatColors.current

    when (message.role) {
        SettingsAssistantRole.USER -> {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Box(
                    modifier = Modifier
                        .widthIn(max = 296.dp)
                        .hardShadow(SketchShapes.UserBubble, offsetX = 2.dp, offsetY = 3.dp)
                        .background(colors.userBubble, SketchShapes.UserBubble)
                        .crayonBorder(
                            shape = SketchShapes.UserBubble,
                            color = colors.userBubbleLine,
                            width = 1.4.dp,
                            seed = 11,
                        )
                        .padding(horizontal = 13.dp, vertical = 9.dp),
                ) {
                    Text(
                        text = message.text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onUserBubble,
                    )
                }
            }
        }

        SettingsAssistantRole.SYSTEM_NOTE -> {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.processText,
                    modifier = Modifier
                        .background(colors.fieldBackground, RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }

        SettingsAssistantRole.ASSISTANT -> {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val hasBubbleContent = message.text.isNotBlank() ||
                    message.streaming ||
                    message.usedFallbackMode ||
                    !message.errorMessage.isNullOrBlank() ||
                    message.navActions.isNotEmpty()

                if (hasBubbleContent) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .hardShadow(SketchShapes.AiBubble, offsetX = 2.dp, offsetY = 3.dp)
                            .background(colors.aiBubble, SketchShapes.AiBubble)
                            .crayonBorder(
                                shape = SketchShapes.AiBubble,
                                color = colors.crayonLine.copy(alpha = 0.42f),
                                width = 1.3.dp,
                                seed = 17,
                                growing = message.streaming,
                            )
                            .padding(horizontal = 13.dp, vertical = 11.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (message.usedFallbackMode || message.streaming) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (message.streaming) {
                                    CircularProgressIndicator(
                                        strokeWidth = 1.8.dp,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(13.dp),
                                    )
                                    Text(
                                        text = message.statusHint?.takeIf { it.isNotBlank() }
                                            ?: if (isCjk) "正在整理设置建议…" else "Preparing settings advice…",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.processText,
                                    )
                                }
                                if (message.usedFallbackMode) {
                                    MicroBadge(
                                        text = stringResource(R.string.settings_assistant_fallback_badge),
                                        tint = colors.warningText,
                                    )
                                }
                            }
                        }

                        if (message.text.isNotBlank()) {
                            com.simplechat.app.ui.markdown.MarkdownText(message.text, streaming = message.streaming)
                        }

                        if (!message.errorMessage.isNullOrBlank()) {
                            Text(
                                text = message.errorMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.dangerText,
                            )
                            CapsuleButton(
                                text = stringResource(R.string.action_retry),
                                leadingIcon = AppIcons.Refresh,
                                onClick = onRetry,
                            )
                        }

                        if (message.navActions.isNotEmpty()) {
                            ValidatedNavActionsRow(
                                actions = message.navActions,
                                isCjk = isCjk,
                                onNavigate = onNavigate,
                            )
                        }
                    }
                }

                // 提案卡片紧随助手气泡下方，占满内容宽度以便清晰核对 Diff
                message.proposals.forEach { proposal ->
                    val status = proposalStatuses[proposal.id] ?: ProposalCardStatus.PENDING
                    val undo = proposalUndoSnapshots[proposal.id]
                    val feedback = proposalFeedback[proposal.id]
                    SettingsProposalCard(
                        proposal = proposal,
                        status = status,
                        undoSnapshot = undo,
                        feedback = feedback,
                        onApply = { selected -> onApplyProposal(proposal, selected) },
                        onDismiss = { onDismissProposal(proposal.id) },
                        onUndo = { snap -> onUndoProposal(proposal.id, snap) },
                        onNavigate = onNavigate,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ValidatedNavActionsRow(
    actions: List<SettingsNavigationAction>,
    isCjk: Boolean,
    onNavigate: (AppSettingRoute, String?) -> Unit,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        actions.forEach { action ->
            val label = action.label.ifBlank { action.route.localizedLabel(isCjk) }
            CapsuleButton(
                text = stringResource(R.string.settings_nav_go_prefix, label),
                leadingIcon = AppIcons.ExternalLink,
                selected = false,
                onClick = { onNavigate(action.route, action.highlightKey) },
            )
        }
    }
}

@Composable
internal fun CredentialGuardBanner(
    isCjk: Boolean,
    onOpenApi: () -> Unit,
) {
    val colors = LocalChatColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.danger.copy(alpha = 0.10f), SoftShape)
            .crayonBorder(
                shape = SoftShape,
                color = colors.danger,
                width = 1.4.dp,
                seed = 83,
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                imageVector = AppIcons.Key,
                contentDescription = null,
                tint = colors.danger,
                modifier = Modifier.padding(top = 2.dp).size(16.dp),
            )
            Text(
                text = stringResource(R.string.settings_assistant_credential_warn),
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                color = colors.dangerText,
                modifier = Modifier.weight(1f),
            )
        }
        CapsuleButton(
            text = stringResource(R.string.settings_nav_go_prefix, AppSettingRoute.API.localizedLabel(isCjk)),
            leadingIcon = AppIcons.ExternalLink,
            selected = true,
            onClick = onOpenApi,
        )
    }
}

@Composable
internal fun AssistantInputComposer(
    text: String,
    onTextChange: (String) -> Unit,
    hasApiKey: Boolean,
    streaming: Boolean,
    blockedByCredential: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
) {
    val colors = LocalChatColors.current
    val canSend = text.isNotBlank() && !blockedByCredential
    val pillShape = SketchShapes.PillNeat

    // 半透明纸面悬浮输入框，底色透出柔和渐隐，不与展开卡片产生硬遮挡
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.card.copy(alpha = 0.76f), pillShape)
            .crayonBorder(pillShape, seed = 3, wobble = 0.4f, growing = true)
            .padding(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Spacer(Modifier.width(6.dp))
            BasicTextField(
                value = text,
                onValueChange = onTextChange,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 40.dp, max = 112.dp)
                    .padding(vertical = 9.dp),
                enabled = !LocalInspectionMode.current,
                maxLines = 4,
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (text.isEmpty()) {
                            Text(
                                text = stringResource(
                                    if (hasApiKey) {
                                        R.string.settings_assistant_input_placeholder
                                    } else {
                                        R.string.settings_assistant_input_offline_placeholder
                                    },
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.placeholder,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        inner()
                    }
                },
            )

            val active = streaming || canSend
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .crayonPressable(
                        shape = if (streaming) CircleShape else WobblyCircleShape,
                        background = when {
                            streaming -> MaterialTheme.colorScheme.onBackground
                            canSend -> MaterialTheme.colorScheme.primary
                            else -> colors.fieldBackground
                        },
                        onClick = { if (streaming) onStop() else if (canSend) onSend() },
                        shadow = false,
                        borderWidth = 0.dp,
                        enabled = active,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (streaming) AppIcons.Stop else AppIcons.ArrowUp,
                    contentDescription = stringResource(
                        if (streaming) R.string.settings_assistant_stop else R.string.settings_assistant_send,
                    ),
                    tint = if (active) colors.card else colors.placeholder,
                    modifier = Modifier.size(if (streaming) 16.dp else 20.dp),
                )
            }
        }
    }
}
