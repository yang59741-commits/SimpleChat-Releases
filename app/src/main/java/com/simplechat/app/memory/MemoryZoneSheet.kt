package com.simplechat.app.memory

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.HelpInfoButton
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.SheetHandle
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.settings.RowDivider
import com.simplechat.app.ui.settings.SettingsFootnote
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import com.simplechat.app.ui.theme.TabularNumbers
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

private val ZoneSheetShape = SketchShape(26.dp to 26.dp, 30.dp to 30.dp, 0.dp to 0.dp, 0.dp to 0.dp)
private val ZoneItemShape = SketchShape(13.dp to 14.dp, 15.dp to 13.dp, 12.dp to 14.dp, 14.dp to 12.dp)

/** 脑图也用这个高度计算半开时仍可见的区域。 */
internal fun memoryZoneHalfHeight(height: Dp): Dp =
    maxOf(height * 0.52f, minOf(236.dp, height * 0.8f))

internal data class MemoryZoneSheetActions(
    val onExpandedChange: (Boolean) -> Unit,
    val onClose: () -> Unit,
    val onSelectWarehouseSubFilter: (String) -> Unit,
    val onRetryWarehouseRead: () -> Unit,
    val onScrollTargetConsumed: () -> Unit,
    val onAddInZone: (MemoryZone) -> Unit,
    val onArchiveAllStaleGoals: (List<MemoryEntry>) -> Unit,
    val onEdit: (MemoryEntry) -> Unit,
    val onTogglePin: (MemoryEntry) -> Unit,
    val onDelete: (MemoryEntry) -> Unit,
    val onArchiveStaleGoal: (MemoryEntry) -> Unit,
    val onKeepStaleGoal: (MemoryEntry) -> Unit,
    val onArchiveToWarehouse: ((MemoryEntry) -> Unit)?,
    val onLongPress: (MemoryEntry) -> Unit,
    val onOpenSource: (conversationId: String, messageId: String?) -> Unit,
    val onCompressWarehouse: () -> Unit,
    val onPromoteWarehouse: (String) -> Unit,
    val onEditWarehouseEntry: (WarehouseEntry) -> Unit,
    val onDeleteWarehouseEntry: (WarehouseEntry) -> Unit,
    val onEditCluster: (CompressedCluster) -> Unit,
    val onDeleteCluster: (CompressedCluster) -> Unit,
)

