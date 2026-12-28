package com.simplechat.app.ui.history

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.db.ConversationEntity
import com.simplechat.app.ui.chat.ConversationActivity
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.DashedDivider
import com.simplechat.app.ui.common.FieldThickness
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.SegmentedSwitch
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.assignConversationAvatarIndices
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.pickConversationAvatar
import com.simplechat.app.ui.common.rememberAssistantProfile
import com.simplechat.app.ui.common.rememberConversationAvatars
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.TabularNumbers
import java.time.LocalDate
import java.time.ZoneId

/**
 * 抽屉内**所有全宽元素**共用的左右内边距（demo `.drawer` 的 `padding: 0 16px`）。
 *
 * 搜索框、按钮、分组标题、会话行高亮都从它取值，左右才对得齐。
 */
internal val DrawerInset = Space.Screen

/** demo `.search` 的手绘圆角：四个角各差一两 dp。 */
private val SearchShape = SketchShape(16.dp to 16.dp, 18.dp to 18.dp, 15.dp to 15.dp, 19.dp to 19.dp)

/** demo `.conv` 的选中块：14dp 圆角。 */
internal val ConvShape = RoundedCornerShape(14.dp)

/** 普通聊天 / 生图聊天分段开关的稳定选项列表，避免每次重组重新分配。 */
private val DrawerTabOptions = listOf(false, true)

/**
 * 侧拉会话列表（demo `.drawer`）。
 *
 * ```
 * 历史对话                    ✕
 * [ 🔍 搜索对话 ]              ← 点击进入全屏搜索页
 * [ 普通聊天 | 生图聊天 ]
 * 置顶
 *   (头像) 会话 A
 * 今天
 *   (头像) 会话 B …
 * - - - - - - - - - - - - - -
 * (我) 我的                ⚙  ← 总设置入口固定在底部
 * ```
 */
