package com.simplechat.app.ui.chat

import android.os.Build

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.LayoutBoundsHolder
import androidx.compose.ui.layout.layout
import kotlin.math.roundToInt
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.TokenEstimate
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.ui.common.ReadAloudEnabled
import com.simplechat.app.ui.common.FoldAnimMs
import com.simplechat.app.ui.common.BubbleShapeOut
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.common.rummage
import com.simplechat.app.ui.common.highlightRing
import com.simplechat.app.ui.common.riseIn
import com.simplechat.app.ui.common.textShimmer
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.SoftShape
import com.simplechat.app.ui.common.rememberPressPosition
import com.simplechat.app.ui.markdown.LocalCitationUrlPrefix
import com.simplechat.app.ui.markdown.LocalDiagramViewport
import com.simplechat.app.ui.markdown.LocalIsListScrolling
import com.simplechat.app.ui.markdown.LocalStreamPresentation
import com.simplechat.app.ui.markdown.nextReveal
import com.simplechat.app.ui.markdown.rememberStreamPresentation
import com.simplechat.app.ui.markdown.MarkdownText
import com.simplechat.app.ui.markdown.MarkdownWithMath
import com.simplechat.app.ui.theme.ChatColors
import com.simplechat.app.ui.theme.CrayonGrapeDark
import com.simplechat.app.ui.theme.CrayonGrapeLight
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import com.simplechat.app.ui.common.PillShape
import androidx.compose.animation.animateContentSize
import com.simplechat.app.ui.common.MotionEasing
import kotlinx.coroutines.launch
import androidx.compose.foundation.clickable
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonFill
import com.simplechat.app.ui.common.hardShadow

/**
 * 消息列表。
 *
 * 性能约定（§8）：
 * - 稳定 `key`（消息 id）
 * - 稳定 `contentType`（按角色区分），避免跨类型复用导致的重组
 *
 * 每条消息下方都有**同一套操作栏**（用户消息也有）：复制 / 重新生成 /
 * 编辑 / 删除，有多个版本时右侧补 `‹ n/m ›`。
 * 长按消息弹菜单 —— 与操作栏功能一致，但少一次精确点击（拇指友好）。
 */
