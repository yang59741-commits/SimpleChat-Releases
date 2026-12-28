package com.simplechat.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.R
import com.simplechat.app.data.HistorySearchPhase
import com.simplechat.app.db.ConversationEntity
import com.simplechat.app.ui.chat.ChatViewModel
import com.simplechat.app.ui.chat.ConversationActivity
import com.simplechat.app.ui.common.MotionDurationMs
import com.simplechat.app.ui.common.MotionEasing
import com.simplechat.app.ui.history.ConversationSearchPage
import com.simplechat.app.ui.history.HistoryDrawerContent
import com.simplechat.app.ui.history.HistoryScope
import com.simplechat.app.ui.history.HistoryUndoBar
import com.simplechat.app.ui.history.HistoryViewModel
import com.simplechat.app.ui.theme.LocalChatColors
import kotlin.math.roundToInt

/** 抽屉平时的宽度。 */
internal const val DrawerWidthFraction = 0.82f

/** 抽屉圆角。撑满时必须收成 0，否则全屏面板会在四角露出底下的内容。 */
private val DrawerCorner = 26.dp

/** 抽屉静置态圆角形状，避免绘制阶段重复分配。 */
private val DrawerRestingShape = RoundedCornerShape(topEnd = DrawerCorner, bottomEnd = DrawerCorner)

/**
 * 侧拉抽屉与全屏搜索页的宿主：
 * - 将 `searchMode` 展开/收起宽度与圆角动画隔离在本节点，零重组传播至 [RootNavigation]；
 * - 外层按进度平滑揭开宽度，内部抽屉列表与搜索页始终保持固定目标宽度，消除 300ms 展开期的双页重排与位图风暴；
 * - 抽屉不可见时冻结 `conversations`/`imageChatCovers` 订阅，聊天期间后台零重组。
 */
