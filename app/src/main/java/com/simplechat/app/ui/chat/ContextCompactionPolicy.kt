package com.simplechat.app.ui.chat

import com.simplechat.app.data.Attachment
import java.util.Locale

/** 上下文压缩提示词模式：自动识别、通用助手、文学/扮演创作。 */
enum class CompactionPromptMode {
    AUTO,
    GENERAL,
    LITERARY,
    ;

    companion object {
        fun fromId(id: String?): CompactionPromptMode =
            entries.firstOrNull { it.name.equals(id?.trim(), ignoreCase = true) } ?: AUTO
    }
}

/** Tier-1 历史大附件可逆遮罩结果。 */
data class AttachmentMaskResult(
    val messages: List<UiMessage>,
    val maskedCount: Int,
    val savedChars: Int,
)

/** Tier-2 压缩切割跳过原因。 */
enum class CompactionSkipReason {
    TOO_FEW_MESSAGES,
    INSUFFICIENT_SAVING,
}

/** Tier-2 动态压缩切割计划。 */
data class CompactionCutPlan(
    val toSummarize: List<UiMessage>,
    val kept: List<UiMessage>,
    val estimatedReclaimedTokens: Int,
    val skipReason: CompactionSkipReason?,
)

data class CompactionBatch(val transcript: String, val messageCount: Int)

/** Tier-3 锚点安全硬截断结果。 */
data class HardTrimResult(
    val messages: List<UiMessage>,
    val droppedCount: Int,
    val remainingTokens: Int = 0,
    val exceedsBudget: Boolean = false,
)

/**
 * 三级上下文降级与压缩策略引擎（纯 Kotlin，无 Android / Context 依赖）。
 *
 * - **Tier-1（可逆大附件遮罩）**：发送前临时压缩历史旧消息里的超大纯文本附件，绝不改动本地持久化数据。
 * - **Tier-2（动态切割 + 防抖滞回 + 安全转写构建）**：按 token 比例保护近期对话、防止每轮重复压缩抖动、
 *   并约束压缩请求本身的正文与附件长度避免 400 溢出。
 * - **Tier-3（锚点安全硬截断）**：极端预算下从头部按轮丢弃，始终保留最终用户轮且确保首条为 `USER`。
 */
object ContextCompactionPolicy {

    /** Tier-1 历史大附件遮罩的退出滞回线占 `inputCeiling` 的比例（62%，与 70% 进入线形成滞回带）。 */
    const val ATTACHMENT_PRUNE_RELEASE_RATIO = 0.62f

    private val LITERARY_PRESET_IDS = setOf("novel", "essay", "poem")
    private val LITERARY_KEYWORDS = listOf(
        "小说", "散文", "诗", "创作", "剧本", "故事",
        "novel", "prose", "poem", "fiction", "story",
    )

    /** 计算 Tier-1 历史大附件遮罩的退出阈值（`inputCeiling` 的 62%）。 */
    fun attachmentPruneReleaseThreshold(inputCeiling: Int): Int =
        if (inputCeiling <= 0) 0 else (inputCeiling * ATTACHMENT_PRUNE_RELEASE_RATIO).toInt()

    /**
     * 判断当前是否应启用 Tier-1 历史大附件可逆遮罩（滞回防抖，避免 70% 阈值边缘来回跳变）。
     *
     * - 未遮罩时需达到 [enterThreshold] 才开启；
     * - 已遮罩时需回落到 [releaseThreshold]（夹紧至 `0..enterThreshold`）以下才解除。
     */
    fun shouldMaskStaleAttachments(
        baselineCalibratedTokens: Int,
        enterThreshold: Int,
        releaseThreshold: Int,
        wasMasked: Boolean,
    ): Boolean {
        if (enterThreshold <= 0) return false
        val effectiveRelease = releaseThreshold.coerceIn(0, enterThreshold)
        return if (wasMasked) {
            baselineCalibratedTokens >= effectiveRelease
        } else {
            baselineCalibratedTokens >= enterThreshold
        }
    }