@Composable
internal fun BoxScope.MemoryZoneSheet(
    containerHeight: Dp,
    selectedZone: MemoryZone?,
    expanded: Boolean,
    entries: List<MemoryEntry>,
    warehouseState: MemoryWarehouseState,
    warehouseEntries: List<WarehouseEntry>,
    warehouseClusters: List<CompressedCluster>,
    warehouseSubFilter: String,
    warehouseReadError: Boolean,
    reviewedAt: Long,
    staleGoals: List<MemoryEntry>,
    staleDaysById: Map<String, Int>,
    highlightedMemoryId: String?,
    scrollTargetId: String?,
    scrollToken: Int,
    enabled: Boolean,
    canAdd: Boolean,
    warehouseWritable: Boolean,
    showCompressAction: Boolean,
    canCompress: Boolean,
    compressingWarehouse: Boolean,
    actions: MemoryZoneSheetActions,
) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val motion = rememberMotionEnabled()
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val maxHeightPx = with(density) { containerHeight.toPx() }.coerceAtLeast(1f)
    val halfPx = with(density) { memoryZoneHalfHeight(containerHeight).toPx() }
    val expandedPx = (maxHeightPx * 0.86f).coerceIn(halfPx, (maxHeightPx - with(density) { 12.dp.toPx() }).coerceAtLeast(halfPx))

    var displayedZone by remember { mutableStateOf(selectedZone) }
    if (selectedZone != null) displayedZone = selectedZone
    var dragging by remember { mutableStateOf(false) }
    var snapNonce by remember { mutableIntStateOf(0) }
    val heightAnim = remember { Animatable(0f) }

    LaunchedEffect(selectedZone, expanded, halfPx, expandedPx, snapNonce) {
        if (dragging) return@LaunchedEffect
        val target = when {
            selectedZone == null -> 0f
            expanded -> expandedPx
            else -> halfPx
        }
        if (motion) heightAnim.animateTo(target, spring(dampingRatio = 0.82f, stiffness = 420f)) else heightAnim.snapTo(target)
        if (selectedZone == null) displayedZone = null
    }

    BackHandler(enabled = selectedZone != null) {
        if (expanded) actions.onExpandedChange(false) else actions.onClose()
    }

    // Light scrim ONLY when expanded (~86%); zero scrim in HALF detent so the lifted 3D brain stays clickable.
    val scrimAlpha = animateFloatAsState(
        targetValue = if (selectedZone != null && expanded) (if (dark) 0.36f else 0.16f) else 0f,
        animationSpec = if (motion) tween(180) else snap(),
        label = "zoneSheetScrim",
    )
    val showScrim by remember(scrimAlpha) { derivedStateOf { scrimAlpha.value > 0.01f } }
    if (showScrim) {
        Box(
            Modifier.fillMaxSize()
                .drawBehind { drawRect(Color.Black, alpha = scrimAlpha.value) }
                .clickable(interactionSource = null, indication = null) { actions.onExpandedChange(false) },
        )
    }

    val zone = displayedZone ?: return
    val collapsed by remember(density, heightAnim) {
        derivedStateOf { heightAnim.value <= with(density) { 1.dp.toPx() } }
    }
    if (selectedZone == null && collapsed) return

    val zoneEntries = remember(zone, entries) { if (zone.isBrainLobe) MemoryZone.entriesFor(zone, entries) else emptyList() }
    val zoneCount = if (zone.isBrainLobe) zoneEntries.size else warehouseState.totalEntryCount
    val pending = if (warehouseSubFilter == "all") warehouseState.pending else emptyList()
    val showSubFilters = warehouseEntries.isNotEmpty() && warehouseClusters.isNotEmpty()
    val visibleWarehouseEntries = remember(warehouseEntries, showSubFilters, warehouseSubFilter) {
        if (showSubFilters && warehouseSubFilter == "clusters") emptyList() else warehouseEntries
    }
    val visibleWarehouseClusters = remember(warehouseClusters, showSubFilters, warehouseSubFilter) {
        if (showSubFilters && warehouseSubFilter == "uncompressed") emptyList() else warehouseClusters
    }

    val bodyListState = rememberLazyListState()
    // Consuming the ID must not reset the list. A new navigation request increments the token.
    LaunchedEffect(zone, scrollToken) {
        val targetId = scrollTargetId
        if (targetId == null) {
            bodyListState.requestScrollToItem(0)
            return@LaunchedEffect
        }
        val targetIdx = if (zone.isBrainLobe) {
            val offset = if (zone == MemoryZone.GOAL && staleGoals.isNotEmpty()) 1 else 0
            zoneEntries.indexOfFirst { it.id == targetId }.takeIf { it >= 0 }?.let { offset + it } ?: -1
        } else if (!warehouseReadError) {
            resolveWarehouseScrollIndex(targetId, pending, visibleWarehouseEntries, visibleWarehouseClusters, compressingWarehouse, showSubFilters)
        } else -1
        bodyListState.requestScrollToItem(targetIdx.coerceAtLeast(0))
        actions.onScrollTargetConsumed()
    }

    val flingPx = with(density) { 600.dp.toPx() }
    val dragModifier = Modifier.draggable(
        state = rememberDraggableState { delta -> scope.launch { heightAnim.snapTo((heightAnim.value - delta).coerceIn(0f, expandedPx)) } },
        orientation = Orientation.Vertical,
        onDragStarted = { dragging = true },
        onDragStopped = { velocity ->
            val current = heightAnim.value
            dragging = false
            when {
                velocity < -flingPx -> actions.onExpandedChange(true)
                velocity > flingPx -> if (expanded) actions.onExpandedChange(false) else actions.onClose()
                current < halfPx * 0.56f -> actions.onClose()
                current > (halfPx + expandedPx) * 0.5f -> actions.onExpandedChange(true)
                else -> actions.onExpandedChange(false)
            }
            snapNonce++
        },
    )

    Column(
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            // 拖动时只让列表按可见高度重新测量，不逐帧重组整个抽屉。
            .layout { measurable, constraints ->
                val height = heightAnim.value.roundToInt().coerceIn(constraints.minHeight, constraints.maxHeight)
                val child = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
                layout(child.width, child.height) { child.placeRelative(0, 0) }
            }
            .hardShadow(ZoneSheetShape, offsetX = 0.dp, offsetY = (-2).dp, cacheMask = false)
            .clip(ZoneSheetShape)
            .background(colors.card, ZoneSheetShape)
            .border(1.dp, colors.outline, ZoneSheetShape)
            // 挡住底层拼图的点击，不把标题、数量和正文合成一个空按钮。
            .pointerInput(Unit) {},
    ) {
        ZoneSheetHeader(zone, zoneCount, expanded, canAdd, enabled, showCompressAction, canCompress, compressingWarehouse, dragModifier, actions)
        RowDivider(inset = 0.dp)
        LazyColumn(
            state = bodyListState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (zone.isBrainLobe) {
                brainLobeSheetItems(zone, zoneEntries, staleGoals, staleDaysById, highlightedMemoryId, enabled, motion, actions)
            } else {
                warehouseSheetItems(
                    pending, visibleWarehouseEntries, visibleWarehouseClusters, showSubFilters, warehouseSubFilter,
                    warehouseReadError, reviewedAt, highlightedMemoryId, enabled, warehouseWritable, compressingWarehouse, motion, actions,
                )
            }
        }
    }
}

