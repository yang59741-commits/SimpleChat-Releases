package com.simplechat.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.data.BranchLabelStore
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppShadow
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.JournalDialogAction
import com.simplechat.app.ui.common.PillShape
import com.simplechat.app.ui.common.SoftShape
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.theme.LocalChatColors
import kotlin.math.roundToInt

/*
 * 对话内消息索引（§34）。
 *
 * 在消息区**左滑跟手**，从右侧滑出一张索引 —— 只列用户消息、每条一行截断、
 * 当前所在的那条高亮，点一条就跳过去。
 */

/** 面板宽度占消息区宽度的比例（§34.2）—— 瞄一眼跳过去，不是浏览。 */
private const val IndexWidthFraction = 0.72f

/** 遮罩最暗时的不透明度。 */
private const val ScrimMaxAlpha = 0.32f

/** 面板上下边缘的渐隐高度（§34.2「文字在消失处渐隐」）。 */
private val IndexFadeHeight = 20.dp

/** 列表上下留白 —— 渐隐蒙在它上面，不留白会把第一行吃掉。 */
private val IndexEdgePadding = 12.dp

/** 面板贴着屏幕右缘，所以**左边**两角是圆的（抽屉是右边两角）。 */
private val IndexPanelShape = RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp)

// ── 面板 ─────────────────────────────────────────────────

/**
 * 消息索引的遮罩 + 面板（§34）。
 *
 * 整层盖在消息区**最上面**：索引开着的时候别的都按不动，面板占满高度、贴右缘。
 *
 * ⚠️ 全收起时**不参与组合**（只留手势那一条）—— 否则一块透明的整屏节点会把底下的
 * 消息点击吃掉（AI＝看元信息、用户＝编辑、长按＝菜单，§34.4）。
 */