    /** 根据用户显式配置、会话模式、沉浸式扮演开关及已挂载预设解析实际压缩提示词模式。 */
    fun resolveCompactionMode(
        configured: CompactionPromptMode,
        conversationMode: ConversationMode,
        enabledPresetIds: List<String>,
        enabledPresetNames: List<String>,
        immersiveRoleplay: Boolean = false,
    ): CompactionPromptMode {
        if (configured != CompactionPromptMode.AUTO) return configured
        if (immersiveRoleplay || conversationMode == ConversationMode.ROLEPLAY) return CompactionPromptMode.LITERARY
        if (enabledPresetIds.any { it.trim().lowercase(Locale.ROOT) in LITERARY_PRESET_IDS }) {
            return CompactionPromptMode.LITERARY
        }
        if (enabledPresetNames.any { name ->
                val lower = name.lowercase(Locale.ROOT)
                LITERARY_KEYWORDS.any { keyword -> lower.contains(keyword) }
            }
        ) {
            return CompactionPromptMode.LITERARY
        }
        return CompactionPromptMode.GENERAL
    }

    /**
     * Tier-1：对较早消息中超过 [charThreshold] 的纯文本附件做首尾保留、中间折叠的可逆遮罩。
     *
     * 末尾 [protectRecentMessages] 条消息完全保护；图片附件与未超阈值附件保持原样。
     */
    fun maskStaleBulkAttachments(
        outgoing: List<UiMessage>,
        protectRecentMessages: Int = 4,
        charThreshold: Int = 4_000,
        headTailChars: Int = 1_000,
    ): AttachmentMaskResult {
        val protect = protectRecentMessages.coerceAtLeast(0)
        val cutoff = (outgoing.size - protect).coerceAtLeast(0)
        if (cutoff == 0 || outgoing.isEmpty()) {
            return AttachmentMaskResult(messages = outgoing, maskedCount = 0, savedChars = 0)
        }
        val keepChars = headTailChars.coerceAtLeast(0)
        var maskedCount = 0
        var savedChars = 0

        val updated = outgoing.mapIndexed { index, message ->
            if (index >= cutoff || message.attachments.isEmpty()) {
                message
            } else {
                var changed = false
                val nextAttachments = message.attachments.map { attachment ->
                    if (attachment.kind == Attachment.Kind.TEXT && attachment.data.length > charThreshold) {
                        val head = attachment.data.take(keepChars)
                        val tail = attachment.data.takeLast(keepChars)
                        val replacement =
                            "$head\n\n[… 此前附件《${attachment.name}》共 ${attachment.data.length} 字，中间部分已在历史上下文中省略；本地原件完整保留，关键结论见后续对话 …]\n\n$tail"
                        if (replacement.length < attachment.data.length) {
                            changed = true
                            maskedCount++
                            savedChars += attachment.data.length - replacement.length
                            attachment.copy(data = replacement)
                        } else {
                            attachment
                        }
                    } else {
                        attachment
                    }
                }
                if (changed) message.copy(attachments = nextAttachments) else message
            }
        }
        return AttachmentMaskResult(messages = updated, maskedCount = maskedCount, savedChars = savedChars)
    }

