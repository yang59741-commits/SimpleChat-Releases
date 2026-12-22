package com.simplechat.app.zine

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.LoadedImage
import com.simplechat.app.ui.common.asLoadedImage
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.util.Locale
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ZinePageCover(
    issue: ZineIssue,
    redrawing: Boolean,
    onOpenPage: (Int) -> Unit = {},
    onOpenMemories: () -> Unit = { onOpenPage(2) },
    onUnseal: () -> Unit,
    onRedrawCover: (() -> Unit)?,
    sample: Boolean = false,
    onOpenCoverPreview: (String) -> Unit,
) {
    val colors = LocalChatColors.current
    val isDark = LocalIsDarkTheme.current
    val coverState = if (sample) sampleImage(issue.coverFile).asLoadedImage()
    else rememberZineImageState(issue.coverFile, maxEdge = 1200, useShelfPreview = true)
    var tearing by remember(issue.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val tearProgress = remember(issue.id) { Animatable(0f) }

    fun triggerUnseal() {
        if (tearing) return
        tearing = true
        scope.launch {
            tearProgress.animateTo(1f, tween(520))
            onUnseal()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 22.dp, end = 15.dp, top = 13.dp, bottom = 32.dp),
    ) {
        // Masthead + Postmark
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = String.format(Locale.US, "WEEKLY ZINE · VOL.%02d", issue.vol),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp,
                    ),
                    color = colors.sayText,
                )
                Text(
                    text = issue.dateRange,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            ZineSeasonArt(issue.weekEndIso, Modifier.padding(end = 8.dp).align(Alignment.CenterVertically))
            // Circular postmark
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .rotate(9f)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f), CircleShape)
                    .border(1.6.dp, MaterialTheme.colorScheme.primary, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = issue.postmarkPlace.take(4),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 10.sp),
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                    )
                    Text(
                        text = issue.postmarkDate.takeLast(5),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontSize = 8.5.sp),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }

        DashedDivider()

        // Washi-taped 4:3 cover frame
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 14.dp, bottom = 12.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(4f / 3f)
                    .hardShadow(ZineInnerCardShape, offsetX = 2.dp, offsetY = 3.dp)
                    .clip(ZineInnerCardShape)
                    .background(colors.fieldBackground)
                    .border(1.dp, colors.outline, ZineInnerCardShape)
                    .clickable(enabled = !issue.sealed && !redrawing && issue.coverFile != null) {
                        issue.coverFile?.let(onOpenCoverPreview)
                    },
            ) {
                when (coverState) {
                    is LoadedImage.Ready -> {
                        Image(
                            bitmap = coverState.bitmap,
                            contentDescription = issue.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .then(if (issue.sealed || redrawing) Modifier.blur(10.dp) else Modifier),
                        )
                    }
                    LoadedImage.Loading -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(colors.fieldBackground),
                        )
                    }
                    LoadedImage.Missing -> {
                        // Hand-drawn fallback cover when image gen disabled
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.linearGradient(
                                        listOf(colors.fieldBackground, colors.capsuleSelected),
                                    ),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(18.dp),
                            ) {
                                ZineCutoutStamp(
                                    animal = ZineSeasonAnimal.fromId(issue.seasonAnimal),
                                    tone = ZineStampTone.AUTO,
                                    size = 72.dp,
                                )
                                Text(
                                    text = ZineCompiler.sanitizeDisplayText(issue.coverCaption).ifBlank { issue.dateRange },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                }

                // 排线重画封面动效层
                if (redrawing) {
                    CoverHatchOverlay()
                }

                // 未拆封硫酸纸封腰
                if (issue.sealed) {
                    TracingPaperSealOverlay(
                        vol = issue.vol,
                        tearProgress = tearProgress.value,
                        isDark = isDark,
                        onTap = ::triggerUnseal,
                    )
                } else if (!redrawing) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(9.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .background(Color(0xA8221A15), RoundedCornerShape(999.dp))
                                .padding(horizontal = 9.dp, vertical = 3.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.zine_cover_badge),
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                                color = Color(0xFFFFF8EC),
                            )
                        }
                        if (onRedrawCover != null && !sample) {
                            val finalized = rememberIssueFinalized(issue)
                            val locked = finalized || issue.coverLockedByUser
                            val ink = if (locked) Color(0xFFFFF8EC) else MaterialTheme.colorScheme.onSurface
                            val badge = if (locked) {
                                val hint = stringResource(if (finalized) R.string.zine_cover_lock_hint else R.string.zine_cover_manual_hint)
                                Modifier.background(Color(0xA8221A15), RoundedCornerShape(999.dp))
                                    .clearAndSetSemantics { contentDescription = hint }
                            } else {
                                Modifier.background(MaterialTheme.colorScheme.surface, RoundedCornerShape(999.dp))
                                    .clickable(
                                        onClickLabel = stringResource(R.string.zine_cover_redraw_hint),
                                        onClick = onRedrawCover,
                                    )
                            }
                            Row(
                                modifier = badge.padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = if (locked) AppIcons.Check else AppIcons.Refresh,
                                    contentDescription = null,
                                    tint = ink,
                                    modifier = Modifier.size(12.dp),
                                )
                                Text(
                                    text = stringResource(when {
                                        finalized -> R.string.zine_cover_locked
                                        locked -> R.string.zine_cover_manual
                                        else -> R.string.zine_cover_redraw
                                    }),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 11.sp,
                                    ),
                                    color = ink,
                                )
                            }
                        }
                    }
                }
            }

            // 两条倾斜手账胶带（Washi tape TL & TR）
            val tape1 = if (isDark) Color(0xDE544335) else Color(0xDCF2E0BD)
            val tape2 = if (isDark) Color(0xD2364D5C) else Color(0xD2D6EAF3)
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset(x = 16.dp, y = (-7).dp)
                    .width(62.dp)
                    .height(15.dp)
                    .rotate(-9f)
                    .background(tape1)
                    .border(0.8.dp, colors.outline),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = (-18).dp, y = (-6).dp)
                    .width(54.dp)
                    .height(15.dp)
                    .rotate(11f)
                    .background(tape2)
                    .border(0.8.dp, colors.outline),
            )
        }

        // Title & Epigraph
        Text(
            text = ZineCompiler.sanitizeDisplayText(issue.title),
            style = MaterialTheme.typography.titleLarge.copy(fontSize = 19.sp, fontWeight = FontWeight.Bold, lineHeight = 26.sp),
            color = MaterialTheme.colorScheme.onSurface,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp)
                .height(IntrinsicSize.Min)
                .background(colors.fieldBackground, RoundedCornerShape(topEnd = 11.dp, bottomEnd = 11.dp)),
        ) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.primary),
            )
            Text(
                text = ZineCompiler.sanitizeDisplayText(issue.epigraph),
                style = MaterialTheme.typography.bodySmall.copy(lineHeight = 20.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }

        // 手绘落叶统计贴片（自动隐藏无数据项）+ 散落其间的半翅小蝴蝶心情标签
        ZineCoverBotanicalCollage(
            issueId = issue.id,
            stats = issue.stats,
            moods = issue.moods,
            onOpenPage = onOpenPage,
            onOpenMemories = onOpenMemories,
            modifier = Modifier.padding(top = 12.dp),
        )
    }
}

