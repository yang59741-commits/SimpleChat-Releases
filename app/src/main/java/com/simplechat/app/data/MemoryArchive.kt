package com.simplechat.app.data

import com.simplechat.app.memory.CompressedCluster
import com.simplechat.app.memory.MemoryEntry
import com.simplechat.app.memory.MemoryRules
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.memory.MemoryTiering
import com.simplechat.app.memory.MemoryWarehouseCompression
import com.simplechat.app.memory.MemoryWarehouseState
import com.simplechat.app.memory.MemoryWarehouseStore
import com.simplechat.app.memory.MemoryWriteMode
import com.simplechat.app.memory.WarehouseEntry
import com.simplechat.app.memory.WarehouseReason
import com.simplechat.app.memory.asAdventureMemory
import com.simplechat.app.memory.isAdventureMemory
import com.simplechat.app.memory.keepAdventureBriefs
import com.simplechat.app.memory.legacyEntries
import com.simplechat.app.notes.StickyNote
import com.simplechat.app.notes.StickyNoteMergeResult
import com.simplechat.app.notes.StickyNoteRules
import com.simplechat.app.notes.StickyNoteState

internal object MemoryArchive {
    data class MemoryMerge(
        val state: MemoryState,
        val added: Int,
        val overLimit: Int,
        val overflowToWarehouse: List<WarehouseEntry> = emptyList(),
    )

    data class WarehouseMerge(
        val state: MemoryWarehouseState,
        val addedEntries: Int,
        val addedClusters: Int,
        val addedPending: Int,
    ) {
        val totalAdded: Int get() = addedEntries + addedPending + addedClusters
    }

    private val whitespaceRegex = Regex("[\\s\\p{Z}]+")

    private fun remapEntrySource(
        entry: MemoryEntry,
        conversationIdMap: Map<String, String>,
        messageIdMap: Map<String, String>,
    ): MemoryEntry {
        val mappedConv = entry.sourceConversationId
            .takeIf { it.isNotBlank() }
            ?.let { conversationIdMap[it] ?: it }
            .orEmpty()
        val mappedMsg = entry.sourceMessageId
            .takeIf { it.isNotBlank() }
            ?.let { messageIdMap[it] ?: it }
            .orEmpty()
        return if (mappedConv == entry.sourceConversationId && mappedMsg == entry.sourceMessageId) {
            entry
        } else {
            entry.copy(sourceConversationId = mappedConv, sourceMessageId = mappedMsg)
        }
    }

    /**
     * `ImportMode.RENAME` 为冲突会话和消息分配了新 id；同步重映射导入记忆（活跃层、仓库简记及待提炼项）的来源引用，
     * 避免恢复后的记忆继续指向本机旧会话或悬空消息 id。
     */
    fun remapMemorySources(
        memory: BackupMemory,
        conversationIdMap: Map<String, String>,
        messageIdMap: Map<String, String>,
    ): BackupMemory {
        if (conversationIdMap.isEmpty() && messageIdMap.isEmpty()) return memory
        return memory.copy(
            pausedConversationIds = memory.pausedConversationIds.mapTo(mutableSetOf()) { conversationIdMap[it] ?: it },
            entries = memory.entries.map { remapEntrySource(it, conversationIdMap, messageIdMap) },
            warehouseEntries = memory.warehouseEntries.map { item ->
                val remapped = remapEntrySource(item.entry, conversationIdMap, messageIdMap)
                if (remapped === item.entry) item else item.copy(entry = remapped)
            },
            compressedClusters = memory.compressedClusters.map { cluster ->
                cluster.copy(rawSnapshots = cluster.rawSnapshots.map { remapEntrySource(it, conversationIdMap, messageIdMap) })
            },
            pendingWarehouseEntries = memory.pendingWarehouseEntries.map { item ->
                item.copy(entry = remapEntrySource(item.entry, conversationIdMap, messageIdMap))
            },
        )
    }

    /** `ImportMode.RENAME` 同步重映射导入便签的来源会话/消息引用。 */
    fun remapStickyNoteSources(
        stickyNotes: BackupStickyNotes,
        conversationIdMap: Map<String, String>,
        messageIdMap: Map<String, String>,
    ): BackupStickyNotes {
        if (conversationIdMap.isEmpty() && messageIdMap.isEmpty()) return stickyNotes
        return stickyNotes.copy(
            notes = StickyNoteRules.remapNoteSources(stickyNotes.notes, conversationIdMap, messageIdMap),
        )
    }

