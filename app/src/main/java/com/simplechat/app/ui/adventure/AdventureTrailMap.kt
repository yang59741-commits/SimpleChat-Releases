package com.simplechat.app.ui.adventure

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.adventure.AdventureBlueprint
import com.simplechat.app.adventure.AdventureNodeDef
import com.simplechat.app.adventure.AdventureNodeKind
import com.simplechat.app.adventure.isYiHui
import com.simplechat.app.ui.chat.AdventureHoney
import com.simplechat.app.ui.chat.AdventureInk
import com.simplechat.app.ui.common.AdventureCompass
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.WobblyCircleShape
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.jitterContours
import com.simplechat.app.ui.common.toJitteredPath
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import kotlin.math.abs

private val TierOrder = listOf(
    AdventureNodeKind.OPENING,
    AdventureNodeKind.EXPLORE,
    AdventureNodeKind.BRANCH,
    AdventureNodeKind.CORE_EVENT,
    AdventureNodeKind.ENDING,
)

internal enum class SpotState { CURRENT, VISITED, OPEN, LOCKED_HIDDEN, FAR }

internal data class MapSpot(
    val node: AdventureNodeDef,
    val xFraction: Float,
    val yDp: Dp,
    val state: SpotState,
)

internal fun buildTrailMapSpots(
    story: AdventureBlueprint,
    allVisitedIds: Set<String>,
    currentNodeId: String?,
    unlockedEndingIds: Set<String>,
): List<MapSpot> {
    val tierYs = listOf(42.dp, 144.dp, 260.dp, 384.dp, 514.dp)
    val grouped = TierOrder.mapNotNull { kind ->
        val list = story.nodes.filter { it.kind == kind }
        if (list.isEmpty()) null else kind to list
    }
    return buildList {
        grouped.forEachIndexed { tierIdx, (kind, nodes) ->
            val baseY = tierYs.getOrElse(tierIdx) { (42 + tierIdx * 116).dp }
            val fractions = when (nodes.size) {
                1 -> listOf(0.50f)
                2 -> listOf(0.26f, 0.74f)
                3 -> listOf(0.18f, 0.50f, 0.82f)
                else -> nodes.indices.map { i -> 0.14f + 0.72f * i / (nodes.size - 1).coerceAtLeast(1) }
            }
            nodes.forEachIndexed { idx, node ->
                val y = if (kind == AdventureNodeKind.ENDING && nodes.size == 3 && idx == 1) {
                    baseY + 22.dp
                } else {
                    baseY
                }
                val isVisited = node.id in allVisitedIds
                val isHiddenLocked = node.isHidden && node.id !in unlockedEndingIds && !isVisited
                val parentReached = node.parentIds.isNotEmpty() && node.parentIds.any { it in allVisitedIds }
                val state = when {
                    node.id == currentNodeId -> SpotState.CURRENT
                    isVisited -> SpotState.VISITED
                    isHiddenLocked -> SpotState.LOCKED_HIDDEN
                    parentReached && !story.isYiHui -> SpotState.OPEN
                    else -> SpotState.FAR
                }
                add(MapSpot(node = node, xFraction = fractions[idx], yDp = y, state = state))
            }
        }
    }
}

@Composable
internal fun TrailMapGraph(
    spots: List<MapSpot>,
    allVisitedIds: Set<String>,
    currentNodeId: String?,
    canBranch: Boolean,
    mapWidth: Dp,
    mapHeight: Dp,
    onSelectNode: (AdventureNodeDef) -> Unit,
) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val trailColor = if (dark) Color(0xFFE9BA68) else Color(0xFFC0762A)
    val softColor = colors.placeholder
    val spotById = remember(spots) { spots.associateBy { it.node.id } }

    Box(
        modifier = Modifier
            .width(mapWidth)
            .height(mapHeight),
    ) {
        // 手绘连线：未走虚线在下，走过实线在上
        Canvas(Modifier.matchParentSize()) {
            val w = size.width
            val dash = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 7.dp.toPx()))
            val visitedPath = Path()
            val unvisitedPath = Path()

            for (spot in spots) {
                for (parentId in spot.node.parentIds) {
                    val parent = spotById[parentId] ?: continue
                    val x1 = parent.xFraction * w
                    val x2 = spot.xFraction * w
                    val topOffset = if (parent.node.id == currentNodeId) 66.dp.toPx() else 46.dp.toPx()
                    val y1 = parent.yDp.toPx() + topOffset
                    val y2 = spot.yDp.toPx() - 22.dp.toPx()
                    if (y2 <= y1) continue
                    val midY = (y1 + y2) * 0.5f
                    val bend = if (abs(x1 - x2) < 2f) 9.dp.toPx() else 0f
                    val traversed = parentId in allVisitedIds && spot.node.id in allVisitedIds
                    val target = if (traversed) visitedPath else unvisitedPath
                    target.moveTo(x1, y1)
                    target.cubicTo(x1 + bend, midY, x2 - bend, midY, x2, y2)
                }
            }

            val jitteredUnvisited = jitterContours(
                unvisitedPath, 3.dp.toPx(), 1.1.dp.toPx(), 1f / 22.dp.toPx(), seed = 11,
            ).toJitteredPath()
            drawPath(
                path = jitteredUnvisited,
                color = softColor.copy(alpha = 0.75f),
                style = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = dash),
            )

            val jitteredVisited = jitterContours(
                visitedPath, 3.dp.toPx(), 1.1.dp.toPx(), 1f / 22.dp.toPx(), seed = 23,
            ).toJitteredPath()
            drawPath(
                path = jitteredVisited,
                color = trailColor,
                style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }

        // 路线节点圆章 + 干净标题
        spots.forEach { spot ->
            val singleCol = abs(spot.xFraction - 0.5f) < 0.01f && spot.node.kind != AdventureNodeKind.ENDING
            val colWidth = if (singleCol) 152.dp else 104.dp
            val markerSize = if (spot.state == SpotState.CURRENT) 48.dp else 34.dp
            val centerX = mapWidth * spot.xFraction
            val left = (centerX - colWidth / 2f).coerceIn(0.dp, (mapWidth - colWidth).coerceAtLeast(0.dp))
            val top = (spot.yDp - markerSize / 2f).coerceAtLeast(0.dp)
            val isTerminalEnding = spot.node.kind == AdventureNodeKind.ENDING &&
                (spot.state == SpotState.CURRENT || spot.state == SpotState.VISITED)
            val clickable = canBranch && !isTerminalEnding && spot.state in setOf(
                SpotState.CURRENT,
                SpotState.VISITED,
                SpotState.OPEN,
            )

            TrailSpotItem(
                spot = spot,
                markerSize = markerSize,
                trailColor = trailColor,
                clickable = clickable,
                onClick = { onSelectNode(spot.node) },
                modifier = Modifier
                    .offset(x = left, y = top)
                    .width(colWidth),
            )
        }
    }
}

