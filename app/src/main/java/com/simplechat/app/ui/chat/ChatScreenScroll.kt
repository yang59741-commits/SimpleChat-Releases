package com.simplechat.app.ui.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import com.simplechat.app.ui.common.MotionEasing
import com.simplechat.app.ui.common.rememberMotionEnabled
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/** 与侧栏收起同时淡入，慢加载才显示进度。 */
private const val SwitchFadeInMs = 100
private const val SpinnerDelayMs = 120L

/** 只给沿同一分支追加的一两条消息播入场，不在翻历史或第一次挂载时播放。 */
internal class MessageArrivals {
    private var initialized = false
    private var switching = false
    private var conversation: String? = null
    private var previousCount = 0
    private var previousTail: String? = null

    fun update(id: String?, loading: Boolean, count: Int, tail: String?, idAt: (Int) -> String): Set<String> {
        val samePath = id == conversation || (conversation == null && previousCount == 0)
        val fresh = if (initialized && !loading && !switching && samePath && count - previousCount in 1..2 &&
            (previousCount == 0 || idAt(previousCount - 1) == previousTail)
        ) {
            (previousCount until count).mapTo(mutableSetOf(), idAt)
        } else emptySet()
        initialized = true
        switching = loading
        conversation = id
        previousCount = count
        previousTail = tail
        return fresh
    }
}

internal class ChatScrollState {
    var highlightId by mutableStateOf<String?>(null)
    var detached by mutableStateOf(false)
    var pathRebuilding by mutableStateOf(false)
    var pathAnchor by mutableStateOf<Triple<Int, Int, Int>?>(null)

    // 切换版本或删除时保留操作栏位置。重新生成、重试和编辑重发则恢复跟底。
    fun anchorOnPathChange(vm: ChatViewModel, listState: LazyListState, message: UiMessage) {
        /*
         * ★ **锚点 = 发生操作那个操作栏在屏上的位置。**
         *
         * 用户对"在底部"的定义就是**操作栏可见**，而操作栏
         * （`‹ n/m › 📋 🔄 ✏️ 🗑`）就在条目**末尾**。所以这里记下
         * "目标末尾现在在屏上的 y"，重建后摆回原处。
         *
         * ⚠️ **不能锚"列表末尾"**：树模型下切到的兄弟版本**可能自己带着下游**
         * （在那个分支里继续聊过），目标就不一定是最后一条 —— 锚列表末尾会跳到
         * **对话末尾**，又是"乱跑"。
         *
         * ⚠️ **不能锚"目标的下一条"**：下游被丢掉时那条不存在，`coerceIn` 会把
         * 锚点夹回目标自己 → 视口被摆到目标的**顶边** → 超长消息"乱跑到很上面"。
         *
         * 只有"目标的末尾在屏上的 y"这一件事，对上面两种情况都成立。
         */
        val target = vm.messages.indexOfFirst { m -> m.id == message.id }
        val entry = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == target }
        pathAnchor = if (target >= 0 && entry != null) {
            Triple(target, entry.offset + entry.size, entry.size)
        } else {
            null
        }
        pathRebuilding = true
        /*
         * ★ **必须摘掉自动跟随**（`detached`）。
         *
         * 跟底循环的目标是**列表末尾**。目标不是最后一条时（树模型下切到的
         * 兄弟版本可能自带下游），两者方向不一致 —— 跟底会把刚钉好的操作栏
         * 又拽到**对话末尾**。实测现象就是"切中间那条 → 跳到很下面"。
         *
         * 最后一条永远暴露不了这个问题（它的末尾就是列表末尾），所以只拿
         * 最后一条验证会漏掉。回到「回到底部」按钮再点一下即恢复跟随。
         */
        detached = true
    }
}

