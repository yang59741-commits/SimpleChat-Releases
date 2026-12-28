package com.simplechat.app.memory

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.settings.RowDivider
import com.simplechat.app.ui.settings.SettingsCard
import com.simplechat.app.ui.theme.CrayonGrapeDark
import com.simplechat.app.ui.theme.CrayonGrapeLight
import com.simplechat.app.ui.theme.CrayonMossDark
import com.simplechat.app.ui.theme.CrayonMossLight
import com.simplechat.app.ui.theme.CrayonSkyDark
import com.simplechat.app.ui.theme.CrayonSkyLight
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.text.DateFormat
import java.util.Date

@Composable
internal fun WarehouseReasonBadge(reason: String) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val (labelRes, tint, bg) = when (reason) {
        WarehouseReason.STALE_UNREFERENCED -> Triple(
            R.string.memory_warehouse_reason_stale,
            if (dark) CrayonSkyDark else CrayonSkyLight,
            (if (dark) CrayonSkyDark else CrayonSkyLight).copy(alpha = 0.14f),
        )
        WarehouseReason.CAPACITY_EVICTED -> Triple(
            R.string.memory_warehouse_reason_capacity,
            colors.warningText,
            colors.warning.copy(alpha = 0.16f),
        )
        WarehouseReason.STALE_GOAL_ARCHIVED -> Triple(
            R.string.memory_warehouse_reason_goal,
            if (dark) CrayonMossDark else CrayonMossLight,
            (if (dark) CrayonMossDark else CrayonMossLight).copy(alpha = 0.15f),
        )
        else -> Triple(
            R.string.memory_warehouse_reason_manual,
            if (dark) CrayonGrapeDark else CrayonGrapeLight,
            (if (dark) CrayonGrapeDark else CrayonGrapeLight).copy(alpha = 0.14f),
        )
    }
    Text(
        text = stringResource(labelRes),
        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Medium),
        color = tint,
        modifier = Modifier
            .background(bg, ChipShape)
            .padding(horizontal = 6.dp, vertical = 1.dp),
        maxLines = 1,
        softWrap = false,
    )
}