@Composable
private fun ZoneSheetHeader(
    zone: MemoryZone,
    count: Int,
    expanded: Boolean,
    canAdd: Boolean,
    enabled: Boolean,
    showCompressAction: Boolean,
    canCompress: Boolean,
    compressingWarehouse: Boolean,
    dragModifier: Modifier,
    actions: MemoryZoneSheetActions,
) {
    Column(Modifier.fillMaxWidth().then(dragModifier)) {
        SheetHandle(Modifier.align(Alignment.CenterHorizontally))
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            if (zone == MemoryZone.WAREHOUSE) {
                HelpInfoButton(
                    title = stringResource(zone.sheetTitleRes),
                    message = stringResource(R.string.memory_warehouse_help),
                    modifier = Modifier.size(26.dp).guideAnchor(GuideTarget.ArchiveHeader),
                )
            } else {
                MemoryZoneIcon(zone = zone, modifier = Modifier.size(18.dp))
            }
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Text(stringResource(zone.sheetTitleRes), style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Text(count.toString(), style = MaterialTheme.typography.labelSmall.merge(TabularNumbers).copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold), color = MaterialTheme.colorScheme.primary, modifier = Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), ChipShape).padding(horizontal = 7.dp, vertical = 2.dp), maxLines = 1, softWrap = false)
            }
            if (zone.isBrainLobe && zone != MemoryZone.PINNED && canAdd) {
                SheetActionChip(stringResource(R.string.memory_zone_add_here), AppIcons.Add, accent = true, enabled = enabled, seed = 83) { actions.onAddInZone(zone) }
            }
            if (zone == MemoryZone.WAREHOUSE && showCompressAction) {
                SheetActionChip(stringResource(R.string.memory_warehouse_compress), AppIcons.Collapse, loading = compressingWarehouse, enabled = canCompress, seed = 85,
                    modifier = Modifier.guideAnchor(GuideTarget.ArchiveCompress), onClick = actions.onCompressWarehouse)
            }
            IconCircleButton(
                icon = if (expanded) AppIcons.ChevronDown else AppIcons.ChevronUp,
                contentDescription = stringResource(if (expanded) R.string.memory_sheet_collapse else R.string.memory_sheet_expand),
                onClick = { actions.onExpandedChange(!expanded) },
                size = 32.dp,
                iconSize = 16.dp,
            )
            IconCircleButton(AppIcons.Close, stringResource(R.string.memory_sheet_close), actions.onClose, size = 32.dp, iconSize = 15.dp)
        }
    }
}

