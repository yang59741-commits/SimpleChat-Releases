package com.simplechat.app.ui.chat

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.data.Res
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.FoldAnimMs
import com.simplechat.app.ui.common.MotionEasing
import com.simplechat.app.ui.common.PillShape
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.lensWobble
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.common.textShimmer
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.ProcessTextStyle
import kotlinx.coroutines.delay
import kotlin.math.min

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
 * [onOpenSources] 在用户点搜索行时调用：打开来源列表（`SourceSheet`）。
 */
@Composable
fun TimelinePanel(
    view: TimelineView,
    streaming: Boolean,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onOpenSources: (List<SourceRef>) -> Unit,
    modifier: Modifier = Modifier,
    collapseThinkingOnly: Boolean = false,
) {
    val colors = LocalChatColors.current
    val running = streaming && (!view.hasAnswer || view.hasPendingSearch)
    // 没有标题（这一轮没思考过）时不折叠，直接展示步骤
    val header = if (collapseThinkingOnly && view.steps.any { it is TimelineStep.Thinking }) {
        thinkingLabel(
            running = streaming && view.steps.any { it is TimelineStep.Thinking && it.active },
            seconds = view.thinkingSeconds(),
        )
    } else timelineHeader(view, streaming)
    val showHeader = header != null
    val collapsedPeek = if (collapseThinkingOnly && streaming && !expanded) {
        view.steps.lastOrNull { it is TimelineStep.Thinking && it.active } as? TimelineStep.Thinking
    } else null

    Column(
        modifier = modifier
            .fillMaxWidth()
            // 流式期间禁用尺寸动画：动画追不上每几十毫秒一次的增量，会把最新内容裁掉
            .then(
                if (running) Modifier
                else Modifier.animateContentSize(tween(FoldAnimMs, easing = MotionEasing)),
            ),
    ) {
        if (view.hasSteps && showHeader) {
            // 与 OpenAI 通道**同一个**组件、同一套措辞（见 ThinkingHeader）
            ThinkingHeader(
                label = header.orEmpty(),
                expanded = expanded,
                enabled = !running || collapseThinkingOnly,
                onToggle = onToggleExpand,
                running = streaming && view.steps.any { it is TimelineStep.Thinking && it.active },
            )
            Spacer(Modifier.size(if (collapsedPeek != null) 6.dp else 8.dp))
            // 只折叠思考的模式下，思考正文藏起来了 —— 标题下面露一行在想什么（demo `.peek`）
            if (collapsedPeek != null) {
                PeekLine(collapsedPeek.text)
                Spacer(Modifier.size(8.dp))
            }
        }

        // Search progress and sources remain visible when only the reasoning is folded.
        if (collapseThinkingOnly || running || expanded || !showHeader) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                visibleTimelineSteps(view, expanded, collapseThinkingOnly).forEach { step ->
                    when (step) {
                        is TimelineStep.Thinking -> ThinkingStep(step, peek = step.active && streaming && !expanded)
                        is TimelineStep.Preamble -> Text(
                            text = step.markdown,
                            style = ProcessTextStyle,
                            color = colors.processText,
                        )
                        is TimelineStep.Search -> SearchStep(step, onOpenSources)
                        is TimelineStep.Open -> OpenStepRow(step)
                        is TimelineStep.Find -> FindStepRow(step)
                        is TimelineStep.ReadLink -> ReadLinkStepRow(step)
                    }
                }
            }
        }
    }
}

/**
 * 折叠区标题。
 *
 * 三种状态各有自己的话：进行中要说"正在做什么"，被中断要说"停了"，
 * 有正文就说思考用时 —— 后者才是用户折叠过程之后真正想知道的量。
 */
