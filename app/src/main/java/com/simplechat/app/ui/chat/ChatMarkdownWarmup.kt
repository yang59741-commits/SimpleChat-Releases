package com.simplechat.app.ui.chat

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.Color
import com.simplechat.app.ui.markdown.FormulaRenderer
import com.simplechat.app.ui.markdown.LocalFormulaRenderer
import com.simplechat.app.ui.markdown.MarkdownStateCacheMax
import com.simplechat.app.ui.markdown.warmMarkdownCache
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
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
    val anchor = messages.indexOfFirst { it.id == targetMessageId }
    if (anchor < 0) return markdownTailCandidates(messages)
    val selected = LinkedHashSet<UiMessage>(MarkdownWarmTailSize)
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
    return selected.toList()
}

/** 预热候选回复的正文与代码块高亮，沿用助手正文的引用处理。 */
internal suspend fun warmChatMarkdown(
    candidates: List<UiMessage>,
    maxBlocks: Int = MarkdownWarmBlockLimit,
    visited: MutableSet<String> = HashSet(),
    renderer: FormulaRenderer? = null,
    warmCodeDark: Boolean? = null,
    emphasizedColor: Color? = null,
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
            val cited = referencedLocalSources(answer, available)
            val resolved = message.visibleStickerText(
                resolveLocalCitationLinks(answer, cited, streaming = false, available = available),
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
    viewportMessageId: String?,
    renderer: FormulaRenderer?,
    warmCodeDark: Boolean,
    emphasizedColor: Color,
) = withContext(Dispatchers.Default) {
    val visited = HashSet<String>()
    val recentBlocks = warmChatMarkdown(
        markdownWarmCandidates(messages, viewportMessageId),
        visited = visited,
        renderer = renderer,
        warmCodeDark = warmCodeDark,
        emphasizedColor = emphasizedColor,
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
        )
        end = start
    }
}

@Composable
internal fun ChatMarkdownWarmup(vm: ChatViewModel, listState: LazyListState) {
    val colors = LocalChatColors.current
    // 公式排版与代码块高亮预热使用当前主题和字号，与页面共享同一缓存。
    val formulaRenderer = LocalFormulaRenderer.current
    val darkTheme = LocalIsDarkTheme.current
    SideEffect { vm.isDarkTheme = darkTheme }
    LaunchedEffect(vm, formulaRenderer, darkTheme, colors.sayText) {
        snapshotFlow {
            if (vm.switching || vm.isStreaming) null
            else vm.currentConversationId to vm.messages.toList()
        }.collectLatest { settled ->
            if (settled != null) {
                val visibleAnchor = listState.layoutInfo.visibleItemsInfo.firstOrNull()?.index
                warmActivePath(settled.second, visibleAnchor?.let { settled.second.getOrNull(it)?.id },
                    formulaRenderer, warmCodeDark = darkTheme, emphasizedColor = colors.sayText)
            }
        }
    }

    LaunchedEffect(listState, formulaRenderer, darkTheme, colors.sayText) {
        snapshotFlow {
            val anchor = listState.layoutInfo.visibleItemsInfo.firstOrNull()?.index
            if (anchor == null || listState.isScrollInProgress || vm.switching || vm.isStreaming) null
            else vm.messages.getOrNull(anchor)?.id
        }.collectLatest { anchor ->
            if (anchor != null) warmChatMarkdown(
                markdownWarmCandidates(vm.messages.toList(), anchor),
                renderer = formulaRenderer, warmCodeDark = darkTheme, emphasizedColor = colors.sayText,
            )
        }
    }
}
