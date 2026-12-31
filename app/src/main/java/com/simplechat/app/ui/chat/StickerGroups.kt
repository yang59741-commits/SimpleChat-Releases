package com.simplechat.app.ui.chat

import com.simplechat.app.stickers.StickerGroupNameLimit
import com.simplechat.app.stickers.reservedStickerGroup
import com.simplechat.app.stickers.validStickerGroup
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.CrayonSegmentFill
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.common.segmentScribbleRadius
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.settings.ChoiceDialog
import com.simplechat.app.ui.settings.TextInputDialog
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.text.BreakIterator
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 贴纸面板顶部单一可横滑分组条的标签模型（纯 Kotlin，可单测）。 */
internal sealed interface StickerTab {
    data object Recent : StickerTab
    data object Daily : StickerTab
    data object Custom : StickerTab
    data class CustomGroup(val name: String) : StickerTab
}

private const val TAB_KEY_ADD_GROUP = "__add_group__"
private const val TAB_KEY_RECENT = "recent"
private const val TAB_KEY_DAILY = "daily"
private const val TAB_KEY_CUSTOM = "custom_all"
private const val TAB_KEY_GROUP_PREFIX = "group:"

private const val TabRevealDurationMs = 280
private val TabRevealEasing = Easing { t ->
    val inv = 1f - t
    1f - inv * inv
}
private val TabRevealAnimSpec = tween<Float>(durationMillis = TabRevealDurationMs, easing = TabRevealEasing)
private val TabEdgeFadeWidth = 16.dp

internal fun buildStickerTabs(customGroups: List<String>): List<StickerTab> = buildList(3 + customGroups.size) {
    add(StickerTab.Recent)
    add(StickerTab.Daily)
    add(StickerTab.Custom)
    val seen = HashSet<String>(customGroups.size * 2)
    for (raw in customGroups) {
        val name = raw.trim()
        if (validStickerGroup(name) && seen.add(name)) {
            add(StickerTab.CustomGroup(name))
        }
    }
}

/** 当前选中分组若被删除或不存在，优雅回退至「自制」或「角色贴纸」。 */
internal fun resolveStickerTab(selected: StickerTab, tabs: List<StickerTab>): StickerTab = when {
    selected in tabs -> selected
    selected is StickerTab.CustomGroup -> StickerTab.Custom.takeIf { it in tabs } ?: StickerTab.Daily
    else -> StickerTab.Daily
}

/** 自制是默认分组，移入自建分组的贴纸不在这里重复展示。 */
internal fun stickersForTab(tab: StickerTab, recent: List<String>): List<AlieSticker> = when (tab) {
    StickerTab.Recent -> recent.mapNotNull(AlieStickers.byId::get)
    StickerTab.Daily -> AlieStickers.catalogIndex.builtIn
    StickerTab.Custom -> AlieStickers.catalogIndex.stickersForGroup("")
    is StickerTab.CustomGroup -> AlieStickers.catalogIndex.stickersForGroup(tab.name)
}

/** 新建按钮在所有标签之后，标签与 LazyRow 的索引一致。 */
internal fun stickerTabListIndex(tab: StickerTab, tabs: List<StickerTab>): Int = tabs.indexOf(tab).coerceAtLeast(0)

/** 仅缩短标签上的显示文字。避免截断 emoji 或带组合音标的字符。 */
internal fun stickerGroupTabText(name: String): String {
    if (name.length <= 4) return name
    val iterator = BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(name) }
    val end = iterator.next(4)
    return if (end == BreakIterator.DONE) name else name.substring(0, end)
}

internal fun encodeStickerTab(tab: StickerTab): String = when (tab) {
    StickerTab.Recent -> TAB_KEY_RECENT
    StickerTab.Daily -> TAB_KEY_DAILY
    StickerTab.Custom -> TAB_KEY_CUSTOM
    is StickerTab.CustomGroup -> TAB_KEY_GROUP_PREFIX + tab.name
}

