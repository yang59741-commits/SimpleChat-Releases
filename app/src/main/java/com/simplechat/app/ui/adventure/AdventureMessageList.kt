package com.simplechat.app.ui.adventure

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.adventure.AdventureBlueprint
import com.simplechat.app.adventure.AdventureBubbleParser
import com.simplechat.app.adventure.AdventureNodeKind
import com.simplechat.app.adventure.AdventureNodeVisit
import com.simplechat.app.adventure.isYiHui
import com.simplechat.app.ui.chat.AlieSticker
import com.simplechat.app.ui.chat.MessageRole
import com.simplechat.app.ui.chat.StickerPreview
import com.simplechat.app.ui.chat.UiMessage
import com.simplechat.app.ui.chat.YiHuiReading
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AssistantProfile
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.markdown.rememberStreamPresentation
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme

/**
 * 独立奇遇对话消息列表（QQ 好友聊天气泡风，无顶部大头像）：
 * - 用户消息：右侧气泡 + 右侧 36dp 圆形用户头像，支持贴纸与长按复制；
 * - 旁白居中流式显示，台词、动作和心声按说话人逐段成泡。
 * - 消息下方对触发的分支 / 核心事件 / 结局节点展示居中轻提示胶囊。
 */
@Composable
internal fun AdventureMessageList(
    messages: List<UiMessage>,
    story: AdventureBlueprint,
    reading: YiHuiReading?,
    visitsByMessageId: Map<String, List<AdventureNodeVisit>>,
    assistant: AssistantProfile,
    retryEnabled: Boolean,
    listState: LazyListState,
    onStreamBatch: () -> Unit,
    contentPadding: PaddingValues,
    onRetry: (UiMessage) -> Unit,
    canContinue: (UiMessage) -> Boolean,
    onContinue: (UiMessage) -> Unit,
    onCopy: (String) -> Unit,
    onOpenTree: () -> Unit = {},
    onTapBlank: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var previewSticker by remember { mutableStateOf<AlieSticker?>(null) }
    // 与日常聊天共用消息树规则。流式替换尾行时，无需重建列表或重新排版已有消息。
    val count by remember(messages) { derivedStateOf { messages.size } }
    val lastId by remember(messages) { derivedStateOf { messages.lastOrNull()?.id } }
    val ids = remember(messages, count, lastId) {
        Snapshot.withoutReadObservation { messages.map { it.id } }
    }
    val entry = reading?.entry ?: Int.MAX_VALUE
    val bookCompanion = remember(assistant) { assistant.copy(name = "荟") }

    LazyColumn(
        state = listState,
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onTapBlank,
            ),
    ) {
        items(count = ids.size, key = { ids[it] }) { index ->
            val id = ids[index]
            val row = remember(messages, index, id) {
                derivedStateOf { messages.getOrNull(index)?.takeIf { it.id == id } }
            }
            val last = index == ids.lastIndex
            val live = last && remember(row) { derivedStateOf { row.value?.streaming == true } }.value
            val message = (if (live) rememberStreamPresentation(
                source = row,
                advance = { _, latest -> latest },
            ) else row.value) ?: return@items
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when (message.role) {
                    MessageRole.USER -> AdventureUserMessageItem(
                        message = message,
                        avatarLabel = if (index > entry) "伊" else "我",
                        onCopy = onCopy,
                        onPreviewSticker = { previewSticker = it },
                    )
                    MessageRole.ASSISTANT -> {
                        val speaker = if (index >= entry) bookCompanion else assistant
                        val thought = reading?.moments?.get(id)?.thought
                        val passages = remember(message.content, message.streaming, speaker.name, story, thought) {
                            AdventureBubbleParser.parse(
                                message.content, streaming = message.streaming, npcs = story.npcs, wholeRoles = true,
                                yiHui = story.isYiHui,
                            ).passages(speaker.name, separateRoles = true, yiThought = thought)
                        }
                        val delivery = if (last) rememberAdventureDelivery(message, passages, onStreamBatch) else null
                        AdventureAssistantMessageItem(
                            message = message,
                            passages = passages,
                            thought = thought,
                            delivery = delivery,
                            assistant = speaker,
                            npcs = story.npcs,
                            retryEnabled = retryEnabled,
                            onRetry = { onRetry(message) },
                            onCopy = onCopy,
                            onPreviewSticker = { previewSticker = it },
                        )
                        // 续写按钮和路标跟在最后一个气泡后，避免显示途中上下跳动。
                        if (delivery != null && delivery.visibleCount < passages.size) return@Column
                        if (last && retryEnabled && canContinue(message)) {
                            CapsuleButton(
                                text = stringResource(R.string.msg_continue),
                                onClick = { onContinue(message) },
                                leadingIcon = AppIcons.Play,
                            )
                        }
                    }
                }
                val milestones = remember(visitsByMessageId, message.id) {
                    visitsByMessageId[message.id].orEmpty().filter {
                        it.kind == AdventureNodeKind.BRANCH ||
                            it.kind == AdventureNodeKind.CORE_EVENT ||
                            it.kind == AdventureNodeKind.ENDING
                    }
                }
                if (milestones.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 2.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        milestones.forEach { visit ->
                            AdventureMilestoneWaymarker(
                                visit = visit,
                                story = story,
                                onClick = onOpenTree,
                            )
                        }
                    }
                }
            }
        }
    }

    previewSticker?.let { sticker ->
        StickerPreview(
            sticker = sticker,
            onDismiss = { previewSticker = null },
        )
    }
}

