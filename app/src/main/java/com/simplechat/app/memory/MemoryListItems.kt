package com.simplechat.app.memory

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.MemoryEmptyAlie
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.settings.RowDivider
import com.simplechat.app.ui.settings.SettingsCard
import com.simplechat.app.ui.settings.SettingsSectionLabel
import com.simplechat.app.ui.theme.LocalChatColors

internal const val ACTIVE_FADE_THRESHOLD = 30
internal fun LazyListScope.memoryListItems(
    ordinaryCount: Int,
    adventureCount: Int,
    entries: List<MemoryEntry>,
    highlightedMemoryId: String? = null,
    filtering: Boolean,
    enabled: Boolean,
    canConsolidate: Boolean,
    onConsolidate: () -> Unit,
    onEdit: (MemoryEntry) -> Unit,
    onTogglePin: (MemoryEntry) -> Unit,
    onOpenSource: (conversationId: String, messageId: String?) -> Unit,
    onDelete: (MemoryEntry) -> Unit,
    staleDays: Map<String, Int> = emptyMap(),
    onArchiveStaleGoal: (MemoryEntry) -> Unit = {},
    onKeepStaleGoal: (MemoryEntry) -> Unit = {},
    onArchiveToWarehouse: ((MemoryEntry) -> Unit)? = null,
    onLongPress: (MemoryEntry) -> Unit = {},
    consolidating: Boolean = false,
    semanticIds: Set<String> = emptySet(),
    activeInnerListState: LazyListState? = null,
    undoHistoryCount: Int = 0,
    onOpenUndoHistory: () -> Unit = {},
    showHeaderActions: Boolean = true,
) {
    item(key = "memory_list_header", contentType = "memory_list_header") {
        val colors = LocalChatColors.current
        val hasHistory = undoHistoryCount > 0
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(Modifier.weight(1f)) {
                SettingsSectionLabel(
                    stringResource(
                        R.string.memory_active_count,
                        ordinaryCount, MemoryRules.MAX_ENTRIES,
                        adventureCount, MemoryRules.MAX_ADVENTURE_ENTRIES,
                    ),
                )
            }
            if (showHeaderActions) Row(
                modifier = Modifier.padding(top = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier
                        .crayonPressable(
                            shape = ChipShape,
                            background = colors.card,
                            onClick = onOpenUndoHistory,
                            enabled = enabled,
                            shadow = false,
                            borderWidth = 1.1.dp,
                            borderColor = if (hasHistory) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                            } else {
                                colors.crayonLine.copy(alpha = 0.35f)
                            },
                            seed = 57,
                        )
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = AppIcons.Undo,
                        contentDescription = null,
                        tint = if (enabled && hasHistory) MaterialTheme.colorScheme.primary else colors.placeholder,
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        text = if (hasHistory) {
                            stringResource(R.string.memory_undo_history_btn_count, undoHistoryCount)
                        } else {
                            stringResource(R.string.memory_undo_history_btn)
                        },
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                        color = if (enabled && hasHistory) MaterialTheme.colorScheme.onSurface else colors.placeholder,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                if (ordinaryCount >= 2) {
                    Row(
                        modifier = Modifier
                            .crayonPressable(
                                shape = ChipShape,
                                background = colors.card,
                                onClick = onConsolidate,
                                enabled = canConsolidate,
                                shadow = false,
                                borderWidth = 1.1.dp,
                                borderColor = colors.crayonLine.copy(alpha = 0.5f),
                                seed = 59,
                            )
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (consolidating) androidx.compose.material3.CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                        else Icon(
                            imageVector = AppIcons.NotePen,
                            contentDescription = null,
                            tint = if (canConsolidate) MaterialTheme.colorScheme.primary else colors.placeholder,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = stringResource(R.string.memory_consolidate),
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                            color = if (canConsolidate) MaterialTheme.colorScheme.onSurface else colors.placeholder,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
    when {
        entries.isEmpty() -> {
            item(key = "memory_list_empty", contentType = "memory_list_empty") {
                SettingsCard {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 25.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (filtering) {
                            Icon(AppIcons.Search, null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            MemoryEmptyAlie(Modifier.size(136.dp))
                        }
                        Text(
                            text = stringResource(if (filtering) R.string.memory_search_empty else R.string.memory_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
        entries.size == 1 -> {
            val entry = entries[0]
            item(key = entry.id, contentType = "memory_row_single") {
                SettingsCard {
                    MemoryRow(
                        entry = entry,
                        highlighted = entry.id == highlightedMemoryId,
                        staleDays = staleDays[entry.id],
                        enabled = enabled,
                        onEdit = { onEdit(entry) },
                        onTogglePin = { onTogglePin(entry) },
                        onLongPress = { onLongPress(entry) }, semantic = entry.id in semanticIds,
                        onOpenSource = {
                            if (entry.sourceConversationId.isNotBlank()) {
                                onOpenSource(entry.sourceConversationId, entry.sourceMessageId.takeIf { it.isNotBlank() })
                            }
                        },
                        onDelete = { onDelete(entry) },
                        onArchiveStaleGoal = { onArchiveStaleGoal(entry) },
                        onKeepStaleGoal = { onKeepStaleGoal(entry) },
                        onArchiveToWarehouse = onArchiveToWarehouse?.let { action -> { action(entry) } },
                    )
                }
            }
        }
        entries.size <= ACTIVE_FADE_THRESHOLD -> {
            val lastIndex = entries.lastIndex
            itemsIndexed(
                items = entries,
                key = { _, entry -> entry.id },
                contentType = { _, _ -> "memory_row" },
            ) { index, entry ->
                MemoryGroupedCardItem(
                    isFirst = index == 0,
                    isLast = index == lastIndex,
                ) {
                    if (index > 0) RowDivider(inset = 16.dp)
                    MemoryRow(
                        entry = entry,
                        highlighted = entry.id == highlightedMemoryId,
                        staleDays = staleDays[entry.id],
                        enabled = enabled,
                        onEdit = { onEdit(entry) },
                        onTogglePin = { onTogglePin(entry) },
                        onLongPress = { onLongPress(entry) }, semantic = entry.id in semanticIds,
                        onOpenSource = {
                            if (entry.sourceConversationId.isNotBlank()) {
                                onOpenSource(entry.sourceConversationId, entry.sourceMessageId.takeIf { it.isNotBlank() })
                            }
                        },
                        onDelete = { onDelete(entry) },
                        onArchiveStaleGoal = { onArchiveStaleGoal(entry) },
                        onKeepStaleGoal = { onKeepStaleGoal(entry) },
                        onArchiveToWarehouse = onArchiveToWarehouse?.let { action -> { action(entry) } },
                    )
                }
            }
        }
        else -> {
            item(key = "active_memory_scroll_card", contentType = "active_memory_scroll_card") {
                ActiveScrollableMemoryCard(
                    entries = entries,
                    listState = activeInnerListState ?: rememberLazyListState(),
                    highlightedMemoryId = highlightedMemoryId,
                    staleDays = staleDays,
                    enabled = enabled,
                    semanticIds = semanticIds,
                    onEdit = onEdit,
                    onTogglePin = onTogglePin,
                    onLongPress = onLongPress,
                    onOpenSource = onOpenSource,
                    onDelete = onDelete,
                    onArchiveStaleGoal = onArchiveStaleGoal,
                    onKeepStaleGoal = onKeepStaleGoal,
                    onArchiveToWarehouse = onArchiveToWarehouse,
                )
            }
        }
    }
}

@Composable
private fun ActiveScrollableMemoryCard(
    entries: List<MemoryEntry>,
    listState: LazyListState,
    highlightedMemoryId: String?,
    staleDays: Map<String, Int>,
    enabled: Boolean,
    semanticIds: Set<String>,
    onEdit: (MemoryEntry) -> Unit,
    onTogglePin: (MemoryEntry) -> Unit,
    onLongPress: (MemoryEntry) -> Unit,
    onOpenSource: (conversationId: String, messageId: String?) -> Unit,
    onDelete: (MemoryEntry) -> Unit,
    onArchiveStaleGoal: (MemoryEntry) -> Unit,
    onKeepStaleGoal: (MemoryEntry) -> Unit,
    onArchiveToWarehouse: ((MemoryEntry) -> Unit)?,
) {
    val colors = LocalChatColors.current
    val motion = rememberMotionEnabled()
    val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    // 外层也是滚动列表，短窗口内不能让 420dp 的最小高度吞掉整个视口。
    val maxActiveCardHeight = (windowHeight * 0.56f).coerceIn(420.dp, 560.dp).coerceAtMost(windowHeight * 0.8f)
    val canScrollBackward by remember(listState) { derivedStateOf { listState.canScrollBackward } }
    val canScrollForward by remember(listState) { derivedStateOf { listState.canScrollForward } }
    val topFadeAlpha by animateFloatAsState(
        targetValue = if (canScrollBackward) 1f else 0f,
        animationSpec = tween(if (motion) 180 else 0),
        label = "activeTopFade",
    )
    val bottomFadeAlpha by animateFloatAsState(
        targetValue = if (canScrollForward) 1f else 0f,
        animationSpec = tween(if (motion) 200 else 0),
        label = "activeBottomFade",
    )

    SettingsCard {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(maxActiveCardHeight),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 12.dp),
            ) {
                itemsIndexed(
                    items = entries,
                    key = { _, entry -> entry.id },
                    contentType = { _, _ -> "memory_row" },
                ) { index, entry ->
                    Column(Modifier.fillMaxWidth()) {
                        if (index == ACTIVE_FADE_THRESHOLD) {
                            ActiveOverflowDivider(overflowCount = entries.size - ACTIVE_FADE_THRESHOLD)
                        } else if (index > 0) {
                            RowDivider(inset = 16.dp)
                        }
                        MemoryRow(
                            entry = entry,
                            highlighted = entry.id == highlightedMemoryId,
                            staleDays = staleDays[entry.id],
                            enabled = enabled,
                            onEdit = { onEdit(entry) },
                            onTogglePin = { onTogglePin(entry) },
                            onLongPress = { onLongPress(entry) },
                            semantic = entry.id in semanticIds,
                            onOpenSource = {
                                if (entry.sourceConversationId.isNotBlank()) {
                                    onOpenSource(entry.sourceConversationId, entry.sourceMessageId.takeIf { it.isNotBlank() })
                                }
                            },
                            onDelete = { onDelete(entry) },
                            onArchiveStaleGoal = { onArchiveStaleGoal(entry) },
                            onKeepStaleGoal = { onKeepStaleGoal(entry) },
                            onArchiveToWarehouse = onArchiveToWarehouse?.let { action -> { action(entry) } },
                        )
                    }
                }
            }
            if (topFadeAlpha > 0.01f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(24.dp)
                        .graphicsLayer { alpha = topFadeAlpha }
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(colors.card, Color.Transparent),
                            ),
                        ),
                )
            }
            if (bottomFadeAlpha > 0.01f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(64.dp)
                        .graphicsLayer { alpha = bottomFadeAlpha }
                        .background(
                            Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0f to Color.Transparent,
                                    0.55f to colors.card.copy(alpha = 0.88f),
                                    1f to colors.card,
                                ),
                            ),
                        ),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    Row(
                        modifier = Modifier.padding(bottom = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.memory_active_scroll_more_cue),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            color = colors.processText,
                            maxLines = 1,
                        )
                        Icon(
                            imageVector = AppIcons.ChevronDown,
                            contentDescription = null,
                            tint = colors.processText,
                            modifier = Modifier.size(12.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ActiveOverflowDivider(overflowCount: Int) {
    val colors = LocalChatColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .height(1.dp)
                .drawWithCache {
                    val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
                    onDrawBehind {
                        drawLine(colors.outline, Offset(0f, center.y), Offset(size.width, center.y), 1.dp.toPx(), pathEffect = dash)
                    }
                },
        )
        Text(
            text = stringResource(R.string.memory_active_overflow_divider, overflowCount),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
            color = colors.processText,
            modifier = Modifier
                .background(colors.fieldBackground, ChipShape)
                .padding(horizontal = 8.dp, vertical = 2.dp),
            maxLines = 1,
            softWrap = false,
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(1.dp)
                .drawWithCache {
                    val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
                    onDrawBehind {
                        drawLine(colors.outline, Offset(0f, center.y), Offset(size.width, center.y), 1.dp.toPx(), pathEffect = dash)
                    }
                },
        )
    }
}
