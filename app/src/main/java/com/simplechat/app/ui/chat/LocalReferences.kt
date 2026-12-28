package com.simplechat.app.ui.chat

import com.simplechat.app.chat.rewriteLocalMarkers
import com.simplechat.app.chat.withoutLocalCitationMarkers
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.net.LocalReference
import com.simplechat.app.net.MemoryMutation
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.dashedBorder
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.markdown.LocalConversationCitationUrlPrefix
import com.simplechat.app.ui.markdown.LocalMemoryCitationUrlPrefix
import com.simplechat.app.ui.theme.CrayonGrapeDark
import com.simplechat.app.ui.theme.CrayonGrapeLight
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.util.Locale
import kotlinx.serialization.json.*

/** 单轮短别名分配器：将长 UUID 映射为紧凑的 M1/M2 与 C1/C2，减少输出 token 与抄写错误。 */
internal class LocalRefAliases {
    private val memoryMap = linkedMapOf<String, String>()
    private val messageMap = linkedMapOf<String, String>()

    @Synchronized
    fun seed(existing: List<LocalReference>) {
        existing.forEach { ref ->
            val alias = ref.alias.trim()
            if (ref.id.isBlank() || alias.isBlank()) return@forEach
            when (ref.kind) {
                "memory" -> if (ref.id !in memoryMap) memoryMap[ref.id] = alias
                "conversation" -> if (ref.id !in messageMap) messageMap[ref.id] = alias
            }
        }
    }

    @Synchronized
    fun memoryAlias(id: String): String = memoryMap.getOrPut(id) { nextAlias("M", memoryMap.values) }

    @Synchronized
    fun messageAlias(id: String): String = messageMap.getOrPut(id) { nextAlias("C", messageMap.values) }

    private fun nextAlias(prefix: String, taken: Collection<String>): String {
        val used = taken.mapTo(HashSet()) { it.uppercase(Locale.ROOT) }
        var index = taken.size + 1
        while ("$prefix$index" in used) index++
        return "$prefix$index"
    }
}

private class LocalBadgeCounter {
    private var memories = 0
    private var chats = 0

    fun next(kind: String): String = if (kind == "memory") "M${++memories}" else "C${++chats}"
}

/** 行内角标与底部卡片共用同一套编号。 */
internal fun localSourceBadgeLabels(cited: List<LocalReference>): Map<Pair<String, String>, String> {
    val counter = LocalBadgeCounter()
    val labels = linkedMapOf<Pair<String, String>, String>()
    for (source in cited) labels.getOrPut(source.kind to source.id) { counter.next(source.kind) }
    return labels
}

private fun localBadgeLink(kind: String, label: String, index: Int): String {
    val prefix = if (kind == "memory") LocalMemoryCitationUrlPrefix else LocalConversationCitationUrlPrefix
    return "[\u202F$label\u202F]($prefix$index)"
}

internal data class LocalCitationDisplay(val markdown: String, val sources: List<LocalReference>)

/** 定稿时按正文首次出现的顺序分配链接，正文和卡片仅核验一次回执。 */
internal fun localCitationDisplay(
    markdown: String,
    available: List<LocalReference>,
    streaming: Boolean = false,
    hideLocalCitations: Boolean = false,
): LocalCitationDisplay {
    if (hideLocalCitations || streaming || available.isEmpty() || ('【' !in markdown && '[' !in markdown)) {
        return LocalCitationDisplay(withoutLocalCitationMarkers(markdown, streaming, available), emptyList())
    }
    val sources = mutableListOf<LocalReference>()
    val links = mutableMapOf<Pair<String, String>, String>()
    val counter = LocalBadgeCounter()
    val text = rewriteLocalMarkers(markdown, available, streaming = false) { receipt ->
        links.getOrPut(receipt.kind to receipt.id) {
            sources.add(receipt)
            localBadgeLink(receipt.kind, counter.next(receipt.kind), sources.lastIndex)
        }
    }
    return LocalCitationDisplay(text, sources)
}