@Composable
fun MessageList(
    messages: List<UiMessage>,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    /**
     * 列表内边距。
     *
     * 底部要留给**浮在列表之上的输入栏** —— 输入栏不再占位、而是盖在消息区上面，
     * 不给这块留白的话最后一条消息会永远被压在输入栏底下，滚不出来。
     */
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
    onCopy: (UiMessage) -> Unit = {},
    onRegenerate: (UiMessage) -> Unit = {},
    /** 换个模型重写：弹出所有已配置模型选择器，在同父节点下生成新版本兄弟。 */
    onRewriteWithModel: ((UiMessage) -> Unit)? = null,
    /** 继续生成：接着这条回复往下写（只有扩展通道能续，见 `ContinuePolicy`）。 */
    onContinue: (UiMessage) -> Unit = {},
    canContinue: (UiMessage) -> Boolean = { canContinueReply(it, isLastOnPath = true) },
    /** 朗读这条回复（云端朗读）。 */
    onSpeak: (UiMessage) -> Unit = {},
    /** 忽略缓存重新合成并朗读这条回复。 */
    onRespeak: (UiMessage) -> Unit = {},
    /** 正在朗读的那条消息 id。 */
    speakingId: String? = null,
    /** 正在等待云端合成音频的那条消息 id。 */
    speechLoadingId: String? = null,
    onEdit: (UiMessage) -> Unit = {},
    onFork: (UiMessage) -> Unit = {},
    onDelete: (UiMessage) -> Unit = {},
    onVariantChange: (UiMessage, Int) -> Unit = { _, _ -> },
    onOpenImage: (UiMessage, Attachment) -> Unit = { _, _ -> },
    onRetry: (UiMessage) -> Unit = {},
    onUseForImage: (UiMessage) -> Unit = {},
    onEditImage: (UiMessage, Attachment) -> Unit = { _, _ -> },
    onStopImage: (com.simplechat.app.media.ImageGeneration) -> Unit = {},
    onRetryImage: (com.simplechat.app.media.ImageGeneration) -> Unit = {},
    onCircleEditImage: ((com.simplechat.app.media.ImageGeneration, Attachment) -> Unit)? = null,
    onClipImageToZine: ((Attachment, String) -> Unit)? = null,
    onMintImageSticker: ((Attachment, String) -> Unit)? = null,
    onSaveImageToVault: ((Attachment, String) -> Unit)? = null,
    onConfirmImageProposal: (String) -> Unit = {},
    onDismissImageProposal: (String) -> Unit = {},
    onSelectImageDirection: (String, com.simplechat.app.media.ImageDirectionOption) -> Unit = { _, _ -> },
    /**
     * 用户展开 / 收起某个折叠块（思考面板、超长用户气泡）时调用。
     *
     * 只当**信号**用，不带数值 —— 具体怎么处理由调用方定（`ChatScreen` 用它
     * 停止自动跟底，见那里的说明）。早先这里是 `onFoldResize(Δpx)`，
     * 在"底部为原点"的时代给视口做开环补偿；改回顶部为原点后锚定天然正确，
     * 那份补偿已无用（调用方传的是 `{}`），只剩下这套 Δ 记账在空转。
     */
    onFoldToggle: () -> Unit = {},
    /**
     * 思考内容是否在正文开始时自动收起（全局显示设置）。
     *
     * 只决定**初态**：开着 → 收成一行摘要；关掉 → 保持展开。
     * 它并进 [AssistantBlock] 里 `remember` 的 key，所以设置一改，
     * 连历史消息的初态也跟着变（用户在设置里刚改完，回头看旧会话该是新行为）。
     */
    autoCollapseThinking: Boolean = true,
    onOpenReference: (com.simplechat.app.net.LocalReference) -> Unit = {},
    onOpenMutation: (com.simplechat.app.net.MemoryMutation) -> Unit = {},
    liveMemoryUndoOperations: Map<String, String> = emptyMap(),
    liveMemoryIds: Set<String> = emptySet(),
    undoneOperationIds: Set<String> = emptySet(),
    /** 引用跳转的落点：这条消息的气泡外面闪一圈（demo `.bub.hl`）。 */
    highlightId: String? = null,
    freshIds: Set<String> = emptySet(),
    diagramViewport: LayoutBoundsHolder? = null,
    onStreamBatch: (() -> Unit)? = null,
    onSendSticker: ((AlieSticker) -> Unit)? = null,
    /** 已压缩摘要覆盖到的最后一条消息 id；非空且匹配时在该条消息下方绘制内联分割线。 */
    compactionThroughId: String? = null,
    /** 已被压缩摘要覆盖的历史消息条数（用于分割线文案）。 */
    compactedMessageCount: Int = 0,
    /** 点击内联压缩分割线时回调（打开统计与压缩面板）。 */
    onOpenCompaction: (() -> Unit)? = null,
) {
    /*
     * 「谁被碰过」。
     *
     * 碰一下 AI 回复，它的**模型名与 token 数**就出现在操作栏旁边；
     * 手指一动（开始滚动）或碰到别的消息就换人。
     *
     * 做成**瞬态**是刻意的：常驻会在每条回复下面都挂一行没人读的小字，
     * 而这两条信息属于"偶尔想看一眼"。
     *
     * 只给 AI 回复 —— 用户消息那行没有操作栏（本来就刻意不放图标），
     * 而且它的点击已经是「编辑」，没有余量再挂一个手势。
     */
    var peekedId by remember { mutableStateOf<String?>(null) }

    val count by remember(messages) { derivedStateOf { messages.size } }
    val lastId by remember(messages) { derivedStateOf { messages.lastOrNull()?.id } }
    val continuableId by remember(messages, canContinue) {
        derivedStateOf { messages.lastOrNull()?.takeIf(canContinue)?.id }
    }
    // 一条消息的角色和 id 固定；活跃分支是树，尾节点与长度确定整条路径。
    val rowKeys = remember(messages, count, lastId) {
        Snapshot.withoutReadObservation { messages.map { it.id to it.role } }
    }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }
            .collect { scrolling -> if (scrolling) peekedId = null }
    }

    // providesComputed 在读取这个 Local 的节点订阅滚动状态。
    val scrollingLocal = remember(listState) {
        LocalIsListScrolling providesComputed { listState.isScrollInProgress }
    }
    // 记忆变动实时状态通过稳定 State 引用下发，仅在含记忆变动的单条消息内按需订阅。
    val liveMemoryState = rememberUpdatedState(
        LiveMemoryMutationSnapshot(liveMemoryUndoOperations, liveMemoryIds, undoneOperationIds),
    )
    val ownedSearchPlaybackMemory = remember { SearchPlaybackMemory() }
    val searchPlaybackMemory = LocalSearchPlaybackMemory.current ?: ownedSearchPlaybackMemory
    CompositionLocalProvider(LocalLiveMemoryMutations provides liveMemoryState) {
    LazyColumn(
        state = listState,
        // Android's edge stretch captures the entire chat in an offscreen framebuffer at the ends.
        overscrollEffect = if (Build.VERSION.SDK_INT >= 31) null else rememberOverscrollEffect(),
        modifier = modifier.fillMaxWidth(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(MessageRowGap),
        /*
         * ⚠️ **顶部为原点（对齐官方）。这一行是流式不滑动的根。**
         *
         * 锚点钉在条目的**顶边**，而流式消息永远是**最后一条** ——
         * 它长高是长在自己的**底边**，也就是长在视口**下方**：
         * 屏上已显示的内容**纹丝不动**，不需要任何补偿代码。
         *
         * 反过来用 `reverseLayout = true`（锚点钉**底边**）：同一条消息在底边
         * 继续长 = 把已显示内容整体往上顶。实测 0.5 秒滑走 861px 且手拦不住，
         * 这正是之前四轮都想"补偿掉"的那个现象 —— 它不该补，该换方向。
         *
         * 落点"点进对话就是底部"由 `LazyListState(initialFirstVisibleItemIndex =
         * Int.MAX_VALUE)` 解决（下标给到末尾之外，LazyList 自动夹到最后一条）。
         * 那是**布局参数**而不是一次滚动，所以首帧就在底部。
         */
        reverseLayout = false,
    ) {
        items(
            count = rowKeys.size,
            key = { index -> rowKeys[index].first },
            contentType = { index -> rowKeys[index].second },
        ) { index ->
            val id = rowKeys[index].first
            // SnapshotStateList 只暴露整张表的变化；每行仅在自己的值变化时重组。
            val row = remember(messages, index, id) {
                derivedStateOf { messages.getOrNull(index)?.takeIf { it.id == id } }
            }
            // Only a completed follow-up that needs earlier citations reads this state.
            val previousWebBlocks = remember(messages, index) {
                derivedStateOf(structuralEqualityPolicy()) { previousWebSourceBlocks(messages, index) }
            }
            val streamingTail = index == rowKeys.lastIndex && remember(row) {
                derivedStateOf { row.value?.streaming == true }
            }.value
            val message = (if (streamingTail) rememberStreamPresentation(
                source = row,
                advance = ::nextStreamMessage,
                beforeLayout = onStreamBatch,
                isUrgent = ::hasUrgentTimelineTransition,
            ) else row.value) ?: return@items
            val rise = remember(id) {
                id in freshIds && !(message.role == MessageRole.ASSISTANT &&
                    message.streaming && message.content.isEmpty() && message.timeline.isEmpty())
            }
            val showCompactionDivider = compactionThroughId != null &&
                id == compactionThroughId &&
                compactedMessageCount > 0
            CompositionLocalProvider(
                scrollingLocal,
                LocalDiagramViewport provides diagramViewport,
                LocalStreamPresentation provides streamingTail,
                LocalHighlightedMessageId provides highlightId,
                LocalPreviousWebBlocks provides previousWebBlocks,
                LocalSearchPlaybackMemory provides searchPlaybackMemory,
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    MessageRow(
                        modifier = Modifier.riseIn(rise),
                        message = message,
                        peeked = peekedId == message.id,
                        // demo：操作栏只挂在最后一条回复下面，旧回复靠长按菜单
                        isLast = id == lastId,
                        /*
                         * 能不能续写由**位置 + 状态**共同决定（见 `ContinuePolicy`）。
                         * 「最后一条」在这里判最准：列表本身就是活跃路径。
                         */
                        canContinue = id == continuableId,
                        speakingId = speakingId,
                        speechLoadingId = speechLoadingId,
                        autoCollapseThinking = autoCollapseThinking,
                        /*
                         * 折叠/展开**不需要任何视口补偿**（顶部为原点）。
                         *
                         * 锚点是"最上面那条可见项的顶边"，LazyList 按 (下标, 偏移) 保持不动：
                         * 展开的东西在锚点**之上** → 视口完全不动；在锚点**之下** → 往下长，
                         * 那正是展开该有的样子。
                         *
                         * 唯一会破坏它的是**自动跟底**：展开让内容变高，`canScrollForward`
                         * 立刻变真，跟底那一帧就把整屏往上推 —— 被点的那个按钮于是跑掉。
                         * 所以这里只需要通知外层"用户在看东西了，别再跟"，见 [onFoldToggle]。
                         */
                        onFoldToggle = onFoldToggle,
                        onTogglePeek = {
                            peekedId = if (peekedId == message.id) null else message.id
                        },
                        onCopy = { onCopy(message) },
                        onRegenerate = { message.imageGeneration?.let(onRetryImage) ?: onRegenerate(message) },
                        onRewriteWithModel = if (onRewriteWithModel != null && message.imageGeneration == null) {
                            { onRewriteWithModel(message) }
                        } else null,
                        onContinue = { onContinue(message) },
                        onSpeak = { onSpeak(message) },
                        onRespeak = { onRespeak(message) },
                        onSendSticker = onSendSticker,
                        onEdit = { onEdit(message) },
                        onFork = { onFork(message) },
                        onDelete = { onDelete(message) },
                        onVariantChange = { onVariantChange(message, it) },
                        onOpenImage = { onOpenImage(message, it) },
                        onRetry = { message.imageGeneration?.let(onRetryImage) ?: onRetry(message) },
                        onUseForImage = { onUseForImage(message) },
                        onEditImage = { onEditImage(message, it) },
                        onStopImage = onStopImage,
                        onRetryImage = onRetryImage,
                        onCircleEditImage = onCircleEditImage,
                        onClipImageToZine = onClipImageToZine,
                        onMintImageSticker = onMintImageSticker,
                        onSaveImageToVault = onSaveImageToVault,
                        onConfirmImageProposal = { onConfirmImageProposal(message.id) },
                        onDismissImageProposal = { onDismissImageProposal(message.id) },
                        onSelectImageDirection = { opt -> onSelectImageDirection(message.id, opt) },
                        onOpenReference = onOpenReference,
                        onOpenMutation = onOpenMutation,
                    )
                    if (showCompactionDivider) {
                        CompactionBoundaryDivider(
                            compactedMessageCount = compactedMessageCount,
                            onClick = onOpenCompaction,
                        )
                    }
                }
            }
        }
    }
    }
}

/** 已被压缩摘要覆盖的历史边界分割线：点击直接打开统计与压缩面板查看或编辑摘要。 */
@Composable
private fun CompactionBoundaryDivider(
    compactedMessageCount: Int,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = MessageRowGap, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .height(1.dp)
                .background(colors.outline.copy(alpha = 0.7f)),
        )
        Row(
            modifier = Modifier
                .clip(PillShape)
                .background(colors.fieldBackground, PillShape)
                .crayonBorder(PillShape, color = colors.outline, width = 1.dp, seed = 31)
                .then(
                    if (onClick != null) {
                        Modifier.clickable(role = Role.Button, onClick = onClick)
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = AppIcons.Collapse,
                contentDescription = null,
                tint = colors.processText,
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = stringResource(R.string.compact_divider_label, compactedMessageCount),
                style = MaterialTheme.typography.labelSmall,
                color = colors.processText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .height(1.dp)
                .background(colors.outline.copy(alpha = 0.7f)),
        )
    }
}