internal fun decodeStickerTab(raw: String): StickerTab = when {
    raw == TAB_KEY_RECENT -> StickerTab.Recent
    raw == TAB_KEY_DAILY -> StickerTab.Daily
    raw == TAB_KEY_CUSTOM || raw == "ungrouped" -> StickerTab.Custom
    raw.startsWith(TAB_KEY_GROUP_PREFIX) -> {
        val name = raw.removePrefix(TAB_KEY_GROUP_PREFIX)
        if (validStickerGroup(name)) StickerTab.CustomGroup(name) else StickerTab.Custom
    }
    else -> StickerTab.Daily
}

internal val StickerTabSaver: Saver<StickerTab, String> = Saver(
    save = { encodeStickerTab(it) },
    restore = ::decodeStickerTab,
)

@Composable
internal fun customGroupLabel(name: String): String = when {
    name.isEmpty() -> stringResource(R.string.sticker_group_custom)
    reservedStickerGroup(name) -> stringResource(R.string.sticker_group_named, name)
    else -> name
}

@Composable
private fun stickerTabLabel(tab: StickerTab): String = when (tab) {
    StickerTab.Recent -> stringResource(R.string.sticker_group_recent)
    StickerTab.Daily -> stringResource(R.string.sticker_group_daily)
    StickerTab.Custom -> stringResource(R.string.sticker_group_custom)
    is StickerTab.CustomGroup -> customGroupLabel(tab.name)
}

/** 渐隐仅作用于文字图层，保留下方的蜡笔选中底色和无障碍朗读的完整名称。 */
private fun Modifier.fadeGroupName(fullLabel: String): Modifier =
    clearAndSetSemantics { contentDescription = fullLabel }
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithCache {
            val rtl = layoutDirection == LayoutDirection.Rtl
            val width = size.width * 0.28f
            val mask = Brush.horizontalGradient(
                colors = listOf(Color.Black, Color.Transparent),
                startX = if (rtl) width else size.width - width,
                endX = if (rtl) 0f else size.width,
            )
            onDrawWithContent {
                drawContent()
                drawRect(mask, blendMode = BlendMode.DstIn)
            }
        }

