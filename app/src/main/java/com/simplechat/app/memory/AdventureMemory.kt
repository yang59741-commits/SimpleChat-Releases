package com.simplechat.app.memory

import com.simplechat.app.R
import com.simplechat.app.adventure.AdventureBubbleParser
import com.simplechat.app.data.AppTextException

/** 虚构标签只供阅读，不能让「现实经历」成为每条奇遇的匹配词。 */
internal val MemoryEntry.recallBody: String
    get() = if (isAdventureMemory) content.trimStart().removePrefix(ADVENTURE_MEMORY_TAG) else content

internal val MemoryEntry.recallTopic: String
    get() = when {
        !isAdventureMemory -> topic
        topic == "奇遇" -> ""
        else -> topic.removePrefix("奇遇·")
    }

internal fun MemoryEntry.matchesRecallQuery(query: String): Boolean =
    (isAdventureMemory && query == "奇遇") ||
        recallTopic.contains(query, ignoreCase = true) || recallBody.contains(query, ignoreCase = true)

/** 回程时已提炼成单次旅程的短句。超长时仅取完整句，避免截掉否定词或把半句话存成结局。 */
internal fun adventureBrief(summary: String): String? {
    val text = MemoryRules.stripStickerNoise(AdventureBubbleParser.stripMetaTags(summary))
        .trim().removePrefix(ADVENTURE_MEMORY_TAG).trim().replace(Regex("""\s+"""), " ")
    if (text.isEmpty() || MemoryRules.containsCredential(text)) return null
    if (text.length <= 90) return text
    val end = text.take(90).indexOfLast { it in "。！？.!?" }
    return text.take(end + 1).takeIf { it.isNotBlank() }
}

/** 以存储中的身份和来源为准，正文编辑不能把奇遇转为现实资料，也不能挪用另一类额度。 */
internal fun MemoryEntry.forMemoryEdit(previous: MemoryEntry?, archived: Boolean): MemoryEntry {
    if (previous != null && !previous.isAdventureMemory && isAdventureMemory) {
        throw AppTextException(R.string.err_memory_save_failed)
    }
    if (previous?.isAdventureMemory != true && !isAdventureMemory) return this
    val normalized = asAdventureMemory(archived)
    if (normalized.content == ADVENTURE_MEMORY_TAG) throw AppTextException(R.string.err_memory_entry_length)
    return normalized.copy(
        sourceConversationId = previous?.sourceConversationId ?: sourceConversationId,
        sourceMessageId = previous?.sourceMessageId ?: sourceMessageId,
    )
}

/** 初次保存时已压缩，移入仓库后仍按一次奇遇一条检索，不与现实资料一起发送或再次概括。 */
internal fun MemoryWarehouseState.keepAdventureBriefs(): MemoryWarehouseState {
    if (pending.none { it.entry.isAdventureMemory }) return this
    val (stories, ordinary) = pending.partition { it.entry.isAdventureMemory }
    val existing = entries.mapTo(HashSet()) { it.entry.id }
    val archived = stories.filter { existing.add(it.entry.id) }.map {
        it.copy(entry = it.entry.asAdventureMemory(archived = true))
    }
    return copy(entries = entries + archived, pending = ordinary)
}
