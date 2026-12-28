package com.simplechat.app.ui.chat

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.FoldAnimMs
import com.simplechat.app.ui.common.MotionEasing
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.ProcessTextStyle
import kotlinx.coroutines.flow.first

/**
 * 扩展通道的过程面板：**思考 + 工具调用**混在一条时间线上。
 *
 * 与 [ProcessPanel] 的分工很清楚：
 *
 * | | OpenAI 通道 | 扩展通道 |
 * |---|---|---|
 * | 回复形态 | 思考一段 + 正文一段 | 思考 / 搜索 / 浏览 / 正文**交错** |
 * | 面板 | [ProcessPanel]（思考栏） | 这里（时间线） |
 *
 * 普通过程在流式期间展开，正文出现后按设置收起。
 * 联网思考只折叠思考正文，流式期间也可手动展开；搜索进度和来源始终可见。
 *
 * 接收不可变且不含正文文本的 [TimelineStepsState]，流式正文每 32ms 追加字符时可整体跳过重组。
 *
 * [onOpenSources] 在用户点搜索行时调用：打开来源列表（`SourceSheet`）。
 */
@Composable
fun TimelinePanel(
    state: TimelineStepsState,
    streaming: Boolean,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onOpenSources: (List<SourceRef>) -> Unit,
    modifier: Modifier = Modifier,
    collapseThinkingOnly: Boolean = false,
    reasoningTimerStartedAt: Long? = null,
) {
    val colors = LocalChatColors.current
    val motion = rememberMotionEnabled()
    val animatingSearches = remember { mutableStateMapOf<String, Boolean>() }
    val hasAnimatingSearch = animatingSearches.values.any { it }
    val running = streaming && (!state.hasAnswer || state.hasPendingSearch)
    val hasThinking = state.steps.any { it is TimelineStep.Thinking }
    val thinkingRunning = streaming && state.steps.any { it is TimelineStep.Thinking && it.active }
    val settled = !streaming || state.hasAnswer
    // 没有标题（这一轮没思考过、或 LiveSearch 自己正在展示进度）时不折叠，直接展示步骤
    val header = if (collapseThinkingOnly && hasThinking) {
        thinkingLabel(
            running = thinkingRunning,
            seconds = state.thinkingSeconds(),
        )
    } else {
        timelineHeader(state, streaming, motion)
    }
    val showHeader = header != null
    val collapsedPeek = if (collapseThinkingOnly && streaming && !expanded) {
        state.steps.lastOrNull { it is TimelineStep.Thinking && it.active } as? TimelineStep.Thinking
    } else null

    Column(
        modifier = modifier
            .fillMaxWidth()
            // 流式期间、搜索纸条仍在播动画或关闭系统动画时禁用尺寸动画：避免追不上增量或裁切纸条
            .then(
                if (running || hasAnimatingSearch || !motion) Modifier
                else Modifier.animateContentSize(tween(FoldAnimMs, easing = MotionEasing)),
            ),
    ) {
        if (state.hasSteps && showHeader) {
            // 与 OpenAI 通道**同一个**组件、同一套措辞（见 ThinkingHeader）
            ThinkingHeader(
                label = header.orEmpty(),
                expanded = expanded,
                enabled = !running || collapseThinkingOnly || state.steps.all { it is TimelineStep.Thinking },
                onToggle = onToggleExpand,
                running = thinkingRunning,
                settled = settled,
                reasoningTimerStartedAt = reasoningTimerStartedAt,
            )
            Spacer(Modifier.size(if (collapsedPeek != null) 6.dp else 8.dp))
            // 只折叠思考的模式下，思考正文藏起来了 —— 标题下面露一行在想什么（demo `.peek`）
            if (collapsedPeek != null) {
                PeekLine(collapsedPeek.text)
                Spacer(Modifier.size(8.dp))
            }
        }

        val showSteps = collapseThinkingOnly || running || hasAnimatingSearch || expanded || !showHeader
        // A live reply can finish on a tool result. Mount its search row even if
        // automatic folding and that first result arrive in the same composition.
        if (showSteps || (motion && LocalReplyWasStreaming.current)) {
            val steps = if (showSteps) {
                visibleTimelineSteps(state, expanded, collapseThinkingOnly)
            } else {
                state.steps.filterIsInstance<TimelineStep.Search>()
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                steps.forEach { step ->
                    key(step.key) {
                        when (step) {
                            is TimelineStep.Thinking -> ThinkingStep(
                                step = step,
                                peek = step.active && streaming && !expanded,
                            )
                            is TimelineStep.Preamble -> Text(
                                text = step.markdown,
                                style = ProcessTextStyle,
                                color = colors.processText,
                            )
                            is TimelineStep.Search -> SearchStep(
                                step = step,
                                streaming = streaming,
                                hasAnswer = state.hasAnswer,
                                showSummary = showSteps,
                                onOpenSources = onOpenSources,
                                onAnimatingChange = { animating ->
                                    if (animating) {
                                        animatingSearches[step.key] = true
                                    } else {
                                        animatingSearches.remove(step.key)
                                    }
                                },
                            )
                            is TimelineStep.Open -> OpenStepRow(step, onOpenSources)
                            is TimelineStep.Find -> FindStepRow(step)
                            is TimelineStep.ReadLink -> ReadLinkStepRow(step)
                        }
                    }
                }
                if (showHeader && expanded && steps.any { it is TimelineStep.Thinking } &&
                    (!running || collapseThinkingOnly || steps.all { it is TimelineStep.Thinking })) {
                    CollapseReasoningAction(onToggleExpand)
                }
            }
        }
    }
}