    private fun sanitizeMemoryEntry(entry: MemoryEntry, warehouse: Boolean = false): Pair<MemoryEntry, String>? {
        if (entry.id.isBlank() || entry.content.isBlank()) return null
        val topic = MemoryRules.cleanTopic(entry.topic)
        val category = entry.category.takeIf { it in MemoryRules.CATEGORIES || (warehouse && it == "daily") }.orEmpty()
        val cleaned = entry.copy(
            topic = topic,
            category = category,
            createdAt = entry.createdAt.coerceAtLeast(0L),
            origin = entry.origin.trim(),
        )
        val restored = if (cleaned.isAdventureMemory) cleaned.asAdventureMemory(archived = warehouse) else cleaned
        val content = runCatching { MemoryRules.clean(restored.content) }.getOrNull() ?: return null
        return restored.copy(content = content) to MemoryRules.entryKey(restored)
    }

    /**
     * 优先为受保护的记忆留出活跃位。容量不足时只将允许自动归档的条目移入公共仓库，
     * 无法放入的受保护条目计入恢复报告，不挤掉已有本机记录。
     *
     * 去重按 id 与内容（[MemoryRules.key]，与手动新增同一把尺子）；内容不合规的跳过。
     * 开关与写入/提醒偏好只在本机一条记忆都没有时跟随备份 —— 否则说明本机已经在用，以本机为准。
     */
    fun mergeMemory(
        local: MemoryState,
        incoming: BackupMemory,
        nowMs: Long = System.currentTimeMillis(),
        localWarehouse: MemoryWarehouseState = MemoryWarehouseState(),
    ): MemoryMerge {
        val existing = local.entries + local.archivedGoals + localWarehouse.entries.map { it.entry } +
            localWarehouse.pending.map { it.entry }
        val ids = existing.mapTo(HashSet()) { it.id }
        val keys = existing.mapTo(HashSet(), MemoryRules::entryKey)
        localWarehouse.clusters.forEach {
            ids += it.id
            keys += MemoryRules.textKey(it.summary)
        }
        val candidates = mutableListOf<MemoryEntry>()
        val mergedTurnCounter = maxOf(local.globalTurnCounter, incoming.globalTurnCounter.coerceAtLeast(0L))
        for (entry in incoming.entries) {
            val (sanitized, key) = sanitizeMemoryEntry(entry) ?: continue
            if (sanitized.id in ids || key in keys) continue
            ids += sanitized.id
            keys += key
            candidates += sanitized
        }
        // 两种记忆分别预留受保护条目的位置，恢复时保持原备份的条目顺序。
        val overflowIds = mutableSetOf<String>()
        for ((adventure, pool) in candidates.groupBy { it.isAdventureMemory }) {
            val used = local.entries.count { it.isAdventureMemory == adventure }
            val free = (MemoryRules.capacity(adventure) - used).coerceAtLeast(0)
            if (pool.size > free) {
                pool.sortedByDescending(MemoryTiering::isHardProtected).drop(free).mapTo(overflowIds) { it.id }
            }
        }
        val (overflow, added) = candidates.partition { it.id in overflowIds }
        val overflowToWarehouse = overflow.filterNot(MemoryTiering::isHardProtected).map { entry ->
            WarehouseEntry(
                entry = entry,
                archivedAt = nowMs,
                archivedAtTurn = mergedTurnCounter,
                reason = WarehouseReason.CAPACITY_EVICTED,
            )
        }
        val restoreSettings = existing.isEmpty() && localWarehouse.clusters.isEmpty()
        val validWriteMode = incoming.writeMode.takeIf {
            it == MemoryWriteMode.HYBRID || it == MemoryWriteMode.AUTO || it == MemoryWriteMode.READ_ONLY
        } ?: MemoryWriteMode.HYBRID
        return MemoryMerge(
            state = local.copy(
                enabled = if (restoreSettings) incoming.enabled else local.enabled,
                writeMode = if (restoreSettings) validWriteMode else local.writeMode,
                remindersEnabled = if (restoreSettings) incoming.remindersEnabled else local.remindersEnabled,
                backgroundReminderCloud = if (restoreSettings) incoming.backgroundReminderCloud else local.backgroundReminderCloud,
                pausedConversationIds = local.pausedConversationIds + incoming.pausedConversationIds,
                entries = local.entries + added,
                globalTurnCounter = mergedTurnCounter,
            ),
            added = added.size,
            overLimit = overflow.size - overflowToWarehouse.size,
            overflowToWarehouse = overflowToWarehouse,
        )
    }

    private fun cleanWarehouseKeywords(keywords: List<String>): List<String> =
        keywords.asSequence()
            .map { it.trim().replace(whitespaceRegex, " ") }
            .filter {
                it.isNotEmpty() && it.length <= MemoryWarehouseCompression.MAX_KEYWORD_LENGTH &&
                    !MemoryRules.containsCredential(it)
            }
            .distinct()
            .take(MemoryWarehouseCompression.MAX_KEYWORDS)
            .toList()