@Composable
private fun AdventureMilestoneWaymarker(
    visit: AdventureNodeVisit,
    story: AdventureBlueprint,
    onClick: () -> Unit,
) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val rawTitle = visit.title.ifBlank { story.nodeById(visit.nodeId)?.title.orEmpty() }
    val title = remember(rawTitle) { adventureNodeName(rawTitle) }
    val label = when (visit.kind) {
        AdventureNodeKind.BRANCH -> stringResource(R.string.adventure_branch_triggered, title)
        AdventureNodeKind.CORE_EVENT -> stringResource(R.string.adventure_core_triggered, title)
        AdventureNodeKind.ENDING -> stringResource(R.string.adventure_ending_triggered, title)
        else -> title
    }
    val isHiddenEnding = visit.kind == AdventureNodeKind.ENDING && visit.isHidden
    val trailColor = when {
        isHiddenEnding -> AdventureTicketColors.hidden(dark)
        dark -> Color(0xFFE9BA68)
        else -> Color(0xFF8F5315)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 2.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        MilestoneTrailLine(
            color = trailColor,
            dotFill = colors.pageBackground,
            dotOnEnd = true,
            modifier = Modifier.weight(1f).height(15.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp),
            color = trailColor,
            fontWeight = FontWeight.Bold,
        )
        MilestoneTrailLine(
            color = trailColor,
            dotFill = colors.pageBackground,
            dotOnEnd = false,
            modifier = Modifier.weight(1f).height(15.dp),
        )
    }
}

@Composable
private fun MilestoneTrailLine(
    color: Color,
    dotFill: Color,
    dotOnEnd: Boolean,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val cy = size.height * 0.5f
        val dotR = 3.5.dp.toPx()
        val dash = PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 6.dp.toPx()))
        val path = Path().apply {
            moveTo(0f, cy + 0.5.dp.toPx())
            cubicTo(w * 0.30f, cy - 5.dp.toPx(), w * 0.65f, cy + 5.dp.toPx(), w, cy - 0.5.dp.toPx())
        }
        drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, pathEffect = dash))
        val dotX = if (dotOnEnd) w - dotR else dotR
        drawCircle(dotFill, dotR, Offset(dotX, cy))
        drawCircle(color, dotR, Offset(dotX, cy), style = Stroke(2.dp.toPx()))
    }
}
