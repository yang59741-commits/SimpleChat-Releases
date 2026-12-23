package com.simplechat.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.data.ContextBudget
import com.simplechat.app.data.TokenEstimate
import com.simplechat.app.db.CompactionEntity
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.JournalDialogAction
import androidx.compose.ui.graphics.Color
import com.simplechat.app.ui.theme.CrayonGrapeDark
import com.simplechat.app.ui.theme.CrayonGrapeLight
import com.simplechat.app.ui.theme.CrayonMossDark
import com.simplechat.app.ui.theme.CrayonMossLight
import com.simplechat.app.ui.theme.CrayonSkyDark
import com.simplechat.app.ui.theme.CrayonSkyLight
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftLineWidth
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.softLine
import kotlin.math.roundToInt

// ══════════════════════════════════════════════════════════
//  面板二：对话统计 + 上下文压缩
// ══════════════════════════════════════════════════════════

/**
 * 统计面板。
 *
 * 面板标明上下文占用是本地估算，缓存命中率来自服务端用量。
 */
@Composable
fun ContextPanelContent(
    stats: ContextStats,
    compaction: CompactionEntity?,
    compacting: Boolean,
    compactPreview: String,
    onCompact: () -> Unit,
    onCancelCompact: () -> Unit,
    onClearCompaction: () -> Unit,
    onUpdateSummary: (String) -> Unit,
    modifier: Modifier = Modifier,
    model: ModelInfo? = null,
    conversationCapOverride: Int? = null,
    effectiveCapTokens: Int = ContextBudget.AUTO_CAP,
    onConversationCapChange: ((Int?) -> Unit)? = null,
    conversationCompactionModeOverride: CompactionPromptMode? = null,
    effectiveCompactionMode: CompactionPromptMode = CompactionPromptMode.AUTO,
    onConversationCompactionModeChange: ((CompactionPromptMode?) -> Unit)? = null,
    onEditModelWindow: ((Int?) -> Unit)? = null,
    requestDetails: @Composable () -> Unit = {},
) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val primaryColor = MaterialTheme.colorScheme.primary
    var capMenuOpen by remember { mutableStateOf(false) }
    var modeMenuOpen by remember { mutableStateOf(false) }
    var windowDialogOpen by remember { mutableStateOf(false) }

    val historyColor = when {
        stats.ratio >= 0.9f -> colors.danger
        stats.ratio >= 0.75f -> colors.warning
        else -> primaryColor
    }
    val mossColor = if (dark) CrayonMossDark else CrayonMossLight
    val skyColor = if (dark) CrayonSkyDark else CrayonSkyLight
    val grapeColor = if (dark) CrayonGrapeDark else CrayonGrapeLight
    val memoryColor = if (historyColor == mossColor) grapeColor else mossColor
    val attachmentColor = if (historyColor == skyColor) grapeColor else skyColor
    val segments = listOf(
        UsageSegment(stringResource(R.string.stats_seg_system), stats.systemAndToolsTokens, colors.processText),
        UsageSegment(stringResource(R.string.stats_seg_memory), stats.memoryAndContextTokens, memoryColor),
        UsageSegment(stringResource(R.string.stats_seg_attachments), stats.attachmentTokens, attachmentColor),
        UsageSegment(stringResource(R.string.stats_seg_history), stats.historyTokens, historyColor),
    ).filter { it.tokens > 0 }

    if (windowDialogOpen && model != null && onEditModelWindow != null) {
        ModelWindowEditDialog(
            model = model,
            onSelect = { window ->
                windowDialogOpen = false
                onEditModelWindow(window)
            },
            onDismiss = { windowDialogOpen = false },
        )
    }

    Column(modifier = modifier.fillMaxWidth()) {

        // ── 占用 ──────────────────────────────────────────
        PanelSectionTitle(
            text = stringResource(R.string.stats_context_usage),
            modifier = Modifier.guideAnchor(GuideTarget.Usage),
            trailing = {
                Text(
                    text = "${stats.percent}%",
                    style = MaterialTheme.typography.labelMedium,
                    color = historyColor,
                )
            },
        )

        Spacer(Modifier.size(8.dp))

        UsageBar(
            ratio = stats.ratio,
            segments = segments,
            markRatio = if (stats.windowTokens > 0 && stats.compactThresholdTokens > 0) {
                stats.compactThresholdTokens.toFloat() / stats.windowTokens
            } else null,
        )

        if (segments.isNotEmpty()) {
            Spacer(Modifier.size(6.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                segments.forEach { segment ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .background(segment.color, CircleShape),
                        )
                        Text(
                            text = "${segment.label} ${TokenEstimate.format(segment.tokens)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.processText,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.size(8.dp))

        Text(
            text = if (stats.outputReserveTokens > 0) {
                stringResource(
                    R.string.stats_tokens_budget_detail,
                    TokenEstimate.format(stats.usedTokens),
                    TokenEstimate.format(stats.windowTokens),
                    stringResource(if (stats.isCalibrated) R.string.stats_calibrated_tag else R.string.stats_estimated_tag),
                    TokenEstimate.format(stats.outputReserveTokens),
                )
            } else {
                stringResource(
                    R.string.stats_tokens_estimate,
                    TokenEstimate.format(stats.usedTokens),
                    TokenEstimate.format(stats.windowTokens),
                )
            },
            style = MaterialTheme.typography.labelSmall,
            color = colors.placeholder,
        )

        Spacer(Modifier.size(6.dp))
        Text(
            text = if (stats.compactThresholdTokens > 0) {
                stringResource(R.string.stats_compact_threshold, TokenEstimate.format(stats.compactThresholdTokens))
            } else {
                stringResource(R.string.stats_compact_threshold_off)
            },
            style = MaterialTheme.typography.labelSmall,
            color = colors.placeholder,
        )

        requestDetails()

        if (compacting) {
            val compactPulse = rememberCompactingPulse(true)
            Spacer(Modifier.size(6.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .then(
                            if (compactPulse != null) {
                                Modifier.graphicsLayer { alpha = compactPulse.value }
                            } else {
                                Modifier
                            },
                        )
                        .background(primaryColor, CircleShape),
                )
                Text(
                    text = stringResource(R.string.stats_compacting_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = primaryColor,
                )
            }
        }

        if (stats.hasCompaction) {
            Spacer(Modifier.size(6.dp))
            val original = stats.compactedOriginalTokens
            val summary = stats.summaryTokens
            Text(
                text = if (original > 0) {
                    stringResource(
                        R.string.stats_summary_ratio,
                        TokenEstimate.format(summary),
                        100.0 * summary / original,
                    )
                } else {
                    stringResource(R.string.stats_summary_tokens, TokenEstimate.format(summary))
                },
                style = MaterialTheme.typography.labelSmall,
                color = colors.processText,
            )
            Text(
                text = if (summary > original) {
                    stringResource(R.string.stats_compacted_growth, TokenEstimate.format(summary - original))
                } else {
                    stringResource(R.string.stats_compacted_saving, TokenEstimate.format(stats.compactedTokenSaving))
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (summary > original) colors.warning else primaryColor,
            )
        }

        if (stats.maskedAttachmentCount > 0) {
            Spacer(Modifier.size(6.dp))
            Text(
                text = stringResource(R.string.stats_masked_attachments, stats.maskedAttachmentCount),
                style = MaterialTheme.typography.labelSmall,
                color = colors.processText,
            )
        }

        if (!stats.isKnownModelWindow) {
            Spacer(Modifier.size(6.dp))
            val canEditWindow = model != null && onEditModelWindow != null
            Text(
                text = stringResource(
                    R.string.context_model_window_unknown_warn,
                    TokenEstimate.format(stats.effectiveWindowTokens),
                ),
                style = MaterialTheme.typography.labelSmall,
                color = colors.warningText,
                modifier = if (canEditWindow) {
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button) { windowDialogOpen = true }
                        .padding(vertical = 2.dp)
                } else {
                    Modifier
                },
            )
        }

        if (stats.pricingCliffWarning) {
            Spacer(Modifier.size(6.dp))
            Text(
                text = stringResource(R.string.context_pricing_cliff_warn),
                style = MaterialTheme.typography.labelSmall,
                color = colors.warning,
            )
        }

        val hasCapControl = onConversationCapChange != null
        val hasModeControl = onConversationCompactionModeChange != null
        val hasWindowControl = model != null && onEditModelWindow != null
        if (hasCapControl || hasModeControl || hasWindowControl) {
            Spacer(Modifier.size(12.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(SketchShapes.Small)
                    .background(colors.fieldBackground, SketchShapes.Small)
                    .crayonBorder(SketchShapes.Small, color = colors.outline, width = 1.15.dp, seed = 31),
            ) {
                var rowCount = 0

                if (hasCapControl) {
                    val capValueLabel = when (conversationCapOverride) {
                        null -> stringResource(R.string.context_cap_follow_global)
                        ContextBudget.AUTO_CAP -> stringResource(R.string.context_cap_auto)
                        ContextBudget.MODEL_MAX_CAP -> stringResource(R.string.context_cap_model_max)
                        else -> TokenEstimate.format(conversationCapOverride)
                    }
                    Box(modifier = Modifier.fillMaxWidth()) {
                        ContextSettingRow(
                            label = stringResource(R.string.context_cap_conversation),
                            value = capValueLabel,
                            trailingIcon = AppIcons.ChevronDown,
                            highlighted = conversationCapOverride != null,
                            onClick = { capMenuOpen = true },
                        )
                        AppMenu(
                            expanded = capMenuOpen,
                            onDismissRequest = { capMenuOpen = false },
                            width = 256.dp,
                            alignEnd = true,
                        ) {
                            Column(
                                modifier = Modifier
                                    .heightIn(max = 320.dp)
                                    .verticalScroll(rememberScrollState()),
                            ) {
                                val globalShort = when (effectiveCapTokens) {
                                    ContextBudget.AUTO_CAP -> stringResource(R.string.context_cap_auto)
                                    ContextBudget.MODEL_MAX_CAP -> stringResource(R.string.context_cap_model_max)
                                    else -> TokenEstimate.format(effectiveCapTokens)
                                }
                                AppMenuItem(
                                    label = if (conversationCapOverride == null) {
                                        "${stringResource(R.string.context_cap_follow_global)} · $globalShort"
                                    } else {
                                        stringResource(R.string.context_cap_follow_global)
                                    },
                                    selected = conversationCapOverride == null,
                                    onClick = {
                                        capMenuOpen = false
                                        onConversationCapChange(null)
                                    },
                                )
                                ContextBudget.CAP_OPTIONS.forEach { cap ->
                                    val label = when (cap) {
                                        ContextBudget.AUTO_CAP -> stringResource(R.string.context_cap_auto)
                                        ContextBudget.MODEL_MAX_CAP -> if (model != null) {
                                            "${stringResource(R.string.context_cap_model_max)} · ${TokenEstimate.format(model.contextWindow)}"
                                        } else {
                                            stringResource(R.string.context_cap_model_max)
                                        }
                                        else -> TokenEstimate.format(cap)
                                    }
                                    AppMenuItem(
                                        label = label,
                                        selected = conversationCapOverride == cap,
                                        onClick = {
                                            capMenuOpen = false
                                            onConversationCapChange(cap)
                                        },
                                    )
                                }
                            }
                        }
                    }
                    rowCount++
                }

                if (hasModeControl) {
                    if (rowCount > 0) PanelDivider(modifier = Modifier.padding(horizontal = 12.dp))
                    val modeValueLabel = when (conversationCompactionModeOverride) {
                        null -> stringResource(R.string.compact_mode_follow_global)
                        CompactionPromptMode.AUTO -> stringResource(R.string.compact_mode_auto)
                        CompactionPromptMode.GENERAL -> stringResource(R.string.compact_mode_general)
                        CompactionPromptMode.LITERARY -> stringResource(R.string.compact_mode_literary)
                    }
                    Box(modifier = Modifier.fillMaxWidth()) {
                        ContextSettingRow(
                            label = stringResource(R.string.compact_mode_label),
                            value = modeValueLabel,
                            trailingIcon = AppIcons.ChevronDown,
                            highlighted = conversationCompactionModeOverride != null,
                            onClick = { modeMenuOpen = true },
                        )
                        AppMenu(
                            expanded = modeMenuOpen,
                            onDismissRequest = { modeMenuOpen = false },
                            width = 232.dp,
                            alignEnd = true,
                        ) {
                            val effectiveModeName = when (effectiveCompactionMode) {
                                CompactionPromptMode.AUTO -> stringResource(R.string.compact_mode_auto)
                                CompactionPromptMode.GENERAL -> stringResource(R.string.compact_mode_general)
                                CompactionPromptMode.LITERARY -> stringResource(R.string.compact_mode_literary)
                            }
                            AppMenuItem(
                                label = if (conversationCompactionModeOverride == null) {
                                    "${stringResource(R.string.compact_mode_follow_global)} · $effectiveModeName"
                                } else {
                                    stringResource(R.string.compact_mode_follow_global)
                                },
                                selected = conversationCompactionModeOverride == null,
                                onClick = {
                                    modeMenuOpen = false
                                    onConversationCompactionModeChange(null)
                                },
                            )
                            listOf(
                                CompactionPromptMode.AUTO to R.string.compact_mode_auto,
                                CompactionPromptMode.GENERAL to R.string.compact_mode_general,
                                CompactionPromptMode.LITERARY to R.string.compact_mode_literary,
                            ).forEach { (mode, labelRes) ->
                                AppMenuItem(
                                    label = stringResource(labelRes),
                                    selected = conversationCompactionModeOverride == mode,
                                    onClick = {
                                        modeMenuOpen = false
                                        onConversationCompactionModeChange(mode)
                                    },
                                )
                            }
                        }
                    }
                    rowCount++
                }

                if (hasWindowControl) {
                    if (rowCount > 0) PanelDivider(modifier = Modifier.padding(horizontal = 12.dp))
                    val windowText = TokenEstimate.format(stats.effectiveWindowTokens)
                    val windowValueLabel = if (!stats.isKnownModelWindow) {
                        "$windowText · ${stringResource(R.string.stats_estimated_tag)}"
                    } else {
                        windowText
                    }
                    ContextSettingRow(
                        label = stringResource(R.string.context_model_window_label),
                        value = windowValueLabel,
                        trailingIcon = AppIcons.ChevronRight,
                        warning = !stats.isKnownModelWindow,
                        onClick = { windowDialogOpen = true },
                    )
                }
            }
        }

        Spacer(Modifier.size(16.dp))
        PanelDivider()
        Spacer(Modifier.size(16.dp))

        // ── 统计 ──────────────────────────────────────────
        PanelSectionTitle(text = stringResource(R.string.stats_title))

        Spacer(Modifier.size(10.dp))

        StatRow(stringResource(R.string.stats_total_tokens), "${TokenEstimate.format(stats.totalTokens)} tokens")
        Text(
            text = stringResource(R.string.stats_total_tokens_hint),
            style = MaterialTheme.typography.labelSmall,
            color = colors.placeholder,
            modifier = Modifier.padding(bottom = 4.dp),
        )
        StatRow(stringResource(R.string.stats_message_count), stringResource(R.string.stats_messages, stats.messageCount))
        StatRow(
            label = stringResource(R.string.stats_turn_cache_hit_rate),
            value = stats.cacheUsage?.let { usage ->
                stringResource(
                    R.string.stats_turn_cache_usage,
                    100.0 * usage.hitTokens / usage.inputTokens,
                    usage.hitTokens,
                    usage.inputTokens,
                )
            } ?: stringResource(R.string.stats_turn_cache_unavailable),
        )
        StatRow(
            label = stringResource(R.string.stats_avg_ttft),
            value = stats.avgTtftMs?.let { "$it ms" } ?: "—",
        )
        StatRow(
            label = stringResource(R.string.stats_avg_tps),
            value = stats.avgTps?.let { "${it.roundToInt()} tok/s" } ?: "—",
        )
        StatRow(
            label = stringResource(R.string.stats_total_thinking),
            value = stats.totalThinkingSeconds?.let { stringResource(R.string.stats_seconds, it) } ?: "—",
        )

        Spacer(Modifier.size(16.dp))
        PanelDivider()
        Spacer(Modifier.size(16.dp))

        // ── 压缩 ──────────────────────────────────────────
        CompactionSection(
            compaction = compaction,
            compacting = compacting,
            compactPreview = compactPreview,
            onCompact = onCompact,
            onCancelCompact = onCancelCompact,
            onClearCompaction = onClearCompaction,
            onUpdateSummary = onUpdateSummary,
        )
    }
}

private data class UsageSegment(
    val label: String,
    val tokens: Int,
    val color: Color,
)

private val ModelWindowPresets = listOf(32_000, 64_000, 128_000, 200_000, 256_000, 512_000, 1_000_000)

@Composable
private fun ModelWindowEditDialog(
    model: ModelInfo,
    onSelect: (Int?) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalChatColors.current
    JournalDialog(onDismissRequest = onDismiss) {
        Text(
            text = stringResource(R.string.context_model_window_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.size(6.dp))
        Text(
            text = stringResource(R.string.context_model_window_hint, model.displayName),
            style = MaterialTheme.typography.bodySmall,
            color = colors.processText,
        )
        Spacer(Modifier.size(12.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ModelWindowPresets.forEach { preset ->
                val label = if (preset >= 1_000_000) "1M" else "${preset / 1_000}K"
                CapsuleButton(
                    text = label,
                    selected = model.isKnownWindow && model.contextWindow == preset,
                    onClick = { onSelect(preset) },
                )
            }
        }
        Spacer(Modifier.size(14.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            JournalDialogAction(
                text = stringResource(R.string.context_model_window_reset),
                onClick = { onSelect(null) },
            )
            JournalDialogAction(
                text = stringResource(R.string.action_close),
                onClick = onDismiss,
            )
        }
    }
}

/** 线性分段占用条。只读，不可拖。 */
@Composable
private fun UsageBar(
    ratio: Float,
    segments: List<UsageSegment> = emptyList(),
    markRatio: Float? = null,
) {
    val colors = LocalChatColors.current
    val accent = when {
        ratio >= 0.9f -> colors.danger
        ratio >= 0.75f -> colors.warning
        else -> MaterialTheme.colorScheme.primary
    }
    val fillRatio = ratio.coerceIn(0f, 1f)
    val positiveSegments = segments.filter { it.tokens > 0 }
    // 手账风的进度条：输入框底色的浅槽 + 一圈细蜡笔边，里面一段实心/分段色（demo `.rpill` 那种纸条感）
    val track = RoundedCornerShape(6.dp)
    Box(modifier = Modifier.fillMaxWidth().height(12.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(12.dp)
                .clip(track)
                .background(colors.fieldBackground),
        ) {
            if (fillRatio > 0f) {
                if (positiveSegments.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth(fillRatio)
                            .fillMaxHeight(),
                    ) {
                        positiveSegments.forEach { segment ->
                            Box(
                                modifier = Modifier
                                    .weight(segment.tokens.toFloat())
                                    .fillMaxHeight()
                                    .background(segment.color),
                            )
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fillRatio)
                            .fillMaxHeight()
                            .background(accent),
                    )
                }
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(12.dp)
                .crayonBorder(track, color = colors.softLine, width = SoftLineWidth, seed = 21),
        )
        // 自动压缩线：一道细竖线，用户一眼看出离压缩还有多远
        if (markRatio != null && markRatio > 0f) {
            Box(modifier = Modifier.fillMaxWidth(markRatio.coerceIn(0f, 1f)).height(12.dp)) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .width(2.dp)
                        .height(12.dp)
                        .background(colors.crayonLine.copy(alpha = 0.65f)),
                )
            }
        }
    }
}

@Composable
private fun ContextSettingRow(
    label: String,
    value: String,
    trailingIcon: ImageVector,
    onClick: () -> Unit,
    highlighted: Boolean = false,
    warning: Boolean = false,
) {
    val colors = LocalChatColors.current
    val valueColor = when {
        warning -> colors.warningText
        highlighted -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurface
    }
    val iconColor = when {
        warning -> colors.warningText
        highlighted -> MaterialTheme.colorScheme.primary
        else -> colors.placeholder
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 42.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = colors.processText,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(
            imageVector = trailingIcon,
            contentDescription = null,
            tint = iconColor,
            modifier = Modifier.size(14.dp),
        )
    }
}

@Composable
private fun StatRow(label: String, value: String) {
    val colors = LocalChatColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = colors.processText,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun CompactionSection(
    compaction: CompactionEntity?,
    compacting: Boolean,
    compactPreview: String,
    onCompact: () -> Unit,
    onCancelCompact: () -> Unit,
    onClearCompaction: () -> Unit,
    onUpdateSummary: (String) -> Unit,
) {
    val colors = LocalChatColors.current
    var editing by remember { mutableStateOf(false) }
    var draft by remember(compaction?.id) { mutableStateOf(compaction?.summary.orEmpty()) }

    PanelSectionTitle(text = stringResource(R.string.compact_title), modifier = Modifier.guideAnchor(GuideTarget.Summary))

    Spacer(Modifier.size(6.dp))

    Text(
        text = stringResource(R.string.compact_note),
        style = MaterialTheme.typography.labelSmall,
        color = colors.placeholder,
    )

    Spacer(Modifier.size(12.dp))

    when {
        // ── 正在压缩 ─────────────────────────────────────
        compacting -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.compact_running),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                CapsuleButton(text = stringResource(R.string.action_cancel), onClick = onCancelCompact)
            }
            if (compactPreview.isNotBlank()) {
                Spacer(Modifier.size(8.dp))
                ReadOnlyBox(text = compactPreview, maxHeight = 160.dp)
            }
        }

        // ── 已有摘要 ─────────────────────────────────────
        compaction != null -> {
            Text(
                text = stringResource(R.string.compact_summarized),
                style = MaterialTheme.typography.labelSmall,
                color = colors.placeholder,
            )
            Spacer(Modifier.size(8.dp))

            if (editing) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.fieldBackground, PanelFieldShape)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    BasicTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 120.dp, max = 260.dp),
                        textStyle = MaterialTheme.typography.bodySmall.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    )
                }
                Spacer(Modifier.size(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End,
                ) {
                    CapsuleButton(
                        text = stringResource(R.string.action_cancel),
                        onClick = {
                            draft = compaction.summary
                            editing = false
                        },
                    )
                    Spacer(Modifier.size(8.dp))
                    CapsuleButton(
                        text = stringResource(R.string.action_save),
                        selected = true,
                        onClick = {
                            onUpdateSummary(draft)
                            editing = false
                        },
                    )
                }
            } else {
                ReadOnlyBox(text = compaction.summary, maxHeight = 200.dp)
                Spacer(Modifier.size(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CapsuleButton(
                        text = stringResource(R.string.action_edit),
                        leadingIcon = AppIcons.Edit,
                        onClick = {
                            draft = compaction.summary
                            editing = true
                        },
                    )
                    CapsuleButton(
                        text = stringResource(R.string.compact_redo),
                        leadingIcon = AppIcons.Refresh,
                        onClick = onCompact,
                    )
                    CapsuleButton(
                        text = stringResource(R.string.compact_discard),
                        leadingIcon = AppIcons.Close,
                        onClick = onClearCompaction,
                    )
                }
            }
        }

        // ── 尚未压缩 ─────────────────────────────────────
        else -> {
            CapsuleButton(
                text = stringResource(R.string.compact_start),
                leadingIcon = AppIcons.Collapse,
                /*
                 * ⚠️ 这里**不要** `selected = true`。
                 *
                 * `selected` 的语义是"这个选项当前是开着的"，而这个分支的前提恰恰是
                 * **还没压缩** —— 顶着一个选中态等于告诉用户"已经压过了"。
                 * 之前它的底色是淡蓝、不扎眼；换成别的主题色之后一眼就是错的。
                 *
                 * 这一屏只有它一个按钮、下面还跟着说明，本来就是视觉重心，
                 * 不需要再借选中态来强调。
                 */
                onClick = onCompact,
            )
            Spacer(Modifier.size(8.dp))
            Text(
                text = stringResource(R.string.compact_desc),
                style = MaterialTheme.typography.labelSmall,
                color = colors.placeholder,
            )
        }
    }
}

@Composable
private fun ReadOnlyBox(text: String, maxHeight: androidx.compose.ui.unit.Dp) {
    val colors = LocalChatColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.fieldBackground, PanelFieldShape)
            .heightIn(max = maxHeight)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = colors.processText,
        )
    }
}
