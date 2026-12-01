package com.simplechat.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.net.LocalReference
import com.simplechat.app.net.MemoryMutation
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.markdown.LocalCitationUrlPrefix
import com.simplechat.app.ui.markdown.LocalConversationCitationUrlPrefix
import com.simplechat.app.ui.markdown.LocalMemoryCitationUrlPrefix
import com.simplechat.app.ui.theme.LocalChatColors
import java.text.Normalizer
import java.util.Locale
import kotlinx.serialization.json.*

internal val LocalCitationPattern = Regex("【(记忆|会话)[：:]([^】\\r\\n]+)】")
private val StreamingIncompleteCitationPattern = Regex("【(?:记|记忆|会|会话)(?:[：:][^】\\r\\n]*)?$")
private val MessageIdPattern = Regex("[；;]\\s*消息[：:]\\s*([^；;]+)$")
private val TitleNoisePattern = Regex("[\\s\\p{Z}\"'“”‘’《》<>【】\\[\\]()（）….,，。:：;；!！?？·•-]+")

/** 单轮短别名分配器：将长 UUID 映射为紧凑的 M1/M2 与 C1/C2，减少输出 token 与抄写错误。 */
internal class LocalRefAliases {
    private val memoryMap = linkedMapOf<String, String>()
    private val messageMap = linkedMapOf<String, String>()

    @Synchronized
    fun memoryAlias(id: String): String = memoryMap.getOrPut(id) { "M${memoryMap.size + 1}" }

    @Synchronized
    fun messageAlias(id: String): String = messageMap.getOrPut(id) { "C${messageMap.size + 1}" }
}

internal fun isReceiptCarrierBlock(block: ReplyBlock): Boolean =
    block is ReplyBlock.Text && block.text.isEmpty() && (block.localReferences.isNotEmpty() || block.memoryMutations.isNotEmpty())

internal fun localReferences(blocks: List<ReplyBlock>): List<LocalReference> =
    blocks.filterIsInstance<ReplyBlock.Text>().flatMap { it.localReferences }.distinctBy { it.kind to it.id }

internal fun memoryMutations(blocks: List<ReplyBlock>): List<MemoryMutation> =
    blocks.filterIsInstance<ReplyBlock.Text>().flatMap { it.memoryMutations }.distinct()