@Composable
fun MessageIndexOverlay(
    state: MessageIndexDragState,
    entries: List<MessageIndexEntry>,
    listState: LazyListState,
    onJump: (MessageIndexEntry) -> Unit,
    modifier: Modifier = Modifier,
    branchTree: BranchTreeSnapshot? = null,
    onRequestBranchTree: () -> Unit = {},
    onSwitchBranch: (String) -> Unit = {},
    canSwitchBranch: Boolean = true,
    onRenameBranch: (messageId: String, label: String?) -> Unit = { _, _ -> },
) {
    val colors = LocalChatColors.current

    /*
     * 面板自己的滚动位置。
     *
     * 必须与"当前那条"对齐：一滑出索引就从第 1 条开始排，而人在长会话的
     * 中段，高亮那条往往在视野之外 —— 索引等于白开。
     */
    val indexListState = rememberLazyListState()
    val treeListState = rememberLazyListState()
    // 0 = 消息索引, 1 = 迷你分支树
    var activeTab by remember { mutableIntStateOf(0) }
    var renamingNode by remember { mutableStateOf<BranchTreeNode?>(null) }

    /*
     * 当前所在的那条 = 视口顶部那条所属的最近一条用户消息。
     *
     * 用 `derivedStateOf` 包住：`firstVisibleItemIndex` 滚一下就变，直接算会让整个
     * 面板每帧重组（§34.5）。
     */
    val currentIndex by remember(entries, listState) {
        derivedStateOf { entries.indexAtOrBefore(listState.firstVisibleItemIndex) }
    }

    LaunchedEffect(state.isOpen, activeTab) {
        if (state.isOpen) onRequestBranchTree()
    }

    renamingNode?.let { node ->
        BranchLabelRenameDialog(
            initial = node.customLabel.orEmpty(),
            onDismiss = { renamingNode = null },
            onSave = { next ->
                onRenameBranch(node.id, next)
                renamingNode = null
            },
        )
    }

    val panelVisible by remember(state) {
        derivedStateOf { state.revealed > 0f }
    }

    Box(
        modifier = modifier.onSizeChanged { size ->
            state.panelWidthPx = size.width * IndexWidthFraction
        },
    ) {
        if (panelVisible) {
            /*
             * 遮罩。透明度跟展开度走，写在 `graphicsLayer` 里 —— 拖动一帧改一次，
             * 写进组合状态会让这一层连带 LazyColumn 每帧重组。
             */
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = ScrimMaxAlpha * state.progress }
                    .background(colors.scrim)
                    .clickable { state.collapse() },
            )

            Column(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .fillMaxWidth(IndexWidthFraction)
                    // 跟手：露出多少就挪进来多少
                    .offset { IntOffset((state.panelWidthPx - state.revealed).roundToInt(), 0) }
                    .shadow(
                        elevation = AppShadow.RaisedElevation,
                        shape = IndexPanelShape,
                        clip = false,
                        ambientColor = AppShadow.RaisedAmbient,
                        spotColor = AppShadow.RaisedSpot,
                    )
                    .clip(IndexPanelShape)
                    .background(colors.card)
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                // ── 顶部页签：消息索引 / 分支树 ──
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Space.Inline, vertical = 10.dp)
                        .clip(PillShape)
                        .background(colors.fieldBackground)
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    IndexPanelTab(
                        label = stringResource(R.string.msg_index_tab_index),
                        selected = activeTab == 0,
                        onClick = { activeTab = 0 },
                        modifier = Modifier.weight(1f),
                    )
                    val forkSuffix = branchTree?.takeIf { it.hasBranches }?.let { " (${it.forkPointCount})" }.orEmpty()
                    IndexPanelTab(
                        label = stringResource(R.string.msg_index_tab_tree) + forkSuffix,
                        selected = activeTab == 1,
                        onClick = { activeTab = 1 },
                        modifier = Modifier.weight(1f),
                    )
                }

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    if (activeTab == 0) {
                        if (entries.isEmpty()) {
                            Text(
                                text = stringResource(R.string.msg_index_no_messages),
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.placeholder,
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .padding(Space.Inline),
                            )
                        } else {
                            val currentId = entries.getOrNull(currentIndex)?.id
                            LaunchedEffect(currentIndex, entries) {
                                if (currentIndex >= 0) indexListState.scrollToItem(currentIndex)
                            }
                            LazyColumn(
                                state = indexListState,
                                contentPadding = PaddingValues(top = 8.dp, bottom = IndexEdgePadding),
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                items(items = entries, key = { it.id }) { entry ->
                                    MessageIndexRow(
                                        entry = entry,
                                        current = entry.id == currentId,
                                        onClick = { onJump(entry) },
                                    )
                                }
                            }
                        }
                    } else {
                        val nodes = branchTree?.nodes.orEmpty()
                        if (nodes.isEmpty()) {
                            Text(
                                text = stringResource(R.string.msg_index_no_messages),
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.placeholder,
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .padding(Space.Inline),
                            )
                        } else {
                            LaunchedEffect(state.isOpen, nodes) {
                                val active = nodes.indexOfLast { it.onActivePath }
                                if (state.isOpen && active >= 0) treeListState.scrollToItem(active)
                            }
                            LazyColumn(
                                state = treeListState,
                                contentPadding = PaddingValues(top = 4.dp, bottom = IndexEdgePadding),
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                items(items = nodes, key = { it.id }) { node ->
                                    BranchTreeRowItem(
                                        node = node,
                                        canSwitch = canSwitchBranch,
                                        onSelect = {
                                            state.collapse()
                                            onSwitchBranch(node.id)
                                        },
                                        onRename = { renamingNode = node },
                                    )
                                }
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(IndexFadeHeight)
                            .background(
                                Brush.verticalGradient(
                                    listOf(colors.card.copy(alpha = 0f), colors.card),
                                ),
                            ),
                    )
                }
            }
        }
    }
}

