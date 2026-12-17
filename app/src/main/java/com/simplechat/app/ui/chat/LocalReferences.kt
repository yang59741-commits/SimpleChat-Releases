package com.simplechat.app.ui.chat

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
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.dashedBorder
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.markdown.GfmProtectionData
import com.simplechat.app.ui.markdown.LocalConversationCitationUrlPrefix
import com.simplechat.app.ui.markdown.LocalMemoryCitationUrlPrefix
import com.simplechat.app.ui.markdown.MarkdownScanCache
import com.simplechat.app.ui.theme.CrayonGrapeDark
import com.simplechat.app.ui.theme.CrayonGrapeLight
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.text.Normalizer
import java.util.Locale
import kotlinx.serialization.json.*

private const val MarkerSpace = """[\t\p{Zs}]"""
private val LocalCitationTokenPattern = Regex(
    """([【\[])${MarkerSpace}*(?:(记忆|会话)(${MarkerSpace}*[：:=]${MarkerSpace}*|${MarkerSpace}+)([^【\[\]】\r\n]+?)|([MmＭｍCcＣｃ][0-9０-９]+(?:(?:${MarkerSpace}*[,，、;；/]${MarkerSpace}*|${MarkerSpace}+)[MmＭｍCcＣｃ][0-9０-９]+)*))${MarkerSpace}*([】\]])""",
)
private val StreamingIncompleteCitationPattern = Regex("""[【\[](?:记|记忆|会|会话)(?:(?:${MarkerSpace}*[：:=]|${MarkerSpace}+)[^【\[\]】\r\n]*)?$""")
private val MessageIdPattern = Regex("""[；;，,]\s*(?:消息|message_id|ref_id)\s*[：:=]\s*([^；;，,]+)$""", RegexOption.IGNORE_CASE)
private val LegacyMessageIdPattern = Regex("""[；;，,]\s*(?:消息|message_id)\s*[：:=]\s*([^；;，,]+)$""", RegexOption.IGNORE_CASE)
private val TrailingConversationAliasPattern = Regex("""[；;，,\s]\s*([CcＣｃ][0-9０-９]+)$""")
private val MemoryPrefixNoise = Regex("""^(?:记忆|编号|ref_id|memory_id|id)\s*[：:=]?\s*""", RegexOption.IGNORE_CASE)
private val ConversationPrefixNoise = Regex("""^(?:会话|消息|ref_id|message_id|id)\s*[：:=]?\s*""", RegexOption.IGNORE_CASE)
private val ParentheticalNoise = Regex("""[（(][^）()\r\n]*[）)]""")
private val CompoundSeparator = Regex("""\s*[,，、;；/|]+\s*""")
private val BareAliasToken = Regex("""^[MmCc]\d+$""")
private val TitleNoisePattern = Regex("[\\s\\p{Z}\"'“”‘’《》<>【】\\[\\]()（）….,，。:：;；!！?？·•-]+")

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

internal fun isReceiptCarrierBlock(block: ReplyBlock): Boolean =
    block is ReplyBlock.Text && block.text.isEmpty() && (block.localReferences.isNotEmpty() || block.memoryMutations.isNotEmpty())

internal fun withoutLocalReceipts(blocks: List<ReplyBlock>): List<ReplyBlock> =
    blocks.mapNotNull { block ->
        when {
            isReceiptCarrierBlock(block) -> null
            block is ReplyBlock.Text && (block.localReferences.isNotEmpty() || block.memoryMutations.isNotEmpty()) ->
                block.copy(localReferences = emptyList(), memoryMutations = emptyList())
            else -> block
        }
    }

internal fun localReferences(blocks: List<ReplyBlock>): List<LocalReference> =
    blocks.filterIsInstance<ReplyBlock.Text>().flatMap { it.localReferences }.distinctLocalReferences()

/** A resumed reply can retrieve a source that was saved before short aliases existed. */
internal fun List<LocalReference>.distinctLocalReferences(): List<LocalReference> {
    if (size < 2) return toList()
    val sources = linkedMapOf<Pair<String, String>, LocalReference>()
    for (source in this) {
        val key = source.kind to source.id
        val previous = sources[key]
        if (previous == null || (previous.alias.isBlank() && source.alias.isNotBlank())) sources[key] = source
    }
    return sources.values.toList()
}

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

