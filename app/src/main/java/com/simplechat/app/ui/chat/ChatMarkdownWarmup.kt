package com.simplechat.app.ui.chat

import com.simplechat.app.chat.isReceiptCarrierBlock
import com.simplechat.app.chat.localReferences
import com.simplechat.app.stickers.StickerPart
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.simplechat.app.ui.markdown.FormulaRenderer
import com.simplechat.app.ui.markdown.LocalFormulaRenderer
import com.simplechat.app.ui.markdown.MarkdownStateCacheMax
import com.simplechat.app.ui.markdown.warmMarkdownCache
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MarkdownWarmTailSize = 10
// 优先保留最近回复的块，并给渲染期间的新缓存项预留空间。
private const val MarkdownWarmBlockLimit = 128
private const val MarkdownWarmCacheReserve = 32
private const val MarkdownWarmBatchSize = 8

private fun UiMessage.warmsMarkdown() = role == MessageRole.ASSISTANT && !streaming &&
    (content.isNotBlank() || timeline.isNotEmpty())

/** 只检查首屏附近的消息，按从新到旧的顺序挑选已定稿的助手回复。 */
internal fun markdownTailCandidates(messages: List<UiMessage>): List<UiMessage> =
    messages.takeLast(MarkdownWarmTailSize).asReversed().filter { it.warmsMarkdown() }

/**
 * 选出打开会话时优先预热的候选回复：
 * - 带搜索/引用跳转目标时，围绕目标消息向外辐射挑选，避免落点正中未解析的长消息/代码块导致主线程卡顿；
 * - 无跳转目标（或未命中）时退回末尾 [MarkdownWarmTailSize] 条。
 */
internal fun markdownWarmCandidates(messages: List<UiMessage>, targetMessageId: String?): List<UiMessage> {
    if (targetMessageId.isNullOrBlank()) return markdownTailCandidates(messages)
    return markdownWarmCandidatesAt(messages, messages.indexOfFirst { it.id == targetMessageId })
}

internal fun markdownWarmCandidatesAt(messages: List<UiMessage>, anchor: Int?): List<UiMessage> {
    if (anchor == null || anchor !in messages.indices) return markdownTailCandidates(messages)
    // 每个下标只访问一次，无需对含长正文、附件和时间线的整条消息求哈希。
    val selected = ArrayList<UiMessage>(MarkdownWarmTailSize)
    fun tryAdd(index: Int) {
        val msg = messages.getOrNull(index) ?: return
        if (msg.warmsMarkdown()) selected += msg
    }
    tryAdd(anchor)
    var radius = 1
    while (selected.size < MarkdownWarmTailSize && (anchor - radius >= 0 || anchor + radius < messages.size)) {
        tryAdd(anchor + radius)
        if (selected.size < MarkdownWarmTailSize) tryAdd(anchor - radius)
        radius++
    }
    return selected
}

/** 预热候选回复的正文与代码块高亮，沿用助手正文的引用处理。 */
internal suspend fun warmChatMarkdown(
    candidates: List<UiMessage>,
    maxBlocks: Int = MarkdownWarmBlockLimit,
    visited: MutableSet<String> = HashSet(),
    renderer: FormulaRenderer? = null,
    warmCodeDark: Boolean? = null,
    emphasizedColor: Color? = null,
    immersiveRoleplaySince: Long? = null,
): Int {
    if (candidates.isEmpty() || maxBlocks <= 0) return 0
    return withContext(Dispatchers.Default) {
        var remainingBlocks = maxBlocks
        for (message in candidates) {
            ensureActive()
            val blocks = message.timeline.filterNot(::isReceiptCarrierBlock)
            val answer = if (blocks.isEmpty()) {
                message.content
            } else {
                val timeline = buildTimelineView(blocks, streaming = false)
                ensureActive()
                resolveCitationLinks(timeline.answer, timeline.sources)
            }
            val available = localReferences(message.timeline)
            val resolved = message.visibleStickerText(
                localCitationDisplay(
                    answer, available, hideLocalCitations = message.isImmersiveReply(immersiveRoleplaySince),
                ).markdown,
            )
            // 与 AssistantBlock + MessageStickerBody 保持一致的贴纸剥离键，确保带贴纸回复命中预热缓存。
            val textParts = if (AlieStickers.mayContainSticker(resolved, streaming = false)) {
                AlieStickers.parse(resolved, streaming = false, singleTrailing = true)
                    .parts
                    .filterIsInstance<StickerPart.Text>()
                    .map { it.value }
            } else {
                listOf(resolved)
            }
            for (part in textParts) {
                if (remainingBlocks == 0) break
                remainingBlocks -= warmMarkdownCache(
                    content = part,
                    maxBlocks = remainingBlocks,
                    visited = visited,
                    renderer = renderer,
                    warmCodeDark = warmCodeDark,
                    emphasizedColor = emphasizedColor,
                )
            }
            if (remainingBlocks == 0) break
        }
        maxBlocks - remainingBlocks
    }
}

