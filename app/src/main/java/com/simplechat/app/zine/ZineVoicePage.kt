package com.simplechat.app.zine

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.chat.AlieStickers
import com.simplechat.app.ui.chat.StickerArt
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.theme.LocalChatColors
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin
import kotlinx.coroutines.delay

@Composable
internal fun ZinePageVoice(
    issue: ZineIssue,
    stickyBoard: ZineStickyBoard = issue.stickyBoard,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val halfPage = maxHeight / 2
        val voice = issue.voiceClips.isNotEmpty()
        val completed = remember(stickyBoard) { stickyBoard.completedForReading() }
        val hasNotes = completed.notes.isNotEmpty()
        val compact = !voice && maxHeight < 540.dp
        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(if (voice) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                .padding(
                    start = 22.dp, end = 15.dp,
                    top = if (compact) 8.dp else 13.dp,
                    bottom = if (compact) 6.dp else 28.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(if (compact) 5.dp else 10.dp),
        ) {
            if (voice) {
                val reserve = if (hasNotes) (halfPage - 68.dp).coerceAtLeast(0.dp) else 0.dp
                VoiceReplay(issue, Modifier.heightIn(min = reserve))
            }
            if (hasNotes) {
                if (voice) DashedDivider(modifier = Modifier.padding(top = 4.dp))
                val saved = completed.notes.size
                val minor = if (voice && saved < completed.doneCount) {
                    stringResource(R.string.zine_sticky_saved_count, completed.doneCount, saved)
                } else stringResource(R.string.zine_sticky_section_done_only, completed.doneCount)
                ZineSectionHeader(stringResource(R.string.zine_sticky_section_title), minor)
                ZineStickyBoardDeskSection(
                    issueId = issue.id,
                    stickyBoard = completed,
                    modifier = if (voice) Modifier.heightIn(min = (halfPage - 36.dp).coerceAtLeast(0.dp))
                        else Modifier.weight(1f),
                    highlightsOnly = !voice,
                )
            }
        }
    }
}

@Composable
private fun VoiceReplay(issue: ZineIssue, modifier: Modifier) {
    var playingId by remember(issue.id) { mutableStateOf<String?>(null) }
    var activeLineIdx by remember(issue.id) { mutableIntStateOf(0) }

    LaunchedEffect(playingId) {
        val clip = issue.voiceClips.firstOrNull { it.id == playingId } ?: return@LaunchedEffect
        val totalLines = maxOf(1, clip.lines.size)
        activeLineIdx = 0
        while (playingId == clip.id) {
            delay(1800)
            activeLineIdx = (activeLineIdx + 1) % totalLines
        }
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ZineSectionHeader(
            title = stringResource(R.string.zr_replay),
            minor = stringResource(R.string.zine_page4_voice_minor, issue.stats.voiceMinutes),
        )

        issue.voiceClips.forEach { clip ->
            val playing = playingId == clip.id
            VoiceClipCard(
                clip = clip,
                playing = playing,
                activeLineIdx = if (playing) activeLineIdx else -1,
                onTogglePlay = {
                    playingId = if (playing) null else clip.id
                },
            )
        }
    }
}

@Composable
private fun VoiceClipCard(
    clip: ZineVoiceClip,
    playing: Boolean,
    activeLineIdx: Int,
    onTogglePlay: () -> Unit,
) {
    val colors = LocalChatColors.current
    val sticker = remember(clip.stickerId) { AlieStickers.byId[clip.stickerId] ?: AlieStickers.all.first() }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .hardShadow(ZineInnerCardShape, offsetX = 1.5.dp, offsetY = 2.5.dp)
            .background(colors.card, ZineInnerCardShape)
            .border(1.dp, colors.outline, ZineInnerCardShape)
            .padding(11.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .hardShadow(CircleShape, offsetX = 2.dp, offsetY = 2.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
                    .clickable(onClick = onTogglePlay),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (playing) AppIcons.Stop else AppIcons.Play,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(15.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = ZineCompiler.sanitizeDisplayText(clip.title),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${clip.whenLabel} · ${clip.duration}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        VoiceWaveform(clip.bars.ifEmpty { ZineVoiceClip.DEFAULT_WAVE_BARS }, playing)

        // Quote
        Row(
            modifier = Modifier
                .fillMaxWidth().height(IntrinsicSize.Min)
                .background(colors.pageBackground, RoundedCornerShape(10.dp)),
        ) {
            Box(
                modifier = Modifier
                    .width(2.5.dp)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.primary),
            )
            Text(
                text = "“${ZineCompiler.sanitizeDisplayText(clip.quote)}”",
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.5.sp, lineHeight = 20.sp),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
            )
        }

        if (clip.memorySaved) {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                ZineSmallTag(stringResource(R.string.zine_voice_memory_saved), accent = true)
            }
        }

        AnimatedVisibility(
            visible = playing && clip.lines.isNotEmpty(),
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                DashedDivider()
                clip.lines.forEachIndexed { idx, line ->
                    val on = idx == activeLineIdx
                    Text(
                        text = ZineCompiler.sanitizeDisplayText(line),
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                            lineHeight = 19.sp,
                        ),
                        color = if (on) colors.sayText else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                    )
                }
            }
        }

        if (clip.note.isNotBlank()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StickerArt(sticker, modifier = Modifier.size(40.dp))
                Text(
                    text = ZineCompiler.sanitizeDisplayText(clip.note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun VoiceWaveform(bars: List<Int>, playing: Boolean) {
    val colors = LocalChatColors.current
    val lit = MaterialTheme.colorScheme.primary
    val dim = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.42f)
    val wavePhase = if (playing && rememberMotionEnabled()) rememberInfiniteTransition(label = "wave").animateFloat(
        initialValue = 0f,
        targetValue = 6.283f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
        label = "wavePhase",
    ) else null

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(30.dp)
            .background(colors.fieldBackground, RoundedCornerShape(10.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .graphicsLayer(),
    ) {
        // 相位只在绘制时读取，避免每帧重组卡片、重新测量所有波形柱。
        val phase = wavePhase?.value ?: 0f
        val gap = 3.dp.roundToPx()
        val radius = 3.dp.toPx()
        val available = size.width.roundToInt() - gap * (bars.size - 1)
        if (available <= 0) return@Canvas
        // 沿用等权 Row 的像素舍入顺序，余量从起始端逐柱分配。
        val baseWidth = (available.toFloat() / bars.size).roundToInt()
        var remainder = available - baseWidth * bars.size
        var start = 0f
        bars.forEachIndexed { index, level ->
            val adjustment = remainder.sign
            remainder -= adjustment
            val width = (baseWidth + adjustment).toFloat()
            val amplitude = if (playing) 0.72f + 0.28f * sin(phase + index * 0.55f) else 1f
            val height = (size.height * (level / 100f * amplitude).coerceIn(0.2f, 1f)).roundToInt().toFloat()
            val left = if (layoutDirection == LayoutDirection.Rtl) size.width - start - width else start
            drawRoundRect(
                color = if (playing || index < 10) lit else dim,
                topLeft = Offset(left, ((size.height - height) / 2f).roundToInt().toFloat()),
                size = Size(width, height),
                cornerRadius = CornerRadius(minOf(radius, width / 2f, height / 2f)),
            )
            start += width + gap
        }
    }
}