@Composable
private fun timelineHeader(view: TimelineView, streaming: Boolean): String? {
    if (streaming && view.hasPendingSearch) return stringResource(R.string.search_in_progress)
    if (streaming && !view.hasAnswer && view.needsSearchFallback) {
        return stringResource(R.string.search_fallback_answer)
    }
    if (view.hasAnswer) {
        val seconds = view.thinkingSeconds()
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
    val last = view.steps.lastOrNull()
    /*
     * 思考块已经收口（服务端发过 content_block_stop）但正文还没开始 ——
     * 这时候不该再写"正在思考"，那是谎报。改成"已思考（用时 N 秒）"，
     * 与定稿后的文案一致，只是后面还会继续出现正文。
     */
    if (last is TimelineStep.Thinking && !last.active) {
        val seconds = view.thinkingSeconds()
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
    Text(
        text = step.text,
        style = ProcessTextStyle,
        color = colors.processText,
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
    )
}

/** 搜索行：「已阅读 N 个网页」/「搜索到 N 个网页」+ 站点缩略。 */
@Composable
private fun SearchStep(step: TimelineStep.Search, onOpenSources: (List<SourceRef>) -> Unit) {
    /*
     * demo `.srch`：看着它搜的那一轮（第一次组合时还是 WIP）播一整套 ——
     * 放大镜晃着找 → 找到的网页一张张小纸条弹出来、计数往上跳 →
     * 停 0.52s 后纸条往左收拢「整理结果」→ 0.48s 后收成平常那一行摘要。
     * 历史消息、关了系统动画时直接是摘要行。
     */
    val motion = rememberMotionEnabled()
    val playable = remember { step.status == ToolStatus.WIP } && motion
    var finished by remember { mutableStateOf(!playable) }
    var gathering by remember { mutableStateOf(false) }
    var shown by remember { mutableIntStateOf(0) }
    val total = step.sources.size

    LaunchedEffect(playable, step.status, total) {
        if (finished) return@LaunchedEffect
        // 纸条太多时加快节奏，整串最多约 2.6s
        val interval = if (total == 0) SlipIntervalMs else (2600L / total).coerceIn(90L, SlipIntervalMs)
        while (shown < total) {
            delay(interval)
            shown++
        }
        if (step.status == ToolStatus.WIP) return@LaunchedEffect
        if (total == 0) {
            finished = true
            return@LaunchedEffect
        }
        delay(520)
        gathering = true
        delay(480L + 45L * min(total, MaxSlips))
        finished = true
    }

    if (finished) {
        SearchSummaryRow(step, onOpenSources)
    } else {
        LiveSearch(step, shown = shown, gathering = gathering)
    }
}

private const val SlipIntervalMs = 430L
private const val MaxSlips = 6
/** demo `.slip` 的 `border-radius: 9px 11px 8px 12px`。 */
private val SlipShape = SketchShape(9.dp to 9.dp, 11.dp to 11.dp, 8.dp to 8.dp, 12.dp to 12.dp)
private val SlipTilts = floatArrayOf(-4f, 3f, -2f, 5f, -3f)
private val SlipEasing = CubicBezierEasing(0.3f, 1.6f, 0.5f, 1f)

@OptIn(ExperimentalLayoutApi::class)
/** 搜索进行中：放大镜 + 「正在搜索」+ 粗体关键词；下面一排小纸条和「已找到 N 个网页」。 */
@Composable
private fun LiveSearch(step: TimelineStep.Search, shown: Int, gathering: Boolean) {
    val colors = LocalChatColors.current
    val primary = MaterialTheme.colorScheme.primary
    val query = step.queries.filter { it.isNotBlank() }.distinct().takeLast(2).joinToString(" · ")
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = AppIcons.Search,
                contentDescription = null,
                tint = primary,
                modifier = Modifier.size(15.dp).lensWobble(),
            )
            Text(
                text = stringResource(if (gathering) R.string.search_gathering else R.string.search_running_label),
                style = ProcessTextStyle,
                color = colors.processText,
                modifier = Modifier.textShimmer(color = primary, active = true),
            )
            if (query.isNotBlank()) Text(
                text = query,
                style = ProcessTextStyle.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        if (shown > 0) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(start = 23.dp),
            ) {
                step.sources.take(min(shown, MaxSlips)).forEachIndexed { k, source ->
                    key(k, source.url) { SearchSlip(source, k, gathering) }
                }
            }
            FoundCounter(shown, Modifier.padding(start = 23.dp))
        }
    }
}

/** 一张小纸条：站点色圆标 + 站点名，带一点歪斜和 2dp 硬投影。弹进来、收拢走都在图层里做（有界小块）。 */
@Composable
private fun SearchSlip(source: SourceRef, k: Int, gathering: Boolean) {
    val colors = LocalChatColors.current
    val enter = remember { Animatable(0f) }
    val gather = remember { Animatable(0f) }
    LaunchedEffect(Unit) { enter.animateTo(1f, tween(420, easing = SlipEasing)) }
    LaunchedEffect(gathering) {
        if (!gathering) return@LaunchedEffect
        delay(k * 45L)
        gather.animateTo(1f, tween(400, easing = FastOutLinearInEasing))
    }
    val site = source.siteName.ifBlank { source.url.substringAfter("://").substringBefore('/') }
    val tilt = SlipTilts[k % SlipTilts.size]
    Row(
        modifier = Modifier
            .graphicsLayer {
                val e = enter.value
                val g = gather.value
                translationX = -62f * k * g * density
                translationY = (-10f * (1f - e) - 14f * g) * density
                val s = (0.5f + 0.5f * e) * (1f - 0.65f * g)
                scaleX = s
                scaleY = s
                rotationZ = tilt - 16f * (1f - e) - 10f * g
                alpha = e.coerceIn(0f, 1f) * (1f - g)
            }
            .hardShadow(SlipShape, offsetX = 2.dp, offsetY = 2.dp)
            .background(colors.card, SlipShape)
            .padding(start = 3.dp, end = 9.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .size(18.dp)
                .background(SiteColors[Math.floorMod(site.hashCode(), SiteColors.size)], CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = site.take(1).uppercase().ifEmpty { "·" },
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.5.sp, lineHeight = 10.5.sp, fontWeight = FontWeight.Bold,
                ),
                color = PaperInk,
            )
        }
        Text(
            text = site,
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
            color = colors.processText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 120.dp),
        )
    }
}