@Composable
private fun TrailSpotItem(
    spot: MapSpot,
    markerSize: Dp,
    trailColor: Color,
    clickable: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val woodEdge = if (dark) Color(0xFFA5835A) else Color(0xFF6B4B2A)
    val labelText = if (spot.state == SpotState.LOCKED_HIDDEN) {
        stringResource(R.string.adventure_tree_hidden_locked)
    } else {
        adventureNodeName(spot.node.title)
    }

    Column(
        modifier = modifier
            .then(
                if (clickable) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClick = onClick,
                    )
                } else Modifier,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        when (spot.state) {
            SpotState.CURRENT -> {
                Box(
                    modifier = Modifier
                        .size(markerSize)
                        .hardShadow(WobblyCircleShape, offsetX = 2.dp, offsetY = 3.dp)
                        .background(AdventureHoney, WobblyCircleShape)
                        .crayonBorder(WobblyCircleShape, color = woodEdge, width = 1.8.dp, seed = 7),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = AppIcons.AdventureCompass,
                        contentDescription = null,
                        tint = AdventureInk,
                        modifier = Modifier.size(28.dp),
                    )
                }
            }

            SpotState.VISITED -> {
                Box(
                    modifier = Modifier
                        .size(markerSize)
                        .background(colors.card, WobblyCircleShape)
                        .crayonBorder(
                            WobblyCircleShape,
                            color = trailColor,
                            width = 1.8.dp,
                            seed = Math.floorMod(spot.node.id.hashCode(), 97),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = AppIcons.Check,
                        contentDescription = null,
                        tint = trailColor,
                        modifier = Modifier.size(17.dp),
                    )
                }
            }

            SpotState.OPEN, SpotState.LOCKED_HIDDEN, SpotState.FAR -> {
                val ringColor = if (spot.state == SpotState.OPEN) trailColor else colors.placeholder
                Box(
                    modifier = Modifier
                        .size(markerSize)
                        .background(colors.pageBackground, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.matchParentSize()) {
                        drawCircle(
                            color = ringColor,
                            radius = size.minDimension / 2f - 1.dp.toPx(),
                            style = Stroke(
                                width = 1.9.dp.toPx(),
                                cap = StrokeCap.Round,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())),
                            ),
                        )
                    }
                    if (spot.state == SpotState.LOCKED_HIDDEN) {
                        Icon(
                            imageVector = AppIcons.Lock,
                            contentDescription = null,
                            tint = colors.placeholder,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .background(colors.pageBackground.copy(alpha = 0.92f), RoundedCornerShape(4.dp))
                .padding(horizontal = 3.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = labelText,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.5.sp, lineHeight = 18.sp),
                fontWeight = if (spot.state == SpotState.CURRENT || spot.state == SpotState.VISITED) {
                    FontWeight.Bold
                } else {
                    FontWeight.Normal
                },
                color = when (spot.state) {
                    SpotState.CURRENT, SpotState.VISITED, SpotState.OPEN -> MaterialTheme.colorScheme.onBackground
                    SpotState.LOCKED_HIDDEN, SpotState.FAR -> colors.processText
                },
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (spot.state == SpotState.CURRENT) {
                Text(
                    text = stringResource(R.string.adventure_tree_here),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp),
                    fontWeight = FontWeight.Medium,
                    color = colors.sayText,
                )
            }
        }
    }
}