@Composable
internal fun WarehouseEntryRow(
    item: WarehouseEntry,
    highlighted: Boolean,
    canRestore: Boolean,
    enabled: Boolean,
    warehouseWritable: Boolean,
    onPromote: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onOpenSource: () -> Unit,
    compact: Boolean = false,
) {
    val entry = item.entry
    val colors = LocalChatColors.current
    var expanded by rememberSaveable(if (compact) "wh_compact_${entry.id}" else "wh_${entry.id}") { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    val archivedText = remember(item.archivedAt) {
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(item.archivedAt))
    }
    val catLabel = categoryLabel(entry.category)
    val canAct = enabled && warehouseWritable
    val showDetails = !compact || expanded || highlighted

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (highlighted) Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.13f))
                else Modifier,
            )
            .clickable { expanded = !expanded }
            .padding(
                start = if (compact) 12.dp else 16.dp,
                end = if (compact) 4.dp else 6.dp,
                top = if (compact) 9.dp else 12.dp,
                bottom = if (compact) 9.dp else 12.dp,
            ),
        verticalAlignment = if (compact) Alignment.Top else Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (entry.topic.isNotBlank() || catLabel.isNotBlank() || compact) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (catLabel.isNotBlank()) MemoryMark(entry.category, Modifier.size(if (compact) 15.dp else 19.dp))
                    if (entry.topic.isNotBlank()) {
                        Text(
                            text = entry.topic,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = if (compact) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    if (!compact && catLabel.isNotBlank()) {
                        Text(
                            text = catLabel,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), ChipShape)
                                .padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                    }
                    if (compact) WarehouseReasonBadge(item.reason)
                }
            }
            Text(
                text = entry.content,
                style = if (compact) MaterialTheme.typography.bodySmall.copy(fontSize = 13.5.sp, lineHeight = 19.sp) else MaterialTheme.typography.bodyMedium,
                color = if (compact && entry.topic.isNotBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                maxLines = if (expanded || highlighted) Int.MAX_VALUE else if (compact) 2 else 3,
                overflow = TextOverflow.Ellipsis,
            )
            if (expanded || (compact && highlighted)) WarehouseKeywords(item.keywords)
            if (showDetails) FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                if (!compact) WarehouseReasonBadge(item.reason)
                Text(
                    text = stringResource(R.string.memory_warehouse_archived_at, archivedText),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                )
                val originText = originLabel(if (entry.isAdventureMemory) MemoryOrigin.ADVENTURE else entry.origin)
                if (originText.isNotBlank()) {
                    Text(
                        text = originText,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                        color = colors.processText,
                        modifier = Modifier
                            .background(colors.fieldBackground, ChipShape)
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                if (entry.sourceConversationId.isNotBlank()) {
                    Row(
                        modifier = Modifier
                            .clip(ChipShape)
                            .clickable(enabled = enabled, onClick = onOpenSource)
                            .padding(horizontal = 2.dp, vertical = 1.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.memory_open_source),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            softWrap = false,
                        )
                        Icon(
                            imageVector = AppIcons.ChevronRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(12.dp),
                        )
                    }
                }
            }
            if (warehouseWritable && canRestore) {
                Row(
                    modifier = Modifier.padding(top = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .crayonPressable(
                                shape = ChipShape,
                                background = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                                onClick = onPromote,
                                enabled = canAct,
                                shadow = false,
                                borderWidth = 1.dp,
                                borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                                seed = 79,
                            )
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = AppIcons.ArrowUp,
                            contentDescription = null,
                            tint = if (canAct) MaterialTheme.colorScheme.primary else colors.placeholder,
                            modifier = Modifier.size(12.dp),
                        )
                        Text(
                            text = stringResource(R.string.memory_warehouse_promote),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = if (canAct) MaterialTheme.colorScheme.primary else colors.placeholder,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
        if (canAct) {
            Box {
                IconCircleButton(
                    AppIcons.More,
                    stringResource(R.string.memory_actions),
                    { menuOpen = true },
                    size = if (compact) 30.dp else 36.dp,
                    iconSize = if (compact) 16.dp else 18.dp,
                )
                AppMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (canRestore) {
                        AppMenuItem(
                            label = stringResource(R.string.memory_warehouse_promote),
                            icon = AppIcons.ArrowUp,
                        ) { menuOpen = false; onPromote() }
                    }
                    AppMenuItem(
                        label = stringResource(R.string.memory_edit_suggestion),
                        icon = AppIcons.Edit,
                    ) { menuOpen = false; onEdit() }
                    AppMenuItem(
                        label = stringResource(R.string.memory_delete_action),
                        icon = AppIcons.Trash,
                        destructive = true,
                    ) { menuOpen = false; onDelete() }
                }
            }
        }
    }
}

@Composable
internal fun WarehouseKeywords(keywords: List<String>) {
    if (keywords.isEmpty()) return
    val colors = LocalChatColors.current
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        keywords.forEach { kw ->
            Text(
                text = kw,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                color = colors.processText,
                modifier = Modifier
                    .background(colors.fieldBackground, ChipShape)
                    .padding(horizontal = 7.dp, vertical = 2.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun CompressedClusterCard(
    cluster: CompressedCluster,
    highlighted: Boolean,
    enabled: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = LocalChatColors.current
    val motion = rememberMotionEnabled()
    var expanded by rememberSaveable("cluster_${cluster.id}") { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    val compressedText = remember(cluster.compressedAt) {
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(cluster.compressedAt))
    }
    val catLabel = categoryLabel(cluster.category)

    SettingsCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (motion) Modifier.animateContentSize() else Modifier),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (highlighted) Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.13f)) else Modifier)
                    .clickable(enabled = cluster.keywords.isNotEmpty()) { expanded = !expanded }
                    .padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 10.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (catLabel.isNotBlank() && cluster.category != "daily") MemoryMark(cluster.category)
                        Text(
                            text = cluster.topic,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (catLabel.isNotBlank()) {
                            Text(
                                text = catLabel,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), ChipShape)
                                    .padding(horizontal = 6.dp, vertical = 1.dp),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    Text(
                        text = cluster.summary,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (expanded) WarehouseKeywords(cluster.keywords)
                    Text(
                        text = stringResource(R.string.memory_cluster_compressed_at, compressedText),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                if (enabled) {
                    Box {
                        IconCircleButton(AppIcons.More, stringResource(R.string.memory_actions), { menuOpen = true })
                        AppMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            AppMenuItem(
                                label = stringResource(R.string.memory_cluster_edit_summary),
                                icon = AppIcons.Edit,
                            ) { menuOpen = false; onEdit() }
                            AppMenuItem(
                                label = stringResource(R.string.memory_cluster_delete),
                                icon = AppIcons.Trash,
                                destructive = true,
                            ) { menuOpen = false; onDelete() }
                        }
                    }
                }
            }
            if (cluster.keywords.isNotEmpty()) {
                RowDivider(inset = 16.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { expanded = !expanded }
                        .padding(horizontal = 16.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(
                            if (expanded) R.string.memory_cluster_collapse else R.string.memory_cluster_expand,
                        ),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                        color = colors.processText,
                    )
                    Icon(
                        imageVector = if (expanded) AppIcons.ChevronUp else AppIcons.ChevronDown,
                        contentDescription = null,
                        tint = colors.processText,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}
