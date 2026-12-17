package com.simplechat.app.zine

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.ui.common.AssistantAvatar
import com.simplechat.app.ui.common.rememberAssistantProfile
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme

private val DayStampSize = 38.dp

@Composable
internal fun ZinePageStamps(
    issue: ZineIssue,
    settings: ZineSettings,
    sample: Boolean,
    onInspectImage: (file: String, title: String, sub: String) -> Unit,
) {
    val colors = LocalChatColors.current
    val profile = if (sample) sampleProfile() else rememberAssistantProfile()
    var proof by remember(issue.id, issue.days) { mutableStateOf<ZineDayStamp?>(null) }
    val issueSeason = ZineSeasonAnimal.fromId(issue.seasonAnimal)
    val animals = remember(issue.days, settings.stampMode, issueSeason, settings.seasonOverride) {
        issue.days.take(7).mapIndexed { idx, day ->
            if (day.done) ZineStamps.pickAnimal(settings.stampMode, issueSeason, idx, settings.seasonOverride) else null
        }
    }
    val store = if (sample) null else (LocalContext.current.applicationContext as App).container.zineStore

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 22.dp, end = 15.dp, top = 13.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ZineSectionHeader(
            title = zineLabel(R.string.zine_page2_stamps_title, R.string.zp_week_habit),
            minor = stringResource(R.string.zine_page2_stamps_minor, issue.stats.medDone, issue.stats.medTotal),
        )

        // 7-day cutout stamp strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.pageBackground, RoundedCornerShape(14.dp))
                .border(1.3.dp, colors.outline, RoundedCornerShape(14.dp))
                .padding(horizontal = 4.dp, vertical = 9.dp),
        ) {
            issue.days.take(7).forEachIndexed { idx, day ->
                val targetFile = day.rewardFile ?: day.photoFile
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = day.done && targetFile != null) { proof = if (proof == day) null else day }
                        .padding(vertical = 3.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = day.wd,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val animal = animals[idx]
                    if (animal != null) {
                        ZineCutoutStamp(
                            animal = animal,
                            tone = settings.stampTone,
                            customStampFile = store?.seasonStampFile(settings, animal),
                            size = DayStampSize,
                            tiltDeg = ZineStamps.dayTilt(idx),
                            milestone = day.milestone,
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .padding(2.dp)
                                .border(1.3.dp, colors.outline, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("·", color = colors.placeholder)
                        }
                    }
                    Text(
                        text = if (day.done) day.time.ifBlank { "✓" } else "—",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 9.sp,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                    if (day.weather.isNotBlank()) {
                        Text(
                            text = "${day.weather}${day.temp}",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        proof?.let { day ->
            (day.photoFile ?: day.rewardFile)?.let { file ->
                val photo = if (sample) sampleImage(file) else rememberZineImage(file, 720)
                Column(Modifier.fillMaxWidth().background(colors.fieldBackground, RoundedCornerShape(12.dp)).clickable {
                    onInspectImage(file, day.date, day.time)
                }.padding(8.dp)) {
                    Text(listOf(day.date, day.time, day.weather, day.temp).filter(String::isNotBlank).joinToString(" · "))
                    if (photo != null) Image(photo, day.date, Modifier.fillMaxWidth().height(160.dp), contentScale = ContentScale.Fit)
                }
            }
        }
        // Full-attendance paw medal card
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.pageBackground, RoundedCornerShape(14.dp))
                .border(1.3.dp, colors.outline, RoundedCornerShape(14.dp))
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ZineAttendanceStamp(
                done = issue.medSummary.done,
                total = issue.medSummary.total,
                tone = settings.stampTone,
                customPawFile = store?.pawFile(settings.customPawFile),
                size = 92.dp,
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AssistantAvatar(avatar = profile.avatar, size = 22.dp, contentDescription = profile.name)
                    Text(
                        text = stringResource(R.string.zine_paw_medal_by, profile.name),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = colors.sayText,
                    )
                }
                Text(
                    text = issue.medSummary.headline,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold, lineHeight = 19.sp),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = if (issue.medSummary.avgTime.isNotBlank()) {
                        stringResource(R.string.zine_paw_avg_time, issue.medSummary.avgTime)
                    } else {
                        zineLabel(R.string.zine_paw_tap_hint, R.string.zine_checkin_art)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // Weather Polaroids grid
        if (issue.polaroids.isNotEmpty()) {
            ZineSectionHeader(
                title = stringResource(R.string.zine_page2_polaroids_title),
                minor = stringResource(R.string.zine_page2_polaroids_hint),
            )
            val rows = issue.polaroids.chunked(2)
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                rows.forEachIndexed { rIdx, pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(11.dp),
                    ) {
                        pair.forEachIndexed { cIdx, pol ->
                            val rot = if ((rIdx * 2 + cIdx) % 2 == 0) -1.6f else 1.8f
                            PolaroidTile(
                                polaroid = pol,
                                sample = sample,
                                rotationDeg = rot,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    pol.imageFile?.let {
                                        onInspectImage(it, pol.title, listOf("${pol.day} ${pol.date}", pol.weather).filter { it.isNotBlank() }.joinToString(" · "))
                                    }
                                },
                            )
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun PolaroidTile(
    polaroid: ZinePolaroid,
    sample: Boolean,
    rotationDeg: Float,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = LocalChatColors.current
    val isDark = LocalIsDarkTheme.current
    val image = if (sample) sampleImage(polaroid.imageFile) else rememberZineImage(polaroid.imageFile, maxEdge = 640)
    val gold = if (isDark) Color(0xFFF0B85B) else Color(0xFFD9942A)

    Column(
        modifier = modifier
            .rotate(rotationDeg)
            .zinePressable(
                shape = ZineSmallCardShape,
                background = colors.card,
                onClick = onClick,
                borderWidth = 1.dp,
            )
            .padding(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(4f / 3f)
                .clip(RoundedCornerShape(7.dp))
                .background(colors.fieldBackground),
        ) {
            if (image != null) {
                Image(
                    bitmap = image,
                    contentDescription = polaroid.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (polaroid.weather.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(5.dp)
                        .background(Color(0xA81C1612), RoundedCornerShape(999.dp))
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                ) {
                    Text(
                        text = polaroid.weather,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 9.5.sp,
                        ),
                        color = Color(0xFFFFF8EC),
                    )
                }
            }
            if (polaroid.milestone) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(5.dp)
                        .background(gold, RoundedCornerShape(999.dp))
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                ) {
                    Text(
                        text = "★",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 9.5.sp),
                        color = Color(0xFF2B211A),
                    )
                }
            }
        }
        Text(
            text = polaroid.title,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp, start = 2.dp, end = 2.dp),
        )
        Text(
            text = "${polaroid.day} · ${polaroid.date}",
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 2.dp, vertical = 1.dp),
        )
    }
}