/** 首屏可交互后继续向前预热。按批让出后台线程，切换路径时旧任务可以取消。 */
private suspend fun warmActivePath(
    messages: List<UiMessage>,
    viewportIndex: Int?,
    renderer: FormulaRenderer?,
    warmCodeDark: Boolean,
    emphasizedColor: Color,
    immersiveRoleplaySince: Long?,
) = withContext(Dispatchers.Default) {
    val visited = HashSet<String>()
    val recentBlocks = warmChatMarkdown(
        markdownWarmCandidatesAt(messages, viewportIndex),
        visited = visited,
        renderer = renderer,
        warmCodeDark = warmCodeDark,
        emphasizedColor = emphasizedColor,
        immersiveRoleplaySince = immersiveRoleplaySince,
    )
    var remaining = MarkdownStateCacheMax - MarkdownWarmCacheReserve - recentBlocks
    var end = messages.size
    while (end > 0 && remaining > 0) {
        delay(16)
        val start = (end - MarkdownWarmBatchSize).coerceAtLeast(0)
        val candidates = messages.subList(start, end).asReversed().filter { it.warmsMarkdown() }
        remaining -= warmChatMarkdown(
            candidates, remaining, visited, renderer,
            warmCodeDark = warmCodeDark, emphasizedColor = emphasizedColor,
            immersiveRoleplaySince = immersiveRoleplaySince,
        )
        end = start
    }
}

@Composable
internal fun ChatMarkdownWarmup(vm: ChatViewModel, listState: LazyListState, covered: Boolean) {
    val colors = LocalChatColors.current
    // 公式排版与代码块高亮预热使用当前主题和字号，与页面共享同一缓存。
    val formulaRenderer = LocalFormulaRenderer.current
    val darkTheme = LocalIsDarkTheme.current
    val immersiveRoleplaySince = vm.immersiveRoleplaySince
    SideEffect { vm.isDarkTheme = darkTheme }
    if (covered) return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(vm, listState, lifecycle, formulaRenderer, darkTheme, colors.sayText, immersiveRoleplaySince) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            snapshotFlow {
                if (vm.switching || vm.isStreaming) null else vm.messages.toList()
            }.collectLatest { messages ->
                if (messages.isNullOrEmpty()) return@collectLatest
                coroutineScope {
                    val initial = listState.layoutInfo.visibleItemsInfo.firstOrNull()?.index
                    launch {
                        warmActivePath(
                            messages, initial, formulaRenderer, darkTheme, colors.sayText, immersiveRoleplaySince,
                        )
                    }
                    // 初次预热已覆盖当前视口。滚动只更新附近的消息，不重启整条路径。
                    var lastAnchor = initial
                    snapshotFlow {
                        if (listState.isScrollInProgress) null else listState.layoutInfo.visibleItemsInfo.firstOrNull()?.index
                    }.collectLatest viewport@{ anchor ->
                        if (anchor == null || anchor == lastAnchor) return@viewport
                        withContext(Dispatchers.Default) {
                            warmChatMarkdown(
                                markdownWarmCandidatesAt(messages, anchor),
                                renderer = formulaRenderer,
                                warmCodeDark = darkTheme,
                                emphasizedColor = colors.sayText,
                                immersiveRoleplaySince = immersiveRoleplaySince,
                            )
                        }
                        lastAnchor = anchor
                    }
                }
            }
        }
    }
}
