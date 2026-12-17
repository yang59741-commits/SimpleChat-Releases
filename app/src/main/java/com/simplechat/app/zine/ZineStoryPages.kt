package com.simplechat.app.zine

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.medication.LocalMedicationPrivacy
import com.simplechat.app.ui.chat.AlieStickers
import com.simplechat.app.ui.chat.StickerArt
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.SheetButton
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.rememberAssistantProfile
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.theme.CrayonGrapeDark
import com.simplechat.app.ui.theme.CrayonGrapeLight
import com.simplechat.app.ui.theme.CrayonMossDark
import com.simplechat.app.ui.theme.CrayonMossLight
import com.simplechat.app.ui.theme.CrayonPersimmonDark
import com.simplechat.app.ui.theme.CrayonPersimmonLight
import com.simplechat.app.ui.theme.CrayonSkyDark
import com.simplechat.app.ui.theme.CrayonSkyLight
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import kotlinx.coroutines.delay

@Composable
internal fun ZinePageTopicsMemories(
    issue: ZineIssue,
    showMemorySection: Boolean = false,
    onOpenMemory: ((memoryId: String) -> Unit)?,
    animateSea: Boolean = true,
    onChat: ((String, String) -> Unit)? = null,
) {
    val colors = LocalChatColors.current
    val isDark = LocalIsDarkTheme.current
    val barPalette = if (isDark) {
        listOf(CrayonPersimmonDark, CrayonSkyDark, CrayonMossDark, CrayonGrapeDark)
    } else {
        listOf(CrayonPersimmonLight, CrayonSkyLight, CrayonMossLight, CrayonGrapeLight)
    }
    var expandedTopic by remember(issue.id) { mutableIntStateOf(0) }

    val scroll = rememberScrollState()
    var memoryTop by remember { mutableIntStateOf(0) }
    LaunchedEffect(showMemorySection, memoryTop) {
        if (showMemorySection && memoryTop > 0) scroll.scrollTo(memoryTop)
        else if (!showMemorySection) scroll.scrollTo(0)
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(start = 22.dp, end = 15.dp, top = 13.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ZineSectionHeader(
            title = stringResource(R.string.zine_page3_topics_title),
            minor = stringResource(R.string.zine_page3_topics_hint),
        )

        if (issue.topics.isEmpty()) {
            Text(
                text = stringResource(R.string.zine_page3_topics_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            issue.topics.forEachIndexed { idx, topic ->
                val expanded = expandedTopic == idx
                val barColor = barPalette[idx % barPalette.size]
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (expanded) colors.card else colors.pageBackground)
                        .border(
                            1.3.dp,
                            if (expanded) MaterialTheme.colorScheme.primary else colors.outline,
                            RoundedCornerShape(12.dp),
                        )
                        .clickable { expandedTopic = if (expanded) -1 else idx }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "# ${ZineCompiler.sanitizeDisplayText(topic.name)}",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = stringResource(R.string.zine_topic_turns, topic.turns),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                            ),
                            color = colors.sayText,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                            .height(7.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(colors.fieldBackground),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth((topic.pct / 100f).coerceIn(0.18f, 1f))
                                .height(7.dp)
                                .background(barColor, RoundedCornerShape(999.dp)),
                        )
                    }
                    val cleanQuote = ZineCompiler.sanitizeDisplayText(topic.quote)
                    AnimatedVisibility(
                        visible = expanded && cleanQuote.isNotBlank(),
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut(),
                    ) {
                        Column(modifier = Modifier.padding(top = 7.dp)) {
                            DashedDivider()
                            Text(
                                text = "${topic.date} · “$cleanQuote”",
                                style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        }
                    }
                }
            }
        }

        if (issue.excerpts.isNotEmpty()) {
            ZineSectionHeader(stringResource(R.string.sample_zine_excerpts), stringResource(R.string.sample_zine_excerpts_hint))
            issue.excerpts.forEachIndexed { index, excerpt -> ZineExcerptNote(excerpt, index, onChat) }
        }

        Spacer(Modifier.height(4.dp).onGloballyPositioned { coords ->
            memoryTop = coords.positionInParent().y.toInt() + coords.size.height
        })
        ZineSectionHeader(
            title = if (issue.stats.newMemories > issue.memories.size) stringResource(R.string.zr_selected_mem, issue.memories.size, issue.stats.newMemories) else stringResource(R.string.zine_page3_memories_title, issue.memories.size),
            minor = stringResource(R.string.zine_page3_memories_hint),
        )

        if (issue.memories.isEmpty()) {
            Text(
                text = stringResource(R.string.zine_page3_memories_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            var letter by remember(issue.id, LocalMedicationPrivacy.current) { mutableStateOf<Pair<ZineMemoryItem, Offset>?>(null) }
            ZineMemoryDriftSea(
                memories = issue.memories,
                onOpenLetter = { memory, mouth -> letter = memory to mouth },
                animateSea = animateSea,
            )
            letter?.let { (memory, mouth) ->
                ZineBottleLetter(
                    memory = memory,
                    vol = issue.vol,
                    mouthOnScreen = mouth,
                    onDismiss = { letter = null },
                    onLocate = onOpenMemory?.let { locate -> { letter = null; locate(memory.id) } },
                )
            }
        }
    }
}

@Composable
internal fun ZinePageVoice(
    issue: ZineIssue,
    stickyBoard: ZineStickyBoard = issue.stickyBoard,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val halfPage = maxHeight / 2
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 22.dp, end = 15.dp, top = 13.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val completed = remember(stickyBoard) { stickyBoard.completedForReading() }
            // 没有完成记录就不画空夹板，短回放时把整摞夹板留在下半页。
            val reserve = if (completed.notes.isEmpty()) 0.dp else (halfPage - 68.dp).coerceAtLeast(0.dp)
            VoiceReplay(issue, Modifier.heightIn(min = reserve))
            if (completed.notes.isNotEmpty()) {
                DashedDivider(modifier = Modifier.padding(top = 4.dp))
                val saved = completed.notes.size
                val minor = if (saved < completed.doneCount) {
                    stringResource(R.string.zine_sticky_saved_count, completed.doneCount, saved)
                } else stringResource(R.string.zine_sticky_section_done_only, saved)
                ZineSectionHeader(stringResource(R.string.zine_sticky_section_title), minor)
                ZineStickyBoardDeskSection(
                    issueId = issue.id,
                    stickyBoard = completed,
                    modifier = Modifier.heightIn(min = (halfPage - 36.dp).coerceAtLeast(0.dp)),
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

        if (issue.voiceClips.isEmpty()) {
            val calmSticker = remember { AlieStickers.byId["alie_sleepy"] ?: AlieStickers.all.first() }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp, bottom = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                StickerArt(calmSticker, modifier = Modifier.size(72.dp))
                Text(
                    text = stringResource(R.string.zine_page4_voice_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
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
    val wavePhase = if (playing && rememberMotionEnabled()) rememberInfiniteTransition(label = "wave").animateFloat(
        initialValue = 0f,
        targetValue = 6.283f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
        label = "wavePhase",
    ).value else 0f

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

        // Cassette waveform bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(30.dp)
                .background(colors.fieldBackground, RoundedCornerShape(10.dp))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val bars = clip.bars.ifEmpty { ZineVoiceClip.DEFAULT_WAVE_BARS }
            bars.forEachIndexed { idx, h ->
                val mod = if (playing) {
                    val osc = (0.72f + 0.28f * kotlin.math.sin(wavePhase + idx * 0.55f))
                    (h / 100f * osc).coerceIn(0.2f, 1f)
                } else {
                    (h / 100f).coerceIn(0.2f, 1f)
                }
                val lit = playing || idx < 10
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(mod)
                        .background(
                            if (lit) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.42f),
                            RoundedCornerShape(3.dp),
                        ),
                )
            }
        }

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
internal fun ZinePageLetter(
    issue: ZineIssue,
    settings: ZineSettings,
    dipTrigger: Int,
    onSampleStart: (() -> Unit)?,
    onSealCapsule: () -> Unit,
) {
    val colors = LocalChatColors.current
    val profile = if (onSampleStart != null) sampleProfile() else rememberAssistantProfile()
    val sticker = remember(issue.letter.stickerId) {
        AlieStickers.byId[issue.letter.stickerId] ?: AlieStickers.byId["alie_happy"] ?: AlieStickers.all.first()
    }
    val issueSeason = ZineSeasonAnimal.fromId(issue.seasonAnimal)
    val sealAnimal = ZineStamps.pickAnimal(settings.stampMode, issueSeason, 6, settings.seasonOverride)

    val dipOffset = remember { Animatable(0f) }
    var lastPlayedDip by remember { mutableIntStateOf(dipTrigger) }
    LaunchedEffect(dipTrigger) {
        if (dipTrigger > lastPlayedDip) {
            lastPlayedDip = dipTrigger
            delay(180)
            dipOffset.animateTo(2.5f, tween(110))
            dipOffset.animateTo(0f, tween(200))
        } else {
            lastPlayedDip = dipTrigger
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 22.dp, end = 15.dp, top = 13.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer { translationY = dipOffset.value }
                .background(colors.pageBackground, RoundedCornerShape(14.dp))
                .border(1.4.dp, colors.outline, RoundedCornerShape(14.dp))
                .padding(horizontal = 14.dp, vertical = 13.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                StickerArt(sticker, modifier = Modifier.size(54.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.zine_letter_heading, profile.name),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.zine_letter_sub, issue.postmarkDate),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // 信纸横线正文
            Box(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (issue.letter.action.isNotBlank()) {
                        Text(
                            text = ZineCompiler.sanitizeDisplayText(issue.letter.action),
                            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 26.sp),
                            color = colors.actionText,
                        )
                    }
                    issue.letter.paragraphs.forEach { para ->
                        Text(
                            text = ZineCompiler.sanitizeDisplayText(para),
                            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 26.sp),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }

            // 落款 + 时间胶囊盖章
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ZineSeasonArt(issue.weekEndIso)
                Spacer(Modifier.weight(1f))
                Text(
                    text = "—— ${profile.name}",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = colors.sayText,
                    modifier = Modifier.padding(end = 6.dp),
                )
                ZineCapsuleSeal(
                    vol = issue.vol,
                    animal = sealAnimal,
                    tone = settings.stampTone,
                    sealed = issue.capsuleSealed,
                    onStamp = onSealCapsule,
                    customStampFile = if (onSampleStart == null) settings.seasonBadge(sealAnimal) else null,
                )
            }
        }

        if (onSampleStart != null) {
            SheetButton(stringResource(R.string.sample_zine_start), onSampleStart, Modifier.fillMaxWidth(), primary = true)
        }

        // 书尾版权页注脚
        Text(
            text = stringResource(R.string.zine_colophon_quote),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
        )
    }
}

@Composable
private fun memoryCategoryLabel(category: String): String = when (category) {
    "preference" -> stringResource(R.string.memory_category_preference)
    "profile" -> stringResource(R.string.memory_category_profile)
    "goal" -> stringResource(R.string.memory_category_goal)
    "agreement" -> stringResource(R.string.memory_category_agreement)
    else -> stringResource(R.string.settings_memory)
}