/** 正在闪圈的那条消息（引用跳转的落点），见 [highlightRing]。 */
private val LocalHighlightedMessageId = compositionLocalOf<String?> { null }
internal val LocalReplyWasStreaming = compositionLocalOf { false }
private val LocalPreviousWebBlocks = compositionLocalOf<State<List<ReplyBlock>>?> { null }

@Immutable
private data class LiveMemoryMutationSnapshot(
    val undoOperations: Map<String, String>,
    val memoryIds: Set<String>,
    val undoneOperationIds: Set<String>,
)

private val LocalLiveMemoryMutations = staticCompositionLocalOf<State<LiveMemoryMutationSnapshot>?> { null }

/** 将消息 id 折叠为有界确定性描边种子桶，保持相邻手绘变化同时大幅提升跨消息缓存命中率。 */
private const val BubbleSeedBuckets = 12

private fun bubbleBorderSeed(messageId: String): Int =
    Math.floorMod(messageId.hashCode(), BubbleSeedBuckets) + 1

/** Reveal only the active text block. A completed block and its citations are published together. */
internal fun nextStreamMessage(shown: UiMessage?, target: UiMessage?): UiMessage? {
    if (shown == null || target == null || !target.streaming || shown.id != target.id) return target
    val tailIndex = target.timeline.indexOfLast { !isReceiptCarrierBlock(it) }
    if (tailIndex < 0) {
        val text = nextReveal(shown.content, target.content)
        return if (text == target.content) target else target.copy(content = text)
    }
    val tail = target.timeline[tailIndex] as? ReplyBlock.Text ?: return target
    val previous = shown.timeline.getOrNull(tailIndex) as? ReplyBlock.Text
    val text = nextReveal(previous?.text.orEmpty(), tail.text)
    return if (text == tail.text) target
        else target.copy(timeline = target.timeline.toMutableList().apply { this[tailIndex] = tail.copy(text = text) })
}

/** 工具 / 搜索块变化或流式态切换时立刻唤醒下一帧，不等待自适应冷却。 */
internal fun hasUrgentTimelineTransition(shown: UiMessage?, target: UiMessage?): Boolean {
    if (shown == null || target == null) return shown !== target
    if (shown.id != target.id || shown.streaming != target.streaming) return true
    if (shown.historyLookupStatus != target.historyLookupStatus || shown.memoryToolStatus != target.memoryToolStatus) return true
    return !sameToolBlocks(shown.timeline, target.timeline)
}

private fun isUrgentToolBlock(block: ReplyBlock): Boolean =
    block is ReplyBlock.ToolUse || block is ReplyBlock.SearchResult || block is ReplyBlock.FetchResult

private fun sameToolBlocks(a: List<ReplyBlock>, b: List<ReplyBlock>): Boolean {
    if (a === b) return true
    var i = 0
    var j = 0
    while (true) {
        while (i < a.size && !isUrgentToolBlock(a[i])) i++
        while (j < b.size && !isUrgentToolBlock(b[j])) j++
        val aDone = i >= a.size
        val bDone = j >= b.size
        if (aDone || bDone) return aDone == bDone
        if (a[i] != b[j]) return false
        i++
        j++
    }
}

