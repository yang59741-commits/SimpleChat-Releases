package com.simplechat.app.ui.chat

import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.LocalMessageBodyLines
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.common.rummage
import com.simplechat.app.ui.common.highlightRing
import com.simplechat.app.ui.common.textShimmer
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.markdown.LocalCitationUrlPrefix
import com.simplechat.app.ui.markdown.LocalReadingBodyStyle
import com.simplechat.app.ui.markdown.MarkdownWithMath
import com.simplechat.app.ui.theme.CrayonGrapeDark
import com.simplechat.app.ui.theme.CrayonGrapeLight
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import com.simplechat.app.ui.common.PillShape
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.sp
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonFill
import com.simplechat.app.ui.common.hardShadow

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
    /** 沉浸式角色扮演开启时隐藏记忆/跨会话本地引用与只读查阅状态条（保留网页引用与记忆变动撤销胶囊）。 */
    hideLocalCitations: Boolean = false,
    onOpenReference: (com.simplechat.app.net.LocalReference) -> Unit = {},
    onOpenMutation: (com.simplechat.app.net.MemoryMutation) -> Unit = {},
    liveMemoryUndoOperations: Map<String, String> = emptyMap(),
    liveMemoryIds: Set<String> = emptySet(),
    undoneOperationIds: Set<String> = emptySet(),
    onStickerActions: ((AlieSticker) -> Unit)? = null,
    onStickerPreview: ((AlieSticker) -> Unit)? = null,
    onOpenImageAt: ((Int) -> Unit)? = null,
    anchorHolder: AnchorBoundsHolder? = null,
    sideNote: (@Composable () -> Unit)? = null,
) {
    // 搜索行可能直到回复结束才首次挂载；只记住这次挂载期间显示过的流式回复。
    var replyWasStreaming by remember(message.id) { mutableStateOf(message.streaming) }
    if (message.streaming && !replyWasStreaming) SideEffect { replyWasStreaming = true }

    val memoryReadingLabel = stringResource(R.string.memory_tool_reading)
    val visibleHistoryStatus = visibleHistoryLookupStatus(message.historyLookupStatus, hideLocalCitations)
    val visibleMemoryStatus = visibleMemoryToolStatus(message.memoryToolStatus, hideLocalCitations, memoryReadingLabel)

    // Keep an explicit user choice across stream deltas and the arrival of search blocks.
    var reasoningExpansion by remember(message.id, autoCollapseThinking) { mutableStateOf<Boolean?>(null) }
    val hasReasoning = !message.reasoning.isNullOrBlank()
    val hasOpaqueThinkingRunning = message.status == MessageStatus.STREAMING &&
        !message.reasoningDone &&
        message.reasoningTimerStartedAt != null &&
        !hasReasoning &&
        visibleHistoryStatus == null &&
        visibleMemoryStatus == null && message.mcpToolStatus == null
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
    val reasoningExpanded = reasoningExpansion ?: (!autoCollapseThinking && !collapseSearchThinking && !message.reasoningStreaming)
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
    val localDisplay = remember(rawAnswer, availableLocalSources, message.streaming, hideLocalCitations) {
        localCitationDisplay(rawAnswer, availableLocalSources, message.streaming, hideLocalCitations = hideLocalCitations)
    }
    val citedSources = localDisplay.sources
    val answer = remember(localDisplay.markdown, message.status, message.stopReason, message.streaming) {
        message.visibleStickerText(localDisplay.markdown)
    }

    /*
     * ⚠️ 同样**不能用 `clip`** —— 见 `UserBubble` 上方与设计文档 §31。
     * AI 回复也可能很长，一层带裁剪的图形层同样会让下半部分点不动。
     * 按压反馈改用「按下时给同形状的背景上色」，不产生图形层。
     */
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val colors = LocalChatColors.current
    // 分段过渡，流式输出跨过阈值时底色不会闪。长文仍用分段阴影，不给整条消息加图层。
    val reading = ((answer.length - 160) / 260f).coerceIn(0f, 1f)
    val paper = if (LocalIsDarkTheme.current) Color(0xFF342C25) else Color(0xFFFCF7ED)
    val focused = LocalReadingBodyStyle.current != null
    val bubble = if (focused) colors.aiBubble else lerp(colors.aiBubble, paper, reading)
    val fill = if (pressed) lerp(bubble, MaterialTheme.colorScheme.onBackground, 0.05f) else bubble
    val shadow = colors.hardShadow
    val parsed = rememberStickerMessage(answer, message.streaming, singleTrailing = true)
    val stickerResult = message.imageGeneration?.takeIf { it.isChatSticker }
    // 聊天附件和画室分别保存结果，文件路径不同，以入库时写入的生成记录名匹配。
    val savedSticker = stickerResult?.let { record ->
        message.attachments.firstOrNull { it.isImage && (it.name == "generated-${record.id}" || it == record.image) }
    }
    val attachments = if (savedSticker == null) message.attachments else message.attachments - savedSticker
    val hasBubble = parsed?.pure != true || message.attachments.isNotEmpty() || stickerResult != null ||
        hasThinkingPanel || processStepsState?.hasSteps == true || citedSources.isNotEmpty() ||
        mutations.isNotEmpty() ||
        !timeline?.sources.isNullOrEmpty() || visibleHistoryStatus != null ||
        visibleMemoryStatus != null || message.mcpToolStatus != null || message.errorMessage != null
    Column(modifier = modifier.fillMaxWidth()) {
    // demo `.a .bub.sk`：最宽 88%，左上角收尖；过程、图、正文、引用都装在这一个气泡里
    if (hasBubble) Row(verticalAlignment = Alignment.Bottom) {
    Column(
        modifier = Modifier
            .maxBubbleWidth(if (focused) 1f else 0.88f)
            .highlightRing(SketchShapes.AiBubble, LocalHighlightedMessageId.current == message.id)
            .then(
                if (focused) Modifier.background(fill, RoundedCornerShape(14.dp))
                else Modifier
                    .hardShadow(SketchShapes.AiBubble, color = shadow.copy(alpha = shadow.alpha * (1f - .52f * reading)))
                    .crayonFill(fill, SketchShapes.AiBubble)
                    .crayonBorder(SketchShapes.AiBubble, seed = bubbleBorderSeed(message.id), growing = message.streaming),
            )
            .trackBookmarkAnchor(anchorHolder, pressListener, bodyAnchor = true)
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                enabled = interactive,
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(horizontal = 15.dp, vertical = 10.dp),
    ) {
        if (attachments.isNotEmpty()) {
            MessageAttachments(attachments, onOpenImage, onOpenImageAt = onOpenImageAt.takeIf { savedSticker == null })
            Spacer(Modifier.size(8.dp))
        }
        val hasProcessBodyBelow = answer.isNotEmpty() || stickerResult != null ||
            visibleHistoryStatus != null ||
            visibleMemoryStatus != null ||
            message.mcpToolStatus != null ||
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
        visibleHistoryStatus?.let { stage ->
            HistoryLookupRow(stage)
            Spacer(Modifier.size(8.dp))
        }
        visibleMemoryStatus?.let { status ->
            MemoryToolStatusRow(status = status)
            Spacer(Modifier.size(8.dp))
        }
        message.mcpToolStatus?.let { tool ->
            Text(stringResource(R.string.chat_mcp_running, tool), style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.size(8.dp))
        }
        if (visibleHistoryStatus == null && visibleMemoryStatus == null && message.mcpToolStatus == null &&
            message.status == MessageStatus.STREAMING && message.content.isBlank() &&
            !hasThinkingPanel && renderBlocks.isEmpty() && stickerResult == null
        ) {
            ReplyPending(message.streamStage)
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
        val previewWebCitation: (String) -> Unit = remember(webSources, parentUriHandler) {
            { url ->
                val source = webSources.firstOrNull { normalizeWebSourceUrl(it.url) == url }
                if (source != null) sourceSheet = listOf(source) else parentUriHandler.openUri(url)
            }
        }
        CompositionLocalProvider(
            LocalUriHandler provides localUriHandler,
            LocalMessageBodyLines provides anchorHolder?.bodyLines,
            com.simplechat.app.ui.markdown.LocalWebCitationPreview provides previewWebCitation,
        ) {
            MessageStickerBody(answer, parsed, message.id, interactive, onStickerActions, onStickerPreview) { text ->
                CompositionLocalProvider(com.simplechat.app.ui.markdown.LocalFormulaFadeColor provides bubble) {
                    MarkdownWithMath(content = text, streaming = message.streaming)
                }
            }
        }
        if (stickerResult != null) {
            if (answer.isNotBlank()) Spacer(Modifier.size(8.dp))
            ChatStickerResult(stickerResult, savedSticker ?: stickerResult.image)
        }
        var tailExpanded by androidx.compose.runtime.saveable.rememberSaveable(message.id) { mutableStateOf(false) }
        val collapsedMutations = remember(mutations) { mutations.take(4) }
        val collapsedSources = remember(citedSources) { collapsedLocalReferences(citedSources) }
        val hiddenMutations = mutations.size - collapsedMutations.size
        val hiddenSources = citedSources.size - collapsedSources.size
        val visibleMutations = if (tailExpanded) mutations else collapsedMutations
        val visibleSources = if (tailExpanded) citedSources else collapsedSources
        if (visibleMutations.isNotEmpty()) {
            Spacer(Modifier.size(8.dp))
            AssistantMemoryMutationSection(
                mutations = visibleMutations,
                onFoldToggle = onFoldToggle,
                onOpenMutation = onOpenMutation,
                fallbackUndoOperations = liveMemoryUndoOperations,
                fallbackLiveMemoryIds = liveMemoryIds,
                fallbackUndoneOperationIds = undoneOperationIds,
            )
        }
        if (visibleSources.isNotEmpty()) {
            Spacer(Modifier.size(10.dp))
            LocalReferenceCards(visibleSources, onOpenReference, showAll = true, onFoldToggle = onFoldToggle)
        }
        if (hiddenSources + hiddenMutations > 0) {
            Spacer(Modifier.size(6.dp))
            TailFoldToggleChip(
                expanded = tailExpanded,
                label = when {
                    tailExpanded -> stringResource(R.string.md_collapse)
                    hiddenMutations == 0 -> stringResource(R.string.reference_fold_expand_more, hiddenSources, citedSources.size)
                    hiddenSources == 0 -> stringResource(R.string.memory_mutation_fold_expand_more, hiddenMutations, mutations.size)
                    else -> stringResource(R.string.chat_more_references, hiddenSources + hiddenMutations)
                },
                accent = MaterialTheme.colorScheme.primary,
                onClick = {
                    onFoldToggle()
                    tailExpanded = !tailExpanded
                },
            )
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
    sideNote?.invoke()
    }
    MessageStickerTrail(
        parsed = parsed,
        seed = message.id,
        user = false,
        interactive = interactive,
        onActions = onStickerActions,
        onPreview = onStickerPreview,
        pressListener = pressListener,
        anchorHolder = anchorHolder,
        fallbackAnchor = !hasBubble,
    )
    menu()
    }
}

@Composable
private fun AssistantMemoryMutationSection(
    mutations: List<com.simplechat.app.net.MemoryMutation>,
    onFoldToggle: () -> Unit,
    onOpenMutation: (com.simplechat.app.net.MemoryMutation) -> Unit,
    fallbackUndoOperations: Map<String, String>,
    fallbackLiveMemoryIds: Set<String>,
    fallbackUndoneOperationIds: Set<String>,
) {
    val live = LocalLiveMemoryMutations.current?.value
    MemoryMutationPills(
        mutations = mutations,
        showAll = true,
        onFoldToggle = onFoldToggle,
        onOpen = onOpenMutation,
        liveMemoryUndoOperations = live?.undoOperations ?: fallbackUndoOperations,
        liveMemoryIds = live?.memoryIds ?: fallbackLiveMemoryIds,
        undoneOperationIds = live?.undoneOperationIds ?: fallbackUndoneOperationIds,
    )
}

/** 沉浸式角色扮演开启时仅隐藏跨会话检索阶段（searching/reading），保留发送前压缩等系统提示。 */
internal fun visibleHistoryLookupStatus(
    stage: String?,
    hideLocalCitations: Boolean,
): String? {
    if (stage == null) return null
    if (hideLocalCitations && (stage == "searching" || stage == "reading")) return null
    return stage
}

/** 沉浸式角色扮演开启时仅隐藏只读查阅记忆状态，保留写入/删除/便签等状态提示。 */
internal fun visibleMemoryToolStatus(
    status: String?,
    hideLocalCitations: Boolean,
    readingLabel: String,
): String? {
    if (status == null) return null
    if (hideLocalCitations && isMemoryReadOnlyStatus(status, readingLabel)) return null
    return status
}

internal fun isMemoryReadOnlyStatus(
    status: String,
    readingLabel: String,
): Boolean = status == "reading" ||
    status == "searching" ||
    status == "正在查阅记忆…" ||
    (readingLabel.isNotBlank() && status == readingLabel)

internal fun historyStatusLabel(stage: String, searching: String, reading: String): String = when (stage) {
    "searching" -> searching
    "reading" -> reading
    else -> stage
}

/** 查找旧会话时快翻，读到原文时放慢。压缩等状态直接显示传入的本地化文案。 */
@Composable
private fun HistoryLookupRow(stage: String) {
    val colors = LocalChatColors.current
    val primary = MaterialTheme.colorScheme.primary
    val motion = rememberMotionEnabled()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        HistoryLookupBook(reading = stage == "reading", color = primary)
        AnimatedContent(
            targetState = stage,
            transitionSpec = {
                if (motion) fadeIn(tween(300)) togetherWith fadeOut(tween(120))
                else fadeIn(tween(0)) togetherWith fadeOut(tween(0))
            },
            label = "historyLookup",
        ) { status ->
            Text(
                text = historyStatusLabel(
                    status,
                    searching = stringResource(R.string.history_lookup_searching),
                    reading = stringResource(R.string.history_lookup_reading),
                ),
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
