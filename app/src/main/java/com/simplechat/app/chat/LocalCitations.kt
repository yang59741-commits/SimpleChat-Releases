package com.simplechat.app.chat

import com.simplechat.app.net.LocalReference
import com.simplechat.app.net.MemoryMutation
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.markdown.GfmProtectionData
import com.simplechat.app.markdown.MarkdownScanCache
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
private val WordSeparator = Regex("""\s+""")
private val AliasSeparator = Regex("""[\s,，、;；/]+""")
private val SpacedCitationSeparator = Regex("""[\s,，、;；/|]+""")
private val BareAliasToken = Regex("""^[MmCc]\d+$""")
private val TitleNoisePattern = Regex("[\\s\\p{Z}\"'“”‘’《》<>【】\\[\\]()（）….,，。:：;；!！?？·•-]+")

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
        if (open == "[" && defined.isNotEmpty()) {
            val inner = markdown.substring(match.range.first + 1, match.range.last).trim().lowercase(Locale.ROOT)
            if (inner in defined) return true
        }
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
        val tokens = part.trim().split(WordSeparator)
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
    val words = stripped.trim().split(WordSeparator).filter { it.isNotEmpty() }
    if (words.size > 1) {
        val resolved = words.map { lookupReceipt("conversation", it, available) }
        if (resolved.all { it != null }) return resolved.filterNotNull().distinctBy { it.kind to it.id }
    }
    return emptyList()
}

private fun matchBareAliasReceipts(rawBody: String, available: List<LocalReference>): List<LocalReference> {
    if (available.isEmpty()) return emptyList()
    val tokens = rawBody.split(AliasSeparator).map { normalizeId(it) }.filter { it.isNotEmpty() }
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
    val parts = stripped.split(SpacedCitationSeparator).map { normalizeId(it) }.filter { it.isNotEmpty() }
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

internal fun withoutLocalCitationMarkers(
    markdown: String,
    streaming: Boolean = false,
    available: List<LocalReference> = emptyList(),
): String = rewriteLocalMarkers(markdown, available, streaming, link = null)

/** 只在有可操作标记时解析保护区，首个实际替换前不复制正文。流式阶段不收集匹配列表。 */
internal fun rewriteLocalMarkers(
    markdown: String,
    available: List<LocalReference>,
    streaming: Boolean,
    link: ((LocalReference) -> String)?,
): String {
    if ('【' !in markdown && '[' !in markdown) return markdown
    val incomplete = if (streaming && ('记' in markdown || '会' in markdown)) {
        StreamingIncompleteCitationPattern.find(markdown)
    } else null
    if (incomplete == null && available.isEmpty() && "记忆" !in markdown && "会话" !in markdown) return markdown

    var protection: LocalMarkdownProtection? = null
    fun protectedRanges() = protection ?: protectedLocalRanges(markdown).also { protection = it }
    val end = incomplete?.range?.first?.takeUnless { offset ->
        protectedRanges().ranges.any { offset in it } || isEscapedBracket(markdown, offset)
    } ?: markdown.length
    var output: StringBuilder? = null
    var copied = 0
    for (match in LocalCitationTokenPattern.findAll(markdown)) {
        if (match.range.last >= end) break
        val explicit = match.groupValues[2].isNotEmpty() &&
            (match.groupValues[3].any { it == '：' || it == ':' || it == '=' } ||
                looksLikeSpacedCitationBody(match.groupValues[4]))
        val receipts = if (available.isEmpty() || (link == null && explicit)) emptyList()
            else matchTokenReceipts(match, available)
        if (!explicit && receipts.isEmpty()) continue
        val (protected, defined) = protectedRanges()
        if (isProtectedLocalMatch(markdown, match, protected, defined)) continue

        val out = output ?: StringBuilder(markdown.length).also { output = it }
        out.append(markdown, copied, match.range.first)
        if (link != null) for (receipt in receipts) out.append(link(receipt))
        copied = match.range.last + 1
    }
    return output?.append(markdown, copied, end)?.toString() ?: markdown.substring(0, end)
}