/**
 * 单条消息 = 内容 + 操作栏。
 *
 * 操作栏对用户消息**右对齐**、对 AI 消息左对齐，跟随内容方向，
 * 免得用户消息下面挂一排左边距对齐的图标，视觉上"跑偏"。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageRow(
    modifier: Modifier = Modifier,
    message: UiMessage,
    peeked: Boolean,
    isLast: Boolean,
    canContinue: Boolean,
    speakingId: String?,
    speechLoadingId: String?,
    autoCollapseThinking: Boolean,
    onTogglePeek: () -> Unit,
    onCopy: () -> Unit,
    onRegenerate: () -> Unit,
    onRewriteWithModel: (() -> Unit)?,
    onContinue: () -> Unit,
    onSpeak: () -> Unit,
    onRespeak: () -> Unit,
    onSendSticker: ((AlieSticker) -> Unit)?,
    onEdit: () -> Unit,
    onFork: () -> Unit,
    onDelete: () -> Unit,
    onVariantChange: (Int) -> Unit,
    onOpenImage: (Attachment) -> Unit,
    onRetry: () -> Unit,
    onUseForImage: () -> Unit,
    onEditImage: (Attachment) -> Unit,
    onStopImage: (com.simplechat.app.media.ImageGeneration) -> Unit,
    onRetryImage: (com.simplechat.app.media.ImageGeneration) -> Unit,
    onCircleEditImage: ((com.simplechat.app.media.ImageGeneration, Attachment) -> Unit)? = null,
    onClipImageToZine: ((Attachment, String) -> Unit)? = null,
    onMintImageSticker: ((Attachment, String) -> Unit)? = null,
    onSaveImageToVault: ((Attachment, String) -> Unit)? = null,
    onConfirmImageProposal: () -> Unit = {},
    onDismissImageProposal: () -> Unit = {},
    onSelectImageDirection: (com.simplechat.app.media.ImageDirectionOption) -> Unit = {},
    onFoldToggle: () -> Unit,
    onOpenReference: (com.simplechat.app.net.LocalReference) -> Unit,
    onOpenMutation: (com.simplechat.app.net.MemoryMutation) -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    var selectTextOpen by remember(message.id) { mutableStateOf(false) }
    var selectedSticker by remember(message.id) { mutableStateOf<AlieSticker?>(null) }
    var preview by remember(message.id) { mutableStateOf<AlieSticker?>(null) }
    val openStickerActions: (AlieSticker) -> Unit = {
        selectedSticker = it
        menuOpen = true
    }
    preview?.let { sticker ->
        StickerPreview(sticker, { preview = null }, onSendSticker?.let { send -> { send(sticker) } })
    }
    if (selectTextOpen) {
        SelectTextDialog(
            text = message.copyableText(),
            onCopyAll = onCopy,
            onDismiss = { selectTextOpen = false },
        )
    }
    val isUser = message.role == MessageRole.USER
    // 流式未结束时不对这条给出编辑/删除入口，避免和落库打架
    val actionable = !message.streaming

    // 长按落点监听仍挂在内容上（按压态 / 手势分流依赖它），面板本身从底部弹出，不再跟手
    val (_, pressListener) = rememberPressPosition()

    // 长按 = demo 的消息动作面板（引用 + 四列图标格 + 取消）；仅在菜单打开时解析 13 项资源文案
    val menu: @Composable () -> Unit = {
        if (menuOpen) {
            val copyLabel = stringResource(R.string.action_copy)
            val selectTextLabel = stringResource(R.string.msg_select_text)
            val useTextLabel = stringResource(R.string.image_chat_use_text)
            val regenLabel = stringResource(R.string.msg_regenerate)
            val rewriteModelLabel = stringResource(R.string.msg_rewrite_with_model)
            val continueLabel = stringResource(R.string.msg_continue)
            val speaking = speakingId == message.id
            val speakLabel = stringResource(if (speaking) R.string.tts_stop else R.string.tts_speak)
            val respeakLabel = stringResource(R.string.tts_respeak)
            val editLabel = stringResource(R.string.action_edit)
            val forkLabel = stringResource(R.string.msg_fork_from_here)
            val deleteLabel = stringResource(R.string.action_delete)
            val previewLabel = stringResource(R.string.sticker_art_preview)
            val actions = buildList {
                selectedSticker?.let { sticker ->
                    add(MessageAction(previewLabel, AppIcons.ImageZoom, onClick = { preview = sticker }))
                }
                add(MessageAction(copyLabel, AppIcons.Copy, onClick = onCopy))
                if (message.content.isNotBlank()) {
                    add(MessageAction(selectTextLabel, AppIcons.FileText, onClick = { selectTextOpen = true }))
                }
                if (!isUser && message.imageGeneration?.managedReply != true) {
                    add(MessageAction(regenLabel, AppIcons.Refresh, onClick = onRegenerate))
                    if (onRewriteWithModel != null) {
                        add(MessageAction(rewriteModelLabel, AppIcons.SwitchArrows, onClick = onRewriteWithModel))
                    }
                    // 续写：只在真能续的时候出现（见 ContinuePolicy 的五条否决）
                    if (canContinue) add(MessageAction(continueLabel, AppIcons.Play, onClick = onContinue))
                }
                add(MessageAction(editLabel, AppIcons.Edit, onClick = onEdit))
                if (!isUser && message.imageGeneration?.managedReply != true && ReadAloudEnabled) {
                    add(MessageAction(speakLabel, if (speaking) AppIcons.Stop else AppIcons.Volume, onClick = onSpeak))
                    add(MessageAction(respeakLabel, AppIcons.VolumeRefresh, onClick = onRespeak))
                }
                if (message.content.isNotBlank()) {
                    add(MessageAction(useTextLabel, AppIcons.StackedImages, onClick = onUseForImage))
                }
                add(MessageAction(forkLabel, AppIcons.MessageSquarePlus, onClick = onFork))
                // 危险操作固定放最后
                add(MessageAction(deleteLabel, AppIcons.Trash, destructive = true, onClick = onDelete))
            }
            MessageActionSheet(
                quote = AlieStickers.previewText(message.withoutAssistantCitations(message.visibleStickerText()), singleTrailing = !isUser).let {
                    prepareForSpeech(it, filterStageDirections = false).ifBlank { it }
                },
                actions = actions,
                onDismiss = {
                    menuOpen = false
                    selectedSticker = null
                },
            )
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        val imageGeneration = message.imageGeneration
        if (imageGeneration != null) {
            ImageGenerationCard(
                record = imageGeneration,
                onOpenImage = onOpenImage,
                onStop = { onStopImage(imageGeneration) },
                onRetry = { onRetryImage(imageGeneration) },
                onModify = onEditImage,
                onDelete = onDelete,
                onCircleEdit = onCircleEditImage,
                onClipToZine = onClipImageToZine,
                onMintSticker = onMintImageSticker,
                onSaveToVault = onSaveImageToVault,
            )
            if (!imageGeneration.managedReply) {
                Spacer(Modifier.size(MessageGap))
                AssistantBlock(
                    message = remember(message) { message.copy(attachments = emptyList()) },
                    interactive = actionable,
                    autoCollapseThinking = autoCollapseThinking,
                    onClick = onTogglePeek,
                    onLongClick = { menuOpen = true },
                    onOpenImage = onOpenImage,
                    onRetry = onRetry,
                    onStickerActions = openStickerActions,
                    onStickerPreview = { preview = it },
                    pressListener = pressListener,
                    onFoldToggle = onFoldToggle,
                    onOpenReference = onOpenReference,
                    onOpenMutation = onOpenMutation,
                )
            }
        } else when (message.role) {
            MessageRole.USER -> UserBubble(
                message = message,
                interactive = actionable,
                // 点一下就进「修改输入」（对齐官方入口习惯）
                onClick = onEdit,
                onLongClick = { menuOpen = true },
                onOpenImage = onOpenImage,
                onStickerActions = openStickerActions,
                onStickerPreview = { preview = it },
                pressListener = pressListener,
                onFoldToggle = onFoldToggle,
            )

            MessageRole.ASSISTANT -> AssistantBlock(
                message = message,
                interactive = actionable,
                autoCollapseThinking = autoCollapseThinking,
                // 点一下 = 看这条是谁写的、占多少 token（再点收起）
                onClick = onTogglePeek,
                onLongClick = { menuOpen = true },
                onOpenImage = onOpenImage,
                onRetry = onRetry,
                onStickerActions = openStickerActions,
                onStickerPreview = { preview = it },
                pressListener = pressListener,
                // 与用户气泡同一条补偿：展开思考内容时"上方固定、向下展开"
                onFoldToggle = onFoldToggle,
                onOpenReference = onOpenReference,
                onOpenMutation = onOpenMutation,
            )
        }

        message.pendingImageProposal?.let { proposal ->
            PendingImageConfirmCard(
                proposal = proposal,
                onConfirm = onConfirmImageProposal,
                onDismiss = onDismissImageProposal,
            )
        }
        message.imageDirectionProposal?.let { proposal ->
            ImageDirectionsCard(
                proposal = proposal,
                enabled = actionable,
                onSelect = onSelectImageDirection,
            )
        }

        menu()

        /*
         * 用户消息**不放操作栏** —— 一个气泡下面挂一排图标太吵。
         * 点气泡即可编辑、长按有菜单。只有存在多个版本时，才补一个
         * 极简的 `‹ 2/3 ›`，否则旧版本在界面上就彻底够不着了。
         */
        if (actionable && isUser && message.variantCount > 1) {
            Spacer(Modifier.size(MessageGap))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                VariantSwitcher(
                    index = message.variantIndex,
                    count = message.variantCount,
                    onChange = onVariantChange,
                )
            }
        }

        if (actionable && !isUser && message.imageGeneration?.managedReply == true && message.variantCount > 1) {
            VariantSwitcher(index = message.variantIndex, count = message.variantCount, onChange = onVariantChange)
        }

        /*
         * 操作栏（demo `.tools`）：完整一排只给最后一条回复；更早的回复只在
         * 有多个版本（要能切）或被点开看元信息时露出对应那一小截，其余走长按菜单。
         */
        if (actionable && !isUser && message.imageGeneration?.managedReply != true &&
            (isLast || message.variantCount > 1 || peeked)
        ) {
            Spacer(Modifier.size(ToolsTopGap))
            MessageActions(
                message = message,
                full = isLast,
                peeked = peeked,
                canContinue = canContinue,
                speaking = speakingId == message.id,
                speechLoading = speechLoadingId == message.id,
                onCopy = onCopy,
                onRegenerate = onRegenerate,
                onContinue = onContinue,
                onSpeak = onSpeak,
                onVariantChange = onVariantChange,
            )
        }
    }
}

/**
 * 用户消息：右对齐浅蓝气泡，黑字。最大宽度约屏宽 82%。
 *
 * 交互（点击进编辑 / 长按出菜单）挂在**气泡自己**身上，且 `clip` 在
 * `combinedClickable` **之前** —— 水波纹才会被裁成气泡的形状。
 * 之前把点击挂在整行 `fillMaxWidth()` 的 Box 上，水波纹横贯全屏，
 * 和气泡形状完全对不上。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun UserBubble(
    message: UiMessage,
    modifier: Modifier = Modifier,
    interactive: Boolean = true,
    onClick: () -> Unit = {},
    onLongClick: () -> Unit = {},
    onOpenImage: (Attachment) -> Unit = {},
    menu: @Composable () -> Unit = {},
    /** 旁听落点用（不消费事件），菜单据此跟手弹出。 */
    pressListener: Modifier = Modifier,
    /** 用户展开 / 收起这条气泡时调用 —— 原样转达给外层（见 `MessageList` 的 `onFoldToggle`）。 */
    onFoldToggle: () -> Unit = {},
    onStickerActions: ((AlieSticker) -> Unit)? = null,
    onStickerPreview: ((AlieSticker) -> Unit)? = null,
) {
    val colors = LocalChatColors.current

    val parsed = rememberStickerMessage(message.content)
    Column(modifier = modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        /*
         * ⚠️ 这里**不能用 `clip`** —— 见设计文档 §31。
         *
         * `clip` 会给气泡挂一层**带裁剪的图形层**。超长消息的气泡能有几十万像素高，
         * 一旦超过平台的图形层上限，这层就废了：内容照画，
         * **命中测试却只认到某个高度为止** —— 表现正是"气泡上半能点、下半点不动"，
         * 长按同样没反应。
         *
         * 实测（1 万行刻度消息，13.6 万 px 深处）：
         * `clip` 在 → 点不动；去掉 `clip` → 立刻点得动；只去水波纹 → 仍点不动。
         * 也就是说：**凶手是裁剪层，水波纹是清白的。**
         *
         * 形状改由 `background(color, shape)` 画 —— 画一个圆角矩形，**不产生图形层**，
         * 视觉与 `clip` 完全一致。按压反馈同理：水波纹要靠 `clip` 才能裁成圆角，
         * 于是换成**按下时铺一层同形状的浅色** —— 形状天然正确，也不需要层。
         */
        val interaction = remember { MutableInteractionSource() }
        val pressed by interaction.collectIsPressedAsState()
        if (parsed?.pure != true || message.attachments.isNotEmpty()) Box(
            modifier = Modifier
                .maxBubbleWidth(0.82f)
                // demo `.bub.hl`：从引用卡片跳过来时外面闪一圈
                .highlightRing(UserShape, LocalHighlightedMessageId.current == message.id)
                // demo `.u .bub.sk`：右下角收尖的手绘气泡 + 硬投影 + 灰蓝蜡笔描边
                .hardShadow(UserShape)
                .crayonFill(
                    if (pressed) lerp(colors.userBubble, colors.onUserBubble, 0.07f) else colors.userBubble,
                    UserShape,
                )
                .crayonBorder(UserShape, colors.userBubbleLine, seed = bubbleBorderSeed(message.id))
                .then(pressListener)
                .combinedClickable(
                    interactionSource = interaction,
                    indication = null,
                    enabled = interactive,
                    onClick = onClick,
                    onLongClick = onLongClick,
                )
                .padding(horizontal = 16.dp, vertical = 9.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                /*
                 * 附件排在文字**上面**：图片是"我给它看的东西"，
                 * 文字是"我要说的话"，从上往下读正好是这个顺序。
                 *
                 * 图片自己带点击（放大查看），会吃掉这一下 ——
                 * 不会顺手把整条消息带进编辑态。
                 */
                MessageAttachments(
                    attachments = message.attachments,
                    onOpenImage = onOpenImage,
                    inUserBubble = true,
                )
                MessageStickerBody(message.content, parsed, message.id, interactive, onStickerActions, onStickerPreview) { text ->
                    if (text.isNotBlank()) UserBubbleText(text, message.id, onFoldToggle)
                }
            }
        }
        MessageStickerTrail(parsed, message.id, true, interactive, onStickerActions, onStickerPreview)
        menu()
    }
}

