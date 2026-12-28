package com.simplechat.app.ui.adventure

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.adventure.AdventureBlueprint
import com.simplechat.app.adventure.AdventureBookProgress
import com.simplechat.app.adventure.AdventureNodeDef
import com.simplechat.app.adventure.isYiHui
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.TopBarCircleButton
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

private val TreePanelShape = RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp)

internal enum class TreeSwipeIntent { WAIT, OPEN, PASS }

internal fun treeSwipeIntent(dx: Float, dy: Float, slop: Float): TreeSwipeIntent = when {
    abs(dy) >= slop && abs(dx) <= abs(dy) * 1.3f -> TreeSwipeIntent.PASS
    dx > slop -> TreeSwipeIntent.PASS
    -dx >= slop && -dx > abs(dy) * 1.3f -> TreeSwipeIntent.OPEN
    else -> TreeSwipeIntent.WAIT
}

// 由消息区父层观察边缘手势，未认领的点按和纵向拖动仍交给下面的消息。
@Composable
internal fun Modifier.adventureTreeSwipe(enabled: Boolean, onOpenTree: () -> Unit): Modifier {
    val latestOnOpen by rememberUpdatedState(onOpenTree)
    if (!enabled) return this
    return pointerInput(Unit) {
        val trigger = 28.dp.toPx()
        val fling = 520.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (down.position.x < size.width - 24.dp.toPx() || down.position.y < 96.dp.toPx()) {
                return@awaitEachGesture
            }
            val tracker = VelocityTracker()
            tracker.addPosition(down.uptimeMillis, down.position)
            var claimed = false
            var dx = 0f
            var dy = 0f
            while (true) {
                val change = awaitPointerEvent().changes.singleOrNull { it.id == down.id } ?: break
                if (change.changedToUpIgnoreConsumed()) {
                    if (claimed && (-dx >= trigger * 0.75f || tracker.calculateVelocity().x <= -fling)) {
                        latestOnOpen()
                    }
                    break
                }
                if (change.isConsumed) break
                val delta = change.positionChange()
                tracker.addPosition(change.uptimeMillis, change.position)
                dx += delta.x
                dy += delta.y
                if (!claimed) {
                    when (treeSwipeIntent(dx, dy, viewConfiguration.touchSlop)) {
                        TreeSwipeIntent.PASS -> break
                        TreeSwipeIntent.WAIT -> continue
                        TreeSwipeIntent.OPEN -> claimed = true
                    }
                }
                change.consume()
                if (-dx >= trigger) {
                    latestOnOpen()
                    break
                }
            }
        }
    }
}

/**
 * 右侧滑出的手绘路线图「剧情进度树」：
 * - 顶部压一层故事封面插画并柔化融入纸底；
 * - 走过的路线画暖色实线，未走过的画虚线；当前位置用指南针圆章标注「你们在这里」；
 * - 严格只记录节点，绝不展示对话正文；点走过的节点或可触及虚线圈即可静默重走。
 */