internal fun localCitationTitleMatches(actual: String, cited: String): Boolean {
    if (actual == cited) return true
    val normActual = normalizeTitleForMatch(actual)
    val normCited = normalizeTitleForMatch(cited)
    if (normActual.isEmpty() || normCited.isEmpty()) return false
    if (normActual == normCited) return true
    // Allow reasonable truncation or minor framing differences (e.g. shortened long title).
    return minOf(normCited.length, normActual.length) >= 2 && (normActual.contains(normCited) || normCited.contains(normActual))
}

private fun normalizeId(raw: String): String =
    Normalizer.normalize(raw.trim(), Normalizer.Form.NFKC)

private fun isEscapedBracket(text: String, offset: Int): Boolean {
    if (offset <= 0 || text[offset] != '[') return false
    var slash = offset - 1
    while (slash >= 0 && text[slash] == '\\') slash--
    return (offset - 1 - slash) % 2 == 1
}

private data class LocalMarkdownProtection(val ranges: List<IntRange>, val defined: Set<String>)

private fun protectedLocalRanges(markdown: String): LocalMarkdownProtection {
    val context = MarkdownScanCache.get(markdown)
    val mathRanges = context.mathSourceRanges()
    val gfm = context.protectionData()
    if (gfm === GfmProtectionData.Empty) return LocalMarkdownProtection(mathRanges, emptySet())
    val defined = if (gfm.linkDefinitions.isEmpty()) emptySet() else buildSet {
        for (def in gfm.linkDefinitions) {
            def.label?.let(::add)
        }
    }
    val ranges = ArrayList<IntRange>(mathRanges.size + gfm.baseProtectedRanges.size + gfm.fullRefLinks.size)
    ranges.addAll(mathRanges)
    ranges.addAll(gfm.baseProtectedRanges)
    if (defined.isNotEmpty()) {
        for ((range, label) in gfm.fullRefLinks) {
            if (label in defined) ranges.add(range)
        }
    }
    return LocalMarkdownProtection(ranges, defined)
}

private fun isProtectedLocalMatch(
    markdown: String,
    match: MatchResult,
    protected: List<IntRange>,
    defined: Set<String>,
): Boolean {
    if (protected.any { match.range.first in it }) return true
    val open = match.groupValues[1]
    val close = match.groupValues[6]
    if (open == "[" && isEscapedBracket(markdown, match.range.first)) return true
    if (close == "]") {
        val next = markdown.getOrNull(match.range.last + 1)
        if (next == '(') return true
        val inner = markdown.substring(match.range.first + 1, match.range.last).trim().lowercase(Locale.ROOT)
        if (open == "[" && inner in defined) return true
    }
    return false
}

private fun lookupReceipt(kind: String, candidate: String, available: List<LocalReference>): LocalReference? {
    val trimmed = candidate.trim().trim('`', '"', '\'', '「', '」', '『', '』', '[', ']', '(', ')', '（', '）')
    if (trimmed.isEmpty()) return null
    val nfkc = normalizeId(trimmed)
    return available.singleOrNull {
        it.kind == kind && (
            it.id == trimmed || it.id == nfkc ||
                (it.alias.isNotBlank() && it.alias.equals(nfkc, ignoreCase = true))
            )
    }
}

private fun matchMemorySingle(raw: String, available: List<LocalReference>): LocalReference? {
    lookupReceipt("memory", raw, available)?.let { return it }
    var cleaned = raw.trim()
    while (true) {
        val next = MemoryPrefixNoise.replaceFirst(cleaned, "").trim()
        if (next == cleaned) break
        cleaned = next
    }
    lookupReceipt("memory", cleaned, available)?.let { return it }

    val noParens = ParentheticalNoise.replace(cleaned, " ").trim()
    if (noParens != cleaned) lookupReceipt("memory", noParens, available)?.let { return it }

    val beforeNote = noParens.substringBefore('；').substringBefore(';').substringBefore(" - ").substringBefore('—').trim()
    if (beforeNote != noParens) lookupReceipt("memory", beforeNote, available)?.let { return it }

    val beforeColon = beforeNote.substringBefore('：').substringBefore(':').trim()
    if (beforeColon != beforeNote) lookupReceipt("memory", beforeColon, available)?.let { return it }

    return null
}

