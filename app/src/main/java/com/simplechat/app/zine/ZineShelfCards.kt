package com.simplechat.app.zine

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.LoadedImage
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.util.Locale

// 滚动时只保留布局引用，点击时再读取当前窗口坐标。
internal class ZineIssueAnchor {
    private var coordinates: LayoutCoordinates? = null
    val modifier = Modifier.onGloballyPositioned { coordinates = it }

    fun open(id: String, onOpenIssueAt: ((String, Rect) -> Unit)?, fallback: () -> Unit) {
        val bounds = coordinates?.takeIf { it.isAttached }?.boundsInWindow()
        if (onOpenIssueAt != null && bounds != null && !bounds.isEmpty) onOpenIssueAt(id, bounds)
        else fallback()
    }
}

internal const val MAX_FOOTPRINT_PAWS = 10

internal data class FootprintPawSlot(
    val vol: Int,
    val issue: ZineIssue?,
)

internal fun buildFootprintPawSlots(
    issues: List<ZineIssue>,
    maxSlots: Int = MAX_FOOTPRINT_PAWS,
): List<FootprintPawSlot> {
    val count = maxSlots.coerceAtLeast(1)
    val byVol = issues.associateBy { it.vol }
    val maxVol = maxOf(count, issues.maxOfOrNull { it.vol } ?: count)
    val startVol = (maxVol - (count - 1)).coerceAtLeast(1)
    return List(count) { idx ->
        val vol = startVol + idx
        FootprintPawSlot(vol = vol, issue = byVol[vol])
    }
}

