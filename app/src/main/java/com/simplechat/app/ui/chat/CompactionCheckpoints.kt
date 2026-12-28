package com.simplechat.app.ui.chat

import com.simplechat.app.db.CompactionEntity
import com.simplechat.app.db.RecapSegment
import com.simplechat.app.net.TokenizerFamily

internal data class CompletedRecap(
    val through: String,
    val overview: String,
    val segments: List<RecapSegment>,
    val savesTokens: Boolean,
)

/** Partial model calls are private to this run. A failed run leaves only whole, committed turns. */
internal class CompactionCheckpoints(
    private val candidates: List<UiMessage>,
    path: List<String>,
    previous: CompactionEntity?,
    private val mode: CompactionPromptMode,
    private val family: TokenizerFamily,
    private val intro: String,
) {
    private var pages = CompactionOverview.initial(previous, path)
    private var committedEnd = 0
    private var committedSummary = previous?.summary?.takeIf { it.isNotBlank() }
    private var pendingStart = 0
    private val fragments = mutableListOf<String>()

    /** An oversized turn can produce multiple independent parts. These are never committed separately. */
    fun add(window: CompactionWindow, text: String): CompletedRecap? {
        if (candidates.isEmpty()) {
            val previous = requireNotNull(committedSummary)
            return CompletedRecap(
                pages.last().endId, text, pages.takeIf { it.size > 1 }.orEmpty(),
                compactionSavesTokens(previous, emptyList(), text, intro, family),
            )
        }
        fragments += text
        if (!window.canCommit) return null
        val end = window.throughExclusive
        check(end > pendingStart && end <= candidates.size)
        check(end == candidates.size || candidates[end].role == MessageRole.USER)
        val section = RecapSegment(
            candidates[pendingStart].id, candidates[end - 1].id,
            if (fragments.size == 1) text else CompactionOverview.summarize(fragments, 4_000, family),
        )
        fragments.clear()
        pendingStart = end
        pages = CompactionOverview.append(pages, section, family)
        if (pages.isEmpty()) return CompletedRecap(section.endId, "", emptyList(), false)
        val overview = CompactionOverview.render(pages, mode, family)
        val saving = compactionSavesTokens(
            committedSummary, candidates.subList(committedEnd, end), overview, intro, family,
        )
        return CompletedRecap(section.endId, overview, pages, saving)
    }

    fun committed(result: CompletedRecap) {
        check(result.savesTokens && fragments.isEmpty())
        committedEnd = pendingStart
        committedSummary = result.overview
    }
}

/** A failure on one branch or model must not disable compaction indefinitely. */
internal data class CompactionRetry(
    val anchor: String?,
    val retryAfter: Long,
) {
    fun applies(path: List<UiMessage>, now: Long): Boolean =
        now < retryAfter && (anchor == null || path.any { it.id == anchor })
}
