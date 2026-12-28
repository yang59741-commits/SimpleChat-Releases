package com.simplechat.app.ui.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.ProcessTextStyle
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** 搜索行：「已阅读 N 个网页」/「搜索到 N 个网页」+ 站点缩略。 */
@Composable
internal fun SearchStep(
    step: TimelineStep.Search,
    streaming: Boolean,
    hasAnswer: Boolean,
    showSummary: Boolean,
    onOpenSources: (List<SourceRef>) -> Unit,
    onAnimatingChange: (Boolean) -> Unit = {},
) {
    /*
     * demo `.srch` 的有界状态机（SEARCHING → REVEALING → GATHERING → SUMMARY）：
     * - 历史消息、关闭系统动画或滚回已播步骤直接展示摘要；
     * - 实时流中首次挂载即 DONE（即使首段正文同帧到达）或搜索成功与回复结束同帧到达，都完整播完纸条再收拢；
     * - 纸条按站点去重且最多 4 张，多轮搜索优先展示全新站点，再用旧站点新页面补足剩余名额；
     * - 首轮收拢后同帧到达新一轮工具调用与结果时自动补播新轮纸条，不丢失全量来源与引用编号；
     * - 计数随已揭晓纸条数按比例单调推进，与纸条弹出严格同步。
     */
    val motion = rememberMotionEnabled()
    val memory = LocalSearchPlaybackMemory.current
    val scopePrefix = LocalSearchPlaybackScope.current
    val slipObserver = LocalSearchSlipObserver.current
    val latestSlipObserver by rememberUpdatedState(slipObserver)
    val memoryKey = remember(scopePrefix, step.key) {
        if (scopePrefix.isEmpty()) step.key else "$scopePrefix:${step.key}"
    }

    // 通过 rememberSaveable 保留已播记录，配合列表级 SearchPlaybackMemory 覆盖 LazyColumn / SaveableStateHolder 滚回场景
    var savedCallIds by rememberSaveable(memoryKey) { mutableStateOf<List<String>>(emptyList()) }
    var savedUrls by rememberSaveable(memoryKey) { mutableStateOf<List<String>>(emptyList()) }
    var savedSiteKeys by rememberSaveable(memoryKey) { mutableStateOf<List<String>>(emptyList()) }

    val frame = SearchPlaybackFrame(
        step = step,
        streaming = streaming,
        hasAnswer = hasAnswer,
        motion = motion,
        replyWasStreaming = LocalReplyWasStreaming.current || streaming,
    )

    val playback = remember(memoryKey) {
        val fromSaveable = SearchPlayedRecord(
            callIds = savedCallIds.toSet(),
            urls = savedUrls.toSet(),
            siteKeys = savedSiteKeys.toSet(),
        )
        val fromMemory = memory?.get(memoryKey) ?: SearchPlayedRecord()
        SearchStepPlayback(
            initialFrame = frame,
            initialPlayed = fromSaveable.merge(fromMemory),
            onPersistPlayed = { record ->
                savedCallIds = ArrayList(record.callIds)
                savedUrls = ArrayList(record.urls)
                savedSiteKeys = ArrayList(record.siteKeys)
                memory?.record(memoryKey, record)
            },
            onSlipRevealed = { source ->
                latestSlipObserver?.invoke(step.key, source)
            },
        )
    }

    SideEffect {
        playback.onFrame(frame)
    }

    val activeFrame by playback.activeFrame.collectAsState()
    val slips = playback.slipsFor(activeFrame.step)
    val phase = playback.phase
    val revealedSlips = playback.revealedSlips.coerceIn(0, slips.size)
    val roundGeneration = playback.roundGeneration
    val displayedCount = remember(memoryKey) {
        Animatable(if (phase == SearchAnimPhase.SUMMARY) step.sources.size.toFloat() else 0f)
    }

    val isAnimating = phase != SearchAnimPhase.SUMMARY
    val latestOnAnimatingChange by rememberUpdatedState(onAnimatingChange)
    DisposableEffect(memoryKey, isAnimating) {
        latestOnAnimatingChange(isAnimating)
        onDispose {
            if (isAnimating) latestOnAnimatingChange(false)
        }
    }
    DisposableEffect(memoryKey) {
        onDispose {
            playback.markDisposedIfSettling()
        }
    }

    LaunchedEffect(playback) {
        playback.run()
    }

    LaunchedEffect(playback, motion) {
        var counterJob: Job? = null
        try {
            snapshotFlow {
                playback.targetFoundCount(activeFrame.step) to playback.played.urls.size
            }
                .distinctUntilChanged()
                .collect { (target, baseCount) ->
                    counterJob?.cancel()
                    if (target <= 0) {
                        displayedCount.snapTo(baseCount.toFloat())
                    } else if (!motion) {
                        displayedCount.snapTo(target.toFloat())
                    } else {
                        counterJob = launch {
                            displayedCount.animateTo(
                                targetValue = target.toFloat(),
                                animationSpec = tween(CounterStepAnimMs, easing = FastOutSlowInEasing),
                            )
                        }
                    }
                }
        } finally {
            counterJob?.cancel()
        }
    }

    if (phase == SearchAnimPhase.SUMMARY) {
        if (showSummary) SearchSummaryRow(activeFrame.step, onOpenSources)
    } else {
        LiveSearch(
            step = activeFrame.step,
            slips = slips,
            revealedSlips = revealedSlips,
            roundGeneration = roundGeneration,
            countState = displayedCount.asState(),
            phase = phase,
            motion = motion,
        )
    }
}