private fun matchMemoryReceipts(rawValue: String, available: List<LocalReference>): List<LocalReference> {
    // Try the full persisted ID before interpreting any of its punctuation as a separator.
    lookupReceipt("memory", rawValue, available)?.let { return listOf(it) }
    val stripped = ParentheticalNoise.replace(rawValue, " ").trim()
    val parts = stripped.split(CompoundSeparator).flatMap { part ->
        val tokens = part.trim().split(Regex("""\s+"""))
        if (tokens.size > 1 && tokens.all { lookupReceipt("memory", it, available) != null }) tokens else listOf(part)
    }
    if (parts.size > 1) {
        val found = parts.mapNotNull { matchMemorySingle(it, available) }
        if (found.isNotEmpty()) return found.distinctBy { it.kind to it.id }
    }
    return listOfNotNull(matchMemorySingle(rawValue, available))
}

private fun matchConversationSingle(rawValue: String, available: List<LocalReference>): LocalReference? {
    val value = rawValue.trim()
    lookupReceipt("conversation", value, available)?.let { return it }
    val message = MessageIdPattern.find(value)
    if (message != null) {
        val citedId = normalizeId(ParentheticalNoise.replace(message.groupValues[1], "").trim())
        val title = value.substring(0, message.range.first).trim()
        return available.singleOrNull {
            it.kind == "conversation" &&
                (it.id == citedId || (it.alias.isNotBlank() && it.alias.equals(citedId, ignoreCase = true))) &&
                localCitationTitleMatches(it.title, title)
        }
    }

    var cleaned = value
    while (true) {
        val next = ConversationPrefixNoise.replaceFirst(cleaned, "").trim()
        if (next == cleaned) break
        cleaned = next
    }
    lookupReceipt("conversation", cleaned, available)?.let { return it }

    val noParens = ParentheticalNoise.replace(cleaned, " ").trim()
    if (noParens != cleaned) lookupReceipt("conversation", noParens, available)?.let { return it }

    val trailingAlias = TrailingConversationAliasPattern.find(noParens)
    if (trailingAlias != null) {
        val citedAlias = normalizeId(trailingAlias.groupValues[1])
        val title = noParens.substring(0, trailingAlias.range.first)
            .trim()
            .trimEnd('-', '—', '–', '：', ':', '；', ';', '，', ',')
            .trim()
        return available.singleOrNull {
            it.kind == "conversation" &&
                it.alias.isNotBlank() && it.alias.equals(citedAlias, ignoreCase = true) &&
                (title.isBlank() || localCitationTitleMatches(it.title, title))
        }
    }
    return null
}

private fun matchConversationReceipts(rawValue: String, available: List<LocalReference>): List<LocalReference> {
    matchConversationSingle(rawValue, available)?.let { return listOf(it) }
    if (MessageIdPattern.containsMatchIn(rawValue)) return emptyList()
    val stripped = ParentheticalNoise.replace(rawValue, " ")
    val parts = stripped.split(CompoundSeparator).map { it.trim() }.filter { it.isNotEmpty() }
    if (parts.size > 1) {
        val resolved = parts.map { part ->
            val cleaned = ConversationPrefixNoise.replaceFirst(part, "").trim()
            lookupReceipt("conversation", cleaned, available)
        }
        if (resolved.all { it != null }) return resolved.filterNotNull().distinctBy { it.kind to it.id }
        return emptyList()
    }
    val words = stripped.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (words.size > 1) {
        val resolved = words.map { lookupReceipt("conversation", it, available) }
        if (resolved.all { it != null }) return resolved.filterNotNull().distinctBy { it.kind to it.id }
    }
    return emptyList()
}

private fun matchBareAliasReceipts(rawBody: String, available: List<LocalReference>): List<LocalReference> {
    if (available.isEmpty()) return emptyList()
    val tokens = rawBody.split(Regex("""[\s,，、;；/]+""")).map { normalizeId(it) }.filter { it.isNotEmpty() }
    if (tokens.isEmpty()) return emptyList()
    val resolved = tokens.map { token ->
        if (!BareAliasToken.matches(token)) return emptyList()
        val kind = if (token.startsWith('M', ignoreCase = true)) "memory" else "conversation"
        available.singleOrNull {
            it.kind == kind && (
                (it.alias.isNotBlank() && it.alias.equals(token, ignoreCase = true)) ||
                    it.id.equals(token, ignoreCase = true)
                )
        } ?: return emptyList()
    }
    return resolved.distinctBy { it.kind to it.id }
}

private fun looksLikeSpacedCitationBody(body: String): Boolean {
    val stripped = ParentheticalNoise.replace(body, " ").trim()
    if (stripped.isEmpty()) return false
    if (MessageIdPattern.containsMatchIn(stripped)) return true
    val parts = stripped.split(Regex("""[\s,，、;；/|]+""")).map { normalizeId(it) }.filter { it.isNotEmpty() }
    return parts.isNotEmpty() && parts.all { BareAliasToken.matches(it) }
}