@Composable
private fun TracingPaperSealOverlay(
    vol: Int,
    tearProgress: Float,
    isDark: Boolean,
    onTap: () -> Unit,
) {
    val colors = LocalChatColors.current
    val wrapColor = if (isDark) Color(0xDC2D241E) else Color(0xD2FBF5EA)
    val seamColor = if (isDark) Color(0x9EE2D1B8) else Color(0x945E4A3A)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onTap,
            ),
        contentAlignment = Alignment.Center,
    ) {
        // Upper and lower torn halves splitting apart
        Canvas(modifier = Modifier.fillMaxSize()) {
            val shift = tearProgress * size.height * 0.45f
            val alpha = (1f - tearProgress * 1.15f).coerceIn(0f, 1f)
            val midY = size.height * 0.5f

            val topPath = Path().apply {
                moveTo(0f, -shift)
                lineTo(size.width, -shift)
                lineTo(size.width, midY - shift)
                var x = size.width
                var up = true
                while (x > 0f) {
                    x = (x - 16f).coerceAtLeast(0f)
                    lineTo(x, midY - shift + if (up) -6f else 6f)
                    up = !up
                }
                close()
            }
            drawPath(topPath, color = wrapColor.copy(alpha = wrapColor.alpha * alpha))

            val botPath = Path().apply {
                moveTo(0f, midY + shift)
                var x = 0f
                var up = false
                while (x < size.width) {
                    x = (x + 16f).coerceAtMost(size.width)
                    lineTo(x, midY + shift + if (up) -6f else 6f)
                    up = !up
                }
                lineTo(size.width, size.height + shift)
                lineTo(0f, size.height + shift)
                close()
            }
            drawPath(botPath, color = wrapColor.copy(alpha = wrapColor.alpha * alpha))

            if (tearProgress < 0.25f) {
                drawLine(
                    color = seamColor.copy(alpha = (1f - tearProgress * 4f).coerceIn(0f, 1f)),
                    start = Offset(12f, midY),
                    end = Offset(size.width - 12f, midY),
                    strokeWidth = 1.6.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)),
                )
            }
        }

        if (tearProgress < 0.35f) {
            Column(
                modifier = Modifier
                    .graphicsLayer {
                        val a = (1f - tearProgress * 3f).coerceIn(0f, 1f)
                        alpha = a
                        scaleX = 0.9f + a * 0.1f
                        scaleY = 0.9f + a * 0.1f
                    }
                    .hardShadow(ZineInnerCardShape, offsetX = 2.dp, offsetY = 3.dp)
                    .background(colors.card.copy(alpha = 0.94f), ZineInnerCardShape)
                    .border(1.1.dp, colors.outline, ZineInnerCardShape)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = stringResource(R.string.zine_seal_title, vol),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.zine_seal_sub),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Box(
                    modifier = Modifier
                        .padding(top = 4.dp)
                        .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(999.dp))
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.zine_seal_cta),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                }
            }
        }
    }
}