    /**
     * Tier-2：按 token 占比规划压缩切割点，并在自动模式下应用滞回防抖（避免尾部过大时每轮反复压缩）。
     */
    fun planCompactionCut(
        candidates: List<UiMessage>,
        inputCeiling: Int,
        isAuto: Boolean,
        hardGuardThreshold: Int,
        messageTokens: (UiMessage) -> Int,
    ): CompactionCutPlan {
        if (candidates.size <= 2) {
            return CompactionCutPlan(
                toSummarize = emptyList(),
                kept = candidates,
                estimatedReclaimedTokens = 0,
                skipReason = CompactionSkipReason.TOO_FEW_MESSAGES,
            )
        }

        val tokenCounts = candidates.map { messageTokens(it).coerceAtLeast(0) }
        val totalTokens = tokenCounts.sum()
        val hitHardGuard = hardGuardThreshold > 0 && totalTokens >= hardGuardThreshold
        val minKeep = if (hitHardGuard && candidates.size <= 5) 2 else 4
        val maxKeep = 8
        val minTail = minOf(2_000, maxOf(256, (inputCeiling.toLong() * 25 / 100).toInt()))
        val tailBudget = (inputCeiling.toLong() * 25 / 100).toInt().coerceIn(minTail, 24_000)

        var keptCount = 0
        var keptTokens = 0
        for (i in candidates.lastIndex downTo 0) {
            if (keptCount >= maxKeep) break
            val msgTokens = tokenCounts[i]
            if (keptCount < minKeep || keptTokens + msgTokens <= tailBudget) {
                keptCount++
                keptTokens += msgTokens
            } else {
                break
            }
        }

        var cutIndex = (candidates.size - keptCount).coerceAtLeast(0)
        while (cutIndex > 0 && candidates[cutIndex].role != MessageRole.USER) {
            cutIndex--
        }

        if (cutIndex <= 0 && hitHardGuard) {
            val fallbackCut = (candidates.lastIndex downTo 1)
                .firstOrNull { candidates[it].role == MessageRole.USER }
            if (fallbackCut != null) {
                cutIndex = fallbackCut
            }
        }

        if (cutIndex <= 0) {
            return CompactionCutPlan(
                toSummarize = emptyList(),
                kept = candidates,
                estimatedReclaimedTokens = 0,
                skipReason = CompactionSkipReason.TOO_FEW_MESSAGES,
            )
        }

        val toSummarize = candidates.take(cutIndex)
        val kept = candidates.drop(cutIndex)
        val reclaimed = tokenCounts.take(cutIndex).sum()

        if (isAuto && !hitHardGuard) {
            val minReclaim = (inputCeiling.toLong() * 25 / 100).toInt().coerceAtLeast(512)
            if (reclaimed < minReclaim) {
                return CompactionCutPlan(
                    toSummarize = toSummarize,
                    kept = kept,
                    estimatedReclaimedTokens = reclaimed,
                    skipReason = CompactionSkipReason.INSUFFICIENT_SAVING,
                )
            }
        }

        return CompactionCutPlan(
            toSummarize = toSummarize,
            kept = kept,
            estimatedReclaimedTokens = reclaimed,
            skipReason = null,
        )
    }

    // Some OpenAI-compatible servers send [DONE] without a separate finish_reason.
    fun isCompactionStopIncomplete(stopReason: String?): Boolean =
        when (stopReason?.trim()?.lowercase(Locale.ROOT)) {
            null, "", "stop", "end_turn", "stop_sequence" -> false
            else -> true
        }

    private fun formatCompactionEntry(
        message: UiMessage,
        userPrefix: String,
        aiPrefix: String,
        hasImageMarker: String,
        maxAttachmentCharsPerFile: Int,
        normalizeContent: (String) -> String,
    ): String = buildString {
        append(if (message.role == MessageRole.USER) userPrefix else aiPrefix)
        append(normalizeContent(message.content))
        message.attachments
            .filter { it.kind == Attachment.Kind.TEXT }
            .forEach { attachment ->
                val bounded = if (maxAttachmentCharsPerFile > 0 && attachment.data.length > maxAttachmentCharsPerFile) {
                    val half = (maxAttachmentCharsPerFile / 2).coerceAtLeast(1)
                    val clipped = buildString {
                        append(attachment.data.take(half))
                        append("\n\n[… 附件《${attachment.name}》过长（共 ${attachment.data.length} 字），压缩时已截取首尾 …]\n\n")
                        append(attachment.data.takeLast(half))
                    }
                    attachment.copy(data = clipped)
                } else {
                    attachment
                }
                append("\n").append(bounded.toPromptBlock())
            }
        if (message.attachments.any { it.isImage }) append(hasImageMarker)
        message.attachments.filter { it.isOriginal }.forEach { append("\n[附件：").append(it.name).append(']') }
        append("\n\n")
    }

