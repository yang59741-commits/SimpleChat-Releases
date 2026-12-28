package com.simplechat.app.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.settings.catalog.AppSettingRoute
import com.simplechat.app.settings.catalog.SettingProposalItem
import com.simplechat.app.settings.catalog.SettingRejectedItem
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.theme.LocalChatColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProposalItemRow(
    item: SettingProposalItem,
    checked: Boolean,
    editable: Boolean,
    isCjk: Boolean,
    onToggle: () -> Unit,
) {
    val colors = LocalChatColors.current
    val effectiveAlpha = if (checked || !editable) 1f else 0.56f

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .then(
                if (editable) Modifier.clickable(role = Role.Checkbox, onClick = onToggle) else Modifier,
            )
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Icon(
            imageVector = if (checked) AppIcons.CircleCheck else AppIcons.Circle,
            contentDescription = null,
            tint = when {
                !editable -> colors.processText
                checked -> MaterialTheme.colorScheme.primary
                else -> colors.placeholder
            },
            modifier = Modifier.padding(top = 2.dp).size(20.dp),
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = effectiveAlpha),
            )

            // 作用域 + 风险标 + 断连回退保护标
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SettingScopeBadge(scope = item.scope)
                SettingRiskBadge(riskLevel = item.riskLevel, isCjk = isCjk, compact = false)
                if (item.isConnectivityCritical) {
                    MicroBadge(
                        text = if (isCjk) "支持断连回退" else "Rollback protected",
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            // 旧值 → 新值 手绘箭头对比块
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.fieldBackground, RoundedCornerShape(9.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = item.oldValueDisplay.ifBlank { if (isCjk) "未设置" else "Unset" },
                    style = MaterialTheme.typography.bodySmall.copy(
                        textDecoration = if (checked) TextDecoration.LineThrough else TextDecoration.None,
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                HandDrawnArrowRight(color = MaterialTheme.colorScheme.primary)
                Text(
                    text = item.newValueDisplay,
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            if (item.reason.isNotBlank()) {
                Text(
                    text = item.reason,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (item.impactNote.isNotBlank()) {
                Text(
                    text = item.impactNote,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.processText,
                )
            }

            if (item.warningNote.isNotBlank()) {
                Text(
                    text = "⚠ ${item.warningNote}",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                    color = colors.warningText,
                )
            }
        }
    }
}

@Composable
internal fun RejectedItemsBox(
    rejected: List<SettingRejectedItem>,
    isCjk: Boolean,
    onNavigate: (AppSettingRoute, String?) -> Unit,
) {
    val colors = LocalChatColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.danger.copy(alpha = 0.08f), RoundedCornerShape(12.dp))
            .crayonBorder(
                shape = RoundedCornerShape(12.dp),
                color = colors.danger.copy(alpha = 0.48f),
                width = 1.15.dp,
                seed = 73,
            )
            .padding(horizontal = 11.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = AppIcons.Key,
                contentDescription = null,
                tint = colors.danger,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = stringResource(R.string.settings_proposal_rejected_title),
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = colors.dangerText,
            )
        }

        rejected.forEach { item ->
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    text = "• ${com.simplechat.app.settings.catalog.SettingsCatalogRegistry.descriptor(item.key)?.let { if (isCjk) it.titleZh else it.titleEn } ?: stringResource(R.string.sw_restricted)} · ${item.reason}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                item.suggestedRoute?.let { route ->
                    CapsuleButton(
                        text = stringResource(R.string.settings_nav_go_prefix, route.localizedLabel(isCjk)),
                        leadingIcon = AppIcons.ExternalLink,
                        onClick = { onNavigate(route, item.key) },
                    )
                }
            }
        }
    }
}

@Composable
private fun HandDrawnArrowRight(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier = modifier.size(width = 28.dp, height = 14.dp),
    ) {
        val w = size.width
        val h = size.height
        val midY = h * 0.54f
        val strokeWidth = 1.9.dp.toPx()
        // 带轻微弧度与抖动的手绘箭杆
        val shaft = Path().apply {
            moveTo(w * 0.06f, midY + h * 0.05f)
            quadraticTo(w * 0.46f, midY - h * 0.16f, w * 0.86f, midY - h * 0.02f)
        }
        drawPath(
            path = shaft,
            color = color,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        // 微微不对称的手绘箭头折线（非机械实心三角）
        val head = Path().apply {
            moveTo(w * 0.64f, midY - h * 0.34f)
            quadraticTo(w * 0.77f, midY - h * 0.15f, w * 0.90f, midY - h * 0.02f)
            quadraticTo(w * 0.75f, midY + h * 0.14f, w * 0.61f, midY + h * 0.32f)
        }
        drawPath(
            path = head,
            color = color,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}