/** 已有来源列表的调用者保留传入的编号顺序。 */
internal fun resolveLocalCitationLinks(
    markdown: String,
    cited: List<LocalReference>,
    streaming: Boolean = false,
    available: List<LocalReference> = cited,
): String {
    if (streaming || cited.isEmpty()) return withoutLocalCitationMarkers(markdown, streaming, available)
    val indexByKey = cited.withIndex().associate { (i, src) -> (src.kind to src.id) to i }
    val labels = localSourceBadgeLabels(cited)
    return rewriteLocalMarkers(markdown, available, streaming = false) { receipt ->
        val key = receipt.kind to receipt.id
        val index = indexByKey[key] ?: return@rewriteLocalMarkers ""
        localBadgeLink(receipt.kind, labels.getValue(key), index)
    }
}

private fun citationKind(uri: String): String? = when {
    uri.startsWith(LocalMemoryCitationUrlPrefix) -> "memory"
    uri.startsWith(LocalConversationCitationUrlPrefix) -> "conversation"
    else -> null
}

internal fun parseLocalCitationIndex(uri: String): Int? {
    val kind = citationKind(uri) ?: return null
    val prefix = if (kind == "memory") LocalMemoryCitationUrlPrefix else LocalConversationCitationUrlPrefix
    val index = uri.substring(prefix.length)
    return index.takeIf { it.isNotEmpty() && it.all { ch -> ch in '0'..'9' } }?.toIntOrNull()
}

internal fun localCitationTarget(uri: String, cited: List<LocalReference>): LocalReference? {
    val index = parseLocalCitationIndex(uri) ?: return null
    return cited.getOrNull(index)?.takeIf { it.kind == citationKind(uri) }
}

/** demo `.lref` 的 `border-radius: 12px 14px 11px 15px`。 */
private val LocalRefShape = SketchShape(12.dp to 12.dp, 14.dp to 14.dp, 11.dp to 11.dp, 15.dp to 15.dp)

@Composable
private fun memoryAccentColor(): Color = if (LocalIsDarkTheme.current) CrayonGrapeDark else CrayonGrapeLight

/** 记忆变动提示超过此阈值时自动折叠多余项。 */
internal const val LocalTailFoldThreshold = 3

/** 触发折叠时默认直接展示的前置条数（保留 2 条核心项 + 折叠开关）。 */
internal const val LocalTailCollapsedVisible = 2

internal fun <T> foldedTailItems(
    items: List<T>,
    expanded: Boolean,
    threshold: Int = LocalTailFoldThreshold,
    collapsedVisible: Int = LocalTailCollapsedVisible,
): Pair<List<T>, Int> {
    if (expanded || items.size <= threshold) return items to 0
    val shown = collapsedVisible.coerceAtMost(items.size)
    return items.take(shown) to (items.size - shown)
}

internal fun collapsedLocalReferences(sources: List<LocalReference>): List<LocalReference> =
    sources.distinctBy { it.kind }

/**
 * 回答下方的本地引用卡片（demo `.lref`）：卡片底 + 一圈淡蜡笔边，左边 30dp 的彩色圆标
 * （记忆紫 / 会话橙），中间标题 + 两行摘要，右边一个「›」。
 * 按正文引用顺序，各保留首条记忆和跨对话引用。外层已处理折叠时传入 [showAll]。
 */
