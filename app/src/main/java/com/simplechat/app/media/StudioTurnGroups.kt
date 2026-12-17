package com.simplechat.app.media

import com.simplechat.app.R

/**
 * 同一条用户提示词消息（[sourceMessageId]）下的所有生图版本归为一组，
 * 以便画室在原图片槽位就地重绘并通过版本切换器浏览多个版本，而不再重复发送提示词气泡。
 */
internal data class StudioTurnGroup(
    val key: String,
    val sourceMessageId: String,
    val variants: List<ImageGeneration>,
) {
    val primary: ImageGeneration get() = variants.first()
    val latest: ImageGeneration get() = variants.last()

    /**
     * [pinned] 为 `pinnedVariantId to latestIdWhenPinned`：
     * 新版本到达后旧选择失效，绘制中及失败时的保留图由 [displayVariant] 决定。
     */
    fun resolveVariant(pinned: Pair<String, String>?): ImageGeneration {
        if (pinned != null && pinned.second == latest.id) {
            variants.firstOrNull { it.id == pinned.first }?.let { return it }
        }
        return latest
    }

    fun displayVariant(pinned: Pair<String, String>?): ImageGeneration {
        val candidate = resolveVariant(pinned)
        // 手动点选的进度或失败记录也可以查看。自动重画时先保留原作品，成功才替换。
        if (pinned?.second == latest.id && pinned.first == candidate.id) return candidate
        if (candidate.image != null) return candidate
        val lastGood = variants.indexOfLast { it.image != null }
        if (lastGood == -1) return candidate
        // 前一次重画已经成功后，更早的选择不应在下一次等待时重新出现。
        if (pinned != null && variants.indexOfLast { it.id == pinned.second } >= lastGood) {
            variants.firstOrNull { it.id == pinned.first && it.image != null }?.let { return it }
        }
        return variants[lastGood]
    }

    fun variantIndex(variant: ImageGeneration): Int =
        variants.indexOfFirst { it.id == variant.id }.coerceAtLeast(0)

    fun hasRunning(): Boolean = variants.any { it.status == ImageGenerationStatus.RUNNING }
}

internal fun groupStudioTurns(
    records: List<ImageGeneration>,
    promptTimes: Map<String, Long> = emptyMap(),
): List<StudioTurnGroup> {
    if (records.isEmpty()) return emptyList()
    val grouped = LinkedHashMap<String, MutableList<ImageGeneration>>()
    for (record in records) {
        val key = if (record.sourceMessageId.isNotBlank()) "msg:${record.sourceMessageId}" else "req:${record.id}"
        grouped.getOrPut(key) { mutableListOf() }.add(record)
    }
    return grouped.map { (key, list) ->
        StudioTurnGroup(
            key = key,
            sourceMessageId = list.first().sourceMessageId,
            variants = list.toList(),
        )
    }.sortedBy { promptTimes[it.sourceMessageId] ?: it.primary.createdAt }
}

internal fun canRedrawInPlace(record: ImageGeneration, conversationId: String?): Boolean =
    conversationId != null &&
        record.sourceConversationId == conversationId &&
        record.sourceMessageId.isNotBlank() &&
        record.resultMessageId.isNotBlank()

internal fun studioReferenceNote(record: ImageGeneration): Int? {
    val references = record.normalized().referenceImages
    return when {
        references.size != 1 -> null
        record.referenceSource == ImageReferenceSource.PREVIOUS -> R.string.imagegen_referenced_last
        else -> R.string.imagegen_referenced_selected
    }
}
