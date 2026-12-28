package com.simplechat.app.ui.adventure

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.adventure.AdventureBlueprint
import com.simplechat.app.adventure.AdventureBookProgress
import com.simplechat.app.adventure.AdventureNodeDef
import com.simplechat.app.ui.chat.AdventureController
import com.simplechat.app.ui.common.AppSwitch
import com.simplechat.app.ui.common.CrayonSheet
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.io.File

/**
 * 奇遇结局展示页（车票形态）：
 * - 上半主票：全彩封面插画、故事名、结局名、简介与落章动效印章；
 * - 下半票根：每解锁一个结局打穿一颗星形孔，未解锁以虚线星孔留白；
 * - 底部唯一主按钮「回到日常，聊聊这趟旅行」加一行轻量文字链接。
 */
@Composable
internal fun AdventureEndingSheet(
    adventure: AdventureController,
    story: AdventureBlueprint,
    progress: AdventureBookProgress,
    ending: AdventureNodeDef?,
    companionName: String,
    streaming: Boolean,
    onReturnToDaily: (remember: Boolean) -> Unit,
    onExploreTree: () -> Unit,
    onBackToShelf: () -> Unit,
    onDismiss: () -> Unit,
    coverFile: File? = null,
) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val busy = adventure.busy
    val returned = adventure.returned
    val memoryAvailable = adventure.memoryAvailable
    var keepMemory by remember(ending?.id, returned) { mutableStateOf(true) }
    val saveMemory = memoryAvailable && keepMemory
    val isHidden = ending?.isHidden == true

    val ticketPaper = AdventureTicketColors.paper(dark)
    val ticketInk = AdventureTicketColors.ink(dark)
    val ticketSub = AdventureTicketColors.sub(dark)
    val sealColor = if (isHidden) AdventureTicketColors.hidden(dark) else AdventureTicketColors.seal(dark)
    val allEndings = remember(story) { story.endingNodes() }
    val endingTitle = ending?.title?.let(::adventureNodeName)
        ?: stringResource(R.string.adventure_ui_complete)

    CrayonSheet(onDismiss = onDismiss, dismissEnabled = !busy) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 车票主体 + 票根紧贴拼接
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp, vertical = 2.dp),
            ) {
                // 上半：主票面（封面插画 + 结局正文 + 落章动画印章）
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .adventureTicket(TicketCut.MAIN, seed = 47),
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        AdventureCoverPicture(
                            book = story,
                            coverFile = coverFile,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(156.dp)
                                .clip(RoundedCornerShape(topStart = 15.dp, topEnd = 15.dp)),
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 18.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Text(
                                text = story.title,
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.5.sp),
                                color = ticketSub,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = endingTitle,
                                style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.5.sp, lineHeight = 28.sp),
                                fontWeight = FontWeight.Bold,
                                color = ticketInk,
                            )
                            val desc = ending?.summary?.takeIf { it.isNotBlank() }
                                ?: stringResource(R.string.adventure_ui_turns, companionName, adventure.turnCount)
                            Text(
                                text = desc,
                                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.2.sp, lineHeight = 23.sp),
                                color = ticketSub,
                            )
                        }
                    }

                    if (ending != null) {
                        val stampText = when {
                            isHidden -> stringResource(R.string.adventure_ending_stamp_hidden)
                            progress.isFullyCollected(story) -> stringResource(R.string.adventure_book_stamp_all)
                            else -> stringResource(R.string.adventure_book_stamp_clear)
                        }
                        AdventureSeal(
                            text = stampText,
                            color = sealColor,
                            paper = ticketPaper,
                            size = 88.dp,
                            stamping = true,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 110.dp, end = 16.dp),
                        )
                    }
                }

                // 下半：星形打孔票根（每个结局一颗孔）
                if (allEndings.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .adventureTicket(TicketCut.STUB, seed = 59)
                            .padding(horizontal = 12.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        allEndings.forEach { item ->
                            val unlocked = item.id in progress.unlockedEndingIds || item.id == ending?.id
                            Column(
                                modifier = Modifier.weight(1f),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                AdventureStarHole(punched = unlocked)
                                Text(
                                    text = when {
                                        unlocked -> adventureNodeName(item.title)
                                        item.isHidden -> stringResource(R.string.adventure_tree_hidden_locked)
                                        else -> stringResource(R.string.adventure_ending_unreached)
                                    },
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.5.sp, lineHeight = 16.sp),
                                    fontWeight = if (unlocked) FontWeight.Bold else FontWeight.Normal,
                                    color = if (unlocked) ticketInk else ticketSub,
                                    textAlign = TextAlign.Center,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            if (busy) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    AdventureWaiting(stringResource(R.string.adventure_ui_returning))
                    AdventureTextLink(stringResource(R.string.action_cancel), adventure::cancel)
                }
                return@Column
            }

            if (!returned) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = saveMemory,
                            enabled = memoryAvailable,
                            role = Role.Switch,
                            onValueChange = { keepMemory = it },
                        )
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.adventure_ending_keep_title),
                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = stringResource(
                                if (memoryAvailable) R.string.adventure_ending_keep_sub
                                else R.string.adventure_ui_no_memory,
                            ),
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                            color = colors.processText,
                        )
                    }
                    AppSwitch(checked = saveMemory, onCheckedChange = null, enabled = memoryAvailable)
                }
            } else {
                Text(
                    text = stringResource(R.string.adventure_ui_returned),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.processText,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }

            adventure.error?.let { err ->
                Text(err, style = MaterialTheme.typography.bodySmall, color = colors.dangerText)
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (!returned) {
                    AdventureMainButton(
                        text = stringResource(R.string.adventure_ui_home),
                        onClick = { onReturnToDaily(saveMemory) },
                        enabled = !streaming,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                ) {
                    AdventureTextLink(stringResource(R.string.adventure_ending_explore_tree), onExploreTree)
                    AdventureTextLink(stringResource(R.string.adventure_ending_back_shelf), onBackToShelf)
                    AdventureTextLink(stringResource(R.string.adventure_ending_stay_short), onDismiss)
                }
            }
        }
    }
}