    /** 保留本机记录。旧版未压缩原文和活跃区溢出项由入仓流程统一提炼。 */
    fun mergeWarehouse(
        local: MemoryWarehouseState,
        mergedActive: List<MemoryEntry>,
        incoming: BackupMemory,
        overflowEntries: List<WarehouseEntry> = emptyList(),
        nowMs: Long = System.currentTimeMillis(),
    ): WarehouseMerge {
        val activeIds = mergedActive.mapTo(HashSet(mergedActive.size)) { it.id }
        val base = MemoryWarehouseStore.deduplicateAgainstActive(local, activeIds).keepAdventureBriefs()
        val occupiedIds = HashSet<String>(activeIds)
        val occupiedKeys = mergedActive.mapTo(HashSet(mergedActive.size), MemoryRules::entryKey)
        for (item in base.entries + base.pending) {
            occupiedIds += item.entry.id
            occupiedKeys += MemoryRules.entryKey(item.entry)
        }
        base.clusters.forEach {
            occupiedIds += it.id
            occupiedKeys += MemoryRules.textKey(it.summary)
        }

        val addedEntries = mutableListOf<WarehouseEntry>()
        val addedPending = mutableListOf<WarehouseEntry>()
        fun add(raw: WarehouseEntry, refined: Boolean) {
            val (entry, key) = sanitizeMemoryEntry(raw.entry, warehouse = true) ?: return
            if (entry.id in occupiedIds || key in occupiedKeys) return
            occupiedIds += entry.id
            occupiedKeys += key
            val target = if (refined) addedEntries else addedPending
            target += raw.copy(
                entry = if (refined) entry.copy(evidence = "") else entry,
                // 无效时间不能借导入重新开启七天恢复期。
                archivedAt = raw.archivedAt.takeIf { it in 1L..nowMs } ?: 0L,
                archivedAtTurn = raw.archivedAtTurn.coerceAtLeast(0L),
                reason = raw.reason.ifBlank { WarehouseReason.STALE_UNREFERENCED },
                keywords = cleanWarehouseKeywords(raw.keywords),
            )
        }
        incoming.warehouseEntries.forEach { add(it, refined = incoming.warehouseVersion >= 2) }
        incoming.pendingWarehouseEntries.forEach { add(it, refined = false) }
        overflowEntries.forEach { add(it, refined = false) }

        val addedClusters = mutableListOf<CompressedCluster>()
        for (cluster in incoming.compressedClusters) {
            // 已合并过的旧压缩组不能再次拆开，否则会把先前跳过的过时快照重新导入。
            if (cluster.id.isBlank() || cluster.id in occupiedIds) continue
            cluster.legacyEntries().forEach { add(it, refined = true) }
            val summary = cluster.summary.trim().replace(whitespaceRegex, " ")
            val topic = MemoryRules.cleanTopic(cluster.topic)
            if (summary.isBlank() || summary.length > MemoryWarehouseCompression.MAX_SUMMARY_LENGTH ||
                MemoryRules.containsCredential(summary) || MemoryRules.containsCredential(topic)
            ) continue
            if (!occupiedKeys.add(MemoryRules.textKey(summary))) continue
            occupiedIds += cluster.id
            addedClusters += cluster.copy(
                rawSnapshots = emptyList(),
                snapshotReasons = emptyMap(),
                topic = topic,
                category = cluster.category.takeIf { it in MemoryRules.CATEGORIES || it == "daily" }.orEmpty(),
                summary = summary,
                keywords = cleanWarehouseKeywords(cluster.keywords),
                compressedAt = cluster.compressedAt.takeIf { it > 0L } ?: nowMs,
                compressedAtTurn = cluster.compressedAtTurn.coerceAtLeast(0L),
                recallCount = cluster.recallCount.coerceAtLeast(0),
            )
        }
        val restored = base.copy(
            entries = base.entries + addedEntries,
            pending = base.pending + addedPending,
            clusters = base.clusters + addedClusters,
            compressionPending = base.compressionPending ||
                (incoming.compressionPending && addedEntries.any { !it.entry.isAdventureMemory }),
        ).keepAdventureBriefs()
        return WarehouseMerge(
            state = restored,
            addedEntries = restored.entries.size - base.entries.size,
            addedClusters = addedClusters.size,
            addedPending = restored.pending.size - base.pending.size,
        )
    }

    /** 只补不删合并导入的便签（跳过不合规/含凭据/已过期的回收站便签，按 id 与活便签正文去重）。 */
    fun mergeStickyNotes(
        local: List<StickyNote>,
        incoming: BackupStickyNotes,
        nowMs: Long = System.currentTimeMillis(),
    ): StickyNoteMergeResult = StickyNoteRules.mergeNotes(local, incoming.notes, nowMs)

    fun restoreStickyNotes(
        local: StickyNoteState,
        incoming: BackupStickyNotes,
        nowMs: Long,
    ): Pair<StickyNoteState, StickyNoteMergeResult> {
        val merged = mergeStickyNotes(local.notes, incoming, nowMs)
        return local.copy(
            notes = merged.notes,
            remindersEnabled = incoming.remindersEnabled ?: local.remindersEnabled,
        ) to merged
    }
}