@Composable
internal fun ChronicleHeroCard(
    summary: ZineChronicleSummary,
    issues: List<ZineIssue>,
    onOpenIssue: (String) -> Unit,
    onGenerateNow: () -> Unit,
    onOpenIssueAt: ((String, Rect) -> Unit)? = null,
) {
    val colors = LocalChatColors.current
    val isDark = LocalIsDarkTheme.current
    val zinePage = if (isDark) Color(0xFF2B241E) else Color(0xFFFFFCF4)
    val tint = colors.capsuleSelected
    val pawSlots = remember(issues) { buildFootprintPawSlots(issues, MAX_FOOTPRINT_PAWS) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .hardShadow(ZineCardShape, offsetX = 2.dp, offsetY = 3.dp)
            .background(Brush.linearGradient(listOf(zinePage, tint)), ZineCardShape)
            .border(1.dp, colors.outline, ZineCardShape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.zine_chronicle_title),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.zine_chronicle_since, summary.startedSince),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Box(
                modifier = Modifier
                    .zinePressable(
                        shape = ZinePillShape,
                        background = colors.card,
                        onClick = onGenerateNow,
                        borderWidth = 1.dp,
                    )
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = AppIcons.Chalkboard,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        text = stringResource(R.string.zine_bind_this_week),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }

        // 4 格足迹统计数字
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ChronicleStatBox("${summary.totalWeeks}", stringResource(R.string.zine_stat_weeks), Modifier.weight(1f))
            ChronicleStatBox("${summary.totalMemories}", stringResource(R.string.zine_stat_memories), Modifier.weight(1f))
            ChronicleStatBox("${summary.totalMedDays}", zineLabel(R.string.zine_stat_stamps, R.string.zp_habit), Modifier.weight(1f))
            ChronicleStatBox("${summary.totalVoiceMinutes}m", stringResource(R.string.zine_stat_voice), Modifier.weight(1f))
        }

        // 最多 10 枚交错前行的兽爪足迹（已装订的期数点击可直接翻阅）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .padding(top = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val pawPainter = painterResource(R.drawable.stamp_alie_paw)
            val filledColor = MaterialTheme.colorScheme.primary
            val emptyColor = colors.outline
            pawSlots.forEachIndexed { idx, slot ->
                val issue = slot.issue
                val walked = issue != null
                val upperStep = idx % 2 == 0
                val stepOffsetY = if (upperStep) (-6).dp else 6.dp
                val stepRotDeg = if (upperStep) 82f else 98f
                val desc = if (issue != null) {
                    stringResource(
                        R.string.zine_footprint_paw_filled,
                        slot.vol,
                        ZineCompiler.sanitizeDisplayText(issue.title),
                    )
                } else {
                    stringResource(R.string.zine_footprint_paw_empty, slot.vol)
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(8.dp))
                        .then(
                            if (issue != null) {
                                val anchor = remember { ZineIssueAnchor() }
                                anchor.modifier.clickable(role = Role.Button) {
                                    anchor.open(issue.id, onOpenIssueAt) { onOpenIssue(issue.id) }
                                }
                            } else {
                                Modifier
                            },
                        )
                        .semantics { contentDescription = desc },
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        modifier = Modifier.offset(y = stepOffsetY),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(0.dp),
                    ) {
                        Image(
                            painter = pawPainter,
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            colorFilter = ColorFilter.tint(if (walked) filledColor else emptyColor),
                            modifier = Modifier
                                .size(22.dp)
                                .alpha(if (walked) 0.94f else 0.28f)
                                .rotate(stepRotDeg),
                        )
                        Text(
                            text = "${slot.vol}",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 8.sp,
                                lineHeight = 9.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = if (walked) FontWeight.Bold else FontWeight.Medium,
                            ),
                            color = if (walked) filledColor
                            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.48f),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChronicleStatBox(value: String, label: String, modifier: Modifier = Modifier) {
    val colors = LocalChatColors.current
    Column(
        modifier = modifier
            .background(colors.card.copy(alpha = 0.85f), RoundedCornerShape(10.dp))
            .border(1.dp, colors.outline, RoundedCornerShape(10.dp))
            .padding(vertical = 6.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall.copy(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
            ),
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ZineIssueCard(
    issue: ZineIssue,
    isLatest: Boolean,
    onClick: () -> Unit,
    onOpenIssueAt: ((String, Rect) -> Unit)? = null,
) {
    val colors = LocalChatColors.current
    val anchor = remember { ZineIssueAnchor() }
    val magazineState = rememberZineImageState(issue.magazineCoverFile, maxEdge = 360)
    val needFallbackThumb = !issue.magazineCoverIsFull || issue.magazineCoverFile == null || magazineState is LoadedImage.Missing
    val thumbState = rememberZineImageState(if (needFallbackThumb) issue.coverFile else null, maxEdge = 360)
    val magazine = magazineState.bitmapOrNull
    val thumbImage = thumbState.bitmapOrNull
    val loadingCover = when {
        issue.magazineCoverFile != null && issue.magazineCoverIsFull ->
            magazineState is LoadedImage.Loading ||
                (magazineState is LoadedImage.Missing && issue.coverFile != null && thumbState is LoadedImage.Loading)
        issue.magazineCoverFile != null && issue.coverFile != null ->
            magazineState is LoadedImage.Loading || thumbState is LoadedImage.Loading
        issue.coverFile != null -> thumbState is LoadedImage.Loading
        else -> false
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .zinePressable(
                shape = ZineCardShape,
                background = colors.card,
                onClick = { anchor.open(issue.id, onOpenIssueAt, onClick) },
                borderWidth = 1.dp,
            )
            .padding(11.dp),
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        // Mini cover thumbnail
        Box(
            modifier = anchor.modifier
                .width(88.dp)
                .height(104.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(colors.fieldBackground)
                .border(1.4.dp, colors.outline, RoundedCornerShape(11.dp)),
        ) {
            if (magazine != null && issue.magazineCoverIsFull) {
                MagazineFullCover(issue = issue, cover = magazine, isLatest = isLatest)
                return@Box
            }
            if (magazine != null && thumbImage != null) {
                MagazineLayout(issue, magazine, thumbImage, isLatest)
                return@Box
            }
            if (loadingCover) return@Box
            if (thumbImage != null) {
                Image(
                    bitmap = thumbImage,
                    contentDescription = issue.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    ZineCutoutStamp(
                        animal = ZineSeasonAnimal.fromId(issue.seasonAnimal),
                        tone = ZineStampTone.AUTO,
                        size = 48.dp,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(4.dp)
                    .background(Color(0xB8221A15), RoundedCornerShape(6.dp))
                    .padding(horizontal = 6.dp, vertical = 1.dp),
            ) {
                Text(
                    text = String.format(Locale.US, "VOL.%02d", issue.vol),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 9.5.sp,
                    ),
                    color = Color(0xFFFFF8EC),
                )
            }
            if (issue.sealed || isLatest) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(6.dp))
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                ) {
                    Text(
                        text = stringResource(if (issue.sealed) R.string.zine_badge_unsealed else R.string.zine_badge_latest),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp, fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .height(104.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = ZineCompiler.sanitizeDisplayText(issue.title),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold, lineHeight = 19.sp),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${issue.dateRange} · ${issue.postmarkPlace}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ZineSmallTag(stringResource(R.string.zine_tag_stamps, issue.stats.medDone, issue.stats.medTotal))
                ZineSmallTag(stringResource(R.string.zine_tag_memories, issue.stats.newMemories))
                if (issue.stats.voiceMinutes > 0) {
                    ZineSmallTag(stringResource(R.string.zine_tag_voice, issue.stats.voiceMinutes))
                }
                if (issue.capsuleSealed) {
                    ZineSmallTag(stringResource(R.string.zine_tag_sealed), accent = true)
                }
            }
        }
    }
}
