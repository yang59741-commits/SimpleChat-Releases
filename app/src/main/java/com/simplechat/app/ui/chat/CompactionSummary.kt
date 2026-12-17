package com.simplechat.app.ui.chat

import com.simplechat.app.data.TokenEstimate
import com.simplechat.app.net.TokenizerFamily
import kotlin.math.roundToInt

internal data class CompactionSummaryBudget(
    val targetTokens: Int,
    val targetCjkChars: Int,
    val maxTokens: Int,
)

/** 只对新增材料按比例分配篇幅，避免每次合并都把旧摘要再缩到一成。 */
internal fun compactionSummaryBudget(
    mode: CompactionPromptMode,
    batch: CompactionBatch,
    previousSummary: String?,
    family: TokenizerFamily,
    outputLimit: Int,
): CompactionSummaryBudget {
    val literary = mode == CompactionPromptMode.LITERARY
    val previous = TokenEstimate.of(previousSummary.orEmpty(), family)
    val desired = if (batch.messageCount == 0) {
        previous * 3 / 4
    } else {
        val added = TokenEstimate.of(batch.transcript, family) - previous
        previous + (added * if (literary) 0.20 else 0.12).roundToInt()
    }
    // 给重要事实密集的对话留出余量。模型达到硬上限时不会保存截断的结果。
    val target = desired.coerceIn(96, if (literary) 2_000 else 1_200)
        .coerceAtMost((outputLimit / 2).coerceAtLeast(1))
    return CompactionSummaryBudget(
        targetTokens = target,
        targetCjkChars = (target / family.cjkTokensPerChar).roundToInt(),
        maxTokens = minOf(outputLimit, maxOf(256, target * 2)),
    )
}

internal fun List<UiMessage>.compactedSourceTokens(family: TokenizerFamily): Int =
    TokenEstimate.sumCounts(this) { it.contentTokenCounts }.estimate(family) +
        sumOf { it.historyAttachmentTokensFor(family) }

/** 用聊天模型和面板的口径比较这一批前后占用，首次压缩还要付出引导语的开销。 */
internal fun compactionSavesTokens(
    previousSummary: String?,
    covered: List<UiMessage>,
    nextSummary: String,
    recapIntro: String,
    family: TokenizerFamily,
): Boolean {
    fun recapTokens(text: String?) =
        if (text.isNullOrBlank()) 0 else TokenEstimate.ofAll(recapIntro, text, family = family)

    return recapTokens(nextSummary) < recapTokens(previousSummary) + covered.compactedSourceTokens(family)
}