@Composable
internal fun AdventureNodeTreeOverlay(
    visible: Boolean,
    story: AdventureBlueprint,
    progress: AdventureBookProgress,
    currentConversationId: String?,
    busy: Boolean,
    onSelectNode: (AdventureNodeDef) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    coverFile: File? = null,
) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val motion = rememberMotionEnabled()

    var panelWidthPx by remember { mutableFloatStateOf(0f) }
    val dragOffset = remember { Animatable(0f) }

    LaunchedEffect(visible) {
        if (visible) dragOffset.snapTo(0f)
    }

    val dragProgress = if (panelWidthPx > 0f) {
        (1f - (dragOffset.value / panelWidthPx)).coerceIn(0f, 1f)
    } else 1f

    val currentVisits = remember(progress, currentConversationId) {
        currentConversationId?.let(progress::visitsFor).orEmpty()
    }
    val hasRecordedVisits = remember(progress) {
        progress.visitsByConversation.values.any { it.isNotEmpty() }
    }
    val currentNodeId = remember(currentVisits, story, currentConversationId) {
        currentVisits.lastOrNull()?.nodeId
            ?: if (currentConversationId != null) story.openingNode()?.id else null
    }
    val allVisitedIds = remember(progress, currentNodeId) {
        val ids = (progress.allVisitedNodeIds() + progress.unlockedEndingIds).toMutableSet()
        if (ids.isEmpty() && currentNodeId != null) ids += currentNodeId
        ids
    }
    val endings = remember(story) { story.endingNodes() }
    val unlockedCount = remember(endings, progress.unlockedEndingIds) {
        endings.count { it.id in progress.unlockedEndingIds }
    }
    val spots = remember(story, allVisitedIds, currentNodeId, progress.unlockedEndingIds) {
        buildTrailMapSpots(story, allVisitedIds, currentNodeId, progress.unlockedEndingIds)
    }

    Box(modifier = modifier.fillMaxSize()) {
        // 半透明遮罩
        AnimatedVisibility(
            visible = visible,
            enter = if (motion) fadeIn(tween(200)) else EnterTransition.None,
            exit = if (motion) fadeOut(tween(180)) else ExitTransition.None,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = dragProgress }
                    .background(colors.scrim)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss,
                    ),
            )
        }

        // 右侧滑出路线图抽屉（支持向右跟手滑动关闭）
        AnimatedVisibility(
            visible = visible,
            enter = if (motion) slideInHorizontally(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                ),
            ) { it } else EnterTransition.None,
            exit = if (motion) slideOutHorizontally(tween(200)) { it } else ExitTransition.None,
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            val panelBg = colors.pageBackground
            val flingClosePx = with(density) { 680.dp.toPx() }

            DisposableEffect(Unit) {
                onDispose {
                    scope.launch { dragOffset.snapTo(0f) }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(0.86f)
                    .widthIn(max = 364.dp)
                    .onSizeChanged { panelWidthPx = it.width.toFloat() }
                    .offset { IntOffset(dragOffset.value.roundToInt(), 0) }
                    .draggable(
                        orientation = Orientation.Horizontal,
                        state = rememberDraggableState { delta ->
                            val maxDrag = if (panelWidthPx > 0f) panelWidthPx else 1200f
                            val next = (dragOffset.value + delta).coerceIn(0f, maxDrag)
                            scope.launch { dragOffset.snapTo(next) }
                        },
                        onDragStopped = { velocity ->
                            val shouldClose = velocity >= flingClosePx ||
                                (panelWidthPx > 0f && dragOffset.value >= panelWidthPx * 0.28f)
                            if (shouldClose) {
                                onDismiss()
                            } else {
                                scope.launch {
                                    dragOffset.animateTo(
                                        0f,
                                        spring(stiffness = Spring.StiffnessMedium, dampingRatio = 0.85f),
                                    )
                                }
                            }
                        },
                    )
                    .clip(TreePanelShape)
                    .paper(panelBg)
                    .crayonBorder(TreePanelShape, color = colors.softLine, width = 1.6.dp, seed = 61)
                    .navigationBarsPadding(),
            ) {
                // 顶部封面插画横幅，底部柔化进纸底
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(118.dp),
                ) {
                    AdventureCoverPicture(
                        book = story,
                        coverFile = coverFile,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .align(Alignment.BottomCenter)
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.Transparent, panelBg.copy(alpha = 0.85f), panelBg),
                                ),
                            ),
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .statusBarsPadding()
                            .padding(top = 8.dp, end = 12.dp),
                    ) {
                        TopBarCircleButton(
                            icon = AppIcons.Close,
                            contentDescription = stringResource(R.string.action_close),
                            onClick = onDismiss,
                            seed = 17,
                        )
                    }
                }

                // 标题与结局进度
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 18.dp, top = 4.dp, bottom = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.adventure_tree_title),
                        style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp),
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = if (story.isYiHui) {
                            stringResource(
                                R.string.adventure_collection_details,
                                progress.collectedBranchCount(story), story.branchNodes().size,
                                unlockedCount, endings.size,
                            )
                        } else if (unlockedCount > 0) {
                            stringResource(R.string.adventure_ending_progress, unlockedCount, endings.size.coerceAtLeast(1))
                        } else {
                            stringResource(R.string.adventure_tree_no_ending_yet, endings.size.coerceAtLeast(1))
                        },
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.5.sp),
                        color = colors.processText,
                    )
                }

                // 手绘路线图主体
                val scroll = rememberScrollState()
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(scroll)
                        .padding(horizontal = 8.dp),
                ) {
                    val mapHeight = (spots.maxOfOrNull { it.yDp.value } ?: 480f).dp + 92.dp
                    TrailMapGraph(
                        spots = spots,
                        allVisitedIds = allVisitedIds,
                        currentNodeId = currentNodeId,
                        canBranch = !busy && hasRecordedVisits,
                        mapWidth = maxWidth,
                        mapHeight = mapHeight,
                        onSelectNode = onSelectNode,
                    )
                }

                // 底部一句轻量提示
                Text(
                    text = stringResource(if (story.isYiHui) R.string.adventure_choice_tree_hint else R.string.adventure_tree_hint),
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.5.sp, lineHeight = 20.sp),
                    color = colors.processText,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 18.dp),
                )
            }
        }
    }
}