private fun matchTokenReceipts(match: MatchResult, available: List<LocalReference>): List<LocalReference> {
    val kindLabel = match.groupValues[2]
    if (kindLabel.isNotEmpty()) {
        val body = match.groupValues[4].trim()
        return if (kindLabel == "记忆") {
            matchMemoryReceipts(body, available)
        } else {
            matchConversationReceipts(body, available)
        }
    }
    val bare = match.groupValues[5]
    return if (bare.isNotEmpty()) matchBareAliasReceipts(bare, available) else emptyList()
}

/** Legacy messages can recover a receipt only from an explicit title and message ID in prose. */
internal fun legacyConversationCitations(markdown: String): List<Pair<String, String>> {
    if ("会话" !in markdown) return emptyList()
    val matches = LocalCitationTokenPattern.findAll(markdown).filter { token ->
        if (token.groupValues[2] != "会话") return@filter false
        val value = token.groupValues[4].trim()
        val marker = LegacyMessageIdPattern.find(value) ?: return@filter false
        value.substring(0, marker.range.first).trim().isNotEmpty() && marker.groupValues[1].trim().isNotEmpty()
    }.toList()
    if (matches.isEmpty()) return emptyList()
    val (protected, defined) = protectedLocalRanges(markdown)
    return matches.mapNotNull { token ->
        if (isProtectedLocalMatch(markdown, token, protected, defined)) return@mapNotNull null
        val value = token.groupValues[4].trim()
        val marker = LegacyMessageIdPattern.find(value) ?: return@mapNotNull null
        val title = value.substring(0, marker.range.first).trim()
        val id = marker.groupValues[1].trim()
        if (title.isEmpty() || id.isEmpty()) null else title to id
    }.distinct()
}