/** 横滑浏览、点按切换、长按管理自建分组，末尾的圆圈加号用于新建。 */
@Composable
internal fun StickerGroupTabBar(
    tabs: List<StickerTab>,
    selected: StickerTab,
    onSelect: (StickerTab) -> Unit,
    onCreateGroup: () -> Unit,
    onManageGroup: (String) -> Unit,
    listState: LazyListState,
    modifier: Modifier = Modifier,
    height: Dp = 34.dp,
) {
    val colors = LocalChatColors.current
    val isDark = LocalIsDarkTheme.current
    val primary = MaterialTheme.colorScheme.primary
    val onSurface = MaterialTheme.colorScheme.onSurface
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val motionEnabled = rememberMotionEnabled()
    val currentMotionEnabled by rememberUpdatedState(motionEnabled)
    val scope = rememberCoroutineScope()

    val selectedIndex = tabs.indexOf(selected).coerceAtLeast(0)
    val reveal = remember { Animatable(1f) }
    var revealReverse by remember { mutableStateOf(false) }
    var previousIndex by remember { mutableIntStateOf(selectedIndex) }
    var settledIndex by remember { mutableIntStateOf(selectedIndex) }

    val scribbleRadius = segmentScribbleRadius(height)

    LaunchedEffect(selectedIndex) {
        if (selectedIndex == previousIndex) {
            settledIndex = selectedIndex
            reveal.snapTo(1f)
            return@LaunchedEffect
        }
        val back = (selectedIndex < previousIndex) != rtl
        previousIndex = selectedIndex
        revealReverse = back
        if (currentMotionEnabled) {
            reveal.snapTo(0f)
            settledIndex = selectedIndex
            reveal.animateTo(1f, TabRevealAnimSpec)
        } else {
            settledIndex = selectedIndex
            reveal.snapTo(1f)
        }
    }

    val canScrollBackward by remember(listState) { derivedStateOf { listState.canScrollBackward } }
    val canScrollForward by remember(listState) { derivedStateOf { listState.canScrollForward } }
    val fadeColor = colors.card

    Box(
        modifier = modifier.guideAnchor(GuideTarget.StickerGroups)
            .fillMaxWidth()
            .height(height)
            .preferHorizontalScroll { listState.canScrollBackward || listState.canScrollForward }
            .drawWithContent {
                drawContent()
                val fadePx = TabEdgeFadeWidth.toPx().coerceAtMost(size.width * 0.25f)
                if (fadePx <= 0f) return@drawWithContent
                val showLeftFade = if (rtl) canScrollForward else canScrollBackward
                val showRightFade = if (rtl) canScrollBackward else canScrollForward
                if (showLeftFade) {
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(fadeColor.copy(alpha = 0.92f), fadeColor.copy(alpha = 0f)),
                            startX = 0f,
                            endX = fadePx,
                        ),
                        topLeft = Offset.Zero,
                        size = Size(fadePx, size.height),
                    )
                }
                if (showRightFade) {
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(fadeColor.copy(alpha = 0f), fadeColor.copy(alpha = 0.92f)),
                            startX = size.width - fadePx,
                            endX = size.width,
                        ),
                        topLeft = Offset(size.width - fadePx, 0f),
                        size = Size(fadePx, size.height),
                    )
                }
            },
    ) {
        LazyRow(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .height(height)
                .selectableGroup(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            itemsIndexed(
                items = tabs,
                key = { _, tab -> encodeStickerTab(tab) },
                contentType = { _, _ -> "tab" },
            ) { tabIndex, tab ->
                val isSelected = tab == selected
                val label = stickerTabLabel(tab)
                val custom = tab as? StickerTab.CustomGroup
                val visibleLabel = remember(label, custom) {
                    if (custom == null) label else stickerGroupTabText(label)
                }
                Box(
                    modifier = Modifier
                        .height(height)
                        .widthIn(min = 66.dp, max = 148.dp)
                        .semantics { this.selected = isSelected }
                        .combinedClickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Tab,
                            onLongClickLabel = if (custom != null) stringResource(R.string.sticker_group_manage) else null,
                            onLongClick = if (custom != null) ({ onManageGroup(custom.name) }) else null,
                            onClick = {
                                onSelect(tab)
                                scope.launch {
                                    scrollTabIntoViewIfClipped(listState, tabIndex)
                                }
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isSelected) {
                        CrayonSegmentFill(
                            color = primary,
                            isDark = isDark,
                            cornerRadius = scribbleRadius,
                            segmentIndex = tabIndex,
                            progress = { if (!currentMotionEnabled || settledIndex == tabIndex) reveal.value else 0f },
                            reverse = { revealReverse },
                            modifier = Modifier
                                .matchParentSize()
                                .padding(horizontal = 4.dp, vertical = 5.dp),
                        )
                    }
                    Text(
                        text = visibleLabel,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = if (isSelected) onSurface else colors.processText,
                        maxLines = 1,
                        overflow = if (custom == null) TextOverflow.Ellipsis else TextOverflow.Clip,
                        modifier = Modifier.padding(horizontal = 14.dp).then(
                            if (visibleLabel != label) Modifier.fadeGroupName(label) else Modifier,
                        ),
                    )
                }
            }
            item(key = TAB_KEY_ADD_GROUP, contentType = "add_group") {
                IconCircleButton(
                    icon = AppIcons.PlusCircle,
                    contentDescription = stringResource(R.string.sticker_group_create),
                    onClick = onCreateGroup,
                    size = height,
                    iconSize = 25.dp,
                    tint = colors.sayText,
                )
            }
        }
    }
}

