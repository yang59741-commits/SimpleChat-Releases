package com.simplechat.app.ui.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.PillShape
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.common.rummage
import com.simplechat.app.ui.common.textShimmer
import com.simplechat.app.ui.theme.CrayonGrapeDark
import com.simplechat.app.ui.theme.CrayonGrapeLight
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme

@Composable
internal fun AssistantMemoryMutationSection(
    mutations: List<com.simplechat.app.net.MemoryMutation>,
    onFoldToggle: () -> Unit,
    onOpenMutation: (com.simplechat.app.net.MemoryMutation) -> Unit,
    fallbackUndoOperations: Map<String, String>,
    fallbackLiveMemoryIds: Set<String>,
    fallbackUndoneOperationIds: Set<String>,
) {
    val live = LocalLiveMemoryMutations.current?.value
    MemoryMutationPills(
        mutations = mutations,
        showAll = true,
        onFoldToggle = onFoldToggle,
        onOpen = onOpenMutation,
        liveMemoryUndoOperations = live?.undoOperations ?: fallbackUndoOperations,
        liveMemoryIds = live?.memoryIds ?: fallbackLiveMemoryIds,
        undoneOperationIds = live?.undoneOperationIds ?: fallbackUndoneOperationIds,
    )
}

/** 沉浸式角色扮演开启时仅隐藏跨会话检索阶段（searching/reading），保留发送前压缩等系统提示。 */
internal fun visibleHistoryLookupStatus(
    stage: String?,
    hideLocalCitations: Boolean,
): String? {
    if (stage == null) return null
    if (hideLocalCitations && (stage == "searching" || stage == "reading")) return null
    return stage
}

/** 沉浸式角色扮演开启时仅隐藏只读查阅记忆状态，保留写入/删除/便签等状态提示。 */
internal fun visibleMemoryToolStatus(
    status: String?,
    hideLocalCitations: Boolean,
    readingLabel: String,
): String? {
    if (status == null) return null
    if (hideLocalCitations && isMemoryReadOnlyStatus(status, readingLabel)) return null
    return status
}

internal fun isMemoryReadOnlyStatus(
    status: String,
    readingLabel: String,
): Boolean = status == "reading" ||
    status == "searching" ||
    status == "正在查阅记忆…" ||
    (readingLabel.isNotBlank() && status == readingLabel)

internal fun historyStatusLabel(stage: String, searching: String, reading: String): String = when (stage) {
    "searching" -> searching
    "reading" -> reading
    else -> stage
}

/** 查找旧会话时快翻，读到原文时放慢。压缩等状态直接显示传入的本地化文案。 */
@Composable
internal fun HistoryLookupRow(stage: String) {
    val colors = LocalChatColors.current
    val primary = MaterialTheme.colorScheme.primary
    val motion = rememberMotionEnabled()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        HistoryLookupBook(reading = stage == "reading", color = primary)
        AnimatedContent(
            targetState = stage,
            transitionSpec = {
                if (motion) fadeIn(tween(300)) togetherWith fadeOut(tween(120))
                else fadeIn(tween(0)) togetherWith fadeOut(tween(0))
            },
            label = "historyLookup",
        ) { status ->
            Text(
                text = historyStatusLabel(
                    status,
                    searching = stringResource(R.string.history_lookup_searching),
                    reading = stringResource(R.string.history_lookup_reading),
                ),
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                color = colors.processText,
                modifier = Modifier.textShimmer(color = primary, active = true),
            )
        }
    }
}

/** 记忆工具调用时的轻量实时状态条（查阅 / 保存 / 遗忘），带柔和紫色流光与动画图标。 */
@Composable
internal fun MemoryToolStatusRow(status: String) {
    val colors = LocalChatColors.current
    val accent = if (LocalIsDarkTheme.current) CrayonGrapeDark else CrayonGrapeLight
    val motion = rememberMotionEnabled()
    val label = when (status) {
        "reading", "searching" -> stringResource(R.string.memory_tool_reading)
        "saving", "updating" -> stringResource(R.string.memory_tool_saving)
        "deleting" -> stringResource(R.string.memory_tool_deleting)
        else -> status
    }
    Row(
        modifier = Modifier
            .background(accent.copy(alpha = 0.09f), PillShape)
            .crayonBorder(PillShape, color = accent.copy(alpha = 0.30f), width = 1.dp, seed = 63)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Icon(
            imageVector = AppIcons.Brain,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(15.dp).rummage(),
        )
        AnimatedContent(
            targetState = label,
            transitionSpec = {
                if (motion) fadeIn(tween(240)) togetherWith fadeOut(tween(120))
                else fadeIn(tween(0)) togetherWith fadeOut(tween(0))
            },
            label = "memoryToolStatus",
        ) { text ->
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                color = colors.processText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.textShimmer(color = accent, active = true),
            )
        }
    }
}