/** A model marker becomes a source only when its ID or turn-local alias matches an actual retrieval receipt. */
internal fun referencedLocalSources(markdown: String, available: List<LocalReference>): List<LocalReference> {
    if (available.isEmpty() || ('【' !in markdown && '[' !in markdown)) return emptyList()
    val candidates = LocalCitationTokenPattern.findAll(markdown).mapNotNull { match ->
        val receipts = matchTokenReceipts(match, available)
        if (receipts.isEmpty()) null else match to receipts
    }.toList()
    if (candidates.isEmpty()) return emptyList()
    val (protected, defined) = protectedLocalRanges(markdown)
    return candidates.asSequence().flatMap { (match, receipts) ->
        if (isProtectedLocalMatch(markdown, match, protected, defined)) emptySequence()
        else receipts.asSequence()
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
 * 将正文里已核验的 `【记忆：...】` / `[记忆：...]` / `【会话：...】` / `[M1]` / `[C1]` 替换为行内可点击角标链接
 * （`[ M1 ](simplechat-local://memory/0)` / `[ C1 ](simplechat-local://conversation/1)`）；
 * 流式阶段或未核验的显式假标记直接剥除，代码块与普通链接保持原样不误改。
 */
internal fun resolveLocalCitationLinks(
    markdown: String,
    cited: List<LocalReference>,
    streaming: Boolean = false,
    available: List<LocalReference> = cited,
): String {
    if ('【' !in markdown && '[' !in markdown) return markdown
    if (streaming || cited.isEmpty()) return withoutLocalCitationMarkers(markdown, streaming, available)
    val matches = LocalCitationTokenPattern.findAll(markdown).toList()
    if (matches.isEmpty()) return markdown
    val anyActionable = matches.any { match ->
        val kindLabel = match.groupValues[2]
        val separator = match.groupValues[3]
        matchTokenReceipts(match, available).isNotEmpty() ||
            (kindLabel.isNotEmpty() && (separator.any { it == '：' || it == ':' || it == '=' } || looksLikeSpacedCitationBody(match.groupValues[4])))
    }
    if (!anyActionable) return markdown
    val indexByKey = cited.withIndex().associate { (i, src) -> (src.kind to src.id) to i }
    val labels = localSourceBadgeLabels(cited)
    val (protected, defined) = protectedLocalRanges(markdown)
    return LocalCitationTokenPattern.replace(markdown) { match ->
        if (isProtectedLocalMatch(markdown, match, protected, defined)) return@replace match.value
        val kindLabel = match.groupValues[2]
        val separator = match.groupValues[3]
        val receipts = matchTokenReceipts(match, available)
        if (receipts.isNotEmpty()) {
            return@replace receipts.mapNotNull { receipt ->
                val key = receipt.kind to receipt.id
                val index = indexByKey[key] ?: return@mapNotNull null
                val label = labels[key] ?: return@mapNotNull null
                val prefix = if (receipt.kind == "memory") LocalMemoryCitationUrlPrefix else LocalConversationCitationUrlPrefix
                "[\u202F$label\u202F]($prefix$index)"
            }.joinToString("")
        }
        val explicitColon = kindLabel.isNotEmpty() && separator.any { it == '：' || it == ':' || it == '=' }
        val spacedId = kindLabel.isNotEmpty() && looksLikeSpacedCitationBody(match.groupValues[4])
        if (explicitColon || spacedId) "" else match.value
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

internal fun withoutLocalCitationMarkers(
    markdown: String,
    streaming: Boolean = false,
    available: List<LocalReference> = emptyList(),
): String {
    if ('【' !in markdown && '[' !in markdown) return markdown
    val hasKindLabel = "记忆" in markdown || "会话" in markdown
    val hasStreamingPrefixChar = streaming && ('记' in markdown || '会' in markdown)
    if (available.isEmpty() && !hasKindLabel && !hasStreamingPrefixChar) return markdown
    val incomplete = if (hasStreamingPrefixChar) StreamingIncompleteCitationPattern.find(markdown) else null
    if (incomplete == null) {
        if (available.isEmpty() && !hasKindLabel) return markdown
        val matches = LocalCitationTokenPattern.findAll(markdown).toList()
        if (matches.isEmpty()) return markdown
        val anyRemovable = matches.any { match ->
            val kindLabel = match.groupValues[2]
            if (kindLabel.isNotEmpty()) {
                val separator = match.groupValues[3]
                separator.any { it == '：' || it == ':' || it == '=' } ||
                    looksLikeSpacedCitationBody(match.groupValues[4]) ||
                    matchTokenReceipts(match, available).isNotEmpty()
            } else {
                val bare = match.groupValues[5]
                bare.isNotEmpty() && available.isNotEmpty() && matchBareAliasReceipts(bare, available).isNotEmpty()
            }
        }
        if (!anyRemovable) return markdown
    }
    val (protected, defined) = protectedLocalRanges(markdown)
    val end = incomplete?.range?.first?.takeUnless { offset ->
        protected.any { offset in it } || isEscapedBracket(markdown, offset)
    } ?: markdown.length
    return LocalCitationTokenPattern.replace(markdown.substring(0, end)) { match ->
        if (isProtectedLocalMatch(markdown, match, protected, defined)) return@replace match.value
        val kindLabel = match.groupValues[2]
        val separator = match.groupValues[3]
        if (kindLabel.isNotEmpty()) {
            val explicitColon = separator.any { it == '：' || it == ':' || it == '=' }
            if (explicitColon || looksLikeSpacedCitationBody(match.groupValues[4]) ||
                matchTokenReceipts(match, available).isNotEmpty()
            ) "" else match.value
        } else {
            val bare = match.groupValues[5]
            if (bare.isNotEmpty() && available.isNotEmpty() && matchBareAliasReceipts(bare, available).isNotEmpty()) {
                ""
            } else match.value
        }
    }
}

/** demo `.lref` 的 `border-radius: 12px 14px 11px 15px`。 */
private val LocalRefShape = SketchShape(12.dp to 12.dp, 14.dp to 14.dp, 11.dp to 11.dp, 15.dp to 15.dp)

@Composable
private fun memoryAccentColor(): Color = if (LocalIsDarkTheme.current) CrayonGrapeDark else CrayonGrapeLight

/** 单条回复末尾记忆/本地引用卡片超过此阈值时自动折叠多余项，避免长尾卡片霸屏。 */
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

/**
 * 回答下方的本地引用卡片（demo `.lref`）：卡片底 + 一圈淡蜡笔边，左边 30dp 的彩色圆标
 * （记忆紫 / 会话橙），中间标题 + 两行摘要，右边一个「›」。
 * 数量超过 [LocalTailFoldThreshold] 时默认折叠多余项，点击底部虚线开关即可原地展开/收起。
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
    val (visibleSources, hiddenCount) = foldedTailItems(sources, showAll || expanded)
    val needsFoldToggle = !showAll && sources.size > LocalTailFoldThreshold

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
        if (needsFoldToggle) {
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