/** 兼容直接传 [TimelineView] 的调用方：派生不含正文的 [TimelineStepsState]。 */
@Composable
fun TimelinePanel(
    view: TimelineView,
    streaming: Boolean,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onOpenSources: (List<SourceRef>) -> Unit,
    modifier: Modifier = Modifier,
    collapseThinkingOnly: Boolean = false,
    reasoningTimerStartedAt: Long? = null,
) {
    val state = remember(
        view.steps,
        view.hasAnswer,
        view.thinkingMillis,
        view.hasPendingSearch,
        view.needsSearchFallback,
    ) {
        view.toStepsState()
    }
    TimelinePanel(
        state = state,
        streaming = streaming,
        expanded = expanded,
        onToggleExpand = onToggleExpand,
        onOpenSources = onOpenSources,
        modifier = modifier,
        collapseThinkingOnly = collapseThinkingOnly,
        reasoningTimerStartedAt = reasoningTimerStartedAt,
    )
}

/**
 * 纯搜索且没有思考步骤时，[LiveSearch]（或静态 WIP 搜索行）自己就在展示「正在搜索 <关键词>」，
 * 不必在正上方再叠一行「正在联网搜索…」。思考发生过、或搜索失败/空结果走降级时照常显示标题。
 */
internal fun shouldSuppressSearchHeader(
    state: TimelineStepsState,
    streaming: Boolean,
    motionEnabled: Boolean,
): Boolean {
    if (!streaming || state.hasAnswer || state.needsSearchFallback) return false
    if (state.steps.any { it is TimelineStep.Thinking }) return false
    if (state.hasPendingSearch) return true
    val last = state.steps.lastOrNull()
    return motionEnabled && last is TimelineStep.Search && last.status == ToolStatus.DONE && last.sources.isNotEmpty()
}

/**
 * 折叠区标题。
 *
 * 三种状态各有自己的话：进行中要说"正在做什么"，被中断要说"停了"，
 * 有正文就说思考用时 —— 后者才是用户折叠过程之后真正想知道的量。
 */