@Composable
private fun IndexPanelTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .clip(PillShape)
            .background(if (selected) colors.card else colors.fieldBackground)
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 8.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            ),
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun BranchTreeRowItem(
    node: BranchTreeNode,
    canSwitch: Boolean,
    onSelect: () -> Unit,
    onRename: () -> Unit,
) {
    val colors = LocalChatColors.current
    val indent = (node.branchDepth.coerceAtMost(6) * 14).dp
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = Space.Gap + indent, end = Space.Gap, top = 2.dp, bottom = 2.dp),
    ) {
        if (node.branchDepth > 0) {
            Box(
                modifier = Modifier
                    .width(2.dp)
                    .height(34.dp)
                    .background(
                        if (node.onActivePath) MaterialTheme.colorScheme.primary
                        else colors.divider,
                        RoundedCornerShape(1.dp),
                    ),
            )
            Spacer(Modifier.width(6.dp))
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .weight(1f)
                .clip(SoftShape)
                .background(if (node.onActivePath) colors.fieldBackground else colors.card)
                .clickable(enabled = canSwitch, onClick = onSelect)
                .padding(start = 10.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(
                        text = if (node.role == MessageRole.USER) {
                            stringResource(R.string.branch_role_user, node.turnNumber)
                        } else {
                            stringResource(R.string.branch_role_assistant)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (node.onActivePath) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (node.isForkChoice) {
                        Text(
                            text = "${node.variantIndex + 1}/${node.siblingCount}",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            color = colors.sayText,
                            modifier = Modifier
                                .clip(PillShape)
                                .background(colors.capsuleSelected)
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                        )
                    }
                    node.customLabel?.let { tag ->
                        Text(
                            text = tag,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .clip(PillShape)
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                                .padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                    }
                    node.model?.let { model ->
                        Text(
                            text = model.substringAfterLast('/'),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            color = colors.placeholder,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Text(
                    text = node.preview.ifBlank { stringResource(R.string.branch_empty_preview) },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (node.onActivePath) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconCircleButton(
                icon = AppIcons.Edit,
                contentDescription = stringResource(R.string.branch_rename_title),
                onClick = onRename,
                size = 26.dp,
                iconSize = 13.dp,
                tint = colors.placeholder,
            )
        }
    }
}

@Composable
private fun BranchLabelRenameDialog(
    initial: String,
    onDismiss: () -> Unit,
    onSave: (String?) -> Unit,
) {
    val colors = LocalChatColors.current
    var text by remember(initial) { mutableStateOf(initial) }
    JournalDialog(onDismissRequest = onDismiss) {
        Text(
            text = stringResource(R.string.branch_rename_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.size(6.dp))
        Text(
            text = stringResource(R.string.branch_rename_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 10.dp),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(SoftShape)
                .background(colors.fieldBackground)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            if (text.isEmpty()) {
                Text(
                    text = stringResource(R.string.branch_rename_placeholder),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.placeholder,
                )
            }
            BasicTextField(
                value = text,
                onValueChange = { text = it.take(BranchLabelStore.MAX_LABEL_LENGTH) },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            JournalDialogAction(
                text = stringResource(R.string.action_cancel),
                onClick = onDismiss,
            )
            JournalDialogAction(
                text = stringResource(R.string.action_save),
                primary = true,
                onClick = { onSave(text.trim().takeIf { it.isNotEmpty() }) },
            )
        }
    }
}

/**
 * 索引的一行。
 *
 * 节奏与会话抽屉的行一致：46dp 起步、[SoftShape]、当前条垫
 * [com.simplechat.app.ui.theme.ChatColors.fieldBackground]。**只放正文截断**，
 * 不带时间（§34.3）。
 */
@Composable
private fun MessageIndexRow(
    entry: MessageIndexEntry,
    current: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalChatColors.current
    Box(
        modifier = Modifier
            .padding(horizontal = Space.Gap, vertical = 2.dp)
            .fillMaxWidth()
            .clip(SoftShape)
            .background(if (current) colors.fieldBackground else colors.card)
            .clickable(onClick = onClick)
            .heightIn(min = 46.dp)
            .padding(horizontal = Space.Inline, vertical = 2.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = entry.preview,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
