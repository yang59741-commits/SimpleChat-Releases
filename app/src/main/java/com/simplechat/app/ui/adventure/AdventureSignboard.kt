package com.simplechat.app.ui.adventure

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.adventure.AdventureBlueprint
import com.simplechat.app.adventure.isYiHui
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.common.translucentPaper
import com.simplechat.app.ui.theme.LocalIsDarkTheme

/**
 * 顶部绳挂木牌背景介绍板：
 * - 两根手绘蜡笔麻绳与绳结垂挂木牌，切换展收时轻柔摆动；
 * - 展开态：目标置于最上，完整放下背景介绍与登场人物，右下角收起箭头；
 * - 收起态：露出紧凑木牌，展示「第 X / Y 轮」与刻在木头上的五道一组正字刻痕。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AdventureHangingSignboard(
    story: AdventureBlueprint,
    round: Int,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    modifier: Modifier = Modifier,
    maxBoardHeight: Dp = 360.dp,
) {
    val dark = LocalIsDarkTheme.current
    val boardWood = if (dark) Color(0xFF55402A) else Color(0xFFE2BD86)
    val woodAlpha = if (expanded) 0.74f else 0.60f
    val boardGrain = if (dark) Color(0xFF6D5437) else Color(0xFFCFA468)
    val boardEdge = if (dark) Color(0xFFA5835A) else Color(0xFF6B4B2A)
    val ropeColor = if (dark) Color(0xFFA08152) else Color(0xFFA9854F)
    val ink = if (dark) Color(0xFFFFEBD0) else Color(0xFF3D2715)

    val motion = rememberMotionEnabled()
    val swing = remember { Animatable(0f) }
    var mounted by remember { mutableStateOf(false) }
    LaunchedEffect(expanded) {
        if (!mounted) {
            mounted = true
            return@LaunchedEffect
        }
        if (!motion) return@LaunchedEffect
        swing.snapTo(-2.6f)
        swing.animateTo(
            targetValue = 0f,
            animationSpec = keyframes {
                durationMillis = 780
                -2.6f at 0
                1.7f at 240
                -0.9f at 460
                0.4f at 630
                0f at 780
            },
        )
    }

    val ropeDrop = if (expanded) 15.dp else 13.dp
    val ropeInset = if (expanded) 0.16f else 0.22f
    val cd = if (expanded) {
        stringResource(R.string.adventure_sign_collapse_cd)
    } else if (story.isYiHui) {
        stringResource(R.string.adventure_sign_expand_cd)
    } else {
        stringResource(R.string.adventure_sign_round_cd, round, story.turns)
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                rotationZ = swing.value
                transformOrigin = TransformOrigin(0.5f, 0f)
            },
        contentAlignment = Alignment.TopCenter,
    ) {
        val compactWidth = 176.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val boardWidth by animateDpAsState(
            targetValue = if (expanded) maxWidth else minOf(maxWidth, compactWidth),
            animationSpec = if (motion) spring(stiffness = Spring.StiffnessMedium, dampingRatio = 1f) else snap(),
            label = "sign_width",
        )
        val signShape = RoundedCornerShape(if (expanded) 15.dp else 10.dp)

        Box(
            modifier = Modifier
                .width(boardWidth)
                .padding(top = ropeDrop)
                .drawBehind {
                    // 绳子在木牌上沿截止，避免从半透明木纹下透出。
                    val leftX = size.width * ropeInset
                    val topY = -ropeDrop.toPx() - 2.dp.toPx()
                    val ropeStroke = 2.8.dp.toPx()
                    for (x in floatArrayOf(leftX, size.width - leftX)) {
                        drawLine(
                            color = ropeColor,
                            start = Offset(x, topY),
                            end = Offset(x, -ropeStroke / 2),
                            strokeWidth = ropeStroke,
                            cap = StrokeCap.Round,
                        )
                    }
                },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxBoardHeight)
                    .translucentPaper(signShape, boardWood.copy(alpha = woodAlpha))
                    .crayonBorder(signShape, color = boardEdge, width = 1.8.dp, seed = 29)
                    .clip(signShape),
            ) {
                // 手绘木纹横条 + 双绳结
                Canvas(Modifier.matchParentSize()) {
                    val grainAlpha = woodAlpha * (if (expanded) 0.40f else 0.75f)
                    val strokeW = 1.35.dp.toPx()
                    val grain = Path()
                    var y = 13.dp.toPx()
                    var i = 0
                    while (y < size.height - 6.dp.toPx()) {
                        val startX = (10 + (i * 53) % 52).dp.toPx().coerceAtMost(size.width * 0.35f)
                        val endX = (size.width - (12 + (i * 71) % 58).dp.toPx()).coerceAtLeast(startX + 24.dp.toPx())
                        grain.moveTo(startX, y)
                        grain.quadraticTo((startX + endX) * 0.5f, y + (if (i % 2 == 0) 1.2f else -1.2f).dp.toPx(), endX, y)
                        y += 15.dp.toPx()
                        i++
                    }
                    drawPath(
                        grain,
                        boardGrain.copy(alpha = grainAlpha),
                        style = Stroke(strokeW, cap = StrokeCap.Round),
                    )

                    // 两个麻绳木结
                    val leftX = size.width * ropeInset
                    val knotY = 8.dp.toPx()
                    val knotR = 3.5.dp.toPx()
                    for (x in floatArrayOf(leftX, size.width - leftX)) {
                        drawCircle(ropeColor, knotR, Offset(x, knotY))
                        drawCircle(boardEdge, knotR, Offset(x, knotY), style = Stroke(1.2.dp.toPx()))
                    }
                }

                AnimatedContent(
                    targetState = expanded,
                    transitionSpec = {
                        if (motion) fadeIn() togetherWith fadeOut()
                        else (EnterTransition.None togetherWith ExitTransition.None).using(null)
                    },
                    label = "signboard_body",
                ) { isExpanded ->
                    if (isExpanded) {
                        Box(Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .verticalScroll(rememberScrollState())
                                    .padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (story.goal.isNotBlank()) {
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = stringResource(R.string.adventure_sign_goal),
                                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 13.sp),
                                            color = ink.copy(alpha = 0.80f),
                                        )
                                        Text(
                                            text = story.goal,
                                            style = MaterialTheme.typography.titleSmall.copy(
                                                fontSize = 16.sp,
                                                lineHeight = 24.sp,
                                            ),
                                            fontWeight = FontWeight.Bold,
                                            color = ink,
                                        )
                                    }
                                }
                                if (story.background.isNotBlank()) {
                                    Text(
                                        text = story.background,
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontSize = 15.sp,
                                            lineHeight = 24.sp,
                                        ),
                                        color = ink,
                                    )
                                }
                                if (story.npcs.isNotEmpty()) {
                                    FlowRow(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 4.dp, end = 40.dp),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        story.npcs.forEachIndexed { idx, npc ->
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                AdventureNpcAvatar(npc.name, idx, 34.dp)
                                                Column {
                                                    Text(
                                                        text = npc.name,
                                                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp),
                                                        fontWeight = FontWeight.Bold,
                                                        color = ink,
                                                    )
                                                    if (npc.role.isNotBlank()) {
                                                        Text(
                                                            text = npc.role,
                                                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp),
                                                            color = ink.copy(alpha = 0.85f),
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            IconButton(
                                onClick = onToggleExpanded,
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(end = 4.dp, bottom = 2.dp),
                            ) {
                                Icon(
                                    imageVector = AppIcons.ChevronUp,
                                    contentDescription = cd,
                                    tint = ink,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                    } else {
                        // 《回忆》随场景推进，收起后只保留重读背景的入口。
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(role = Role.Button, onClick = onToggleExpanded)
                                .semantics { contentDescription = cd }
                                .padding(horizontal = 12.dp, vertical = if (story.isYiHui) 17.5.dp else 9.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = if (story.isYiHui) stringResource(R.string.adventure_story_background)
                                    else stringResource(R.string.adventure_sign_round, round, story.turns),
                                style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp),
                                fontWeight = FontWeight.Bold,
                                color = ink,
                            )
                            if (!story.isYiHui) WoodTallyMarks(
                                filled = round.coerceAtLeast(0),
                                total = story.turns.coerceIn(5, 24),
                                color = ink,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 刻在木头上的轮次刻痕：走一轮刻一道，每五道分一组。 */
@Composable
private fun WoodTallyMarks(
    filled: Int,
    total: Int,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.width(126.dp).height(13.dp)) {
        val groups = (total - 1) / 5
        val rawSpan = (total - 1) * 7f + groups * 5f + 8f
        val scaleX = (size.width / rawSpan).coerceAtMost(1.1f)
        val startOffset = (size.width - rawSpan * scaleX) / 2f
        val strokeOn = 1.9.dp.toPx()
        val strokeOff = 1.4.dp.toPx()
        val topY = 2.dp.toPx()
        val botY = size.height - 2.dp.toPx()

        for (i in 0 until total) {
            val baseX = startOffset + (4f + i * 7f + (i / 5) * 5f) * scaleX
            val tilt = 1.4f * scaleX
            val done = i < filled
            val wobble = if (done) ((i % 3) - 1) * 0.45.dp.toPx() else 0f
            drawLine(
                color = if (done) color else color.copy(alpha = 0.24f),
                start = Offset(baseX + tilt + wobble, topY),
                end = Offset(baseX - wobble * 0.5f, botY),
                strokeWidth = if (done) strokeOn else strokeOff,
                cap = StrokeCap.Round,
            )
        }
    }
}
