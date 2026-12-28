package com.simplechat.app.ui.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.lensWobble
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.common.textShimmer
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.ProcessTextStyle
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt

/** demo `.slip` 的 `border-radius: 9px 11px 8px 12px`。 */
private val SlipShape = SketchShape(9.dp to 9.dp, 11.dp to 11.dp, 8.dp to 8.dp, 12.dp to 12.dp)
private val SlipTilts = floatArrayOf(-4f, 3f, -2f, 5f, -3f)
private val SlipEasing = CubicBezierEasing(0.3f, 1.6f, 0.5f, 1f)
private val SkeletonSlipWidths = listOf(56.dp, 72.dp, 62.dp)
private const val SkeletonPulseLoopMs = 1200

@OptIn(ExperimentalLayoutApi::class)
/** 搜索进行中：按阶段展示「正在搜索 / 找到相关网页 / 整理结果」+ 关键词；下方为骨架占位或真实小纸条与同步计数。 */
@Composable
internal fun LiveSearch(
    step: TimelineStep.Search,
    slips: List<SourceRef>,
    revealedSlips: Int,
    roundGeneration: Int,
    countState: State<Float>,
    phase: SearchAnimPhase,
    motion: Boolean,
) {
    val colors = LocalChatColors.current
    val primary = MaterialTheme.colorScheme.primary
    val query = step.queries.filter { it.isNotBlank() }.distinct().takeLast(2).joinToString(" · ")
    val visibleSlips = slips.take(revealedSlips)
    val searching = phase == SearchAnimPhase.SEARCHING
    val gathering = phase == SearchAnimPhase.GATHERING
    val statusLabel = when (phase) {
        SearchAnimPhase.SEARCHING -> R.string.search_running_label
        SearchAnimPhase.REVEALING -> R.string.search_revealing_label
        SearchAnimPhase.GATHERING, SearchAnimPhase.SUMMARY -> R.string.search_gathering
    }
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
                modifier = Modifier.size(15.dp).lensWobble(active = searching),
            )
            Text(
                text = stringResource(statusLabel),
                style = ProcessTextStyle,
                color = colors.processText,
                modifier = Modifier.textShimmer(color = primary, active = searching || gathering),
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
        // 预留 26dp 最小高度，骨架与真实纸条等高，避免首张纸条冒出时整行高度跳动
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 23.dp)
                .heightIn(min = 26.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            when {
                visibleSlips.isNotEmpty() -> {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            visibleSlips.forEachIndexed { k, source ->
                                key(roundGeneration, source.url) {
                                    SearchSlip(
                                        source = source,
                                        k = k,
                                        gathering = gathering,
                                    )
                                }
                            }
                        }
                        FoundCounter(
                            countState = countState,
                            totalSources = step.sources.size,
                        )
                    }
                }
                searching -> {
                    SearchSkeletonSlips(motion = motion)
                }
            }
        }
    }
}

/** 搜索等待结果期间的轻量纸条骨架占位：3 张微倾手绘小卡错相呼吸，只在图层阶段读相位，不触发重组。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchSkeletonSlips(motion: Boolean) {
    val colors = LocalChatColors.current
    val pulsePhase = if (motion) {
        rememberInfiniteTransition(label = "searchSkeleton").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(SkeletonPulseLoopMs, easing = LinearEasing)),
            label = "pulse",
        )
    } else null

    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SkeletonSlipWidths.forEachIndexed { k, width ->
            val tilt = SlipTilts[k % SlipTilts.size]
            Row(
                modifier = Modifier
                    .width(width)
                    .height(22.dp)
                    .graphicsLayer {
                        rotationZ = tilt
                        alpha = if (pulsePhase == null) {
                            0.42f
                        } else {
                            val shifted = ((pulsePhase.value - k * 0.18f) % 1f + 1f) % 1f
                            val wave = 0.5f - 0.5f * cos(shifted * 2f * PI.toFloat())
                            0.28f + 0.44f * wave
                        }
                    }
                    .background(colors.card.copy(alpha = 0.85f), SlipShape)
                    .padding(start = 3.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .background(colors.processBar.copy(alpha = 0.55f), CircleShape),
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(7.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(colors.processBar.copy(alpha = 0.45f)),
                )
            }
        }
    }
}

/** 一张小纸条：站点色圆标 + 站点名，带一点歪斜和 2dp 硬投影。弹进来、收拢走都在图层里做（有界小块）。 */
@Composable
private fun SearchSlip(
    source: SourceRef,
    k: Int,
    gathering: Boolean,
) {
    val colors = LocalChatColors.current
    val motion = rememberMotionEnabled()
    val enter = remember { Animatable(if (motion) 0f else 1f) }
    val gather = remember { Animatable(if (gathering && !motion) 1f else 0f) }
    var placedOffset by remember { mutableStateOf(Offset.Zero) }

    LaunchedEffect(motion) {
        if (!motion) {
            enter.snapTo(1f)
        } else if (enter.value < 1f) {
            enter.animateTo(1f, tween(SlipEnterAnimMs, easing = SlipEasing))
        }
    }
    LaunchedEffect(gathering, motion) {
        if (!gathering) {
            // 多轮搜索切回 WIP 时复位收拢进度，防止纸条卡在 alpha = 0 不可见
            if (gather.value != 0f) {
                if (motion) {
                    gather.animateTo(0f, tween(160, easing = FastOutSlowInEasing))
                } else {
                    gather.snapTo(0f)
                }
            }
            return@LaunchedEffect
        }
        if (!motion) {
            gather.snapTo(1f)
            return@LaunchedEffect
        }
        if (gather.value == 0f) delay(k * GatherStaggerMs)
        gather.animateTo(1f, tween(GatherAnimMs, easing = FastOutLinearInEasing))
    }

    val site = resolvedSiteLabel(source)
    val tilt = SlipTilts[k % SlipTilts.size]
    Row(
        modifier = Modifier
            // onPlaced 写在 graphicsLayer 外侧：量到的是 FlowRow 原始布局坐标，不受平移层反馈影响
            .onPlaced { coordinates -> placedOffset = coordinates.positionInParent() }
            .graphicsLayer {
                val e = enter.value
                val g = gather.value
                val (gx, gy) = slipGatherOffset(placedOffset.x, placedOffset.y, g)
                translationX = gx
                translationY = -10f * (1f - e) * density + gy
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

/** demo `.cnt`：「已找到 **N** 个网页」，数字用主题色加粗；仅在此作用域读 [countState] 避免牵连父级重组。 */
@Composable
private fun FoundCounter(
    countState: State<Float>,
    totalSources: Int,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val primary = MaterialTheme.colorScheme.primary
    val count = if (totalSources <= 0) {
        0
    } else {
        countState.value.roundToInt().coerceIn(1, totalSources)
    }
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
