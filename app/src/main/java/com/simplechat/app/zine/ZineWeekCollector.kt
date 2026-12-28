package com.simplechat.app.zine

import com.simplechat.app.db.LinkedConversationRow
import com.simplechat.app.db.ZineMessageRow
import com.simplechat.app.media.DoubaoRealtimeProtocol
import com.simplechat.app.medication.MedicationState
import com.simplechat.app.medication.RewardState
import com.simplechat.app.memory.MemoryEntry
import com.simplechat.app.memory.MemoryOrigin
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.memory.isAdventureMemory
import com.simplechat.app.notes.StickyNote
import com.simplechat.app.zine.ZineCompiler.DATE_MD
import com.simplechat.app.zine.ZineCompiler.TIME_HM
import com.simplechat.app.zine.ZineCompiler.TopicDraft
import com.simplechat.app.zine.ZineCompiler.VoiceSessionDraft
import com.simplechat.app.zine.ZineCompiler.WEEKDAYS_ZH
import com.simplechat.app.zine.ZineCompiler.WeekRawData
import com.simplechat.app.zine.ZineCompiler.WeekWindow
import com.simplechat.app.zine.ZineCompiler.buildMedicationSlice
import com.simplechat.app.zine.ZineCompiler.collectStickyBoardSnapshot
import com.simplechat.app.zine.ZineCompiler.effectiveCreatedAt
import com.simplechat.app.zine.ZineCompiler.sanitizeText
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.max

internal object ZineWeekCollector {
    fun collectWeekData(
        window: WeekWindow,
        conversations: List<LinkedConversationRow>,
        messages: List<ZineMessageRow>,
        memoryState: MemoryState,
        medicationState: MedicationState,
        rewardState: RewardState,
        placeName: String,
        zone: ZoneId = ZoneId.systemDefault(),
        clippedPolaroids: List<ClippedZinePolaroid> = emptyList(),
        stickyNotes: List<StickyNote> = emptyList(),
    ): WeekRawData {
        val fictionalIds = conversations.filter { it.fictionalChat }.mapTo(HashSet()) { it.id }
        val visibleMessages = if (fictionalIds.isEmpty()) messages else messages.filterNot { it.conversationId in fictionalIds }
        val convById = conversations.filterNot { it.fictionalChat }.associateBy { it.id }

        // 1. 7-day check-in stamps & weather polaroids
        val medSlice = buildMedicationSlice(window, medicationState, rewardState, zone)
        val days = medSlice.days
        val medSummary = medSlice.medSummary
        val rewardPolaroids = medSlice.rewardPolaroids
        val manualPolaroids = clippedPolaroids
            .filter { it.weekId == window.id }
            .sortedByDescending { it.createdAt }
            .map { it.toPolaroid() }
        val polaroids = (manualPolaroids + rewardPolaroids)
            .distinctBy { it.imageFile }
            .take(6)

        // 2. Conversations, turns, and top topics
        val userMessages = visibleMessages.filter { it.role.equals("user", ignoreCase = true) }
        val totalTurns = userMessages.size
        val byConv = visibleMessages.groupBy { it.conversationId }
        val topicDrafts = byConv.entries
            .mapNotNull { (convId, list) ->
                val uMsgs = list.filter { it.role.equals("user", ignoreCase = true) && it.content.isNotBlank() }
                if (uMsgs.isEmpty()) return@mapNotNull null
                val cleanedTexts = uMsgs.map { sanitizeText(it.content, allowStickerFallback = false) }
                val firstReadable = cleanedTexts.firstOrNull { it.isNotEmpty() }
                    ?: sanitizeText(uMsgs.first().content, allowStickerFallback = true)
                val title = convById[convId]?.title?.let { sanitizeText(it, allowStickerFallback = true) }
                    ?.takeIf { it.isNotBlank() }
                    ?: firstReadable.take(18)
                val lastDay = Instant.ofEpochMilli(list.last().createdAt).atZone(zone).toLocalDate()
                val wd = WEEKDAYS_ZH[(lastDay.dayOfWeek.value - 1).coerceIn(0, 6)]
                val sample = cleanedTexts.lastOrNull { it.length >= 8 }
                    ?: cleanedTexts.lastOrNull { it.isNotEmpty() }
                    ?: sanitizeText(uMsgs.last().content, allowStickerFallback = true)
                TopicDraft(
                    conversationId = convId,
                    title = title,
                    turns = uMsgs.size,
                    dateLabel = "$wd ${lastDay.format(DATE_MD)}",
                    sampleUserQuote = sample.take(72),
                )
            }
            .sortedByDescending { it.turns }
            .take(4)

        // 3. New memories created within week window (fallback to updatedAt for legacy entries with createdAt == 0L)
        val weekMemoryEntries = (if (memoryState.enabled) memoryState.entries else emptyList())
            .filter { !it.isAdventureMemory && effectiveCreatedAt(it) in window.startEpochMs..window.endEpochMs }
        val weekMemories = weekMemoryEntries
            .sortedWith(compareByDescending<MemoryEntry> { it.pinned }.thenByDescending { effectiveCreatedAt(it) })
            .take(8)
            .map { entry ->
                val dateLabel = Instant.ofEpochMilli(effectiveCreatedAt(entry)).atZone(zone).toLocalDate().format(DATE_MD)
                val convTitle = entry.sourceConversationId.takeIf { it.isNotBlank() }?.let { convById[it]?.title }
                ZineMemoryItem(
                    id = entry.id,
                    category = entry.category.trim(),
                    topic = entry.topic.ifBlank { entry.content.take(14) },
                    content = entry.content,
                    source = listOfNotNull(dateLabel, convTitle?.take(14)).joinToString(" · "),
                    pinned = entry.pinned,
                )
            }

        // 4. Realtime voice call clusters (identified by assistant model == DoubaoRealtimeProtocol.MODEL_LABEL)
        val voiceMsgs = byConv.values.flatMap(::extractVoiceCallMessages)
        val voiceClusters = clusterVoiceSessions(voiceMsgs, convById, weekMemoryEntries, zone)
        val totalVoiceMinutes = voiceClusters.sumOf { it.durationMinutes }

        // 5. Sticky-note board snapshot for this week
        val stickyBoardSnapshot = collectStickyBoardSnapshot(
            notes = stickyNotes,
            startEpochMs = window.startEpochMs,
            endEpochMs = window.endEpochMs,
            zone = zone,
        )

        return WeekRawData(
            window = window,
            postmarkPlace = placeName.trim().ifBlank { "手账邮局" },
            totalTurns = totalTurns,
            totalVoiceMinutes = totalVoiceMinutes,
            days = days,
            medSummary = medSummary,
            polaroids = polaroids,
            topics = topicDrafts,
            memories = weekMemories,
            newMemoryCount = weekMemoryEntries.size,
            voiceSessions = voiceClusters.take(3),
            stickyNotes = stickyBoardSnapshot.notes,
            stickyBoardSnapshot = stickyBoardSnapshot,
        )
    }

