package com.simplechat.app.memory

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.settings.RowDivider
import com.simplechat.app.ui.settings.SettingsCard
import com.simplechat.app.ui.settings.SettingsFootnote
import com.simplechat.app.ui.settings.SettingsSectionLabel
import com.simplechat.app.ui.theme.LocalChatColors

internal fun LazyListScope.warehouseListItems(
    totalWarehouseCount: Int,
    textLength: Int,
    pending: List<WarehouseEntry>,
    reviewedAt: Long,
    entries: List<WarehouseEntry>,
    clusters: List<CompressedCluster>,
    hasWarehouseItems: Boolean,
    showSubFilters: Boolean,
    subFilter: String,
    onSelectSubFilter: (String) -> Unit,
    highlightedMemoryId: String? = null,
    readError: Boolean = false,
    onRetryRead: () -> Unit = {},
    enabled: Boolean,
    warehouseWritable: Boolean,
    showCompressAction: Boolean,
    canCompress: Boolean,
    compressing: Boolean,
    onCompress: () -> Unit,
    onPromote: (String) -> Unit,
    onEditEntry: (WarehouseEntry) -> Unit,
    onDeleteEntry: (WarehouseEntry) -> Unit,
    onOpenSource: (conversationId: String, messageId: String?) -> Unit,
    onEditCluster: (CompressedCluster) -> Unit,
    onDeleteCluster: (CompressedCluster) -> Unit,
) {
    item(key = "warehouse_list_header", contentType = "warehouse_list_header") {
        val colors = LocalChatColors.current
        val primary = MaterialTheme.colorScheme.primary
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(Modifier.weight(1f)) {
                SettingsSectionLabel(
                    text = stringResource(R.string.memory_warehouse_section_header, totalWarehouseCount, textLength),
                    help = stringResource(R.string.memory_warehouse_help),
                )
            }
            if (showCompressAction) {
                Row(
                    modifier = Modifier
                        .padding(top = 12.dp)
                        .crayonPressable(
                            shape = ChipShape,
                            background = colors.card,
                            onClick = onCompress,
                            enabled = canCompress,
                            shadow = false,
                            borderWidth = 1.1.dp,
                            borderColor = colors.crayonLine.copy(alpha = 0.5f),
                            seed = 61,
                        )
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (compressing) {
                        androidx.compose.material3.CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(
                            imageVector = AppIcons.Collapse,
                            contentDescription = null,
                            tint = if (canCompress) primary else colors.placeholder,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                    Text(
                        text = stringResource(R.string.memory_warehouse_compress),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                        color = if (canCompress) MaterialTheme.colorScheme.onSurface else colors.placeholder,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
        if (pending.isNotEmpty() && !readError) {
            SettingsFootnote(
                stringResource(R.string.memory_warehouse_pending, pending.size),
                color = colors.processText,
            )
        }
    }

    if (readError) {
        item(key = "warehouse_read_error", contentType = "error") {
            MemoryErrorCard(
                message = stringResource(R.string.memory_warehouse_read_error),
                action = stringResource(R.string.action_retry),
                onAction = onRetryRead,
            )
        }
        return
    }

    itemsIndexed(
        items = pending,
        key = { _, item -> "wh_pending_${item.entry.id}" },
        contentType = { _, _ -> "warehouse_pending" },
    ) { index, item ->
        SettingsCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (highlightedMemoryId == item.entry.id) Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.13f))
                        else Modifier,
                    )
                    .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = item.entry.topic.ifBlank { stringResource(R.string.memory_warehouse_pending_title, index + 1) },
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (enabled && warehouseWritable) {
                    if (item.canRestoreAt(reviewedAt)) {
                        Text(
                            text = stringResource(R.string.memory_warehouse_cancel_archive),
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clip(ChipShape)
                                .clickable { onPromote(item.entry.id) }
                                .padding(horizontal = 8.dp, vertical = 12.dp),
                        )
                    }
                    IconCircleButton(AppIcons.Trash, stringResource(R.string.memory_delete_action), { onDeleteEntry(item) })
                }
            }
        }
    }

    if (compressing) {
        item(key = "compressing_warehouse", contentType = "footnote") {
            SettingsFootnote(
                stringResource(R.string.memory_warehouse_compressing),
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }

    if (showSubFilters) {
        item(key = "warehouse_subfilters", contentType = "warehouse_subfilters") {
            val colors = LocalChatColors.current
            val primary = MaterialTheme.colorScheme.primary
            val options = listOf(
                "all" to stringResource(R.string.memory_category_all),
                "uncompressed" to stringResource(R.string.memory_warehouse_subfilter_uncompressed),
                "clusters" to stringResource(R.string.memory_warehouse_subfilter_clusters),
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                options.forEachIndexed { idx, (key, label) ->
                    val selected = subFilter == key
                    Box(
                        modifier = Modifier
                            .crayonPressable(
                                shape = ChipShape,
                                background = if (selected) primary.copy(alpha = 0.14f) else colors.card,
                                onClick = { if (!selected) onSelectSubFilter(key) },
                                shadow = false,
                                borderWidth = if (selected) 1.3.dp else 1.dp,
                                borderColor = if (selected) primary else colors.crayonLine.copy(alpha = 0.40f),
                                seed = 95 + idx,
                            )
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            ),
                            color = if (selected) primary else colors.processText,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }

    if (entries.isEmpty() && clusters.isEmpty()) {
        if (pending.isNotEmpty() && !hasWarehouseItems) return
        item(key = "warehouse_list_empty", contentType = "warehouse_list_empty") {
            val colors = LocalChatColors.current
            SettingsCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = if (hasWarehouseItems) AppIcons.Search else AppIcons.Database,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = colors.placeholder,
                    )
                    Text(
                        text = stringResource(
                            if (hasWarehouseItems) R.string.memory_warehouse_search_empty else R.string.memory_warehouse_empty_short,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.processText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        return
    }

    if (entries.isNotEmpty()) {
        if (clusters.isNotEmpty()) {
            item(key = "warehouse_entries_subheader", contentType = "warehouse_subheader") {
                Text(
                    text = stringResource(R.string.memory_warehouse_section_entries, entries.size),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp, top = 2.dp, bottom = 8.dp),
                )
            }
        }
        if (entries.size == 1) {
            val item = entries[0]
            item(key = "wh_entry_${item.entry.id}", contentType = "warehouse_entry_single") {
                SettingsCard {
                    WarehouseEntryRow(
                        item = item,
                        highlighted = item.entry.id == highlightedMemoryId,
                        canRestore = item.canRestoreAt(reviewedAt),
                        enabled = enabled,
                        warehouseWritable = warehouseWritable,
                        onPromote = { onPromote(item.entry.id) },
                        onEdit = { onEditEntry(item) },
                        onDelete = { onDeleteEntry(item) },
                        onOpenSource = {
                            if (item.entry.sourceConversationId.isNotBlank()) {
                                onOpenSource(item.entry.sourceConversationId, item.entry.sourceMessageId.takeIf { it.isNotBlank() })
                            }
                        },
                    )
                }
            }
        } else {
            val lastIndex = entries.lastIndex
            itemsIndexed(
                items = entries,
                key = { _, item -> "wh_entry_${item.entry.id}" },
                contentType = { _, _ -> "warehouse_entry_row" },
            ) { index, item ->
                MemoryGroupedCardItem(
                    isFirst = index == 0,
                    isLast = index == lastIndex,
                ) {
                    if (index > 0) RowDivider(inset = 16.dp)
                    WarehouseEntryRow(
                        item = item,
                        highlighted = item.entry.id == highlightedMemoryId,
                        canRestore = item.canRestoreAt(reviewedAt),
                        enabled = enabled,
                        warehouseWritable = warehouseWritable,
                        onPromote = { onPromote(item.entry.id) },
                        onEdit = { onEditEntry(item) },
                        onDelete = { onDeleteEntry(item) },
                        onOpenSource = {
                            if (item.entry.sourceConversationId.isNotBlank()) {
                                onOpenSource(item.entry.sourceConversationId, item.entry.sourceMessageId.takeIf { it.isNotBlank() })
                            }
                        },
                    )
                }
            }
        }
    }

    if (clusters.isNotEmpty()) {
        item(key = "warehouse_clusters_subheader", contentType = "warehouse_clusters_subheader") {
            SettingsSectionLabel(
                text = stringResource(R.string.memory_warehouse_section_clusters, clusters.size),
                help = stringResource(R.string.memory_warehouse_clusters_help),
            )
        }
        itemsIndexed(
            items = clusters,
            key = { _, cluster -> "wh_cluster_${cluster.id}" },
            contentType = { _, _ -> "warehouse_cluster_card" },
        ) { index, cluster ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = if (index > 0) 10.dp else 0.dp),
            ) {
                CompressedClusterCard(
                    cluster = cluster,
                    highlighted = cluster.id == highlightedMemoryId,
                    enabled = enabled && warehouseWritable,
                    onEdit = { onEditCluster(cluster) },
                    onDelete = { onDeleteCluster(cluster) },
                )
            }
        }
    }
}