@Composable
internal fun CoverHatchOverlay(label: String = stringResource(R.string.zine_cover_drawing)) {
    val colors = LocalChatColors.current
    val primary = MaterialTheme.colorScheme.primary
    val transition = rememberInfiniteTransition(label = "hatch")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2200, easing = LinearEasing), RepeatMode.Restart),
        label = "hatchPhase",
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.card.copy(alpha = 0.86f)),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val count = 12
            val step = (size.width + size.height) / count
            for (i in 0 until count) {
                val p = ((phase * 1.4f - i * 0.06f).coerceIn(0f, 1f))
                if (p <= 0f) continue
                val sx = i * step
                val sy = 0f
                val ex = sx - size.height
                val ey = size.height
                drawLine(
                    color = primary.copy(alpha = 0.35f),
                    start = Offset(sx, sy),
                    end = Offset(sx + (ex - sx) * p, sy + (ey - sy) * p),
                    strokeWidth = 3.5.dp.toPx(),
                )
            }
        }
        Box(
            modifier = Modifier
                .hardShadow(ZinePillShape, offsetX = 2.dp, offsetY = 2.dp)
                .background(colors.card, ZinePillShape)
                .border(1.dp, colors.outline, ZinePillShape)
                .padding(horizontal = 14.dp, vertical = 6.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}