@Composable
private fun UserBubbleText(content: String, messageId: String, onFoldToggle: () -> Unit) {
    val colors = LocalChatColors.current
    val fadePx = with(LocalDensity.current) { UserBubbleFadeRadius.toPx() }
    var expanded by remember(messageId) { mutableStateOf(false) }
    var folded by remember(messageId) { mutableStateOf(false) }
    val chunks = remember(content) { textChunks(content) }

    Box {
        /*
         * 收起态：正文往**右下角**化开。
         *
         * 正文是按 `maxLines` **硬裁**的，不加这层就能看到一条齐刷刷的断口；
         * 以右下角为圆心做径向渐变，正好把断口那一段"吃掉"，
         * 同时让视线顺着往右读，暗示"还有下文"。
         *
         * ⚠️ **层级是这里唯一要紧的事。** 渐隐必须画在
         * **只包正文的这个 Column** 上 —— 它的下一个兄弟才是右下角那个箭头，
         * 于是箭头天然压在遮罩上方。
         *
         * 早先把它画到外面那层 Column（同时装着正文和箭头）上，就错了：
         * `drawWithContent` 在**所有后代之后**绘制，箭头也被一起盖住。
         * 兄弟先后顺序只在**同一层**里作数，跨层不成立 —— 这正是踩的那一脚。
         */
        Column(
            modifier = Modifier
                /*
                 * 展开 / 缩回的动画。
                 *
                 * 挂在这一层（正文容器）上：外层气泡尺寸跟着它走，
                 * 于是整条气泡平滑地长高 / 收回。
                 *
                 * `animateContentSize` 只是把**量出来的尺寸**做插值并裁剪，
                 * 文字本身不重排 —— 所以 20 万字也是一次"掀开"，
                 * 而不是让眼睛去追一段疯狂滚动的文字。
                 *
                 * ⚠️ **只在可折叠的长消息上挂**：普通消息的高度不需要插值，
                 * 而高度被插值意味着列表在动画期间反复重锚 —— 那是另一种"跳"。
                 */
                .then(
                    if (folded) {
                        Modifier.animateContentSize(
                            animationSpec = tween(
                                durationMillis = FoldAnimMs,
                                easing = MotionEasing,
                            ),
                        )
                    } else {
                        Modifier
                    },
                )
                .then(
                if (folded && !expanded) {
                    val bubbleColor = colors.userBubble
                    Modifier.drawWithCache {
                        val fadeBrush = Brush.radialGradient(
                            colors = listOf(bubbleColor, Color.Transparent),
                            center = Offset(size.width, size.height),
                            radius = fadePx,
                        )
                        onDrawWithContent {
                            drawContent()
                            drawRect(brush = fadeBrush)
                        }
                    }
                } else {
                    Modifier
                },
            ),
        ) {
            if (expanded) {
                /*
                 * 展开态：切成多块。
                 * 外面套一个**无间距**的 Column —— 外层那个
                 * `spacedBy(8.dp)` 是给"附件 ↔ 正文"用的，
                 * 块之间加间距会凭空多出一堆空行。
                 */
                chunks.forEach { chunk ->
                    Text(
                        text = chunk,
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.onUserBubble,
                    )
                }
            } else {
                /*
                 * ⚠️ 收起态这个 `Text` **必须始终被组合**。
                 *
                 * 它的 `onTextLayout` 是唯一能判定"是否超行"的
                 * 信号源。先前把它放在 `if (folded)` 里，
                 * 而 `folded` 初始为 false —— 于是这个 Text
                 * 永远不会被组合、`folded` 永远是 false，
                 * 折叠功能**从来没生效过**（一个自锁的死循环）。
                 */
                Text(
                    text = content,
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onUserBubble,
                    maxLines = UserBubbleCollapsedLines,
                    overflow = TextOverflow.Clip,
                    onTextLayout = { folded = it.didOverflowHeight },
                )
            }
        }

        if (folded) {
            /*
             * 右下角折叠按钮：**半透明胶囊**。
             *
             * 用半透明而不是实心底 —— 实心圆贴在气泡角上像一块硬片，太丑；
             * 半透明让下面的气泡与淡出的正文透出来，边缘自然化开。
             *
             * ⚠️ 但它必须有底色（哪怕半透明）：右下角正是渐隐最深的地方，
             * 只剩一根线的话会糊在淡出的文字里，看着像被盖住。
             * 它在渐隐**之后**绘制（是渐隐那一层的下一个兄弟），所以压在遮罩上方。
             */
            Box(modifier = Modifier.align(Alignment.BottomEnd)) {
                IconCircleButton(
                    icon = if (expanded) AppIcons.ChevronUp else AppIcons.ChevronDown,
                    contentDescription = if (expanded) stringResource(R.string.md_collapse) else stringResource(R.string.msg_expand_all),
                    onClick = {
                        expanded = !expanded
                        // 先通知外层别跟底，否则展开的高度立刻被吃掉、按钮跑掉
                        onFoldToggle()
                    },
                    size = UserBubbleFoldButtonSize,
                    width = UserBubbleFoldButtonWidth,
                    shape = PillShape,
                    iconSize = 14.dp,
                    background = colors.card.copy(alpha = 0.72f),
                    tint = colors.processText,
                )
            }
        }
    }
}

private fun Modifier.maxBubbleWidth(fraction: Float): Modifier = layout { measurable, constraints ->
    val width = if (constraints.hasBoundedWidth) (constraints.maxWidth * fraction).roundToInt() else constraints.maxWidth
    val bubble = measurable.measure(constraints.copy(minWidth = 0, maxWidth = width))
    layout(bubble.width, bubble.height) { bubble.placeRelative(0, 0) }
}

