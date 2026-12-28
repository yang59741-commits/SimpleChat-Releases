package com.simplechat.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.booleanResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.settings.assistant.ProposalCardStatus
import com.simplechat.app.settings.catalog.AppSettingRoute
import com.simplechat.app.settings.catalog.SettingRiskLevel
import com.simplechat.app.settings.catalog.SettingsChangeProposal
import com.simplechat.app.settings.catalog.SettingsUndoSnapshot
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.DashedDivider
import com.simplechat.app.ui.common.SheetButton
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.theme.CrayonMossDark
import com.simplechat.app.ui.theme.CrayonMossLight
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme

/**
 * 核心人机协同确认卡片（Proposal-Only Diff Card）。
 *
 * - 逐项展示勾选框、标题、`[全局]` / `[仅当前会话]` 作用域标、`[可逆]` / `[含影响/费用]` 风险标、`旧值 ──▶ 新值` 对比块；
 * - 对被拦截的 L3 高危或无效项明确解释原因并提供一键直达手动设置页的胶囊；
 * - 用户点击 `[应用已选]` 后原地翻转为 `已应用 ✓` + 常驻 `[撤销本次变更]` 按钮（纯本地快照回滚，不依赖模型）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsProposalCard(
    proposal: SettingsChangeProposal,
    status: ProposalCardStatus,
    undoSnapshot: SettingsUndoSnapshot?,
    feedback: String?,
    onApply: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
    onUndo: (SettingsUndoSnapshot) -> Unit,
    onNavigate: (AppSettingRoute, String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val isCjk = booleanResource(R.bool.ui_is_cjk)
    val mossColor = if (dark) CrayonMossDark else CrayonMossLight
    val hasImpactItem = proposal.items.any { it.riskLevel == SettingRiskLevel.L2_IMPACT }

    var selectedIds by remember(proposal.id) {
        mutableStateOf(
            proposal.items
                .filter { it.defaultSelected }
                .map { it.id }
                .toSet(),
        )
    }

    val cardBorderColor = when {
        status == ProposalCardStatus.APPLIED -> mossColor.copy(alpha = 0.78f)
        status == ProposalCardStatus.PENDING && hasImpactItem -> colors.warning.copy(alpha = 0.75f)
        status == ProposalCardStatus.PENDING -> MaterialTheme.colorScheme.primary.copy(alpha = 0.72f)
        else -> colors.outline
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .hardShadow(SketchShapes.Card, offsetX = 2.dp, offsetY = 4.dp)
            .clip(SketchShapes.Card)
            .background(colors.card)
            .crayonBorder(
                shape = SketchShapes.Card,
                color = cardBorderColor,
                width = 1.6.dp,
                seed = 61,
            )
            .padding(horizontal = 13.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // ── 卡片顶栏：图标 + 标题 + 状态徽章 ──
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .background(
                        if (status == ProposalCardStatus.APPLIED) mossColor.copy(alpha = 0.16f)
                        else colors.capsuleSelected,
                        SketchShapes.Small,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (status == ProposalCardStatus.APPLIED) AppIcons.Check else AppIcons.Sliders,
                    contentDescription = null,
                    tint = if (status == ProposalCardStatus.APPLIED) mossColor else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(15.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.settings_proposal_title),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (proposal.summary.isNotBlank()) {
                    Text(
                        text = proposal.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            ProposalStatusChip(status = status, mossColor = mossColor)
        }

        // ── 安全红线固定微提示 ──
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.fieldBackground, RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = AppIcons.Info,
                contentDescription = null,
                tint = colors.processText,
                modifier = Modifier.padding(top = 1.dp).size(14.dp),
            )
            Text(
                text = stringResource(R.string.settings_proposal_security_note),
                style = MaterialTheme.typography.labelSmall,
                color = colors.processText,
                modifier = Modifier.weight(1f),
            )
        }

        // ── 提案级全局警告（耦合/覆盖提示）──
        if (proposal.warnings.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.warning.copy(alpha = 0.12f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                proposal.warnings.forEach { warn ->
                    Text(
                        text = "• $warn",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.warningText,
                    )
                }
            }
        }

        // ── 变更条目明细（勾选框 + 作用域/风险标 + 旧值 ──▶ 新值）──
        if (proposal.items.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                proposal.items.forEachIndexed { index, item ->
                    if (index > 0) DashedDivider(color = colors.divider, width = 1.dp)
                    val checked = item.id in selectedIds
                    ProposalItemRow(
                        item = item,
                        checked = checked,
                        editable = status == ProposalCardStatus.PENDING,
                        isCjk = isCjk,
                        onToggle = {
                            selectedIds = if (checked) selectedIds - item.id else selectedIds + item.id
                        },
                    )
                }
            }
        }

        // ── 被拦截的 L3 高危或无效项 ──
        if (proposal.rejected.isNotEmpty()) {
            RejectedItemsBox(
                rejected = proposal.rejected,
                isCjk = isCjk,
                onNavigate = onNavigate,
            )
        }

        // ── 执行反馈文案 ──
        if (!feedback.isNullOrBlank()) {
            Text(
                text = feedback,
                style = MaterialTheme.typography.labelSmall,
                color = if (status == ProposalCardStatus.APPLIED) mossColor else colors.processText,
            )
        }

        // ── 底部动作区：应用 / 取消 / 已应用 + 撤销 ──
        when (status) {
            ProposalCardStatus.PENDING -> {
                if (proposal.items.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SheetButton(
                            text = stringResource(R.string.settings_proposal_cancel),
                            primary = false,
                            onClick = onDismiss,
                            modifier = Modifier.weight(1f),
                        )
                        SheetButton(
                            text = stringResource(R.string.settings_proposal_apply, selectedIds.size),
                            primary = true,
                            enabled = selectedIds.isNotEmpty(),
                            onClick = { onApply(selectedIds) },
                            modifier = Modifier.weight(1.45f),
                        )
                    }
                }
            }

            ProposalCardStatus.APPLYING -> {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.size(8.dp))
                    Text(
                        text = if (isCjk) "正在应用所选设置…" else "Applying selected changes…",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            ProposalCardStatus.APPLIED -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = AppIcons.CircleCheck,
                            contentDescription = null,
                            tint = mossColor,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = stringResource(R.string.settings_proposal_applied),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = mossColor,
                        )
                    }
                    if (undoSnapshot != null) {
                        CapsuleButton(
                            text = stringResource(R.string.settings_proposal_undo),
                            leadingIcon = AppIcons.Refresh,
                            selected = false,
                            onClick = { onUndo(undoSnapshot) },
                        )
                    }
                }
            }

            ProposalCardStatus.UNDONE -> {
                Text(
                    text = stringResource(R.string.settings_proposal_undone),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.processText,
                )
            }

            ProposalCardStatus.DISMISSED -> {
                Text(
                    text = stringResource(R.string.settings_proposal_dismissed),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.processText,
                )
            }
        }
    }
}

@Composable
private fun ProposalStatusChip(
    status: ProposalCardStatus,
    mossColor: Color,
) {
    val colors = LocalChatColors.current
    when (status) {
        ProposalCardStatus.PENDING -> Unit
        ProposalCardStatus.APPLYING -> MicroBadge(
            text = "…",
            tint = MaterialTheme.colorScheme.primary,
        )
        ProposalCardStatus.APPLIED -> MicroBadge(
            text = stringResource(R.string.settings_proposal_applied),
            tint = mossColor,
        )
        ProposalCardStatus.UNDONE -> MicroBadge(
            text = stringResource(R.string.settings_proposal_undone),
            tint = colors.processText,
        )
        ProposalCardStatus.DISMISSED -> MicroBadge(
            text = stringResource(R.string.settings_proposal_dismissed),
            tint = colors.processText,
        )
    }
}
