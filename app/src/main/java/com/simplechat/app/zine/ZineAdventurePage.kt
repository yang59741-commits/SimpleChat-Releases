package com.simplechat.app.zine

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.adventure.AdventureCoverArt
import com.simplechat.app.ui.adventure.AdventureSeal
import com.simplechat.app.ui.adventure.AdventureTicketColors
import com.simplechat.app.ui.adventure.CloudTrainArt
import com.simplechat.app.ui.adventure.TicketCut
import com.simplechat.app.ui.adventure.adventureNodeName
import com.simplechat.app.ui.adventure.adventureTicket
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme

/**
 * 周刊里的「本周故事」票根页：
 * - 用胶带贴着一张撕下来的结局车票（封面、结局名、轮次与印章与结局页一致）；
 * - 对话摘录还原聊天站位：你说的话靠右，对方说的靠左。
 */
@Composable
internal fun ZineAdventurePage(story: ZineAdventure) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val ticketPaper = AdventureTicketColors.paper(dark)
    val ticketInk = AdventureTicketColors.ink(dark)
    val ticketSub = AdventureTicketColors.sub(dark)
    val sealColor = if (story.endingHidden) AdventureTicketColors.hidden(dark) else AdventureTicketColors.seal(dark)
    val title = story.storyTitle.ifBlank { stringResource(R.string.adventure_ui_story) }
    val headline = story.endingTitle.takeIf { it.isNotBlank() }?.let(::adventureNodeName) ?: title
    val tapeColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.36f)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 24.dp, end = 20.dp, top = 18.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        ZineSectionHeader(stringResource(R.string.zine_adventure_heading), story.date)

        // 倾斜并用纸胶带贴在周刊页上的撕边车票
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp)
                .rotate(-1.6f),
            contentAlignment = Alignment.TopCenter,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .adventureTicket(TicketCut.TORN, seed = 43),
            ) {
                Column(Modifier.fillMaxWidth()) {
                    AdventureCoverArt(
                        artId = story.coverArtId.ifBlank { CloudTrainArt },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(152.dp)
                            .clip(RoundedCornerShape(topStart = 15.dp, topEnd = 15.dp)),
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 18.dp, end = 112.dp, top = 10.dp, bottom = 22.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        if (story.endingTitle.isNotBlank()) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.5.sp),
                                color = ticketSub,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = headline,
                            style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp, lineHeight = 27.sp),
                            fontWeight = FontWeight.Bold,
                            color = ticketInk,
                        )
                        val subLine = when {
                            story.turns > 0 -> stringResource(
                                R.string.adventure_ui_turns,
                                stringResource(R.string.zine_adventure_companion),
                                story.turns,
                            )
                            story.genreLabel.isNotBlank() -> "${stringResource(R.string.zine_adventure_stub)} · ${story.genreLabel}"
                            else -> stringResource(R.string.zine_adventure_stub)
                        }
                        Text(
                            text = subLine,
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.5.sp),
                            color = ticketSub,
                        )
                    }
                }

                AdventureSeal(
                    text = stringResource(
                        when {
                            story.endingHidden -> R.string.adventure_ending_stamp_hidden
                            story.endingTitle.isBlank() -> R.string.adventure_stamp_keepsake
                            else -> R.string.adventure_book_stamp_clear
                        },
                    ),
                    color = sealColor,
                    paper = ticketPaper,
                    size = 86.dp,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 128.dp, end = 14.dp),
                )
            }

            // 顶边半透明和纸胶带
            Box(
                modifier = Modifier
                    .offset(y = (-11).dp)
                    .size(width = 92.dp, height = 24.dp)
                    .rotate(2f)
                    .background(tapeColor, RoundedCornerShape(2.dp)),
            )
        }

        // 摘录对白：你说的话靠右，对方说的靠左
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            if (story.userLine.isNotBlank()) {
                val meInk = lerp(colors.userBubbleLine, MaterialTheme.colorScheme.onBackground, 0.35f)
                Column(
                    modifier = Modifier
                        .align(Alignment.End)
                        .widthIn(max = 300.dp),
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = stringResource(R.string.zine_adventure_me),
                        style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp),
                        color = colors.processText,
                    )
                    Text(
                        text = story.userLine,
                        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.5.sp, lineHeight = 28.sp),
                        color = meInk,
                        textAlign = TextAlign.End,
                    )
                }
            }

            Column(
                modifier = Modifier
                    .align(Alignment.Start)
                    .widthIn(max = 300.dp),
                horizontalAlignment = Alignment.Start,
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = stringResource(
                        if (story.storyFragment) R.string.zine_adventure_fragment else R.string.zine_adventure_companion,
                    ),
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp),
                    color = colors.processText,
                )
                Text(
                    text = story.companionLine,
                    style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.5.sp, lineHeight = 28.sp),
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
        }

        Text(
            text = story.footer.ifBlank { stringResource(R.string.zine_adventure_footer) },
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 14.sp, lineHeight = 23.sp),
            color = colors.processText,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
        )
    }
}