@Composable
private fun timelineHeader(
    state: TimelineStepsState,
    streaming: Boolean,
    motionEnabled: Boolean,
): String? {
    if (shouldSuppressSearchHeader(state, streaming, motionEnabled)) return null
    if (streaming && state.hasPendingSearch) return stringResource(R.string.search_in_progress)
    if (streaming && !state.hasAnswer && state.needsSearchFallback) {
        return stringResource(R.string.search_fallback_answer)
    }
    if (state.hasAnswer) {
        val seconds = state.thinkingSeconds()
        /*
         * 有正文了：只有**真的思考过**才写「已思考（用时 N 秒）」。
         *
         * 这一轮可能压根没开思考（只有搜索），以前这里会退回"正在思考" ——
         * 于是正文都写完了，标题还挂着"正在思考"，纯属谎报。
         * 没思考过就返回 null：不显示标题，让下面的搜索/浏览行自己说话。
         */
        return seconds?.let { stringResource(R.string.thinking_done_seconds, it) }
    }
    if (!streaming) return stringResource(R.string.thinking_stopped)
    val last = state.steps.lastOrNull()
    /*
     * 思考块已经收口（服务端发过 content_block_stop）但正文还没开始 ——
     * 这时候不该再写"正在思考"，那是谎报。改成"已思考（用时 N 秒）"，
     * 与定稿后的文案一致，只是后面还会继续出现正文。
     */
    if (last is TimelineStep.Thinking && !last.active) {
        val seconds = state.thinkingSeconds()
        return if (seconds != null) {
            stringResource(R.string.thinking_done_seconds, seconds)
        } else {
            stringResource(R.string.thinking_done)
        }
    }
    return when (last) {
        is TimelineStep.Search -> when (last.status) {
            ToolStatus.WIP -> stringResource(R.string.search_in_progress)
            ToolStatus.FAILED -> stringResource(R.string.search_fallback_answer)
            ToolStatus.DONE -> if (last.sources.isEmpty()) {
                stringResource(R.string.search_fallback_answer)
            } else {
                stringResource(R.string.search_preparing_answer)
            }
        }

        is TimelineStep.Open -> stringResource(R.string.search_browsing)
        is TimelineStep.Find -> stringResource(R.string.search_browsing)
        is TimelineStep.ReadLink -> stringResource(R.string.search_reading)
        else -> stringResource(R.string.thinking_running)
    }
}

/** 思考片段：左侧圆点 + 竖线，小号正文。 */
@Composable
private fun ThinkingStep(step: TimelineStep.Thinking, peek: Boolean = false) {
    val colors = LocalChatColors.current
    if (peek) {
        // 还在想、面板没被手动展开：只露一行（demo `.peek`），不把几千字思考全摊开
        PeekLine(step.text)
        return
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .drawBehind {
                val x = if (layoutDirection == LayoutDirection.Ltr) 8.dp.toPx() else size.width - 8.dp.toPx()
                drawCircle(
                    color = if (step.active) colors.processBar else colors.processText.copy(alpha = 0.5f),
                    radius = 3.5.dp.toPx(),
                    center = Offset(x, 9.5.dp.toPx()),
                )
                val top = 17.dp.toPx()
                val height = size.height - top - 4.dp.toPx()
                if (height > 0f) drawRoundRect(
                    color = colors.processBar.copy(alpha = 0.45f),
                    topLeft = Offset(x - 1.dp.toPx(), top),
                    size = Size(2.dp.toPx(), height),
                    cornerRadius = CornerRadius(1.dp.toPx()),
                )
            }
            .padding(start = 26.dp),
    ) {
        remember(step.text) { textChunks(step.text) }.forEach { chunk ->
            Text(chunk, style = ProcessTextStyle, color = colors.processText)
        }
    }
}

/**
 * 正文下方「参考来源（N篇网页）」的展示门槛：
 * 搜索尚在进行中，或流式期间正文尚未开始时隐藏，避免在 [LiveSearch] 播动画时提前剧透总数。
 */
internal fun shouldShowSourcesStrip(timeline: TimelineView?, streaming: Boolean): Boolean =
    timeline != null &&
        timeline.sources.isNotEmpty() &&
        !timeline.hasPendingSearch &&
        (timeline.hasAnswer || !streaming)

/** 正文下方可展开的参考来源，与正文角标共用编号。 */
@Composable
fun SourcesStrip(
    sources: List<SourceRef>,
    onOpenSources: (List<SourceRef>) -> Unit,
    modifier: Modifier = Modifier,
    onFoldToggle: () -> Unit = {},
) {
    ReferenceSources(
        sources = sources,
        onOpenSources = onOpenSources,
        modifier = modifier,
        onFoldToggle = onFoldToggle,
        onOpenAll = onOpenSources,
    )
}