    /** An empty message list is used only for explicitly shortening an existing summary. */
    fun nextCompactionBatch(
        previousSummary: String?,
        remaining: List<UiMessage>,
        existingHeader: String,
        newHeader: String,
        userPrefix: String,
        aiPrefix: String,
        hasImageMarker: String,
        maxAttachmentCharsPerFile: Int = 8_000,
        maxTotalChars: Int = 120_000,
        normalizeContent: (String) -> String = { it },
    ): CompactionBatch? {
        val limit = if (maxTotalChars > 0) maxTotalChars else Int.MAX_VALUE
        val transcript = StringBuilder()
        if (!previousSummary.isNullOrBlank()) {
            transcript.append(existingHeader).append(previousSummary)
            if (remaining.isEmpty()) {
                return if (transcript.length <= limit) CompactionBatch(transcript.toString(), 0) else null
            }
            transcript.append(newHeader)
        }
        if (transcript.length >= limit) return null
        val attachmentCap = if (maxAttachmentCharsPerFile > 0) {
            minOf(maxAttachmentCharsPerFile, maxOf(500, (limit - transcript.length) / 2))
        } else 0
        var consumed = 0
        for (message in remaining) {
            val entry = formatCompactionEntry(
                message, userPrefix, aiPrefix, hasImageMarker, attachmentCap, normalizeContent,
            )
            if (entry.length > limit - transcript.length) {
                val marker = "\n[… ]\n"
                val available = limit - transcript.length - marker.length
                // Never discard a message's middle just because the previous recap consumed the space.
                if (consumed == 0 && entry.length > limit && available >= 32 && message.content.length > available) {
                    val head = available / 2
                    transcript.append(entry.take(head)).append(marker).append(entry.takeLast(available - head))
                    consumed++
                }
                break
            }
            transcript.append(entry)
            consumed++
        }
        return if (consumed == 0) null else CompactionBatch(transcript.toString(), consumed)
    }

    /**
     * Tier-3：硬预算兜底截断。
     *
     * 从队头丢弃最早消息，直到总 token `<= historyBudgetTokens` 且首条消息为 `USER`；
     * 始终保留最终用户轮（若末尾为 `USER + ASSISTANT`，保留最后两条以保证从 `USER` 起步）。
     */
    fun trimOutgoingToBudget(
        outgoing: List<UiMessage>,
        historyBudgetTokens: Int,
        messageTokens: (UiMessage) -> Int,
    ): HardTrimResult {
        if (outgoing.isEmpty()) {
            return HardTrimResult(
                messages = outgoing,
                droppedCount = 0,
                remainingTokens = 0,
                exceedsBudget = false,
            )
        }
        if (outgoing.size == 1) {
            val singleTokens = messageTokens(outgoing[0]).coerceAtLeast(0)
            return HardTrimResult(
                messages = outgoing,
                droppedCount = 0,
                remainingTokens = singleTokens,
                exceedsBudget = singleTokens > historyBudgetTokens,
            )
        }

        val tokenCounts = outgoing.map { messageTokens(it).coerceAtLeast(0) }
        val maxStart = outgoing.indexOfLast { it.role == MessageRole.USER }
            .takeIf { it >= 0 }
            ?: outgoing.lastIndex

        var start = 0
        var remainingTokens = tokenCounts.sum()
        while (start < maxStart && (remainingTokens > historyBudgetTokens || outgoing[start].role != MessageRole.USER)) {
            remainingTokens -= tokenCounts[start]
            start++
        }

        val kept = if (start == 0) outgoing else outgoing.subList(start, outgoing.size)
        return HardTrimResult(
            messages = kept,
            droppedCount = start,
            remainingTokens = remainingTokens,
            exceedsBudget = remainingTokens > historyBudgetTokens,
        )
    }
}