/**
 * AI 消息：左对齐、无气泡，过程面板 + 正文。
 *
 * 长按出菜单，水波纹裁成圆角块（不再是整行矩形）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AssistantBlock(
    message: UiMessage,
    modifier: Modifier = Modifier,
    interactive: Boolean = true,
    onClick: () -> Unit = {},
    onLongClick: () -> Unit = {},
    onOpenImage: (Attachment) -> Unit = {},
    onRetry: () -> Unit = {},
    menu: @Composable () -> Unit = {},
    pressListener: Modifier = Modifier,
    /**
     * 用户展开 / 收起思考面板时调用 —— 原样转达给 `ChatScreen`（见 `MessageList` 的同名参数）。
     */
    onFoldToggle: () -> Unit = {},
    /** 思考内容是否自动收起；见 `MessageList` 的同名参数。 */
    autoCollapseThinking: Boolean = true,
    onOpenReference: (com.simplechat.app.net.LocalReference) -> Unit = {},
    onOpenMutation: (com.simplechat.app.net.MemoryMutation) -> Unit = {},
    liveMemoryUndoOperations: Map<String, String> = emptyMap(),
    liveMemoryIds: Set<String> = emptySet(),
    undoneOperationIds: Set<String> = emptySet(),
    onStickerActions: ((AlieSticker) -> Unit)? = null,
    onStickerPreview: ((AlieSticker) -> Unit)? = null,
) {
    // 搜索行可能直到回复结束才首次挂载；只记住这次挂载期间显示过的流式回复。
    var replyWasStreaming by remember(message.id) { mutableStateOf(message.streaming) }
    if (message.streaming && !replyWasStreaming) SideEffect { replyWasStreaming = true }

    // Keep an explicit user choice across stream deltas and the arrival of search blocks.
    var reasoningExpansion by remember(message.id, autoCollapseThinking) { mutableStateOf<Boolean?>(null) }
    val hasReasoning = !message.reasoning.isNullOrBlank()
    val hasOpaqueThinkingRunning = message.status == MessageStatus.STREAMING &&
        !message.reasoningDone &&
        message.reasoningTimerStartedAt != null &&
        !hasReasoning &&
        message.historyLookupStatus == null &&
        message.memoryToolStatus == null
    val hasOpaqueThinkingDone = !hasReasoning &&
        message.reasoningSeconds != null &&
        (message.content.isNotBlank() || message.status == MessageStatus.DONE)
    val hasThinkingPanel = hasReasoning || hasOpaqueThinkingRunning || hasOpaqueThinkingDone

    /*
     * 扩展通道的回复带**内容块时间线**，渲染成「思考 / 搜索 / 浏览 / 正文」的交错结构；
     * OpenAI 通道与老数据的 `timeline` 为空，继续走原来的「思考栏 + 正文」。
     *
     * 两条路并存而不是二选一替换：老会话还得能看，而 OpenAI 通道本来就产不出
     * 搜索块 —— 强行统一只会让老消息丢内容。
     */
    val renderBlocks = remember(message.timeline) {
        message.timeline.filterNot(::isReceiptCarrierBlock)
    }
    val mutations = remember(message.timeline) { memoryMutations(message.timeline) }
    val (prefixBlocks, tailTextBlocks) = remember(renderBlocks) {
        splitTimelineBlocks(renderBlocks)
    }
    val timelinePrefix = remember(prefixBlocks, message.streaming) {
        buildTimelinePrefix(prefixBlocks, message.streaming)
    }
    val timeline = remember(renderBlocks.isEmpty(), timelinePrefix, tailTextBlocks) {
        if (renderBlocks.isEmpty()) null else timelinePrefix.withTailText(tailTextBlocks)
    }
    val collapseSearchThinking = message.collapseSearchThinking ||
        (timeline?.hasToolUse == true && (hasReasoning || timeline.steps.any { it is TimelineStep.Thinking }))
    val reasoningExpanded = reasoningExpansion ?: (!autoCollapseThinking && !collapseSearchThinking)
    // Before local tools arrive, use the same foldable panel as the eventual search timeline.
    // 不携带正文字符串：流式正文每 32ms 增长时 TimelineStepsState 保持相等，TimelinePanel 整块跳过重组。
    val displayThinkingMillis = timeline?.let {
        stableTimelineThinkingMillis(it, message.streaming, message.reasoningTimerStartedAt)
    }
    val processStepsState = if (timeline != null) {
        remember(
            timeline.steps,
            timeline.hasAnswer,
            displayThinkingMillis,
            timeline.hasPendingSearch,
            timeline.needsSearchFallback,
        ) {
            timeline.toStepsState().let { state ->
                if (state.thinkingMillis == displayThinkingMillis) state
                else state.copy(thinkingMillis = displayThinkingMillis)
            }
        }
    } else if (collapseSearchThinking && hasReasoning) {
        remember(
            message.id,
            message.reasoning,
            message.reasoningStreaming,
            message.content.isNotBlank(),
            message.reasoningSeconds,
        ) {
            TimelineStepsState(
                steps = listOf(
                    TimelineStep.Thinking(
                        key = "thinking-${message.id}",
                        text = message.reasoning.orEmpty(),
                        active = message.reasoningStreaming,
                    ),
                ),
                hasAnswer = message.content.isNotBlank(),
                thinkingMillis = message.reasoningSeconds?.times(1000),
                hasPendingSearch = false,
                needsSearchFallback = false,
            )
        }
    } else null
    /** 当前打开的来源列表；null 表示不显示弹窗。 */
    var sourceSheet by remember { mutableStateOf<List<SourceRef>?>(null) }

    /*
     * 正文：扩展通道走时间线推出来的那份（含引用角标），其余直接就是 `content`。
     * 流式时先展示时间线正文，定稿后再把角标连到最终来源。
     */
    val answerText = timeline?.answer ?: message.content
    val previousWebBlocks = LocalPreviousWebBlocks.current
    val webSources = if (previousWebBlocks != null && timeline?.sources.isNullOrEmpty() &&
        remember(answerText, renderBlocks, message.streaming) {
            needsPreviousWebSources(answerText, renderBlocks, message.streaming)
        }
    ) {
        val blocks = previousWebBlocks.value
        remember(blocks) {
            if (blocks.isEmpty()) emptyList() else buildTimelineView(blocks, streaming = false).sources
        }
    } else timeline?.sources.orEmpty()
    val rawAnswer = if (message.streaming || webSources.isEmpty()) answerText else {
        remember(answerText, webSources) { resolveCitationLinks(answerText, webSources) }
    }
    val availableLocalSources = remember(message.timeline) { localReferences(message.timeline) }
    val citedSources = remember(rawAnswer, availableLocalSources, message.streaming) {
        if (message.streaming) emptyList() else referencedLocalSources(rawAnswer, availableLocalSources)
    }
    val answer = remember(rawAnswer, citedSources, availableLocalSources, message.status, message.stopReason, message.streaming) {
        message.visibleStickerText(
            resolveLocalCitationLinks(
                markdown = rawAnswer,
                cited = citedSources,
                streaming = message.streaming,
                available = availableLocalSources,
            ),
        )
    }

    /*
     * ⚠️ 同样**不能用 `clip`** —— 见 `UserBubble` 上方与设计文档 §31。
     * AI 回复也可能很长，一层带裁剪的图形层同样会让下半部分点不动。
     * 按压反馈改用「按下时给同形状的背景上色」，不产生图形层。
     */
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val colors = LocalChatColors.current
    val parsed = rememberStickerMessage(answer, message.streaming, singleTrailing = true)
    val hasBubble = parsed?.pure != true || message.attachments.isNotEmpty() ||
        hasThinkingPanel || processStepsState?.hasSteps == true || citedSources.isNotEmpty() ||
        mutations.isNotEmpty() ||
        !timeline?.sources.isNullOrEmpty() || message.historyLookupStatus != null ||
        message.memoryToolStatus != null || message.errorMessage != null
    Column(modifier = modifier.fillMaxWidth()) {
    // demo `.a .bub.sk`：最宽 88%，左上角收尖；过程、图、正文、引用都装在这一个气泡里
    if (hasBubble) Column(
        modifier = Modifier
            .maxBubbleWidth(0.88f)
            .highlightRing(SketchShapes.AiBubble, LocalHighlightedMessageId.current == message.id)
            .hardShadow(SketchShapes.AiBubble)
            .crayonFill(
                if (pressed) lerp(colors.aiBubble, MaterialTheme.colorScheme.onBackground, 0.05f) else colors.aiBubble,
                SketchShapes.AiBubble,
            )
            .crayonBorder(SketchShapes.AiBubble, seed = bubbleBorderSeed(message.id), growing = message.streaming)
            .then(pressListener)
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                enabled = interactive,
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(horizontal = 15.dp, vertical = 10.dp),
    ) {
        if (message.attachments.isNotEmpty()) {
            MessageAttachments(message.attachments, onOpenImage)
            Spacer(Modifier.size(8.dp))
        }
        val hasProcessBodyBelow = answer.isNotEmpty() ||
            message.historyLookupStatus != null ||
            message.memoryToolStatus != null ||
            mutations.isNotEmpty() ||
            citedSources.isNotEmpty() ||
            (timeline != null && shouldShowSourcesStrip(timeline, message.streaming)) ||
            message.errorMessage != null
        if (processStepsState != null && processStepsState.hasSteps) {
            CompositionLocalProvider(
                LocalSearchPlaybackScope provides message.id,
                LocalReplyWasStreaming provides (message.streaming || replyWasStreaming),
            ) {
                TimelinePanel(
                    state = processStepsState,
                    reasoningTimerStartedAt = message.reasoningTimerStartedAt,
                    streaming = message.streaming,
                    expanded = reasoningExpanded,
                    collapseThinkingOnly = collapseSearchThinking,
                    onToggleExpand = {
                        reasoningExpansion = !reasoningExpanded
                        onFoldToggle()
                    },
                    onOpenSources = { sourceSheet = it },
                )
            }
            if (hasProcessBodyBelow) Spacer(Modifier.size(MessageGap))
        } else if (hasThinkingPanel) {
            ProcessPanel(
                reasoning = message.reasoning.orEmpty(),
                /*
                 * 只看**思维链**的进度，不看整条回复的进度 ——
                 * 正文一开始写，思考栏就该收起来（见 ProcessPanel 的注释）。
                 */
                reasoningStreaming = message.reasoningStreaming,
                reasoningSeconds = message.reasoningSeconds,
                reasoningTimerStartedAt = message.reasoningTimerStartedAt,
                expanded = reasoningExpanded,
                /*
                 * 一旦点开，先告诉外层"别再跟底" —— 否则展开长出来的高度
                 * 会立刻被跟底吃掉，被点的这一行标题就跑了。
                 */
                onToggleExpand = {
                    reasoningExpansion = !reasoningExpanded
                    onFoldToggle()
                },
            )
            if (hasProcessBodyBelow) Spacer(Modifier.size(MessageGap))
        }

        /*
         * 正文走 Markdown，**流式期间也是实时 Markdown**（不是纯文本降级）——
         * 两阶段渲染会让定稿那一刻整段重排，版式跳得很难看。
         *
         * 流式的开销靠两道闸压住：上游按固定节奏采样（见 `MarkdownText`），
         * 下游逐块渲染、只有尾块重解析（见 `MarkdownTextBlocks`）。
         */
        message.historyLookupStatus?.let { stage ->
            HistoryLookupRow(reading = stage == "reading")
            Spacer(Modifier.size(8.dp))
        }
        message.memoryToolStatus?.let { status ->
            MemoryToolStatusRow(status = status)
            Spacer(Modifier.size(8.dp))
        }
        if (message.historyLookupStatus == null && message.memoryToolStatus == null &&
            message.status == MessageStatus.STREAMING && message.content.isBlank() &&
            !hasThinkingPanel && renderBlocks.isEmpty()
        ) {
            ReplyPending()
        }
        val parentUriHandler = LocalUriHandler.current
        val localUriHandler = remember(parentUriHandler, citedSources, onOpenReference) {
            object : UriHandler {
                override fun openUri(uri: String) {
                    if (uri.startsWith(LocalCitationUrlPrefix, ignoreCase = true)) {
                        localCitationTarget(uri, citedSources)?.let(onOpenReference)
                    } else {
                        parentUriHandler.openUri(uri)
                    }
                }
            }
        }
        CompositionLocalProvider(LocalUriHandler provides localUriHandler) {
            MessageStickerBody(answer, parsed, message.id, interactive, onStickerActions, onStickerPreview) { text ->
                MarkdownWithMath(content = text, streaming = message.streaming)
            }
        }
        if (mutations.isNotEmpty()) {
            Spacer(Modifier.size(8.dp))
            AssistantMemoryMutationSection(
                mutations = mutations,
                onOpenMutation = onOpenMutation,
                fallbackUndoOperations = liveMemoryUndoOperations,
                fallbackLiveMemoryIds = liveMemoryIds,
                fallbackUndoneOperationIds = undoneOperationIds,
            )
        }
        if (citedSources.isNotEmpty()) {
            Spacer(Modifier.size(10.dp))
            LocalReferenceCards(citedSources, onOpenReference)
        }

        // 正文下方的来源条：与正文角标同一套编号，两条路都能点开；搜索进行中或未出正文前不提前剧透
        if (timeline != null && shouldShowSourcesStrip(timeline, message.streaming)) {
            Spacer(Modifier.size(10.dp))
            SourcesStrip(
                sources = timeline.sources,
                onOpenSources = { sourceSheet = it },
                onFoldToggle = onFoldToggle,
            )
        }

        sourceSheet?.let { sources ->
            SourceSheet(sources = sources, onDismiss = { sourceSheet = null })
        }

        message.errorMessage?.let { error ->
            Spacer(Modifier.size(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = error,
                    style = MaterialTheme.typography.labelMedium,
                    color = LocalChatColors.current.danger,
                    modifier = Modifier.weight(1f),
                )
                /*
                 * 重试按钮**无条件**出现，不做"可重试才显示"的判断。
                 *
                 * `StreamEvent.retryable` 判断的是传输层值不值得自动重试，
                 * 而这里是用户在**手动**点 —— 联网恢复了、API Key 改对了、
                 * 换了个模型，任何一种都可能让刚才的错误不再发生。
                 * 按 retryable 藏起来反而会把路堵死。
                 */
                Spacer(Modifier.size(10.dp))
                CapsuleButton(
                    text = stringResource(R.string.action_retry),
                    onClick = onRetry,
                    leadingIcon = AppIcons.Refresh,
                )
            }
        }

    }
    MessageStickerTrail(parsed, message.id, false, interactive, onStickerActions, onStickerPreview)
    menu()
    }
}