private suspend fun scrollTabIntoViewIfClipped(
    listState: LazyListState,
    itemIndex: Int,
) {
    val layoutInfo = listState.layoutInfo
    val item = layoutInfo.visibleItemsInfo.firstOrNull { it.index == itemIndex } ?: return
    val itemStart = item.offset
    val itemEnd = item.offset + item.size
    val delta = when {
        itemStart < layoutInfo.viewportStartOffset -> (itemStart - layoutInfo.viewportStartOffset).toFloat()
        itemEnd > layoutInfo.viewportEndOffset -> (itemEnd - layoutInfo.viewportEndOffset).toFloat()
        else -> 0f
    }
    if (delta != 0f) {
        listState.animateScrollBy(delta)
    }
}

@Composable
internal fun StickerGroupDialog(
    store: CustomStickerStore,
    sticker: CustomStickerRecord?,
    editingGroup: String? = null,
    onDismiss: () -> Unit,
    onDone: (String?) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val groups by store.groups.collectAsState()
    var enteringName by remember { mutableStateOf(sticker == null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    // null 表示删组，空字符串表示把单张贴纸移回「自制」。
    fun apply(group: String?) {
        if (saving) return
        val create = enteringName
        saving = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    when {
                        group == null -> store.deleteGroup(requireNotNull(editingGroup))
                        editingGroup != null -> store.renameGroup(editingGroup, group)
                        create -> store.createGroup(group, sticker?.id)
                        else -> store.moveToGroup(requireNotNull(sticker).id, group)
                    }
                }
                onDone(group)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Toast.makeText(context, R.string.sticker_group_failed, Toast.LENGTH_SHORT).show()
            } finally {
                saving = false
            }
        }
    }

    if (enteringName) {
        val nameHint = stringResource(R.string.sticker_group_name, StickerGroupNameLimit)
        val duplicate = stringResource(R.string.sticker_group_duplicate)
        TextInputDialog(
            title = stringResource(
                when {
                    editingGroup != null -> R.string.sticker_group_manage
                    sticker != null -> R.string.sticker_group_create_move
                    else -> R.string.sticker_group_create
                },
            ),
            initial = editingGroup.orEmpty(),
            placeholder = nameHint,
            confirmText = if (editingGroup != null) stringResource(R.string.action_rename) else null,
            saving = saving || confirmDelete,
            validate = { raw ->
                val name = raw.trim()
                when {
                    name == editingGroup -> null
                    !validStickerGroup(name) -> nameHint
                    reservedStickerGroup(name) || name in groups -> duplicate
                    else -> null
                }
            },
            onDismiss = { if (sticker == null) onDismiss() else enteringName = false },
            onConfirm = { if (it.trim() == editingGroup) onDismiss() else apply(it.trim()) },
            onDelete = if (editingGroup != null) ({ confirmDelete = true }) else null,
        )
        if (confirmDelete && editingGroup != null) {
            AppConfirmDialog(
                title = stringResource(R.string.sticker_group_delete_title, editingGroup),
                message = stringResource(R.string.sticker_group_delete_message, stringResource(R.string.sticker_group_custom)),
                confirmText = stringResource(R.string.action_delete),
                destructive = true,
                onDismiss = { if (!saving) confirmDelete = false },
                onConfirm = { apply(null) },
            )
        }
    } else {
        ChoiceDialog<String?>(
            title = stringResource(R.string.sticker_group_move),
            options = listOf(
                null to stringResource(R.string.sticker_group_create_move),
                "" to stringResource(R.string.sticker_group_custom),
            ) + groups.map { it to customGroupLabel(it) },
            selected = sticker?.group,
            onDismiss = { if (!saving) onDismiss() },
            onSelect = { target ->
                if (!saving) when (target) {
                    null -> enteringName = true
                    sticker?.group -> onDismiss()
                    else -> apply(target)
                }
            },
        )
    }
}