internal fun referencesFromEvidence(raw: String): List<LocalReference> {
    val root = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return emptyList()
    fun field(obj: JsonObject, key: String) = (obj[key] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
    val id = field(root, "conversation_id")
    val title = field(root, "title")
    if (id.isBlank() || title.isBlank()) return emptyList()
    return (root["messages"] as? JsonArray).orEmpty().mapNotNull { value ->
        val item = value as? JsonObject ?: return@mapNotNull null
        val messageId = field(item, "message_id")
        val text = field(item, "text")
        val alias = field(item, "ref_id")
        if (messageId.isBlank() || text.isBlank()) null
        else LocalReference("conversation", messageId, title, text, id, alias = alias)
    }
}

private fun normalizeTitleForMatch(title: String): String =
    Normalizer.normalize(title, Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT)
        .replace(TitleNoisePattern, "")

private fun titlesCompatible(actual: String, cited: String): Boolean {
    if (actual == cited) return true
    val normActual = normalizeTitleForMatch(actual)
    val normCited = normalizeTitleForMatch(cited)
    if (normActual.isEmpty() || normCited.isEmpty()) return false
    if (normActual == normCited) return true
    // Allow reasonable truncation or minor framing differences (e.g. shortened long title).
    return normCited.length >= 2 && (normActual.contains(normCited) || normCited.contains(normActual))
}

private fun matchLocalReceipt(match: MatchResult, available: List<LocalReference>): LocalReference? {
    val value = match.groupValues[2].trim()
    return if (match.groupValues[1] == "记忆") {
        available.firstOrNull {
            it.kind == "memory" && (it.id == value || (it.alias.isNotBlank() && it.alias.equals(value, ignoreCase = true)))
        }
    } else {
        val message = MessageIdPattern.find(value)
        if (message == null) {
            available.firstOrNull {
                it.kind == "conversation" && ((it.alias.isNotBlank() && it.alias.equals(value, ignoreCase = true)) || it.id == value)
            }
        } else {
            val citedId = message.groupValues[1].trim()
            val title = value.substring(0, message.range.first).trim()
            available.firstOrNull {
                it.kind == "conversation" &&
                    (it.id == citedId || (it.alias.isNotBlank() && it.alias.equals(citedId, ignoreCase = true))) &&
                    titlesCompatible(it.title, title)
            }
        }
    }
}

/** A model marker becomes a source only when its ID or turn-local alias matches an actual retrieval receipt. */
internal fun referencedLocalSources(markdown: String, available: List<LocalReference>): List<LocalReference> {
    if (available.isEmpty() || '【' !in markdown) return emptyList()
    val protected = AlieStickers.codeRanges(markdown)
    return LocalCitationPattern.findAll(markdown).mapNotNull { match ->
        if (protected.any { match.range.first in it }) null else matchLocalReceipt(match, available)
    }.distinctBy { it.kind to it.id }.toList()
}

/** 为已核验的本地引用生成稳定的展示编号（M1/M2 与 C1/C2），正文角标与底部卡片共用同一套编号。 */
internal fun localSourceBadgeLabels(cited: List<LocalReference>): Map<Pair<String, String>, String> {
    var memCount = 0
    var chatCount = 0
    val labels = linkedMapOf<Pair<String, String>, String>()
    cited.forEach { source ->
        val key = source.kind to source.id
        if (key !in labels) {
            labels[key] = if (source.kind == "memory") "M${++memCount}" else "C${++chatCount}"
        }
    }
    return labels
}

/**
 * 将正文里已核验的 `【记忆：...】` / `【会话：...】` 替换为行内可点击角标链接
 * （`[ M1 ](simplechat-local://memory/0)` / `[ C1 ](simplechat-local://conversation/1)`）；
 * 流式阶段或未核验的假标记直接剥除，代码块内部保持原样不误改。
 */
internal fun resolveLocalCitationLinks(
    markdown: String,
    cited: List<LocalReference>,
    streaming: Boolean = false,
): String {
    if ('【' !in markdown) return markdown
    if (streaming || cited.isEmpty()) return withoutLocalCitationMarkers(markdown, streaming)
    val indexByKey = cited.withIndex().associate { (i, src) -> (src.kind to src.id) to i }
    val labels = localSourceBadgeLabels(cited)
    val protected = AlieStickers.codeRanges(markdown)
    return LocalCitationPattern.replace(markdown) { match ->
        if (protected.any { match.range.first in it }) return@replace match.value
        val receipt = matchLocalReceipt(match, cited) ?: return@replace ""
        val key = receipt.kind to receipt.id
        val index = indexByKey[key] ?: return@replace ""
        val label = labels[key] ?: return@replace ""
        val prefix = if (receipt.kind == "memory") LocalMemoryCitationUrlPrefix else LocalConversationCitationUrlPrefix
        "[\u202F$label\u202F]($prefix$index)"
    }
}

internal fun parseLocalCitationIndex(uri: String): Int? {
    if (!uri.startsWith(LocalCitationUrlPrefix)) return null
    return uri.substringAfterLast('/').toIntOrNull()
}

internal fun withoutLocalCitationMarkers(markdown: String, streaming: Boolean = false): String {
    if ('【' !in markdown) return markdown
    val protected = AlieStickers.codeRanges(markdown)
    val end = if (streaming) {
        StreamingIncompleteCitationPattern.find(markdown)
            ?.range?.first?.takeUnless { offset -> protected.any { offset in it } }
            ?: markdown.length
    } else markdown.length
    return LocalCitationPattern.replace(markdown.substring(0, end)) { match ->
        if (protected.any { match.range.first in it }) match.value else ""
    }
}

/** demo `.lref` 的 `border-radius: 12px 14px 11px 15px`。 */
private val LocalRefShape = SketchShape(12.dp to 12.dp, 14.dp to 14.dp, 11.dp to 11.dp, 15.dp to 15.dp)
/** demo `.lref.mem .li` 的紫：记忆。会话用说话色（`.lref.talk`）。 */
private val MemoryPurple = Color(0xFF7D62A6)

/**
 * 回答下方的本地引用卡片（demo `.lref`）：卡片底 + 一圈淡蜡笔边，左边 30dp 的彩色圆标
 * （记忆紫 / 会话橙），中间标题 + 两行摘要，右边一个「›」。
 */
@Composable
internal fun LocalReferenceCards(
    sources: List<LocalReference>,
    onOpen: (LocalReference) -> Unit,
) {
    val colors = LocalChatColors.current
    val badgeLabels = localSourceBadgeLabels(sources)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        sources.forEachIndexed { i, source ->
            val memory = source.kind == "memory"
            val accent = if (memory) MemoryPurple else colors.sayText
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
    }
}

private val MutationPillShape = SketchShape(11.dp to 11.dp, 13.dp to 13.dp, 10.dp to 10.dp, 12.dp to 12.dp)

/** 对话内轻量记忆变动提示胶囊（已记住 / 已更新 / 已遗忘），点开可查看详情或撤销。 */
@Composable
internal fun MemoryMutationPills(
    mutations: List<MemoryMutation>,
    onOpen: (MemoryMutation) -> Unit,
) {
    if (mutations.isEmpty()) return
    val colors = LocalChatColors.current
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        mutations.forEachIndexed { idx, mutation ->
            val fallbackTopic = stringResource(R.string.memory_mutation_fallback_topic)
            val topicLabel = mutation.topic.ifBlank { mutation.content.take(14).ifBlank { fallbackTopic } }
            val text = when (mutation.action) {
                "updated" -> stringResource(R.string.memory_mutation_updated, topicLabel)
                "deleted" -> stringResource(R.string.memory_mutation_deleted, topicLabel)
                else -> stringResource(R.string.memory_mutation_saved, topicLabel)
            }
            val accent = if (mutation.action == "deleted") colors.dangerText else MemoryPurple
            Row(
                modifier = Modifier
                    .crayonPressable(
                        shape = MutationPillShape,
                        background = accent.copy(alpha = 0.10f),
                        onClick = { onOpen(mutation) },
                        shadow = false,
                        borderWidth = 1.2.dp,
                        borderColor = accent.copy(alpha = 0.35f),
                        seed = 71 + idx,
                    )
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = AppIcons.Brain,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Icon(
                    imageVector = AppIcons.ChevronRight,
                    contentDescription = null,
                    tint = colors.processText,
                    modifier = Modifier.size(13.dp),
                )
            }
        }
    }
}
