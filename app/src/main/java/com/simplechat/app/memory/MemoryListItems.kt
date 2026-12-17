package com.simplechat.app.memory

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.JournalPin
import com.simplechat.app.ui.common.MemoryEmptyAlie
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.jitterContours
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.common.toJitteredPath
import com.simplechat.app.ui.settings.RowDivider
import com.simplechat.app.ui.settings.SettingsCard
import com.simplechat.app.ui.settings.SettingsFootnote
import com.simplechat.app.ui.settings.SettingsSectionLabel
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
import kotlin.math.min

internal const val ACTIVE_FADE_THRESHOLD = 30

private val MemoryCardTopShape = SketchShape(18.dp to 22.dp, 22.dp to 16.dp, 0.dp to 0.dp, 0.dp to 0.dp)
private val MemoryCardBottomShape = SketchShape(0.dp to 0.dp, 0.dp to 0.dp, 16.dp to 24.dp, 24.dp to 18.dp)

internal fun LazyListScope.memoryListItems(
    totalCount: Int,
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
                SettingsSectionLabel(stringResource(R.string.memory_active_count, totalCount, MemoryRules.MAX_ENTRIES))
            }
            Row(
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
                if (totalCount >= 2) {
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
    val configuration = LocalConfiguration.current
    val motion = rememberMotionEnabled()
    val maxActiveCardHeight = (configuration.screenHeightDp * 0.56f).dp.coerceIn(420.dp, 560.dp)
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

/**
 * 将原本整张 `SettingsCard` 按条目切片渲染进 `LazyColumn`：
 * 顶项画上圆角与上边、中间项画左右边与右侧硬影、末项画下圆角与下影，视觉等价且支持按需虚拟化。
 */
@Composable
private fun MemoryGroupedCardItem(
    isFirst: Boolean,
    isLast: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalChatColors.current
    val sliceShape: Shape = when {
        isFirst -> MemoryCardTopShape
        isLast -> MemoryCardBottomShape
        else -> RectangleShape
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .memoryCardSliceChrome(
                isFirst = isFirst,
                isLast = isLast,
                sliceShape = sliceShape,
                shadowColor = colors.hardShadow,
                borderColor = colors.crayonLine.copy(alpha = 0.50f),
            )
            .clip(sliceShape)
            .background(colors.card),
        content = content,
    )
}

private fun Modifier.memoryCardSliceChrome(
    isFirst: Boolean,
    isLast: Boolean,
    sliceShape: Shape,
    shadowColor: Color,
    borderColor: Color,
): Modifier = drawWithCache {
    val dx = 3.dp.toPx()
    val dy = 4.dp.toPx()
    val strokeWidth = 1.35.dp.toPx()
    val inset = strokeWidth / 2f + 0.5.dp.toPx()
    val left = inset
    val right = (size.width - inset).coerceAtLeast(inset)
    val ltr = layoutDirection == LayoutDirection.Ltr
    val shadowOutline = if (isFirst || isLast) sliceShape.createOutline(size, layoutDirection, this) else null

    val borderSource = Path().apply {
        if (right > left && size.height > 0f) {
            when {
                isFirst -> {
                    val availW = (right - left) / 2f
                    val availH = (size.height - inset).coerceAtLeast(0f)
                    val tlx = min((if (ltr) 18.dp else 22.dp).toPx(), availW)
                    val tly = min((if (ltr) 22.dp else 16.dp).toPx(), availH)
                    val trx = min((if (ltr) 22.dp else 18.dp).toPx(), availW)
                    val tryR = min((if (ltr) 16.dp else 22.dp).toPx(), availH)
                    moveTo(left, size.height)
                    lineTo(left, inset + tly)
                    if (tlx > 0f && tly > 0f) {
                        arcTo(Rect(left, inset, left + 2f * tlx, inset + 2f * tly), 180f, 90f, false)
                    } else {
                        lineTo(left, inset)
                    }
                    lineTo(right - trx, inset)
                    if (trx > 0f && tryR > 0f) {
                        arcTo(Rect(right - 2f * trx, inset, right, inset + 2f * tryR), 270f, 90f, false)
                    } else {
                        lineTo(right, inset)
                    }
                    lineTo(right, size.height)
                }
                isLast -> {
                    val bottom = (size.height - inset).coerceAtLeast(0f)
                    val availW = (right - left) / 2f
                    val blx = min((if (ltr) 24.dp else 16.dp).toPx(), availW)
                    val bly = min((if (ltr) 18.dp else 24.dp).toPx(), bottom)
                    val brx = min((if (ltr) 16.dp else 24.dp).toPx(), availW)
                    val bry = min((if (ltr) 24.dp else 18.dp).toPx(), bottom)
                    moveTo(left, 0f)
                    lineTo(left, bottom - bly)
                    if (blx > 0f && bly > 0f) {
                        arcTo(Rect(left, bottom - 2f * bly, left + 2f * blx, bottom), 180f, -90f, false)
                    } else {
                        lineTo(left, bottom)
                    }
                    lineTo(right - brx, bottom)
                    if (brx > 0f && bry > 0f) {
                        arcTo(Rect(right - 2f * brx, bottom - 2f * bry, right, bottom), 90f, -90f, false)
                    } else {
                        lineTo(right, bottom)
                    }
                    lineTo(right, 0f)
                }
                else -> {
                    moveTo(left, 0f)
                    lineTo(left, size.height)
                    moveTo(right, 0f)
                    lineTo(right, size.height)
                }
            }
        }
    }
    val jitteredBorder = jitterContours(
        source = borderSource,
        step = 3.dp.toPx(),
        amplitude = 1.1.dp.toPx(),
        frequency = 1f / 22.dp.toPx(),
        seed = 7,
        pinEnds = true,
    ).toJitteredPath()
    val borderStroke = Stroke(width = strokeWidth, cap = StrokeCap.Butt, join = StrokeJoin.Round)

    onDrawWithContent {
        when {
            isFirst -> {
                if (shadowOutline != null) {
                    clipRect(left = 0f, top = 0f, right = size.width + dx, bottom = size.height) {
                        translate(dx, dy) { drawOutline(shadowOutline, shadowColor) }
                    }
                }
            }
            isLast -> {
                drawRect(shadowColor, topLeft = Offset(size.width, 0f), size = Size(dx, dy))
                if (shadowOutline != null) {
                    translate(dx, dy) { drawOutline(shadowOutline, shadowColor) }
                }
            }
            else -> {
                drawRect(shadowColor, topLeft = Offset(size.width, 0f), size = Size(dx, size.height))
            }
        }
        drawContent()
        drawPath(jitteredBorder, color = borderColor, style = borderStroke)
    }
}

@Composable
internal fun categoryLabel(category: String): String = when (category) {
    "preference" -> stringResource(R.string.memory_category_preference)
    "profile" -> stringResource(R.string.memory_category_profile)
    "goal" -> stringResource(R.string.memory_category_goal)
    "agreement" -> stringResource(R.string.memory_category_agreement)
    else -> ""
}

@Composable
private fun originLabel(origin: String): String = when (origin) {
    MemoryOrigin.MODEL_CHAT -> stringResource(R.string.memory_origin_model_chat)
    MemoryOrigin.MODEL_SUGGEST -> stringResource(R.string.memory_origin_model_suggest)
    MemoryOrigin.VOICE -> stringResource(R.string.memory_origin_voice)
    MemoryOrigin.MANUAL -> stringResource(R.string.memory_origin_manual)
    else -> ""
}

/** 一条记忆：话题/分类标签 + 正文（最多三行）+ 更新时间/来源跳转；整行点开编辑，右侧置顶与删除。 */
@Composable
private fun MemoryRow(
    entry: MemoryEntry,
    highlighted: Boolean = false,
    staleDays: Int? = null,
    enabled: Boolean,
    onEdit: () -> Unit,
    onTogglePin: () -> Unit,
    onOpenSource: () -> Unit,
    onDelete: () -> Unit,
    onArchiveStaleGoal: () -> Unit = {},
    onKeepStaleGoal: () -> Unit = {},
    onArchiveToWarehouse: (() -> Unit)? = null,
    onLongPress: () -> Unit = {},
    semantic: Boolean = false,
) {
    val colors = LocalChatColors.current
    var expanded by rememberSaveable(entry.id) { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    val updated = remember(entry.updatedAt) {
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(entry.updatedAt))
    }
    val catLabel = categoryLabel(entry.category)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (highlighted) Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.13f))
                else Modifier,
            )
            .combinedClickable(onClick = { expanded = !expanded }, onLongClick = if (enabled) onLongPress else null)
            .padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (entry.topic.isNotBlank() || catLabel.isNotBlank() || entry.pinned) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (entry.pinned) JournalPin(Modifier.size(17.dp))
                    if (catLabel.isNotBlank()) MemoryMark(entry.category)
                    if (entry.topic.isNotBlank()) {
                        Text(
                            text = entry.topic,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    if (catLabel.isNotBlank()) {
                        Text(
                            text = catLabel,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), ChipShape)
                                .padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                    }
                }
            }
            Text(
                text = entry.content,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = if (expanded || highlighted) Int.MAX_VALUE else 3,
                overflow = TextOverflow.Ellipsis,
            )
            if (semantic) Text(stringResource(R.string.memory_semantic_match), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.memory_updated_at, updated),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                )
                val originText = originLabel(entry.origin)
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
                entry.remindAt?.let { targetMs ->
                    val pending = MemoryReminderTime.isPendingReminder(entry)
                    val label = MemoryReminderTime.formatLabel(targetMs)
                    Text(
                        text = if (pending) {
                            stringResource(R.string.memory_remind_badge, label)
                        } else {
                            stringResource(R.string.memory_reminded_badge, label)
                        },
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                        color = if (pending) MaterialTheme.colorScheme.primary else colors.processText,
                        modifier = Modifier
                            .background(
                                if (pending) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else colors.fieldBackground,
                                ChipShape,
                            )
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                if (staleDays != null) {
                    Text(
                        text = stringResource(R.string.memory_stale_badge, staleDays),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        color = colors.warningText,
                        modifier = Modifier
                            .background(colors.warning.copy(alpha = 0.16f), ChipShape)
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
            if (staleDays != null) {
                FlowRow(
                    modifier = Modifier.padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = stringResource(R.string.memory_stale_action_archive),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = colors.warningText,
                        modifier = Modifier
                            .crayonPressable(
                                shape = ChipShape,
                                background = colors.warning.copy(alpha = 0.14f),
                                onClick = onArchiveStaleGoal,
                                enabled = enabled,
                                shadow = false,
                                borderWidth = 1.dp,
                                borderColor = colors.warning.copy(alpha = 0.55f),
                                seed = 73,
                            )
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                        maxLines = 1,
                        softWrap = false,
                    )
                    Text(
                        text = stringResource(R.string.memory_stale_action_keep),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .crayonPressable(
                                shape = ChipShape,
                                background = colors.fieldBackground,
                                onClick = onKeepStaleGoal,
                                enabled = enabled,
                                shadow = false,
                                borderWidth = 1.dp,
                                borderColor = colors.crayonLine.copy(alpha = 0.45f),
                                seed = 75,
                            )
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
        if (enabled) Box {
            IconCircleButton(AppIcons.More, stringResource(R.string.memory_actions), { menuOpen = true })
            AppMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                AppMenuItem(label = stringResource(R.string.memory_edit_suggestion), icon = AppIcons.Edit) { menuOpen = false; onEdit() }
                AppMenuItem(
                    label = stringResource(if (entry.pinned) R.string.memory_unpin_action else R.string.memory_pin_action),
                    icon = if (entry.pinned) AppIcons.PinOff else AppIcons.Pin,
                ) { menuOpen = false; onTogglePin() }
                if (onArchiveToWarehouse != null) {
                    AppMenuItem(
                        label = stringResource(R.string.memory_move_to_warehouse),
                        icon = AppIcons.Database,
                    ) { menuOpen = false; onArchiveToWarehouse() }
                }
                AppMenuItem(label = stringResource(R.string.memory_delete_action), icon = AppIcons.Trash, destructive = true) { menuOpen = false; onDelete() }
            }
        }
    }
}

internal fun LazyListScope.warehouseListItems(
    totalWarehouseCount: Int,
    entries: List<WarehouseEntry>,
    clusters: List<CompressedCluster>,
    hasWarehouseItems: Boolean,
    showSubFilters: Boolean,
    subFilter: String,
    onSelectSubFilter: (String) -> Unit,
    highlightedMemoryId: String? = null,
    expandedClusterId: String? = null,
    readError: Boolean = false,
    onRetryRead: () -> Unit = {},
    enabled: Boolean,
    warehouseWritable: Boolean,
    showCompressAction: Boolean,
    canCompress: Boolean,
    compressing: Boolean,
    showUndoCompression: Boolean,
    onUndoCompression: () -> Unit,
    onCompress: () -> Unit,
    onPromote: (String) -> Unit,
    onEditEntry: (WarehouseEntry) -> Unit,
    onDeleteEntry: (WarehouseEntry) -> Unit,
    onOpenSource: (conversationId: String, messageId: String?) -> Unit,
    onUnwrapCluster: (CompressedCluster) -> Unit,
    onEditCluster: (CompressedCluster) -> Unit,
    onDeleteCluster: (CompressedCluster) -> Unit,
    onDeleteSnapshot: (CompressedCluster, MemoryEntry) -> Unit,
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
                SettingsSectionLabel(stringResource(R.string.memory_warehouse_section_header, totalWarehouseCount))
            }
            if (showUndoCompression || showCompressAction) {
                Row(
                    modifier = Modifier.padding(top = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (showUndoCompression) {
                        val canUndo = enabled && warehouseWritable
                        Row(
                            modifier = Modifier
                                .crayonPressable(
                                    shape = ChipShape,
                                    background = colors.card,
                                    onClick = onUndoCompression,
                                    enabled = canUndo,
                                    shadow = false,
                                    borderWidth = 1.1.dp,
                                    borderColor = primary.copy(alpha = 0.45f),
                                    seed = 63,
                                )
                                .padding(horizontal = 9.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = AppIcons.Undo,
                                contentDescription = null,
                                tint = if (canUndo) primary else colors.placeholder,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = stringResource(R.string.memory_warehouse_compress_undo_short),
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                color = if (canUndo) primary else colors.placeholder,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    if (showCompressAction) {
                        Row(
                            modifier = Modifier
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
                                    imageVector = AppIcons.Sparkles,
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
            }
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
            val containsHighlight = highlightedMemoryId != null && cluster.rawSnapshots.any { it.id == highlightedMemoryId }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = if (index > 0) 10.dp else 0.dp),
            ) {
                CompressedClusterCard(
                    cluster = cluster,
                    highlightedMemoryId = highlightedMemoryId,
                    forceExpanded = expandedClusterId == cluster.id || containsHighlight,
                    enabled = enabled && warehouseWritable,
                    onPromoteSnapshot = onPromote,
                    onDeleteSnapshot = { raw -> onDeleteSnapshot(cluster, raw) },
                    onUnwrap = { onUnwrapCluster(cluster) },
                    onEdit = { onEditCluster(cluster) },
                    onDelete = { onDeleteCluster(cluster) },
                    onOpenSource = onOpenSource,
                )
            }
        }
    }
}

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
private fun WarehouseEntryRow(
    item: WarehouseEntry,
    highlighted: Boolean,
    enabled: Boolean,
    warehouseWritable: Boolean,
    onPromote: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onOpenSource: () -> Unit,
) {
    val entry = item.entry
    val colors = LocalChatColors.current
    var expanded by rememberSaveable("wh_${entry.id}") { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    val archivedText = remember(item.archivedAt) {
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(item.archivedAt))
    }
    val catLabel = categoryLabel(entry.category)
    val canAct = enabled && warehouseWritable

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (highlighted) Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.13f))
                else Modifier,
            )
            .clickable { expanded = !expanded }
            .padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (entry.topic.isNotBlank() || catLabel.isNotBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (catLabel.isNotBlank()) MemoryMark(entry.category)
                    if (entry.topic.isNotBlank()) {
                        Text(
                            text = entry.topic,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    if (catLabel.isNotBlank()) {
                        Text(
                            text = catLabel,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), ChipShape)
                                .padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                    }
                }
            }
            Text(
                text = entry.content,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = if (expanded || highlighted) Int.MAX_VALUE else 3,
                overflow = TextOverflow.Ellipsis,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                WarehouseReasonBadge(item.reason)
                Text(
                    text = stringResource(R.string.memory_warehouse_archived_at, archivedText),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                )
                val originText = originLabel(entry.origin)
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
            if (warehouseWritable) {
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
                IconCircleButton(AppIcons.More, stringResource(R.string.memory_actions), { menuOpen = true })
                AppMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    AppMenuItem(
                        label = stringResource(R.string.memory_warehouse_promote),
                        icon = AppIcons.ArrowUp,
                    ) { menuOpen = false; onPromote() }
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
private fun CompressedClusterCard(
    cluster: CompressedCluster,
    highlightedMemoryId: String?,
    forceExpanded: Boolean,
    enabled: Boolean,
    onPromoteSnapshot: (String) -> Unit,
    onDeleteSnapshot: (MemoryEntry) -> Unit,
    onUnwrap: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onOpenSource: (conversationId: String, messageId: String?) -> Unit,
) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val grape = if (dark) CrayonGrapeDark else CrayonGrapeLight
    val motion = rememberMotionEnabled()
    var expanded by rememberSaveable("cluster_${cluster.id}") { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    LaunchedEffect(forceExpanded) {
        if (forceExpanded) expanded = true
    }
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
                    .clickable { expanded = !expanded }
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
                        if (catLabel.isNotBlank()) MemoryMark(cluster.category)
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
                    if (cluster.keywords.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            cluster.keywords.forEach { kw ->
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
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.memory_cluster_snapshot_count, cluster.rawSnapshots.size),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Medium),
                            color = grape,
                            modifier = Modifier
                                .background(grape.copy(alpha = 0.14f), ChipShape)
                                .padding(horizontal = 7.dp, vertical = 1.5.dp),
                            maxLines = 1,
                            softWrap = false,
                        )
                        Text(
                            text = stringResource(R.string.memory_cluster_compressed_at, compressedText),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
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
                                label = stringResource(R.string.memory_cluster_unwrap),
                                icon = AppIcons.Undo,
                            ) { menuOpen = false; onUnwrap() }
                            AppMenuItem(
                                label = stringResource(R.string.memory_cluster_delete),
                                icon = AppIcons.Trash,
                                destructive = true,
                            ) { menuOpen = false; onDelete() }
                        }
                    }
                }
            }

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
                    color = grape,
                )
                Icon(
                    imageVector = if (expanded) AppIcons.ChevronUp else AppIcons.ChevronDown,
                    contentDescription = null,
                    tint = grape,
                    modifier = Modifier.size(16.dp),
                )
            }

            if (expanded && cluster.rawSnapshots.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.fieldBackground.copy(alpha = 0.55f)),
                ) {
                    cluster.rawSnapshots.forEachIndexed { idx, raw ->
                        if (idx > 0) RowDivider(inset = 14.dp)
                        ClusterRawSnapshotRow(
                            raw = raw,
                            reason = cluster.snapshotReasons[raw.id],
                            highlighted = raw.id == highlightedMemoryId,
                            enabled = enabled,
                            onRestore = { onPromoteSnapshot(raw.id) },
                            onDelete = { onDeleteSnapshot(raw) },
                            onOpenSource = {
                                if (raw.sourceConversationId.isNotBlank()) {
                                    onOpenSource(raw.sourceConversationId, raw.sourceMessageId.takeIf { it.isNotBlank() })
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ClusterRawSnapshotRow(
    raw: MemoryEntry,
    reason: String?,
    highlighted: Boolean,
    enabled: Boolean,
    onRestore: () -> Unit,
    onDelete: () -> Unit,
    onOpenSource: () -> Unit,
) {
    val colors = LocalChatColors.current
    val updatedText = remember(raw.updatedAt) {
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(raw.updatedAt))
    }
    val rawCat = categoryLabel(raw.category)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (highlighted) Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.13f))
                else Modifier,
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (raw.topic.isNotBlank() || rawCat.isNotBlank() || !reason.isNullOrBlank()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                if (raw.topic.isNotBlank()) {
                    Text(
                        text = raw.topic,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (rawCat.isNotBlank()) {
                    Text(
                        text = rawCat,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), ChipShape)
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
                if (!reason.isNullOrBlank()) {
                    WarehouseReasonBadge(reason)
                }
            }
        }
        Text(
            text = raw.content,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = stringResource(R.string.memory_updated_at, updatedText),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
            )
            if (raw.sourceConversationId.isNotBlank()) {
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
        FlowRow(
            modifier = Modifier.padding(top = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier
                    .crayonPressable(
                        shape = ChipShape,
                        background = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                        onClick = onRestore,
                        enabled = enabled,
                        shadow = false,
                        borderWidth = 1.dp,
                        borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                        seed = 83,
                    )
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = AppIcons.ArrowUp,
                    contentDescription = null,
                    tint = if (enabled) MaterialTheme.colorScheme.primary else colors.placeholder,
                    modifier = Modifier.size(12.dp),
                )
                Text(
                    text = stringResource(R.string.memory_cluster_restore_one),
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                    color = if (enabled) MaterialTheme.colorScheme.primary else colors.placeholder,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            Row(
                modifier = Modifier
                    .crayonPressable(
                        shape = ChipShape,
                        background = colors.danger.copy(alpha = 0.10f),
                        onClick = onDelete,
                        enabled = enabled,
                        shadow = false,
                        borderWidth = 1.dp,
                        borderColor = colors.danger.copy(alpha = 0.40f),
                        seed = 87,
                    )
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = AppIcons.Trash,
                    contentDescription = null,
                    tint = if (enabled) colors.dangerText else colors.placeholder,
                    modifier = Modifier.size(12.dp),
                )
                Text(
                    text = stringResource(R.string.memory_cluster_delete_one),
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                    color = if (enabled) colors.dangerText else colors.placeholder,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}