@Composable
fun HistoryDrawerContent(
    conversations: List<ConversationEntity>,
    imageChats: Boolean,
    searchHint: String,
    onImageChatsChange: (Boolean) -> Unit,
    currentConversationId: String?,
    selectionMode: Boolean,
    selectedIds: List<String>,
    today: LocalDate,
    onSelectVisible: () -> Unit,
    onSearchClick: () -> Unit,
    onClick: (ConversationEntity) -> Unit,
    onEnterSelection: (ConversationEntity) -> Unit,
    onToggleSelection: (String) -> Unit,
    onRename: (ConversationEntity) -> Unit,
    onTogglePin: (ConversationEntity) -> Unit,
    onDelete: (ConversationEntity) -> Unit,
    onExitSelection: () -> Unit,
    onPinSelected: (Boolean) -> Unit,
    onDeleteSelected: () -> Unit,
    onOpenSettings: () -> Unit,
    onClose: () -> Unit = {},
    imageChatCovers: Map<String, Attachment> = emptyMap(),
    statusFor: (String) -> ConversationActivity = { ConversationActivity.IDLE },
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val profile = rememberAssistantProfile()
    val wolfAvatars = rememberConversationAvatars()
    // 抽屉级复用常用蜡笔图标的 VectorPainter，避免首屏 15 行会话重复光栅化同一组路径
    val sharedMorePainter = rememberVectorPainter(AppIcons.More)
    val sharedImagePainter = rememberVectorPainter(AppIcons.Image)
    val sharedCirclePainter = rememberVectorPainter(AppIcons.Circle)
    val sharedCircleCheckPainter = rememberVectorPainter(AppIcons.CircleCheck)

    Column(
        modifier = modifier
            .fillMaxSize()
            .paper(),
    ) {
        Spacer(Modifier.statusBarsPadding())

        // ── 标题行：历史对话 ✕ ─────────────────────────────
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = DrawerInset + 2.dp, end = DrawerInset - 6.dp, top = 14.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.topbar_history),
                style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            IconCircleButton(
                icon = AppIcons.Close,
                contentDescription = stringResource(R.string.drawer_close),
                onClick = onClose,
                size = 36.dp,
                iconSize = 20.dp,
            )
        }

        // ── 搜索框：点击进入全屏搜索页 ────────────────────
        SearchBox(hint = searchHint, onClick = onSearchClick)

        // 分段控件的 label 不是 @Composable：文案先在外面取好
        val chatsLabel = stringResource(R.string.hist_tab_chats)
        val imageChatsLabel = stringResource(R.string.hist_tab_image_chats)
        SegmentedSwitch(
            options = DrawerTabOptions,
            selected = imageChats,
            onSelect = { images -> if (imageChats != images) onImageChatsChange(images) },
            label = { images -> if (images) imageChatsLabel else chatsLabel },
            modifier = Modifier.padding(horizontal = DrawerInset).padding(top = 14.dp),
            icon = { images -> if (images) AppIcons.Image else AppIcons.MessageCircle },
            height = 42.dp,
        )

        if (selectionMode) {
            SelectionHeader(selectedIds.size, conversations.isNotEmpty() && conversations.all { it.id in selectedIds }, onSelectVisible)
        }

        // ── 列表 ─────────────────────────────────────────
        val grouped = remember(conversations, today) {
            groupConversations(conversations, today.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli())
        }
        val selectedIdSet = remember(selectedIds) {
            if (selectedIds.isEmpty()) emptySet() else selectedIds.toHashSet()
        }
        val avatarIndices = remember(grouped, wolfAvatars.size) {
            assignConversationAvatarIndices(
                conversationIds = grouped.flatMap { (_, list) -> list.map { it.id } },
                count = wolfAvatars.size,
            )
        }

        if (conversations.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(if (imageChats) R.string.hist_empty_image_chats else R.string.hist_empty),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.processText,
                )
            }
        } else {
            LazyColumn(
                state = key(imageChats) { rememberLazyListState() },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(top = 2.dp, bottom = 8.dp),
            ) {
                grouped.forEach { (group, items) ->
                    item(key = "header-${group.name}", contentType = "header") {
                        GroupHeader(label = stringResource(group.labelRes))
                    }
                    items(items = items, key = { it.id }, contentType = { "conversation" }) { conversation ->
                        ConversationRow(
                            conversation = conversation,
                            today = today,
                            activity = statusFor(conversation.id),
                            current = conversation.id == currentConversationId,
                            selectionMode = selectionMode,
                            selected = conversation.id in selectedIdSet,
                            onClick = {
                                if (selectionMode) {
                                    onToggleSelection(conversation.id)
                                } else {
                                    onClick(conversation)
                                }
                            },
                            onEnterSelection = { onEnterSelection(conversation) },
                            onRename = { onRename(conversation) },
                            onTogglePin = { onTogglePin(conversation) },
                            onDelete = { onDelete(conversation) },
                            morePainter = sharedMorePainter,
                            circlePainter = sharedCirclePainter,
                            circleCheckPainter = sharedCircleCheckPainter,
                            leading = {
                                ConversationBadge(
                                    imageChat = conversation.imageChat == true,
                                    imageCover = imageChatCovers[conversation.id],
                                    // 没自定义头像时，每个对话各取一张内置表情（按列表滑动窗口去重）；自定义了就一律用自定义的
                                    avatar = if (wolfAvatars.isNotEmpty()) {
                                        val idx = avatarIndices[conversation.id]
                                        if (idx != null) {
                                            wolfAvatars.getOrNull(idx)
                                        } else {
                                            pickConversationAvatar(wolfAvatars, conversation.id)
                                        }
                                    } else {
                                        profile.avatar
                                    },
                                    darkMuted = wolfAvatars.isNotEmpty(),
                                    imagePainter = sharedImagePainter,
                                )
                            },
                        )
                    }
                }
            }
        }

        // ── 底部：多选操作栏 / 「我的」 ────────────────────
        DashedDivider(Modifier.padding(horizontal = DrawerInset))

        if (selectionMode) {
            val allPinned = selectedIds.isNotEmpty() && conversations.filter { it.id in selectedIdSet }.all { it.pinned }
            SelectionActionBar(
                count = selectedIds.size,
                allPinned = allPinned,
                onPin = { onPinSelected(!allPinned) },
                onDelete = onDeleteSelected,
                onCancel = onExitSelection,
            )
        } else {
            DrawerFoot(onClick = onOpenSettings)
        }

        // 手势条（"小白条"）不遮挡底部入口 —— 抽屉自己铺满整屏，底部必须自己让位
        Spacer(Modifier.navigationBarsPadding())
        Spacer(Modifier.height(6.dp))
    }
}

/** demo `.drawer .foot`：用户色的「我」圆 + 「我的」+ 设置钮。整行都能点。 */
@Composable
private fun DrawerFoot(onClick: () -> Unit) {
    val colors = LocalChatColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = DrawerInset - 4.dp, end = DrawerInset - 4.dp, top = 8.dp)
            .crayonPressable(
                shape = ConvShape,
                background = Color.Transparent,
                onClick = onClick,
                shadow = false,
                borderWidth = 0.dp,
                role = Role.Button,
            )
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .background(colors.userBubble, CircleShape)
                .crayonBorder(CircleShape, color = colors.userBubbleLine, width = 1.6.dp, seed = 13),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.drawer_me_initial),
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                color = colors.onUserBubble,
                maxLines = 1,
            )
        }
        Text(
            text = stringResource(R.string.drawer_me),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = AppIcons.Sliders,
            contentDescription = stringResource(R.string.settings_title),
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(end = 6.dp).size(21.dp),
        )
    }
}