/** demo `.cnt`：「已找到 **N** 个网页」，数字用主题色加粗。 */
@Composable
private fun FoundCounter(count: Int, modifier: Modifier = Modifier) {
    val colors = LocalChatColors.current
    val primary = MaterialTheme.colorScheme.primary
    val text = stringResource(R.string.search_found_count, count)
    val number = count.toString()
    val at = text.indexOf(number)
    Text(
        text = buildAnnotatedString {
            if (at < 0) {
                append(text)
            } else {
                append(text.substring(0, at))
                withStyle(SpanStyle(color = primary, fontWeight = FontWeight.Bold)) { append(number) }
                append(text.substring(at + number.length))
            }
        },
        style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
        color = colors.processText,
        modifier = modifier,
    )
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
                text = stringResource(R.string.search_failed),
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

/** 站点缩略：最多 5 个圆点，用域名首字母代替图标（拉图标要网络，不值当）。 */
@Composable
private fun SiteDots(sources: List<SourceRef>) {
    val colors = LocalChatColors.current
    Row(horizontalArrangement = Arrangement.spacedBy((-4).dp)) {
        sources.take(5).forEach { source ->
            Box(
                modifier = Modifier
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(colors.card),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = source.siteName.firstOrNull()?.uppercase() ?: "·",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.processText,
                )
            }
        }
    }
}

@Composable
private fun OpenStepRow(step: TimelineStep.Open) {
    val uri = LocalUriHandler.current
    val colors = LocalChatColors.current
    val allFailed = step.pages.all { it.failed }
    ToolRow(icon = AppIcons.Globe, failed = allFailed) {
        if (allFailed) {
            Text(
                text = stringResource(R.string.search_open_failed),
                style = ProcessTextStyle,
                color = colors.processText,
            )
            return@ToolRow
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.horizontalScroll(rememberScrollState()),
        ) {
            Text(
                text = stringResource(
                    if (step.pages.size == 1) R.string.search_open_one else R.string.search_open_many,
                    step.pages.size,
                ),
                style = ProcessTextStyle,
                color = colors.processText,
            )
            step.pages.take(5).forEach { page ->
                PageChip(page) {
                    if (page.url.isNotBlank()) runCatching { uri.openUri(page.url) }
                }
            }
        }
    }
}

@Composable
private fun FindStepRow(step: TimelineStep.Find) {
    val colors = LocalChatColors.current
    val allFailed = step.patterns.all { it.failed }
    ToolRow(icon = AppIcons.Globe, failed = allFailed) {
        if (allFailed) {
            Text(
                text = stringResource(R.string.search_find_failed),
                style = ProcessTextStyle,
                color = colors.processText,
            )
            return@ToolRow
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.horizontalScroll(rememberScrollState()),
        ) {
            Text(
                text = stringResource(R.string.search_find_keyword),
                style = ProcessTextStyle,
                color = colors.processText,
            )
            step.patterns.forEach { pattern ->
                Chip(
                    text = pattern.pattern,
                    failed = pattern.failed,
                    leadingCheck = !pattern.failed,
                )
            }
        }
    }
}

@Composable
private fun ReadLinkStepRow(step: TimelineStep.ReadLink) {
    val colors = LocalChatColors.current
    val uri = LocalUriHandler.current
    ToolRow(icon = AppIcons.MessageSquare) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.horizontalScroll(rememberScrollState()),
        ) {
            Text(
                text = stringResource(R.string.search_reading),
                style = ProcessTextStyle,
                color = colors.processText,
            )
            step.links.forEach { page ->
                PageChip(page) {
                    if (page.url.isNotBlank()) runCatching { uri.openUri(page.url) }
                }
            }
        }
    }
}

/** 工具行外壳：左侧图标 + 可换行内容；[onClick] 非空时整行可点。 */
@Composable
private fun ToolRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    failed: Boolean = false,
    onClick: (() -> Unit)? = null,
    active: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colors = LocalChatColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick) else Modifier)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (active) {
            // 进行中：demo `.lens` —— 主题色放大镜在原地晃着找
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(15.dp).lensWobble(),
            )
        } else {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (failed) colors.danger else colors.processText,
                modifier = Modifier.size(15.dp),
            )
        }
        Box(modifier = Modifier.weight(1f)) { content() }
    }
}

@Composable
private fun PageChip(page: PageRef, onClick: () -> Unit) {
    val colors = LocalChatColors.current
    Chip(
        text = page.title,
        failed = page.failed,
        onClick = if (page.failed) null else onClick,
    )
}

@Composable
private fun Chip(
    text: String,
    failed: Boolean = false,
    leadingCheck: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val colors = LocalChatColors.current
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(colors.card)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (leadingCheck) {
            Icon(
                imageVector = if (failed) AppIcons.Close else AppIcons.Check,
                contentDescription = null,
                tint = if (failed) colors.danger else colors.processText,
                modifier = Modifier.size(12.dp),
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = if (failed) colors.danger else colors.processText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 正文下方可展开的参考来源，与正文角标共用编号。 */
@Composable
fun SourcesStrip(
    sources: List<SourceRef>,
    onOpenSources: (List<SourceRef>) -> Unit,
    modifier: Modifier = Modifier,
) {
    ReferenceSources(sources = sources, onOpenSources = onOpenSources, modifier = modifier)
}
