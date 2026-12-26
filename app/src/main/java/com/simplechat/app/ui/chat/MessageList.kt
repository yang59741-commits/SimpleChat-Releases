package com.simplechat.app.ui.chat

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.media.isSpeechEligible
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.common.riseIn
import com.simplechat.app.ui.markdown.LocalDiagramViewport
import com.simplechat.app.ui.markdown.LocalIsListScrolling
import com.simplechat.app.ui.markdown.LocalStreamPresentation
import com.simplechat.app.ui.markdown.nextReveal
import com.simplechat.app.ui.markdown.rememberStreamPresentation
import androidx.compose.runtime.saveable.rememberSaveable
import com.simplechat.app.ui.markdown.LocalReadingBodyStyle
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.common.PillShape
import androidx.compose.foundation.clickable
import androidx.compose.material3.Icon
import androidx.compose.ui.semantics.Role
import com.simplechat.app.ui.common.crayonBorder

/**
 * 消息列表。
 *
 * 性能约定（§8）：
 * - 稳定 `key`（消息 id）
 * - 稳定 `contentType`（按角色区分），避免跨类型复用导致的重组
 *
 * 最新消息下方自动展示快捷操作栏，过往消息点按气泡后平滑展开；
 * 长按气泡则在对应位置拉出轻巧的横向纸片书签（夹手账 / 记下来 / 去画图）。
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
    @Suppress("UNUSED_PARAMETER")
    onCopy: (UiMessage) -> Unit = {},
    onRegenerate: (UiMessage) -> Unit = {},
    /** 换个模型重写：弹出所有已配置模型选择器，在同父节点下生成新版本兄弟。 */
    onRewriteWithModel: ((UiMessage) -> Unit)? = null,
    /** 继续生成：接着这条回复往下写（只有扩展通道能续，见 `ContinuePolicy`）。 */
    onContinue: (UiMessage) -> Unit = {},
    canContinue: (UiMessage) -> Boolean = { canContinueReply(it, isLastOnPath = true) },
    /** 该条回复当前是否仍在朗读有效期内（24 小时内）。 */
    canSpeak: (UiMessage) -> Boolean = { isSpeechEligible(it.createdAt) },
    /** 朗读这条回复（云端朗读）。 */
    onSpeak: (UiMessage) -> Unit = {},
    /** 忽略缓存重新合成并朗读这条回复。 */
    onRespeak: (UiMessage) -> Unit = {},
    @Suppress("UNUSED_PARAMETER")
    hasSpeechCache: suspend (UiMessage) -> Boolean = { false },
    /** 正在朗读的那条消息 id。 */
    speakingId: String? = null,
    speechNoteIds: Set<String> = emptySet(),
    onResumeSpeech: (UiMessage) -> Unit = {},
    onForgetSpeech: (UiMessage) -> Unit = {},
    /** 保留默认参数以兼容既有调用方；消息编辑 UI 入口已全面移除。 */
    @Suppress("UNUSED_PARAMETER")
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
    immersiveRoleplaySince: Long? = null,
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
    focusReading: Boolean = false,
    onRememberText: ((String) -> Unit)? = null,
    onClipText: (suspend (UiMessage, String, String, Int) -> Unit)? = null,
    onOpenImageAt: ((UiMessage, Int) -> Unit)? = null,
    onOpenBookmark: (MessageBookmarkRequest) -> Unit = {},
) {
    /*
     * 「谁被点开」。
     *
     * 点一下过往消息（AI 与用户气泡均可），平滑展开下方快捷操作栏及模型名 / token 元信息；
     * 再次点按、点别的消息或开始滚动时自动收起。最新消息的操作栏则自动展开。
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
    CompositionLocalProvider(
        LocalLiveMemoryMutations provides liveMemoryState,
        LocalReadingBodyStyle provides if (focusReading) readingBodyStyle() else null,
    ) {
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
                    // 贴纸是助手正文的附图。气泡上的重新生成和重试只针对文字回复。
                    val drawing = message.drawing
                    MessageRow(
                        modifier = Modifier.riseIn(rise),
                        message = message,
                        peeked = peekedId == message.id,
                        // 末条常驻操作栏，历史文字消息点气泡切换操作栏。
                        isLast = id == lastId,
                        /*
                         * 能不能续写由**位置 + 状态**共同决定（见 `ContinuePolicy`）。
                         * 「最后一条」在这里判最准：列表本身就是活跃路径。
                         */
                        canContinue = id == continuableId,
                        canSpeak = canSpeak,
                        speaking = speakingId == id,
                        speechNote = if (id in speechNoteIds || speakingId == id) {
                            {
                                SpeechResumeNote(
                                    messageId = id,
                                    paused = id in speechNoteIds && speakingId != id,
                                    onResume = { onResumeSpeech(message) },
                                    onDiscard = { onForgetSpeech(message) },
                                )
                            }
                        } else null,
                        autoCollapseThinking = autoCollapseThinking,
                        hideLocalCitations = message.isImmersiveReply(immersiveRoleplaySince),
                        onFoldToggle = onFoldToggle,
                        onTogglePeek = {
                            peekedId = if (peekedId == message.id) null else message.id
                        },
                        onRegenerate = { drawing?.let(onRetryImage) ?: onRegenerate(message) },
                        onRewriteWithModel = if (onRewriteWithModel != null && drawing == null) {
                            { onRewriteWithModel(message) }
                        } else null,
                        onContinue = { onContinue(message) },
                        onSpeak = { onSpeak(message) },
                        onRespeak = { onRespeak(message) },
                        onSendSticker = onSendSticker,
                        onFork = { onFork(message) },
                        onDelete = { onDelete(message) },
                        onOpenBookmark = onOpenBookmark,
                        onVariantChange = { onVariantChange(message, it) },
                        onOpenImage = { onOpenImage(message, it) },
                        onOpenImageAt = onOpenImageAt?.let { open -> { ordinal -> open(message, ordinal) } },
                        onRetry = { drawing?.let(onRetryImage) ?: onRetry(message) },
                        onUseForImage = { onUseForImage(message) },
                        onRememberText = onRememberText,
                        onClipText = onClipText,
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
internal val LocalHighlightedMessageId = compositionLocalOf<String?> { null }
internal val LocalReplyWasStreaming = compositionLocalOf { false }
internal val LocalPreviousWebBlocks = compositionLocalOf<State<List<ReplyBlock>>?> { null }

@Immutable
internal data class LiveMemoryMutationSnapshot(
    val undoOperations: Map<String, String>,
    val memoryIds: Set<String>,
    val undoneOperationIds: Set<String>,
)

internal val LocalLiveMemoryMutations = staticCompositionLocalOf<State<LiveMemoryMutationSnapshot>?> { null }

/** 将消息 id 折叠为有界确定性描边种子桶，保持相邻手绘变化同时大幅提升跨消息缓存命中率。 */
private const val BubbleSeedBuckets = 12

internal fun bubbleBorderSeed(messageId: String): Int =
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
    if (shown.historyLookupStatus != target.historyLookupStatus || shown.memoryToolStatus != target.memoryToolStatus || shown.mcpToolStatus != target.mcpToolStatus) return true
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
    canSpeak: (UiMessage) -> Boolean,
    speaking: Boolean,
    speechNote: (@Composable () -> Unit)?,
    autoCollapseThinking: Boolean,
    hideLocalCitations: Boolean = false,
    onTogglePeek: () -> Unit,
    onRegenerate: () -> Unit,
    onRewriteWithModel: (() -> Unit)?,
    onContinue: () -> Unit,
    onSpeak: () -> Unit,
    onRespeak: () -> Unit,
    onSendSticker: ((AlieSticker) -> Unit)?,
    onFork: () -> Unit,
    onDelete: () -> Unit,
    onOpenBookmark: (MessageBookmarkRequest) -> Unit,
    onVariantChange: (Int) -> Unit,
    onOpenImage: (Attachment) -> Unit,
    onOpenImageAt: ((Int) -> Unit)?,
    onRetry: () -> Unit,
    onUseForImage: () -> Unit,
    onRememberText: ((String) -> Unit)?,
    onClipText: (suspend (UiMessage, String, String, Int) -> Unit)?,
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
    val context = LocalContext.current
    val resources = LocalResources.current
    var selectTextOpen by remember(message.id) { mutableStateOf(false) }
    var preview by remember(message.id) { mutableStateOf<AlieSticker?>(null) }
    preview?.let { sticker ->
        StickerPreview(sticker, { preview = null }, onSendSticker?.let { send -> { send(sticker) } })
    }
    if (selectTextOpen) {
        SelectTextDialog(
            text = message.copyableText(),
            source = message.content,
            onDismiss = { selectTextOpen = false },
        )
    }
    val isUser = message.role == MessageRole.USER
    // 流式未结束时不对这条给出书签与操作栏入口，避免和落库打架
    val actionable = !message.streaming

    var excerptOpen by rememberSaveable(message.id) { mutableStateOf(false) }
    val speechEligible by remember(message, canSpeak) {
        derivedStateOf { canSpeak(message) }
    }
    if (excerptOpen && onClipText != null) {
        JournalExcerptDialog(
            text = remember(message) { message.journalExcerptText() },
            onDismiss = { excerptOpen = false },
            onSave = { excerpt, note, color ->
                onClipText(message, excerpt, note, color)
            },
        )
    }

    // 零重组记录视觉气泡边界与最近一次按压落点，供长按瞬间构造堆叠纸片书签请求
    val anchorHolder = remember(message.id) { AnchorBoundsHolder() }

    fun buildBookmarkActions(sticker: AlieSticker?): List<MessageAction> {
        val body = if (actionable && message.drawing == null && sticker == null) {
            AlieStickers.speechText(message.withoutAssistantCitations(message.visibleStickerText()))
        } else ""
        return buildList {
            if (sticker != null) {
                add(
                    MessageAction(
                        label = resources.getString(R.string.sticker_art_preview),
                        icon = AppIcons.ImageZoom,
                        shortLabel = resources.getString(R.string.bookmark_action_preview_sticker),
                        onClick = { preview = sticker },
                    ),
                )
            }
            if (body.isNotBlank()) {
                if (onClipText != null) {
                    add(TextBookmarkAction.CLIP.action(context) { excerptOpen = true })
                }
                if (onRememberText != null) {
                    add(TextBookmarkAction.REMEMBER.action(context) { onRememberText(body) })
                }
            }
            if (message.content.isNotBlank()) {
                add(TextBookmarkAction.DRAW.action(context, onUseForImage))
            }
        }
    }

    fun openBookmark(sticker: AlieSticker? = null) {
        if (!actionable) return
        val actions = buildBookmarkActions(sticker = sticker)
        if (actions.isEmpty()) return
        val bubbleRect = anchorHolder.rectInRoot
        val pressRootY = anchorHolder.pressRootY ?: bubbleRect.center.y
        onOpenBookmark(
            MessageBookmarkRequest(
                messageId = message.id,
                isUser = isUser,
                bubbleRectInRoot = bubbleRect,
                pressRootY = pressRootY,
                selectedSticker = sticker,
                actions = actions,
                seed = bubbleBorderSeed(message.id),
                shortBody = sticker == null && anchorHolder.bodyAnchor && anchorHolder.bodyLines.isShort,
            ),
        )
    }

    val openStickerActions: (AlieSticker) -> Unit = { sticker ->
        openBookmark(sticker)
    }

    // 专注阅读的气泡占满整行，音符改从气泡右下方抽出，避免盖住正文。
    val noteBelow = speechNote != null && LocalReadingBodyStyle.current != null
    val sideNote = if (noteBelow) null else speechNote
    Column(modifier = modifier.fillMaxWidth()) {
        val imageGeneration = message.drawing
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
                    sideNote = sideNote,
                    interactive = actionable,
                    autoCollapseThinking = autoCollapseThinking,
                    hideLocalCitations = hideLocalCitations,
                    onClick = onTogglePeek,
                    onLongClick = { openBookmark() },
                    onOpenImage = onOpenImage,
                    onRetry = onRetry,
                    onStickerActions = openStickerActions,
                    onStickerPreview = { preview = it },
                    onFoldToggle = onFoldToggle,
                    onOpenReference = onOpenReference,
                    onOpenMutation = onOpenMutation,
                    anchorHolder = anchorHolder,
                )
            }
        } else when (message.role) {
            MessageRole.USER -> UserBubble(
                message = message,
                interactive = actionable,
                // 超长折叠气泡先展开；未折叠或已展开时点按切换底部快捷操作栏（无编辑入口）
                onClick = onTogglePeek,
                onLongClick = { openBookmark() },
                onOpenImage = onOpenImage,
                onOpenImageAt = onOpenImageAt,
                onStickerActions = openStickerActions,
                onStickerPreview = { preview = it },
                onFoldToggle = onFoldToggle,
                anchorHolder = anchorHolder,
            )

            MessageRole.ASSISTANT -> AssistantBlock(
                message = message,
                sideNote = sideNote,
                interactive = actionable,
                autoCollapseThinking = autoCollapseThinking,
                hideLocalCitations = hideLocalCitations,
                // 点一下 = 展开/收起底部快捷操作栏与模型/token 元信息
                onClick = onTogglePeek,
                onLongClick = { openBookmark() },
                onOpenImage = onOpenImage,
                onOpenImageAt = onOpenImageAt,
                onRetry = onRetry,
                onStickerActions = openStickerActions,
                onStickerPreview = { preview = it },
                // 与用户气泡同一条补偿：展开思考内容时"上方固定、向下展开"
                onFoldToggle = onFoldToggle,
                onOpenReference = onOpenReference,
                onOpenMutation = onOpenMutation,
                anchorHolder = anchorHolder,
            )
        }

        message.pendingImageProposal?.takeUnless { it.isChatSticker }?.let { proposal ->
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

        val actionsKind = when {
            isUser -> MessageActionsKind.USER
            imageGeneration?.managedReply == true -> MessageActionsKind.MANAGED_IMAGE
            else -> MessageActionsKind.ASSISTANT
        }
        // 纯贴纸、附件和托管图片的点按用于预览，没有可点开操作栏的正文气泡。
        val hasBody = actionable && remember(message) { message.hasActionBubble() }
        val showActions = actionable && (isLast || peeked || !hasBody)
        val showBottomRow = actionable && (showActions || message.variantCount > 1 || (noteBelow && !speaking))
        val motionEnabled = rememberMotionEnabled()

        AnimatedVisibility(
            visible = showBottomRow,
            enter = if (motionEnabled) fadeIn(tween(160)) + expandVertically(tween(180)) else EnterTransition.None,
            exit = if (motionEnabled) fadeOut(tween(120)) + shrinkVertically(tween(140)) else ExitTransition.None,
        ) {
            Row(modifier = Modifier.fillMaxWidth().padding(top = ToolsTopGap)) {
                MessageActions(
                    modifier = Modifier.weight(1f),
                    message = message,
                    kind = actionsKind,
                    showActions = showActions,
                    peeked = peeked,
                    canContinue = canContinue,
                    canSpeak = speechEligible && hasBody,
                    speaking = speaking,
                    onOpenCopy = { selectTextOpen = true },
                    onRegenerate = onRegenerate,
                    onRewriteWithModel = onRewriteWithModel,
                    onContinue = onContinue,
                    onSpeak = onSpeak,
                    onRespeak = onRespeak,
                    onFork = onFork,
                    onDelete = onDelete,
                    onVariantChange = onVariantChange,
                )
                if (noteBelow) speechNote()
            }
        }
    }
}

private val UiMessage.drawing get() = imageGeneration?.takeUnless { it.isChatSticker }

internal fun UiMessage.hasActionBubble(): Boolean {
    if (drawing?.managedReply == true || content.isBlank()) return false
    if (!AlieStickers.mayContainSticker(content)) return true
    return !AlieStickers.parse(visibleStickerText(), singleTrailing = role == MessageRole.ASSISTANT).pure
}

internal fun Modifier.maxBubbleWidth(fraction: Float): Modifier = layout { measurable, constraints ->
    val width = if (constraints.hasBoundedWidth) (constraints.maxWidth * fraction).roundToInt() else constraints.maxWidth
    val bubble = measurable.measure(constraints.copy(minWidth = 0, maxWidth = width))
    layout(bubble.width, bubble.height) { bubble.placeRelative(0, 0) }
}

/** 消息与消息之间（demo `.row{margin-bottom:14px}`）。 */
private val MessageRowGap = 14.dp

/** 气泡到操作栏（demo `.tools{margin-top:-6px}` 抵掉行距后剩 8）。 */
private val ToolsTopGap = 8.dp

/**
 * 消息内部各段之间的间距：思考栏 ↔ 正文。
 */
internal val MessageGap = 12.dp