    private fun extractVoiceCallMessages(messages: List<ZineMessageRow>): List<ZineMessageRow> {
        if (messages.isEmpty()) return emptyList()
        val voiceIndices = mutableSetOf<Int>()
        for (i in messages.indices) {
            val m = messages[i]
            if (m.model == DoubaoRealtimeProtocol.MODEL_LABEL) {
                voiceIndices += i
                if (i > 0 && messages[i - 1].conversationId == m.conversationId &&
                    messages[i - 1].role.equals("user", ignoreCase = true) &&
                    abs(m.createdAt - messages[i - 1].createdAt) <= 3 * 60_000L
                ) {
                    voiceIndices += (i - 1)
                }
            }
        }
        return voiceIndices.sorted().map { messages[it] }
    }

    private fun clusterVoiceSessions(
        voiceMsgs: List<ZineMessageRow>,
        convById: Map<String, LinkedConversationRow>,
        weekMemories: List<MemoryEntry>,
        zone: ZoneId,
    ): List<VoiceSessionDraft> {
        if (voiceMsgs.isEmpty()) return emptyList()
        val clusters = mutableListOf<MutableList<ZineMessageRow>>()
        for (msg in voiceMsgs) {
            val last = clusters.lastOrNull()
            if (last == null ||
                last.last().conversationId != msg.conversationId ||
                msg.createdAt - last.last().createdAt > 15 * 60_000L
            ) {
                clusters += mutableListOf(msg)
            } else {
                last += msg
            }
        }
        return clusters.sortedBy { it.first().createdAt }.mapIndexed { idx, group ->
            val firstTime = Instant.ofEpochMilli(group.first().createdAt).atZone(zone)
            val spanMs = (group.last().createdAt - group.first().createdAt).coerceAtLeast(0L)
            val estimatedMin = max(1, ((spanMs / 60_000L).toInt()).coerceAtLeast(group.size / 2))
            val wd = WEEKDAYS_ZH[(firstTime.dayOfWeek.value - 1).coerceIn(0, 6)]
            val convId = group.first().conversationId
            val msgIds = group.mapTo(HashSet()) { it.id }
            val voiceStart = group.first().createdAt
            val voiceEnd = group.last().createdAt
            val matchedMemory = weekMemories.any { entry ->
                val voiceOrigin = entry.origin.equals(MemoryOrigin.VOICE, ignoreCase = true)
                when {
                    entry.sourceConversationId.isNotBlank() && entry.sourceConversationId != convId -> false
                    entry.origin.isNotBlank() && !voiceOrigin -> false
                    entry.sourceMessageId.isNotBlank() -> entry.sourceMessageId in msgIds
                    else -> voiceOrigin && entry.sourceConversationId == convId &&
                        effectiveCreatedAt(entry) in voiceStart..(voiceEnd + 15 * 60_000L)
                }
            }
            val convTitle = convById[convId]?.title?.let { sanitizeText(it, allowStickerFallback = true) }.orEmpty()
            val formattedLines = group.take(8).mapNotNull { row ->
                val prefix = if (row.role.equals("user", ignoreCase = true)) "我：" else "TA："
                val body = sanitizeText(row.content, allowStickerFallback = true).take(90)
                if (body.isBlank()) null else prefix + body
            }
            val cleanedUserQuotes = group
                .filter { it.role.equals("user", ignoreCase = true) }
                .map { sanitizeText(it.content, allowStickerFallback = false) }
            val quote = cleanedUserQuotes.lastOrNull { it.length >= 6 }?.take(96)
                ?: cleanedUserQuotes.lastOrNull { it.isNotEmpty() }?.take(96)
                ?: sanitizeText(group.last().content, allowStickerFallback = true).take(96)
            VoiceSessionDraft(
                id = "vc-${idx + 1}",
                conversationTitle = convTitle.ifBlank { "${wd}语音通话" },
                whenLabel = "$wd ${firstTime.toLocalTime().format(TIME_HM)}",
                durationMinutes = estimatedMin,
                lines = formattedLines,
                userQuote = quote,
                conversationId = convId,
                messageIds = msgIds,
                memorySaved = matchedMemory,
            )
        }.sortedByDescending { it.durationMinutes }
    }

}
