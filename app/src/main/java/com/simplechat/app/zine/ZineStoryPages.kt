package com.simplechat.app.zine

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import com.simplechat.app.ui.common.SheetButton
import com.simplechat.app.ui.common.rememberAssistantProfile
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
    val targetTop = if (showMemorySection) memoryTop else 0
    LaunchedEffect(showMemorySection, targetTop) {
        if (showMemorySection && targetTop > 0) scroll.scrollTo(targetTop)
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
internal fun ZinePageLetter(
    issue: ZineIssue,
    settings: ZineSettings,
    dipTrigger: Int,
    onSampleStart: (() -> Unit)?,
    onSealCapsule: (() -> Unit)?,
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
                if (issue.capsuleSealed || onSealCapsule != null) {
                    ZineCapsuleSeal(
                        vol = issue.vol,
                        animal = sealAnimal,
                        tone = settings.stampTone,
                        sealed = issue.capsuleSealed,
                        onStamp = onSealCapsule ?: {},
                        customStampFile = if (onSampleStart == null) settings.seasonBadge(sealAnimal) else null,
                    )
                }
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