private fun LazyListScope.brainLobeSheetItems(
    zone: MemoryZone,
    entries: List<MemoryEntry>,
    staleGoals: List<MemoryEntry>,
    staleDaysById: Map<String, Int>,
    highlightedMemoryId: String?,
    enabled: Boolean,
    motion: Boolean,
    actions: MemoryZoneSheetActions,
) {
    if (zone == MemoryZone.GOAL && staleGoals.isNotEmpty()) {
        item(key = "sheet_stale_goals", contentType = "stale_strip") {
            val colors = LocalChatColors.current
            Row(
                modifier = Modifier.fillMaxWidth().background(colors.warning.copy(alpha = 0.11f), ZoneItemShape)
                    .border(1.dp, colors.warning.copy(alpha = 0.45f), ZoneItemShape).padding(horizontal = 11.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(AppIcons.Info, null, Modifier.size(16.dp), tint = colors.warningText)
                Text(stringResource(R.string.memory_stale_banner_title, staleGoals.size), style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = colors.warningText, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(
                    text = stringResource(R.string.memory_stale_action_archive_all),
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.warningText,
                    modifier = Modifier.crayonPressable(ChipShape, colors.card, onClick = { actions.onArchiveAllStaleGoals(staleGoals) }, enabled = enabled, shadow = false, borderWidth = 1.dp, borderColor = colors.warning.copy(alpha = 0.55f), seed = 77).padding(horizontal = 8.dp, vertical = 4.dp),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
    if (entries.isEmpty()) {
        item(key = "sheet_zone_empty_${zone.id}", contentType = "zone_empty") {
            SheetEmptyState(zone, stringResource(if (zone == MemoryZone.PINNED) R.string.memory_zone_pinned_empty else R.string.memory_zone_empty))
        }
        return
    }
    items(items = entries, key = { it.id }, contentType = { "compact_memory_row" }) { entry ->
        SheetItemCard(highlighted = entry.id == highlightedMemoryId, motion = motion) {
            MemoryRow(
                entry = entry,
                highlighted = entry.id == highlightedMemoryId,
                staleDays = staleDaysById[entry.id],
                enabled = enabled,
                onEdit = { actions.onEdit(entry) },
                onTogglePin = { actions.onTogglePin(entry) },
                onOpenSource = { if (entry.sourceConversationId.isNotBlank()) actions.onOpenSource(entry.sourceConversationId, entry.sourceMessageId.takeIf { it.isNotBlank() }) },
                onDelete = { actions.onDelete(entry) },
                onArchiveStaleGoal = { actions.onArchiveStaleGoal(entry) },
                onKeepStaleGoal = { actions.onKeepStaleGoal(entry) },
                onArchiveToWarehouse = actions.onArchiveToWarehouse?.let { move -> { move(entry) } },
                onLongPress = { actions.onLongPress(entry) },
                compact = true,
                showCategory = false,
                showCategoryMark = zone == MemoryZone.PINNED,
                showPin = zone != MemoryZone.PINNED,
            )
        }
    }
}

private fun LazyListScope.warehouseSheetItems(
    pending: List<WarehouseEntry>,
    entries: List<WarehouseEntry>,
    clusters: List<CompressedCluster>,
    showSubFilters: Boolean,
    subFilter: String,
    readError: Boolean,
    reviewedAt: Long,
    highlightedMemoryId: String?,
    enabled: Boolean,
    warehouseWritable: Boolean,
    compressing: Boolean,
    motion: Boolean,
    actions: MemoryZoneSheetActions,
) {
    if (readError) {
        item(key = "sheet_wh_read_error", contentType = "error") {
            MemoryErrorCard(stringResource(R.string.memory_warehouse_read_error), stringResource(R.string.action_retry), onAction = actions.onRetryWarehouseRead)
        }
        return
    }
    if (pending.isNotEmpty()) {
        item(key = "sheet_wh_pending_note", contentType = "footnote") {
            SettingsFootnote(stringResource(R.string.memory_warehouse_pending, pending.size), color = LocalChatColors.current.processText)
        }
        itemsIndexed(pending, key = { _, item -> "sheet_wh_pending_${item.entry.id}" }, contentType = { _, _ -> "wh_pending" }) { index, item ->
            SheetItemCard(highlighted = highlightedMemoryId == item.entry.id, motion = false) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(item.entry.topic.ifBlank { stringResource(R.string.memory_warehouse_pending_title, index + 1) }, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.5.sp), color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (enabled && warehouseWritable) {
                        if (item.canRestoreAt(reviewedAt)) {
                            Text(stringResource(R.string.memory_warehouse_cancel_archive), style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold), color = MaterialTheme.colorScheme.primary, modifier = Modifier.clip(ChipShape).clickable { actions.onPromoteWarehouse(item.entry.id) }.padding(horizontal = 8.dp, vertical = 8.dp), maxLines = 1, softWrap = false)
                        }
                        IconCircleButton(AppIcons.Trash, stringResource(R.string.memory_delete_action), { actions.onDeleteWarehouseEntry(item) }, size = 30.dp, iconSize = 15.dp)
                    }
                }
            }
        }
    }
    if (compressing) {
        item(key = "sheet_wh_compressing", contentType = "footnote") {
            SettingsFootnote(stringResource(R.string.memory_warehouse_compressing), color = MaterialTheme.colorScheme.primary)
        }
    }
    if (showSubFilters) {
        item(key = "sheet_wh_subfilters", contentType = "subfilters") {
            val colors = LocalChatColors.current
            val primary = MaterialTheme.colorScheme.primary
            val options = listOf(
                "all" to stringResource(R.string.memory_category_all),
                "uncompressed" to stringResource(R.string.memory_warehouse_subfilter_uncompressed),
                "clusters" to stringResource(R.string.memory_warehouse_subfilter_clusters),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                options.forEachIndexed { idx, (key, label) ->
                    val selected = subFilter == key
                    Box(Modifier.crayonPressable(ChipShape, if (selected) primary.copy(alpha = 0.14f) else colors.pageBackground, onClick = { if (!selected) actions.onSelectWarehouseSubFilter(key) }, shadow = false, borderWidth = if (selected) 1.3.dp else 1.dp, borderColor = if (selected) primary else colors.crayonLine.copy(alpha = 0.40f), seed = 95 + idx).padding(horizontal = 10.dp, vertical = 4.dp)) {
                        Text(label, style = MaterialTheme.typography.labelSmall.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium), color = if (selected) primary else colors.processText, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
    if (pending.isEmpty() && entries.isEmpty() && clusters.isEmpty()) {
        item(key = "sheet_wh_empty", contentType = "zone_empty") {
            SheetEmptyState(MemoryZone.WAREHOUSE, stringResource(R.string.memory_warehouse_empty_short))
        }
        return
    }
    if (entries.isNotEmpty()) {
        if (clusters.isNotEmpty()) {
            item(key = "sheet_wh_entries_header", contentType = "subheader") {
                Text(stringResource(R.string.memory_warehouse_section_entries, entries.size), style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 2.dp, top = 2.dp))
            }
        }
        items(entries, key = { "sheet_wh_entry_${it.entry.id}" }, contentType = { "wh_entry" }) { item ->
            SheetItemCard(highlighted = item.entry.id == highlightedMemoryId, motion = motion) {
                WarehouseEntryRow(
                    item = item,
                    highlighted = item.entry.id == highlightedMemoryId,
                    canRestore = item.canRestoreAt(reviewedAt),
                    enabled = enabled,
                    warehouseWritable = warehouseWritable,
                    onPromote = { actions.onPromoteWarehouse(item.entry.id) },
                    onEdit = { actions.onEditWarehouseEntry(item) },
                    onDelete = { actions.onDeleteWarehouseEntry(item) },
                    onOpenSource = { if (item.entry.sourceConversationId.isNotBlank()) actions.onOpenSource(item.entry.sourceConversationId, item.entry.sourceMessageId.takeIf { it.isNotBlank() }) },
                    compact = true,
                )
            }
        }
    }
    if (clusters.isNotEmpty()) {
        item(key = "sheet_wh_clusters_header", contentType = "subheader") {
            Text(stringResource(R.string.memory_warehouse_section_clusters, clusters.size), style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 2.dp, top = 6.dp))
        }
        items(clusters, key = { "sheet_wh_cluster_${it.id}" }, contentType = { "wh_cluster" }) { cluster ->
            CompressedClusterCard(cluster, cluster.id == highlightedMemoryId, enabled && warehouseWritable, { actions.onEditCluster(cluster) }, { actions.onDeleteCluster(cluster) })
        }
    }
}

@Composable
private fun SheetItemCard(highlighted: Boolean, motion: Boolean, content: @Composable () -> Unit) {
    val colors = LocalChatColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (motion) Modifier.animateContentSize() else Modifier)
            .clip(ZoneItemShape)
            .background(if (highlighted) MaterialTheme.colorScheme.primary.copy(alpha = 0.08f) else colors.pageBackground, ZoneItemShape)
            .border(1.dp, if (highlighted) MaterialTheme.colorScheme.primary.copy(alpha = 0.48f) else colors.outline.copy(alpha = 0.72f), ZoneItemShape),
    ) {
        content()
    }
}

@Composable
private fun SheetActionChip(
    label: String,
    icon: ImageVector,
    accent: Boolean = false,
    loading: Boolean = false,
    enabled: Boolean = true,
    seed: Int = 81,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = LocalChatColors.current
    val primary = MaterialTheme.colorScheme.primary
    Row(
        modifier = modifier
            .widthIn(max = 112.dp)
            .crayonPressable(ChipShape, if (accent) primary.copy(alpha = 0.12f) else colors.fieldBackground, onClick = onClick, enabled = enabled, shadow = false, borderWidth = 1.dp, borderColor = if (accent) primary.copy(alpha = 0.45f) else colors.crayonLine.copy(alpha = 0.45f), seed = seed)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (loading) CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.8.dp)
        else Icon(icon, null, Modifier.size(12.dp), tint = if (enabled) primary else colors.placeholder)
        Text(label, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium), color = when { !enabled -> colors.placeholder; accent -> primary; else -> MaterialTheme.colorScheme.onSurface }, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SheetEmptyState(zone: MemoryZone, message: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        MemoryZoneIcon(zone = zone, modifier = Modifier.size(28.dp))
        Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

private fun resolveWarehouseScrollIndex(
    targetId: String,
    pending: List<WarehouseEntry>,
    entries: List<WarehouseEntry>,
    clusters: List<CompressedCluster>,
    compressing: Boolean,
    showSubFilters: Boolean,
): Int {
    var cursor = 0
    if (pending.isNotEmpty()) {
        cursor += 1
        val idx = pending.indexOfFirst { it.entry.id == targetId }
        if (idx >= 0) return cursor + idx
        cursor += pending.size
    }
    if (compressing) cursor += 1
    if (showSubFilters) cursor += 1
    if (entries.isNotEmpty()) {
        if (clusters.isNotEmpty()) cursor += 1
        val idx = entries.indexOfFirst { it.entry.id == targetId }
        if (idx >= 0) return cursor + idx
        cursor += entries.size
    }
    if (clusters.isNotEmpty()) {
        cursor += 1
        val idx = clusters.indexOfFirst { it.id == targetId }
        if (idx >= 0) return cursor + idx
    }
    return -1
}