@Composable
internal fun LocalReferenceCards(
    sources: List<LocalReference>,
    onOpen: (LocalReference) -> Unit,
    showAll: Boolean = false,
    onFoldToggle: () -> Unit = {},
) {
    if (sources.isEmpty()) return
    val colors = LocalChatColors.current
    val memoryPurple = memoryAccentColor()
    val motion = rememberMotionEnabled()
    val badgeLabels = localSourceBadgeLabels(sources)
    val foldKey = sources.joinToString("|") { "${it.kind}:${it.id}" }
    var expanded by rememberSaveable(foldKey) { mutableStateOf(false) }
    val collapsed = if (showAll) sources else collapsedLocalReferences(sources)
    val visibleSources = if (expanded) sources else collapsed
    val hiddenCount = sources.size - collapsed.size

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (motion) Modifier.animateContentSize() else Modifier),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        visibleSources.forEachIndexed { i, source ->
            val memory = source.kind == "memory"
            val accent = if (memory) memoryPurple else colors.sayText
            val badge = badgeLabels[source.kind to source.id].orEmpty()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .crayonPressable(
                        shape = LocalRefShape,
                        background = colors.card,
                        onClick = { onOpen(source) },
                        shadow = false,
                        borderWidth = 1.6.dp,
                        borderColor = colors.crayonLine.copy(alpha = 0.5f),
                        seed = 51 + i,
                    )
                    .padding(start = 8.dp, end = 9.dp, top = 7.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .background(accent.copy(alpha = 0.16f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (badge.isNotBlank()) {
                        Text(
                            text = badge,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                            color = accent,
                        )
                    } else {
                        Icon(
                            if (memory) AppIcons.Brain else AppIcons.MessageCircle,
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        if (memory) {
                            val label = stringResource(R.string.reference_memory)
                            if (source.title.isNotBlank()) "$label · ${source.title}" else label
                        } else source.title,
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.5.sp, fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        source.preview.replace('\n', ' '),
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 17.sp),
                        color = colors.processText,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    AppIcons.ChevronRight,
                    contentDescription = null,
                    tint = colors.processText,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
        if (hiddenCount > 0) {
            TailFoldToggleChip(
                expanded = expanded,
                label = if (expanded) {
                    stringResource(R.string.reference_fold_collapse)
                } else {
                    stringResource(R.string.reference_fold_expand_more, hiddenCount, sources.size)
                },
                accent = memoryPurple,
                onClick = {
                    onFoldToggle()
                    expanded = !expanded
                },
            )
        }
    }
}

@Composable
internal fun TailFoldToggleChip(
    expanded: Boolean,
    label: String,
    accent: Color,
    onClick: () -> Unit,
) {
    val colors = LocalChatColors.current
    val motion = rememberMotionEnabled()
    val chevron by animateFloatAsState(if (expanded) 180f else 0f, label = "tailFoldChevron")
    val angle = if (motion) chevron else if (expanded) 180f else 0f

    Row(
        modifier = Modifier
            .dashedBorder(MutationPillShape, colors.outline, width = 1.3.dp)
            .crayonPressable(
                shape = MutationPillShape,
                background = colors.fieldBackground.copy(alpha = 0.65f),
                onClick = onClick,
                shadow = false,
                borderWidth = 0.dp,
            )
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
            color = if (expanded) colors.processText else accent,
            maxLines = 1,
        )
        Icon(
            imageVector = AppIcons.ChevronDown,
            contentDescription = null,
            tint = if (expanded) colors.processText else accent,
            modifier = Modifier
                .size(13.dp)
                .rotate(angle),
        )
    }
}

private val MutationPillShape = SketchShape(11.dp to 11.dp, 13.dp to 13.dp, 10.dp to 10.dp, 12.dp to 12.dp)
private val MutationStatusBadgeShape = RoundedCornerShape(6.dp)

internal enum class MemoryMutationLiveState { ACTIVE, UNDONE, SUPERSEDED }

internal fun resolveMemoryMutationLiveState(
    mutation: MemoryMutation,
    liveMemoryUndoOperations: Map<String, String>,
    liveMemoryIds: Set<String>,
    undoneOperationIds: Set<String>,
): MemoryMutationLiveState {
    if (mutation.operationId.isNotEmpty() && mutation.operationId in undoneOperationIds) {
        return MemoryMutationLiveState.UNDONE
    }
    liveMemoryUndoOperations[mutation.memoryId]?.let { latest ->
        return if (mutation.canUndo && latest == mutation.operationId) MemoryMutationLiveState.ACTIVE
        else MemoryMutationLiveState.SUPERSEDED
    }
    if (mutation.canUndo && (mutation.action == "saved" || mutation.action == "restored") && mutation.memoryId !in liveMemoryIds) {
        return MemoryMutationLiveState.UNDONE
    }
    if (mutation.canUndo && mutation.action == "deleted" && mutation.memoryId in liveMemoryIds) {
        return MemoryMutationLiveState.UNDONE
    }
    return MemoryMutationLiveState.SUPERSEDED
}

/** 对话内轻量记忆变动提示胶囊（已记住 / 已更新 / 已遗忘 / 已恢复），超阈值时自动折叠多余项。 */
@Composable
internal fun MemoryMutationPills(
    mutations: List<MemoryMutation>,
    onOpen: (MemoryMutation) -> Unit,
    liveMemoryUndoOperations: Map<String, String> = emptyMap(),
    liveMemoryIds: Set<String> = emptySet(),
    undoneOperationIds: Set<String> = emptySet(),
    showAll: Boolean = false,
    onFoldToggle: () -> Unit = {},
) {
    if (mutations.isEmpty()) return
    val colors = LocalChatColors.current
    val memoryPurple = memoryAccentColor()
    val motion = rememberMotionEnabled()
    val foldKey = mutations.joinToString("|") { "${it.action}:${it.memoryId}:${it.operationId}" }
    var expanded by rememberSaveable(foldKey) { mutableStateOf(false) }
    val (visibleMutations, hiddenCount) = foldedTailItems(mutations, showAll || expanded)
    val needsFoldToggle = !showAll && mutations.size > LocalTailFoldThreshold

    Column(
        modifier = Modifier.then(if (motion) Modifier.animateContentSize() else Modifier),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        visibleMutations.forEachIndexed { idx, mutation ->
            val fallbackTopic = stringResource(R.string.memory_mutation_fallback_topic)
            val topicLabel = mutation.topic.ifBlank { mutation.content.take(14).ifBlank { fallbackTopic } }
            val text = when (mutation.action) {
                "updated" -> stringResource(R.string.memory_mutation_updated, topicLabel)
                "deleted" -> stringResource(R.string.memory_mutation_deleted, topicLabel)
                "restored" -> stringResource(R.string.memory_mutation_restored, topicLabel)
                else -> stringResource(R.string.memory_mutation_saved, topicLabel)
            }
            val liveState = resolveMemoryMutationLiveState(
                mutation = mutation,
                liveMemoryUndoOperations = liveMemoryUndoOperations,
                liveMemoryIds = liveMemoryIds,
                undoneOperationIds = undoneOperationIds,
            )
            val active = liveState == MemoryMutationLiveState.ACTIVE
            val vividAccent = if (mutation.action == "deleted") colors.dangerText else memoryPurple
            val pillBg = if (active) vividAccent.copy(alpha = 0.10f) else colors.fieldBackground
            val pillBorder = if (active) vividAccent.copy(alpha = 0.35f) else colors.outline.copy(alpha = 0.55f)
            val iconTint = if (active) vividAccent else colors.placeholder
            val textColor = if (active) MaterialTheme.colorScheme.onSurface else colors.processText
            val statusBadge = when (liveState) {
                MemoryMutationLiveState.ACTIVE -> null
                MemoryMutationLiveState.UNDONE -> stringResource(R.string.memory_mutation_status_undone)
                MemoryMutationLiveState.SUPERSEDED -> stringResource(R.string.memory_mutation_status_superseded)
            }
            Row(
                modifier = Modifier
                    .crayonPressable(
                        shape = MutationPillShape,
                        background = pillBg,
                        onClick = { onOpen(mutation) },
                        shadow = false,
                        borderWidth = 1.2.dp,
                        borderColor = pillBorder,
                        seed = 71 + idx,
                    )
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = AppIcons.Brain,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
                    color = textColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (mutation.remindAt != null) {
                    Text(
                        text = "⏰",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                        color = if (active) vividAccent else colors.placeholder,
                        maxLines = 1,
                    )
                }
                if (statusBadge != null) {
                    Text(
                        text = statusBadge,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Medium),
                        color = colors.placeholder,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .background(colors.card.copy(alpha = 0.7f), MutationStatusBadgeShape)
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
                Icon(
                    imageVector = AppIcons.ChevronRight,
                    contentDescription = null,
                    tint = if (active) colors.processText else colors.placeholder,
                    modifier = Modifier.size(13.dp),
                )
            }
        }
        if (needsFoldToggle) {
            TailFoldToggleChip(
                expanded = expanded,
                label = if (expanded) {
                    stringResource(R.string.memory_mutation_fold_collapse)
                } else {
                    stringResource(R.string.memory_mutation_fold_expand_more, hiddenCount, mutations.size)
                },
                accent = memoryPurple,
                onClick = {
                    onFoldToggle()
                    expanded = !expanded
                },
            )
        }
    }
}
