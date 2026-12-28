package com.simplechat.app.notes

import com.simplechat.app.memory.MemoryConsolidation
import com.simplechat.app.memory.MemoryReminderTime
import com.simplechat.app.notes.PostTurnStickyNoteExtractor.MAX_PROPOSALS
import java.time.ZoneId
import java.util.Locale
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

internal object StickyNoteProposalParser {
    fun parseProposals(
        raw: String,
        allNotes: List<StickyNote>,
        existingPending: List<PendingNoteProposal>,
        conversationId: String,
        messageId: String,
        nowMs: Long,
        zone: ZoneId,
        pendingAtStart: List<PendingNoteProposal>,
        canEdit: (StickyNote) -> Boolean,
    ): List<PendingNoteProposal> {
        val obj = MemoryConsolidation.extractJsonObject(raw) ?: return emptyList()
        val arr = obj["proposals"] as? JsonArray ?: return emptyList()

        val liveNotes = allNotes.filter(StickyNoteRules::isLive)
        val activeById = liveNotes
            .filter { it.status == StickyNoteStatus.ACTIVE }
            .associateBy { it.id }
        val liveContentKeys = liveNotes.mapTo(HashSet()) { StickyNoteRules.contentKey(it.content) }

        // 用户忽略过的提案不能被在途请求恢复。并发请求按发起时间排序，同毫秒保留先入队的结果。
        fun pendingChanged(matches: (PendingNoteProposal) -> Boolean): Boolean {
            val before = pendingAtStart.firstOrNull(matches)
            val current = existingPending.firstOrNull(matches)
            return before != current && (current == null || current.createdAt >= nowMs)
        }

        val seenAddKeys = mutableSetOf<String>()
        val seenEditTargets = mutableSetOf<String>()
        var projectedLiveCount = liveNotes.size

        val results = mutableListOf<PendingNoteProposal>()
        for (element in arr) {
            if (results.size >= MAX_PROPOSALS) break
            val item = element as? JsonObject ?: continue
            val actionRaw = item.str("action")?.uppercase(Locale.ROOT) ?: "ADD"
            val action = when (actionRaw) {
                "ADD" -> NoteProposalAction.ADD
                "EDIT" -> NoteProposalAction.EDIT
                else -> continue
            }
            val reason = StickyNoteRules.cleanReason(item.str("reason"))
            if (StickyNoteRules.containsCredential(reason)) continue

            when (action) {
                NoteProposalAction.ADD -> {
                    val rawContent = item.str("content") ?: continue
                    if (!StickyNoteRules.isValidContent(rawContent)) continue
                    val content = StickyNoteRules.normalizeContent(rawContent)
                    val key = StickyNoteRules.contentKey(content)
                    if (key in liveContentKeys || projectedLiveCount >= StickyNoteRules.MAX_LIVE_NOTES) continue
                    fun sameAdd(proposal: PendingNoteProposal) = proposal.action == NoteProposalAction.ADD &&
                        StickyNoteRules.contentKey(proposal.proposedContent) == key
                    if (pendingChanged(::sameAdd)) continue
                    val pending = existingPending.firstOrNull(::sameAdd)
                    val dueAt = item.str("due_at")
                        ?.takeIf { it.isNotEmpty() }
                        ?.let { MemoryReminderTime.parseIsoDateTime(it, zone) }
                    if (pending != null && (dueAt == null || dueAt == pending.proposedDueAt)) continue
                    if (!seenAddKeys.add(key)) continue
                    results += PendingNoteProposal(
                        action = NoteProposalAction.ADD,
                        targetNoteId = null,
                        expectedTargetUpdatedAt = null,
                        proposedContent = content,
                        proposedStatus = StickyNoteStatus.ACTIVE,
                        proposedDueAt = dueAt,
                        clearDueAt = false,
                        previousContent = "",
                        previousStatus = null,
                        previousDueAt = null,
                        reason = reason,
                        conversationId = conversationId,
                        messageId = messageId,
                        createdAt = nowMs,
                    )
                    projectedLiveCount++
                }

                NoteProposalAction.EDIT -> {
                    val targetId = item.str("target_note_id") ?: item.str("note_id") ?: continue
                    val target = activeById[targetId] ?: continue
                    if (target.locked || !canEdit(target)) continue
                    if (pendingChanged { it.targetNoteId == targetId }) continue
                    val rawContent = item.str("content")
                    val nextContent = if (rawContent.isNullOrBlank()) {
                        target.content
                    } else {
                        if (!StickyNoteRules.isValidContent(rawContent)) continue
                        StickyNoteRules.normalizeContent(rawContent)
                    }
                    val clearDueAt = (item["clear_due_at"] as? JsonPrimitive)
                        ?.takeIf { !it.isString }
                        ?.booleanOrNull == true
                    val parsedDueAt = if (clearDueAt) {
                        null
                    } else {
                        item.str("due_at")
                            ?.takeIf { it.isNotEmpty() }
                            ?.let { MemoryReminderTime.parseIsoDateTime(it, zone) }
                    }
                    val nextDueAt = if (clearDueAt) null else parsedDueAt ?: target.dueAt
                    val contentChanged = nextContent != target.content
                    val dueChanged = nextDueAt != target.dueAt
                    if (!contentChanged && !dueChanged) continue
                    if (contentChanged && liveNotes.any {
                            it.id != target.id && StickyNoteRules.contentKey(it.content) == StickyNoteRules.contentKey(nextContent)
                        }
                    ) {
                        continue
                    }
                    val duplicatePendingEdit = existingPending.any { prev ->
                        prev.action == NoteProposalAction.EDIT &&
                            prev.targetNoteId == target.id &&
                            StickyNoteRules.contentKey(prev.proposedContent) == StickyNoteRules.contentKey(nextContent) &&
                            prev.proposedDueAt == nextDueAt &&
                            prev.clearDueAt == clearDueAt
                    }
                    if (duplicatePendingEdit || !seenEditTargets.add(target.id)) continue
                    results += PendingNoteProposal(
                        action = NoteProposalAction.EDIT,
                        targetNoteId = target.id,
                        expectedTargetUpdatedAt = target.updatedAt,
                        proposedContent = nextContent,
                        proposedStatus = target.status,
                        proposedDueAt = nextDueAt,
                        clearDueAt = clearDueAt,
                        previousContent = target.content,
                        previousStatus = target.status,
                        previousDueAt = target.dueAt,
                        reason = reason,
                        conversationId = conversationId,
                        messageId = messageId,
                        createdAt = nowMs,
                    )
                }
            }
        }
        return results
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
}