@Composable
private fun AssistantMemoryMutationSection(
    mutations: List<com.simplechat.app.net.MemoryMutation>,
    onOpenMutation: (com.simplechat.app.net.MemoryMutation) -> Unit,
    fallbackUndoOperations: Map<String, String>,
    fallbackLiveMemoryIds: Set<String>,
    fallbackUndoneOperationIds: Set<String>,
) {
    val live = LocalLiveMemoryMutations.current?.value
    MemoryMutationPills(
        mutations = mutations,
        onOpen = onOpenMutation,
        liveMemoryUndoOperations = live?.undoOperations ?: fallbackUndoOperations,
        liveMemoryIds = live?.memoryIds ?: fallbackLiveMemoryIds,
        undoneOperationIds = live?.undoneOperationIds ?: fallbackUndoneOperationIds,
    )
}

/**
 * 消息下方操作栏（demo `.tools`）：复制 / 重新生成 / 续写 / 朗读，多版本时 `‹ n/m ›`。
 * 编辑、分支、删除不上这一排 —— 长按菜单里都有，demo 也只放这三四个。
 */
@Composable
private fun MessageActions(
    message: UiMessage,
    /** false = 只放版本切换和元信息（不是最后一条回复）。 */
    full: Boolean,
    peeked: Boolean,
    canContinue: Boolean,
    speaking: Boolean,
    speechLoading: Boolean = false,
    onCopy: () -> Unit,
    onRegenerate: () -> Unit,
    onContinue: () -> Unit,
    onSpeak: () -> Unit,
    onVariantChange: (Int) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ToolGap),
    ) {
        if (full) {
            ToolButton(AppIcons.Copy, stringResource(R.string.action_copy), onCopy)
            if (message.role == MessageRole.ASSISTANT) {
                ToolButton(AppIcons.Refresh, stringResource(R.string.msg_regenerate), onRegenerate)
                // 续写紧挨着「重新生成」：两者是同一件事的两个方向（重来 / 接着写）
                if (canContinue) {
                    ToolButton(AppIcons.Play, stringResource(R.string.msg_continue), onContinue)
                }
                // 朗读：进行中换成停止图标（等待云端合成时显示细圆环），按同一下即停。
                // 暂时下线时整颗按钮不出现（见 ReadAloudEnabled）—— 留着但点了没反应更糟。
                if (ReadAloudEnabled) {
                    ToolButton(
                        icon = if (speaking) AppIcons.Stop else AppIcons.Volume,
                        description = stringResource(if (speaking) R.string.tts_stop else R.string.tts_speak),
                        onClick = onSpeak,
                        loading = speaking && speechLoading,
                    )
                }
            }
        }
        if (message.variantCount > 1) {
            VariantSwitcher(
                index = message.variantIndex,
                count = message.variantCount,
                onChange = onVariantChange,
            )
        }

        /*
         * 模型名 · token 数 —— **碰一下才出现，就在按钮旁边**。
         *
         * 用 `weight(1f, fill = false)` 而不是加一个 Spacer：
         * 让它在按钮之后的**剩余宽度**里取，长模型名会自动省略号，
         * 而不是把按钮挤出屏幕。
         */
        AnimatedVisibility(
            visible = peeked,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(120)),
            modifier = Modifier.weight(1f, fill = false),
        ) {
            MessageMeta(
                message = message,
                modifier = Modifier.padding(start = 6.dp),
            )
        }
    }
}