internal class ChatViewport(
    val scroll: ChatScrollState,
    val listState: LazyListState,
    val messageCount: Int,
    val freshIds: Set<String>,
    val anchorStreamBatch: () -> Unit,
    val followingTail: () -> Boolean,
    val loadingConversation: Boolean,
    val replacingMessages: Boolean,
    val showLoading: State<Boolean>,
    val dissolving: State<Boolean>,
    val alpha: () -> Float,
)

@Composable
internal fun rememberChatViewport(
    vm: ChatViewModel,
    scroll: ChatScrollState,
    listState: LazyListState,
    settledConversationId: MutableState<String?>,
    messageCount: Int,
    lastMessageId: String?,
    overlayOpen: Boolean,
    scrollToLatestRequested: Boolean,
    onScrolledToLatest: () -> Unit,
): ChatViewport {
    // 引用跳转：打开被引用的会话后滚到那条消息，并让它的气泡闪一圈（demo `.bub.hl`）
    val jumpTarget = vm.messageJump
    val conversationId = vm.currentConversationId
    val switchingConversation by remember(vm) {
        derivedStateOf { vm.currentConversationId != settledConversationId.value }
    }

    val arrivals = remember(vm) { MessageArrivals() }
    val freshIds = remember(vm.currentConversationId, vm.switching, messageCount, lastMessageId) {
        Snapshot.withoutReadObservation {
            arrivals.update(vm.currentConversationId, vm.switching, messageCount, lastMessageId) { vm.messages[it].id }
        }
    }

    // 进度只覆盖实际加载，不计入淡入时间。新会话重新开始计时。
    val loadingConversation = switchingConversation && vm.switching
    val showLoading = remember(conversationId, loadingConversation) { mutableStateOf(false) }
    LaunchedEffect(conversationId, loadingConversation) {
        if (loadingConversation) {
            delay(SpinnerDelayMs)
            showLoading.value = true
        }
    }

    LaunchedEffect(scrollToLatestRequested) {
        if (scrollToLatestRequested) {
            scroll.detached = false
            listState.scrollToBottom()
            onScrolledToLatest()
        }
    }

    /*
     * 「别跟底」的状态。
     *
     * 置位（谁要求别跟）有三个来源：
     *   ① 手指把视口拖离底部（`DragInteraction.Start`）
     *   ② 切版本 / 删除的锚点（`anchorOnPathChange`）—— 用户在看某一条，不在等新内容
     *   ③ 展开 / 收起折叠块（`onFoldToggle`）—— 同理，视口要留在被他点的那一行上
     *
     * ⚠️ **解禁不能写成"只要在底部就清掉"**（本版一度就是那样，是真 bug）。
     * ②③ 都发生在**贴底**的状态下，而布局要下一帧才落定 —— 设完标记的那一帧
     * `isAtBottom()` 仍然为真，"在底部就清"会把刚设的标记当场撤销，
     * 跟底随即把视口拽回列表末尾。实测现象就是**切中间那条的分支又跑到最底下**。
     *
     * 所以解禁只有三条**明确**的路：
     *   ① 用户的手势（含惯性）**停稳后落在底部** → 他回来了，继续跟
     *   ② 点「回到底部」（见下面那个按钮）
     *   ③ 发消息 / 重新生成 / 重试 / 编辑重发 / 新对话 ——"我要看新的"
     *
     * ⚠️ 判据也不能是下标：追加那一刻下标会整体后移，会把"本来贴着底"误判成"离开了"。
     *
     * 仅手势拖动会产生 DragInteraction，程序定位不能解除阅读锚点。
     */
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is DragInteraction.Start -> scroll.detached = true
                is DragInteraction.Stop, is DragInteraction.Cancel -> {
                    // 等这一次手势（含惯性滑动）彻底停下，再看落点是不是底部
                    snapshotFlow { listState.isScrollInProgress }.first { !it }
                    if (listState.isAtBottom()) scroll.detached = false
                }
                else -> Unit
            }
        }
    }

    fun followingTail() = !scroll.detached && !scroll.pathRebuilding && !switchingConversation &&
        !vm.switching && !listState.isScrollInProgress

    val anchorStreamBatch = remember(listState, vm) {
        { if (followingTail()) listState.requestBottomForMeasure(vm.messages.lastIndex) }
    }

    // Independent size changes, e.g. an image resolving, also need a single bottom correction.
    LaunchedEffect(listState) {
        snapshotFlow { followingTail() && listState.canScrollForward }.collect { needsAnchor ->
            if (needsAnchor && followingTail()) listState.scrollToBottom()
        }
    }

    ChatMarkdownWarmup(vm, listState, covered = overlayOpen)

    /** 追加新消息后跟到底部（用户没离开时）。 */
    val replacingMessages = switchingConversation || vm.switching
    LaunchedEffect(messageCount) {
        if (replacingMessages || jumpTarget != null) return@LaunchedEffect
        if (scroll.detached) return@LaunchedEffect
        /*
         * ⚠️ **路径重建不是"来了新消息"。**
         *
         * 切版本 / 重新生成 / 编辑并重发 / 重试都会重建整条路径（旧分支的下游
         * 让位给新分支的），条数因此可能变 —— 但用户是在看/对比某一条，
         * 不是在等新内容。跟底会把他从那里甩走。
         *
         * 这个 effect 声明在下面那个"摆回锚点"的 effect **之前**，所以先跑，
         * 也就能先看到这个标记（两个 effect 在同一帧按声明顺序启动）。
         */
        if (scroll.pathRebuilding) return@LaunchedEffect
        listState.scrollToBottom()
    }

    /*
     * 路径重建后**停在原处**。
     *
     * 锚是**正序下标**（位置，不是身份）：重建后那条消息（或顶替它的那条）仍在
     * 同一个位置上 —— 切版本换的是同父的兄弟、重新生成加的是兄弟、编辑重发同理、
     * 删除则由下面那条顶上，深度都不变，它前面的那些一条没动。
     * 所以只需用**新的** size 折算成倒序下标。
     *
     * ⚠️ **必须和重建落在同一帧。** 用 `SideEffect`（组合之后、布局之前跑）
     * + `requestScrollToItem`（同一次测量里生效），而不是
     * `LaunchedEffect` + `scrollToItem`（要等下一帧）。这与键盘补偿是同一个坑，
     * 两处都用 SideEffect 在测量之前判断锚点。
     *
     * 晚一帧为什么会"乱飞"：重建后条数往往变小（切版本会把旧分支的下游整段丢掉），
     * 而 LazyList 记的是**旧的倒序下标** —— 条数一变，那个下标已经不是这条消息了
     * （被切的那条会整体前移）。于是先按错的下标画出一帧、下一帧才被拉回来，
     * 看起来就是"窜一下 / 乱飞"。同一帧摆回去，这一帧压根不会被画出来。
     */
    val pathRev = vm.pathRevision
    val appliedPathRev = remember { intArrayOf(vm.pathRevision) }
    SideEffect {
        if (pathRev == appliedPathRev[0]) return@SideEffect
        appliedPathRev[0] = pathRev
        val anchor = scroll.pathAnchor
        if (anchor == null || vm.messages.isEmpty()) return@SideEffect
        val target = anchor.first
        val safe = target.coerceIn(0, vm.messages.size - 1)
        /*
         * ★ 第一帧只求**不越界**：把目标的顶边贴到视口顶边。
         *
         * 不能用"旧高度"去估偏移 —— 新版本比旧的短很多时，那个偏移会让目标
         * **整个跑到视口之上**，LazyList 只能钳到后面的条目上
         * （实测：请求 (7, 23658) 之后视口落到 item 8；`n` 还从 8 变 10 ——
         * 切到的兄弟版本自带下游）。
         *
         * 精确位置交给下面的修正 —— 那时才能读到目标的**新高度**。
         */
        listState.requestScrollToItem(safe, 0)
    }

    /*
     * `scroll.pathRebuilding` 的复位单独留在这里，而**不是**放进上面的 SideEffect。
     *
     * 上面那个"条数变化就跟到底部"的 effect 声明在前、同一帧先跑，
     * 它要靠 `scroll.pathRebuilding == true` 来跳过跟底。`SideEffect` 在应用阶段、
     * `LaunchedEffect` 在下一帧 —— 若在 SideEffect 里就把标记清掉，
     * 等 size effect 醒来时它已经是 false，于是又跟了一次底。
     */
    LaunchedEffect(vm.pathRevision) {
        scroll.pathRebuilding = false
        /*
         * ★ 路径重建的**精确修正**：新高度要等重建后那一帧的布局才知道，
         * 而 `SideEffect` 在布局**之前**先把目标行移进视口。
         * 这里拿到新高度后把目标的末尾摆回它原来的 y。最多校正三帧。
         */
        val anchor = scroll.pathAnchor ?: return@LaunchedEffect
        val (target, endY, _) = anchor
        repeat(3) {
            withFrameNanos { }
            val info = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == target }
            if (info == null) {
                /*
                 * ★ 目标**完全不在视口里** —— 上一版就卡在这：第一帧的偏移越界，
                 * 视口落到了后面的条目上，修正从"可见条目"里找不到目标，
                 * 直接放弃，于是永远停在错的位置。
                 *
                 * 先把它拉进视口（顶边贴视口顶边），下一轮就能读到它的新高度。
                 */
                listState.scrollToItem(target, 0)
                return@repeat
            }
            val offset = (info.size - endY).coerceAtLeast(0)
            listState.scrollToItem(target, offset)
        }
    }

    // 在首次测量前定位到目标行。用超大 scrollBy 追到底会让 LazyColumn 测量所有中间行。
    val dissolve = remember(listState) {
        Animatable(if (switchingConversation && conversationId != null) 0f else 1f)
    }
    val dissolving = remember(dissolve) { derivedStateOf { dissolve.value < 0.999f } }
    if (switchingConversation && !vm.switching) {
        val target = jumpTarget?.takeIf { it.conversationId == conversationId }
        val targetIndex = target?.let { jump -> vm.messages.indexOfFirst { it.id == jump.messageId } } ?: -1
        SideEffect {
            scroll.pathAnchor = null
            scroll.pathRebuilding = false
            scroll.detached = targetIndex >= 0
            if (targetIndex >= 0) listState.requestScrollToItem(targetIndex)
            else listState.requestBottomForMeasure(messageCount - 1)
        }
    }
    val motionEnabled = rememberMotionEnabled()
    LaunchedEffect(dissolve, loadingConversation) {
        if (loadingConversation) return@LaunchedEffect
        if (switchingConversation) settledConversationId.value = conversationId
        if (dissolve.value == 1f) return@LaunchedEffect
        if (motionEnabled) dissolve.animateTo(1f, tween(SwitchFadeInMs, easing = MotionEasing))
        else dissolve.snapTo(1f)
    }

    // 搜索结果与正文引用共用同一个气泡高亮，等待会话和分支加载完成。
    LaunchedEffect(jumpTarget) {
        val target = jumpTarget ?: return@LaunchedEffect
        try {
            snapshotFlow {
                vm.currentConversationId == target.conversationId && !vm.switching && !switchingConversation
            }.first { it }
            val index = vm.messages.indexOfFirst { it.id == target.messageId }
            if (index < 0) return@LaunchedEffect
            scroll.detached = true
            listState.animateScrollToItem(index)
            scroll.highlightId = target.messageId
            delay(1900)
        } finally {
            scroll.highlightId = null
            vm.finishMessageJump(target)
        }
    }

    return ChatViewport(
        scroll, listState, messageCount, freshIds, anchorStreamBatch, ::followingTail, loadingConversation,
        replacingMessages, showLoading, dissolving, alpha = { dissolve.value },
    )
}