/** 搜完之后（以及历史消息里）的那一行：「已阅读 N 个网页」/「搜索到 N 个网页」+ 站点缩略。 */
@Composable
private fun SearchSummaryRow(step: TimelineStep.Search, onOpenSources: (List<SourceRef>) -> Unit) {
    val colors = LocalChatColors.current
    val clickable = step.status != ToolStatus.WIP && step.sources.isNotEmpty()
    ToolRow(
        icon = AppIcons.Search,
        active = step.status == ToolStatus.WIP,
        failed = step.status == ToolStatus.FAILED,
        onClick = if (clickable) ({ onOpenSources(step.sources) }) else null,
    ) {
        when {
            step.status == ToolStatus.WIP -> {
                val query = step.queries.filter { it.isNotBlank() }.distinct().takeLast(3).joinToString(" · ")
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = stringResource(R.string.search_in_progress),
                        style = ProcessTextStyle,
                        color = colors.processText,
                    )
                    if (query.isNotBlank()) Text(
                        text = query,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.processText.copy(alpha = 0.7f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            step.status == ToolStatus.FAILED -> Text(
                text = step.failureDetail ?: stringResource(R.string.search_failed),
                style = ProcessTextStyle,
                color = colors.processText,
            )
            step.sources.isEmpty() -> Text(
                text = stringResource(
                    if (isDeepSearchKind(step.kind)) R.string.search_no_content
                    else R.string.search_message_no_content,
                ),
                style = ProcessTextStyle,
                color = colors.processText,
            )
            else -> Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = searchSummary(step),
                    style = ProcessTextStyle,
                    color = colors.processText,
                )
                SiteDots(step.sources)
            }
        }
    }
}

@Composable
private fun searchSummary(step: TimelineStep.Search): String {
    val count = step.sources.size
    return if (isDeepSearchKind(step.kind)) {
        stringResource(if (count == 1) R.string.search_found_one else R.string.search_found_many, count)
    } else {
        stringResource(if (count == 1) R.string.search_read_one else R.string.search_read_many, count)
    }
}

/** 站点缩略：最多 5 个不同站点的圆点，用域名首字母代替图标（拉图标要网络，不值当）。 */
@Composable
private fun SiteDots(sources: List<SourceRef>) {
    val colors = LocalChatColors.current
    val distinct = remember(sources) { distinctSiteDots(sources, MaxSiteDots) }
    Row(horizontalArrangement = Arrangement.spacedBy((-4).dp)) {
        distinct.forEach { source ->
            key(source.url) {
                val site = resolvedSiteLabel(source)
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(SiteColors[Math.floorMod(site.hashCode(), SiteColors.size)])
                        .border(1.dp, colors.card, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = site.firstOrNull()?.uppercase() ?: "·",
                        style = MaterialTheme.typography.labelSmall,
                        color = PaperInk,
                    )
                }
            }
        }
    }
}