/** 多选模式下的底部操作栏。 */
@Composable
private fun SelectionActionBar(
    count: Int,
    allPinned: Boolean,
    onPin: () -> Unit,
    onDelete: () -> Unit,
    onCancel: () -> Unit,
) {
    val colors = LocalChatColors.current
    val enabled = count > 0
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BarAction(
            label = stringResource(if (allPinned) R.string.action_unpin else R.string.action_pin),
            icon = if (allPinned) AppIcons.PinOff else AppIcons.Pin,
            enabled = enabled,
            onClick = onPin,
            modifier = Modifier.weight(1f),
        )
        BarAction(
            label = stringResource(R.string.action_delete),
            icon = AppIcons.Trash,
            enabled = enabled,
            tint = colors.danger,
            onClick = onDelete,
            modifier = Modifier.weight(1f),
        )
        BarAction(
            label = stringResource(R.string.action_cancel),
            icon = AppIcons.Close,
            enabled = true,
            onClick = onCancel,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun BarAction(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color? = null,
) {
    val colors = LocalChatColors.current
    val color = when {
        !enabled -> colors.placeholder
        tint != null -> tint
        else -> MaterialTheme.colorScheme.onSurface
    }
    Column(
        modifier = modifier
            .crayonPressable(
                shape = SketchShapes.Small,
                background = Color.Transparent,
                onClick = onClick,
                shadow = false,
                borderWidth = 0.dp,
                enabled = enabled,
            )
            .padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(19.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = color,
        )
    }
}

// ══════════════════════════════════════════════════════════
//  子组件
// ══════════════════════════════════════════════════════════

/** demo `.search.sk`：输入框底色、手绘圆角、蜡笔描边，次要色的占位字。 */
@Composable
private fun SearchBox(hint: String, onClick: () -> Unit) {
    val colors = LocalChatColors.current
    Row(
        modifier = Modifier
            .padding(horizontal = DrawerInset)
            .fillMaxWidth()
            .crayonPressable(
                shape = SearchShape,
                background = colors.fieldBackground,
                onClick = onClick,
                shadow = false,
                borderWidth = 1.2.dp,
                borderColor = colors.outline,
                seed = 9,
            )
            .padding(horizontal = 14.dp, vertical = FieldThickness),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = AppIcons.Search,
            contentDescription = null,
            tint = colors.processText,
            modifier = Modifier.size(17.dp),
        )
        Text(
            text = hint,
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
            color = colors.processText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SelectionHeader(count: Int, allSelected: Boolean, onSelectVisible: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = DrawerInset + 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.hist_selected_count, count),
            // 勾选时数字一直在变：等宽数字，整串不左右抖
            style = MaterialTheme.typography.labelMedium.merge(TabularNumbers),
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        Text(
            stringResource(if (allSelected) R.string.history_deselect_all else R.string.history_select_all),
            modifier = Modifier.clickable(onClick = onSelectVisible).padding(8.dp),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

/** demo `.grp`：12.5sp 次要色，左右缩进 4dp。 */
@Composable
private fun GroupHeader(label: String) {
    val colors = LocalChatColors.current
    Text(
        text = label,
        style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.5.sp),
        color = colors.processText,
        modifier = Modifier.padding(start = DrawerInset + 4.dp, top = 14.dp, bottom = 6.dp),
    )
}

@Composable
internal fun HistoryUndoBar(count: Int, failed: Boolean, onUndo: () -> Unit, modifier: Modifier = Modifier) {
    Snackbar(
        modifier = modifier.navigationBarsPadding().imePadding().padding(8.dp),
        action = {
            TextButton(onClick = onUndo) {
                Text(stringResource(if (count > 0) R.string.markup_undo else R.string.action_close),
                    color = MaterialTheme.colorScheme.inversePrimary)
            }
        },
    ) {
        Text(if (failed && count == 0) stringResource(R.string.history_delete_failed)
            else stringResource(R.string.history_pending_delete, count))
    }
}

/** 按时间分组。置顶恒在最前。 */
fun groupConversations(
    conversations: List<ConversationEntity>,
    now: Long = System.currentTimeMillis(),
): List<Pair<HistoryGroup, List<ConversationEntity>>> {
    val groups = conversations.groupBy { groupOf(it, now) }
    return HistoryGroup.entries.mapNotNull { group -> groups[group]?.let { group to it } }
}