@Composable
internal fun DrawerSheetHost(
    drawerState: DrawerState,
    searchMode: Boolean,
    historyViewModel: HistoryViewModel,
    chatViewModel: ChatViewModel,
    onSearchModeChange: (Boolean) -> Unit,
    onOpenConversation: (conversation: ConversationEntity, messageId: String?) -> Unit,
    onOpenSettings: () -> Unit,
    onCloseDrawer: () -> Unit,
    onRename: (ConversationEntity) -> Unit,
    onDelete: (ConversationEntity) -> Unit,
    onBatchDelete: () -> Unit,
) {
    val colors = LocalChatColors.current
    val shadowColor = colors.hardShadow
    val shadowPath = remember { Path() }
    val fullWidthRef = remember { intArrayOf(0) }
    var sheetWidthPx by remember { mutableIntStateOf(0) }

    // ModalNavigationDrawer keeps the closed sheet composed. Freeze offscreen data & animations while closed.
    val sheetVisible by remember(drawerState) {
        derivedStateOf {
            drawerState.isOpen ||
                drawerState.targetValue != DrawerValue.Closed ||
                (sheetWidthPx > 0 && drawerState.currentOffset > -sheetWidthPx)
        }
    }

    val lastKnownConversations = remember { arrayOf(historyViewModel.conversations.value) }
    val lastKnownCovers = remember { arrayOf(historyViewModel.imageChatCovers.value) }
    val conversations = if (sheetVisible) {
        historyViewModel.conversations.collectAsStateWithLifecycle().value.also {
            lastKnownConversations[0] = it
        }
    } else {
        lastKnownConversations[0]
    }
    val imageChatCovers = if (sheetVisible) {
        historyViewModel.imageChatCovers.collectAsStateWithLifecycle().value.also {
            lastKnownCovers[0] = it
        }
    } else {
        lastKnownCovers[0]
    }

    val currentId = chatViewModel.currentConversationId
    val currentImageChat = remember(currentId, conversations) {
        conversations.firstOrNull { it.id == currentId }?.imageChat == true
    }
    var imageChats by rememberSaveable(currentId, currentImageChat) { mutableStateOf(currentImageChat) }
    val hiddenIds = historyViewModel.pendingDeleteIds + historyViewModel.committingDeleteIds
    val drawerConversations = remember(conversations, imageChats, hiddenIds) {
        conversations.filter { (it.imageChat == true) == imageChats && it.id !in hiddenIds }
    }
    var today by remember { mutableStateOf(java.time.LocalDate.now()) }
    LaunchedEffect(sheetVisible) {
        while (sheetVisible) {
            val now = java.time.ZonedDateTime.now()
            today = now.toLocalDate()
            val midnight = today.plusDays(1).atStartOfDay(now.zone)
            kotlinx.coroutines.delay(java.time.Duration.between(now, midnight).toMillis().coerceAtLeast(1))
        }
    }
    var searchScope by rememberSaveable { mutableStateOf(HistoryScope.ALL) }
    val searchHint = stringResource(if (imageChats) R.string.search_image_chats else R.string.search_general_chats)
    val selectedIds by remember(historyViewModel) {
        derivedStateOf {
            if (historyViewModel.selectionMode) historyViewModel.selectedIds.toList() else emptyList()
        }
    }

    val progress = animateFloatAsState(
        targetValue = if (searchMode) 1f else 0f,
        animationSpec = tween(MotionDurationMs, easing = MotionEasing),
        label = "drawerSearchProgress",
    )
    val searchVisible by remember { derivedStateOf { progress.value > 0.001f } }
    val listVisible by remember { derivedStateOf { progress.value < 0.999f } }
    val composeSearch = searchMode || searchVisible
    val composeList = !searchMode || listVisible

    ModalDrawerSheet(
        modifier = Modifier
            .layout { measurable, constraints ->
                val fullW = constraints.maxWidth
                if (fullW > 0) fullWidthRef[0] = fullW
                val frac = DrawerWidthFraction + (1f - DrawerWidthFraction) * progress.value
                val targetW = (fullW * frac).roundToInt().coerceIn(0, fullW)
                val placeable = measurable.measure(
                    constraints.copy(minWidth = targetW, maxWidth = targetW),
                )
                layout(placeable.width, placeable.height) {
                    placeable.placeRelative(0, 0)
                }
            }
            .fillMaxHeight()
            .onSizeChanged { if (sheetWidthPx != it.width) sheetWidthPx = it.width }
            // 抽屉自己也要"浮起来"，否则右边缘是一道生硬的白灰交界
            // demo `.drawer` 的 `box-shadow: 6px 0 0`：往右错开一截的硬投影，不模糊；在绘制期判断显隐避免切换修饰符链
            .drawBehind {
                if (!sheetVisible) return@drawBehind
                val p = progress.value
                if (p >= 0.999f) return@drawBehind
                val r = DrawerCorner.toPx() * (1f - p)
                val dx = 6.dp.toPx()
                shadowPath.rewind()
                shadowPath.addRoundRect(
                    RoundRect(
                        left = dx,
                        top = 0f,
                        right = size.width + dx,
                        bottom = size.height,
                        topRightCornerRadius = CornerRadius(r, r),
                        bottomRightCornerRadius = CornerRadius(r, r),
                    ),
                )
                drawPath(shadowPath, shadowColor)
            },
        drawerShape = RectangleShape,
        drawerContainerColor = Color.Transparent,
        /*
         * 系统栏内边距**由抽屉内容自己处理**（`HistoryDrawerContent` 里
         * 有 `statusBarsPadding` / `navigationBarsPadding`）。
         * 两边都加会得到双倍高度，顶部那一截还会是容器的底色 —— 实测就是
         * 抽屉顶上多出一条淡紫色带。
         */
        windowInsets = WindowInsets(0, 0, 0, 0),
    ) {
        /*
         * 外层宽度裁切揭开 + 内部双页各自保持固定目标宽度交叉淡入：
         * 抽屉列表固定按 `DrawerWidthFraction` 排版，搜索页固定按满宽排版，
         * 300ms 展开期间零宽度抖动、零重复光栅化蜡笔边框。
         */
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = progress.value
                    if (p >= 0.999f) {
                        clip = false
                        shape = RectangleShape
                    } else {
                        clip = true
                        shape = if (p <= 0.001f) {
                            DrawerRestingShape
                        } else {
                            val corner = DrawerCorner * (1f - p)
                            RoundedCornerShape(topEnd = corner, bottomEnd = corner)
                        }
                    }
                }
                .background(colors.pageBackground),
        ) {
            if (composeList) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .layout { measurable, constraints ->
                            val fixedW = (fullWidthRef[0] * DrawerWidthFraction)
                                .roundToInt()
                                .takeIf { it > 0 } ?: constraints.maxWidth
                            val placeable = measurable.measure(
                                constraints.copy(minWidth = fixedW, maxWidth = fixedW),
                            )
                            layout(constraints.maxWidth, placeable.height) {
                                placeable.placeRelative(0, 0)
                            }
                        }
                        .graphicsLayer { alpha = 1f - progress.value },
                ) {
                    HistoryDrawerContent(
                        conversations = drawerConversations,
                        today = today,
                        onSelectVisible = { historyViewModel.selectVisible(drawerConversations.map { it.id }) },
                        imageChatCovers = imageChatCovers,
                        statusFor = { id ->
                            if (sheetVisible) chatViewModel.conversationActivity(id) else ConversationActivity.IDLE
                        },
                        imageChats = imageChats,
                        onImageChatsChange = {
                            historyViewModel.exitSelection()
                            imageChats = it
                        },
                        searchHint = searchHint,
                        currentConversationId = currentId,
                        selectionMode = historyViewModel.selectionMode,
                        selectedIds = selectedIds,
                        onSearchClick = { onSearchModeChange(true) },
                        onClick = { conversation -> onOpenConversation(conversation, null) },
                        onEnterSelection = { historyViewModel.enterSelection(it.id) },
                        onToggleSelection = { historyViewModel.toggleSelection(it) },
                        onRename = onRename,
                        onTogglePin = { historyViewModel.togglePin(it) },
                        onDelete = onDelete,
                        onExitSelection = { historyViewModel.exitSelection() },
                        onPinSelected = { pinned -> historyViewModel.pinSelected(pinned) },
                        onDeleteSelected = onBatchDelete,
                        onOpenSettings = onOpenSettings,
                        onClose = onCloseDrawer,
                    )
                }
            }
            if (composeSearch) {
                val result by historyViewModel.searchResult.collectAsStateWithLifecycle()
                val currentQuery = historyViewModel.query.trim()
                val matchingQuery = result.query == currentQuery
                val drawerSearchHits = remember(result.hits, matchingQuery, conversations, hiddenIds) {
                    val visible = conversations.mapTo(hashSetOf()) { it.id } - hiddenIds
                    if (matchingQuery) result.hits.filter { it.conversation.id in visible } else emptyList()
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .layout { measurable, constraints ->
                            val fixedW = fullWidthRef[0].takeIf { it > 0 } ?: constraints.maxWidth
                            val placeable = measurable.measure(
                                constraints.copy(minWidth = fixedW, maxWidth = fixedW),
                            )
                            layout(constraints.maxWidth, placeable.height) {
                                placeable.placeRelative(0, 0)
                            }
                        }
                        .graphicsLayer { alpha = progress.value },
                ) {
                    ConversationSearchPage(
                        hits = drawerSearchHits,
                        today = today,
                        scope = searchScope,
                        onScopeChange = { searchScope = it },
                        phase = if (matchingQuery) result.phase else HistorySearchPhase.LEXICAL,
                        semanticIds = result.semanticIds,
                        covers = imageChatCovers,
                        searchHint = stringResource(when (searchScope) {
                            HistoryScope.ALL -> R.string.history_search_hint
                            HistoryScope.CHATS -> R.string.search_general_chats
                            HistoryScope.IMAGES -> R.string.search_image_chats
                        }),
                        currentConversationId = currentId,
                        query = historyViewModel.query,
                        onQueryChange = { historyViewModel.updateQuery(it) },
                        onBack = {
                            onSearchModeChange(false)
                        },
                        onClick = { hit ->
                            onOpenConversation(hit.conversation, hit.messageId)
                        },
                        onRename = onRename,
                        onTogglePin = { historyViewModel.togglePin(it) },
                        onDelete = onDelete,
                    )
                }
            }
            if (historyViewModel.pendingDeleteIds.isNotEmpty() || historyViewModel.deletionFailed) {
                HistoryUndoBar(
                    count = historyViewModel.pendingDeleteIds.size,
                    failed = historyViewModel.deletionFailed,
                    onUndo = historyViewModel::undoDelete,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }
}