/**
 * 「这条是谁写的、占多少 token」。
 *
 * token 数**算的是它进上下文的那部分**：正文 + 附件。
 * 思维链不计 —— 它只在本地展示，构造请求时不回传（§11.1），
 * 算进去会让这个数字与实际占用对不上。
 */
@Composable
private fun MessageMeta(message: UiMessage, modifier: Modifier = Modifier) {
    val colors = LocalChatColors.current
    val tokens = TokenEstimate.of(message.content) +
        attachmentTokenEstimate(message.attachments)

    // 老数据（v3 以前）没有 model 这一列 → 只显示 token 数，不猜一个模型填上去
    val label = listOfNotNull(
        message.model?.takeIf { it.isNotBlank() },
        "$tokens tokens",
    ).joinToString(" · ")

    Text(
        text = label,
        modifier = modifier,
        style = MaterialTheme.typography.labelSmall,
        color = colors.placeholder,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** 用户气泡形状（demo `.u .bub` 的 `22px 20px 8px 22px / 20px 22px 8px 20px`）。 */
private val UserShape = SketchShapes.UserBubble

/** 消息与消息之间（demo `.row{margin-bottom:14px}`）。 */
private val MessageRowGap = 14.dp

/** 气泡到操作栏（demo `.tools{margin-top:-6px}` 抵掉行距后剩 8）。 */
private val ToolsTopGap = 8.dp

/** 操作栏按钮（demo `.tools button`）：30×28、圆角 8、图标 17。 */
private val ToolButtonWidth = 30.dp
private val ToolButtonHeight = 28.dp
private val ToolIconSize = 17.dp
private val ToolGap = 4.dp
private val ToolButtonShape = RoundedCornerShape(8.dp)

/**
 * 消息内部各段之间的间距：思考栏 ↔ 正文。
 */
private val MessageGap = 12.dp

/** 用户消息收起时显示几行。超过就折叠 —— 参照官方。 */
private val UserBubbleCollapsedLines = 10

/** 折叠时右下角渐隐的半径。要够大才有"化开"的感觉，太小就成了一条硬边。 */
private val UserBubbleFadeRadius = 140.dp

/*
 * 折叠刻度（行数 / 渐隐半径 / 胶囊尺寸）见各自调用点；
 * 折叠**时长**在 `ui/common/Motion.kt` 的 `FoldAnimMs` —— 思考面板用的是同一个。
 */

/** 折叠按钮的高。比操作栏的图标按钮小一档 —— 它是挂在气泡里的，不该抢戏。 */
private val UserBubbleFoldButtonSize = 22.dp

/** 折叠按钮的宽。比高宽出一截 —— 做成**胶囊**，不是圆。 */
private val UserBubbleFoldButtonWidth = 40.dp

/** demo `.tools button`：平时透明，按下垫一块输入框底色；不铺水波纹。 */
@Composable
private fun ToolButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    loading: Boolean = false,
) {
    val colors = LocalChatColors.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Box(
        modifier = Modifier
            .size(ToolButtonWidth, ToolButtonHeight)
            .background(if (pressed) colors.fieldBackground else Color.Transparent, ToolButtonShape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClickLabel = description,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                strokeWidth = 1.8.dp,
                color = colors.processText,
            )
        } else {
            Icon(
                imageVector = icon,
                contentDescription = description,
                tint = if (enabled) colors.processText else colors.placeholder,
                modifier = Modifier.size(ToolIconSize),
            )
        }
    }
}

/** 版本切换器 `‹ 2/3 ›`，对应槽位模型的多版本。 */
@Composable
fun VariantSwitcher(
    index: Int,
    count: Int,
    onChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ToolButton(
            icon = AppIcons.ChevronLeft,
            description = stringResource(R.string.msg_variant_prev),
            onClick = { onChange(index - 1) },
            enabled = index > 0,
        )
        Text(
            text = "${index + 1}/$count",
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp),
            color = colors.processText,
            maxLines = 1,
            overflow = TextOverflow.Clip,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(min = 30.dp),
        )
        ToolButton(
            icon = AppIcons.ChevronRight,
            description = stringResource(R.string.msg_variant_next),
            onClick = { onChange(index + 1) },
            enabled = index < count - 1,
        )
    }
}

/**
 * demo `.hist`：翻以前的会话时那一行 —— 会话图标左右翻找（rummage），
 * 文字从「正在查找」换成「正在阅读」时淡入一下（`.lbl.swap`），整行扫着主题色流光。
 */
@Composable
private fun HistoryLookupRow(reading: Boolean) {
    val colors = LocalChatColors.current
    val primary = MaterialTheme.colorScheme.primary
    val motion = rememberMotionEnabled()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Icon(
            imageVector = AppIcons.MessageCircle,
            contentDescription = null,
            tint = primary,
            modifier = Modifier.size(15.dp).rummage(),
        )
        AnimatedContent(
            targetState = reading,
            transitionSpec = {
                if (motion) fadeIn(tween(300)) togetherWith fadeOut(tween(120))
                else fadeIn(tween(0)) togetherWith fadeOut(tween(0))
            },
            label = "historyLookup",
        ) { isReading ->
            Text(
                text = stringResource(if (isReading) R.string.history_lookup_reading else R.string.history_lookup_searching),
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                color = colors.processText,
                modifier = Modifier.textShimmer(color = primary, active = true),
            )
        }
    }
}

/** 记忆工具调用时的轻量实时状态条（查阅 / 保存 / 遗忘），带柔和紫色流光与动画图标。 */
@Composable
private fun MemoryToolStatusRow(status: String) {
    val colors = LocalChatColors.current
    val accent = if (LocalIsDarkTheme.current) CrayonGrapeDark else CrayonGrapeLight
    val motion = rememberMotionEnabled()
    val label = when (status) {
        "reading", "searching" -> stringResource(R.string.memory_tool_reading)
        "saving", "updating" -> stringResource(R.string.memory_tool_saving)
        "deleting" -> stringResource(R.string.memory_tool_deleting)
        else -> status
    }
    Row(
        modifier = Modifier
            .background(accent.copy(alpha = 0.09f), PillShape)
            .crayonBorder(PillShape, color = accent.copy(alpha = 0.30f), width = 1.dp, seed = 63)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Icon(
            imageVector = AppIcons.Brain,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(15.dp).rummage(),
        )
        AnimatedContent(
            targetState = label,
            transitionSpec = {
                if (motion) fadeIn(tween(240)) togetherWith fadeOut(tween(120))
                else fadeIn(tween(0)) togetherWith fadeOut(tween(0))
            },
            label = "memoryToolStatus",
        ) { text ->
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                color = colors.processText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.textShimmer(color = accent, active = true),
            )
        }
    }
}
