package com.simplechat.app.memory

import com.simplechat.app.db.CompanionEvidence
import kotlin.random.Random

internal data class CompanionSelection(
    val text: String,
    val sources: Set<String> = emptySet(),
    val focus: String? = null,
    val depth: Int = 0,
    val spontaneous: Boolean = false,
) {
    companion object { val Empty = CompanionSelection("") }
}

internal data class CompanionRecent(
    val cooling: Set<String> = emptySet(),
    val focus: String? = null,
    val depth: Int = 0,
    val spontaneousCooling: Boolean = false,
)

/**
 * Short-lived routing hints only. No text, embeddings or inferred facts survive a turn here.
 * An anchor belongs to a completed destination reply, so an inactive branch cannot lend its focus.
 */
internal class CompanionUsage {
    private data class Use(
        val scope: String,
        val chat: String,
        val anchor: String,
        val at: Long,
        val sources: Set<String>,
        val focus: String?,
        val depth: Int,
        val spontaneous: Boolean,
    )

    private val uses = ArrayDeque<Use>()

    @Synchronized
    internal fun snapshot(scope: String, chat: String, now: Long, ancestors: List<String>): CompanionRecent {
        val active = uses.filter {
            it.scope == scope && it.chat == chat && now - it.at in 0..DAY && it.anchor in ancestors
        }
        val prior = active.lastOrNull { it.anchor == ancestors.lastOrNull() && now - it.at <= HALF_HOUR && it.depth < 2 }
        return CompanionRecent(
            cooling = active.filter { now - it.at < DAY / 4 }.flatMapTo(hashSetOf()) { it.sources },
            focus = prior?.focus,
            depth = prior?.depth ?: 0,
            spontaneousCooling = active.any { it.spontaneous },
        )
    }

    @Synchronized
    fun commit(scope: String, conversationId: String, replyId: String, now: Long, used: CompanionSelection?) {
        uses.removeAll { now - it.at > DAY || it.anchor == replyId && it.chat == conversationId && it.scope == scope }
        if (used == null || used.sources.isEmpty() || used.text.isBlank()) return
        uses.addLast(Use(scope, conversationId, replyId, now, used.sources, used.focus, used.depth, used.spontaneous))
        while (uses.size > 96) uses.removeFirst()
    }

    @Synchronized
    internal fun clear(chat: String) { uses.removeAll { it.chat == chat } }

    /** Replay the same pure selection using already authorized candidates and visible reply IDs. */
    fun preview(
        rows: List<CompanionEvidence>, now: Long, scope: String, conversationId: String, current: String,
        query: String, lastAssistant: String, immersive: Boolean, maxTokens: Int, seed: Long,
        ancestorReplyIds: List<String>,
    ): CompanionSelection {
        val recent = snapshot(scope, conversationId, now, ancestorReplyIds)
        val surprise = CompanionMoments.draw(current, lastAssistant, immersive, recent, Random(seed))
        return CompanionRecall.choose(rows, now, conversationId, current, query, lastAssistant, immersive, maxTokens, recent, surprise)
    }

    private companion object {
        const val DAY = 86_400_000L
        const val HALF_HOUR = 1_800_000L
    }
}
