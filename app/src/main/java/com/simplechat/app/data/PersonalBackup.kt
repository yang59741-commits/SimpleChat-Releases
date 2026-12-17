package com.simplechat.app.data

import android.content.Context
import com.simplechat.app.R
import com.simplechat.app.data.archive.ChatArchive
import com.simplechat.app.medication.MedicationGate
import com.simplechat.app.medication.MedicationRecord
import com.simplechat.app.medication.MedicationRecords
import com.simplechat.app.medication.MedicationReminder
import com.simplechat.app.medication.MedicationRetention
import com.simplechat.app.medication.MedicationState
import com.simplechat.app.medication.MedicationStore
import com.simplechat.app.medication.RewardImage
import com.simplechat.app.medication.RewardPrefetch
import com.simplechat.app.medication.RewardSettings
import com.simplechat.app.medication.RewardState
import com.simplechat.app.medication.RewardStore
import com.simplechat.app.medication.RewardStyle
import com.simplechat.app.medication.WeatherNow
import com.simplechat.app.medication.WeatherPlace
import com.simplechat.app.memory.CompressedCluster
import com.simplechat.app.memory.MemoryEntry
import com.simplechat.app.memory.MemoryRules
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.memory.MemoryStore
import com.simplechat.app.memory.MemoryTiering
import com.simplechat.app.memory.MemoryWarehouseCompression
import com.simplechat.app.memory.MemoryWarehouseState
import com.simplechat.app.memory.MemoryWarehouseStore
import com.simplechat.app.memory.MemoryWriteMode
import com.simplechat.app.memory.WarehouseEntry
import com.simplechat.app.memory.WarehouseReason
import com.simplechat.app.memory.withRemainingSnapshots
import com.simplechat.app.media.BackupVisualVault
import com.simplechat.app.media.ImageGeneration
import com.simplechat.app.media.ImageHistoryStore
import com.simplechat.app.media.VisualVaultStore
import com.simplechat.app.notes.StickyNote
import com.simplechat.app.notes.StickyNoteMergeResult
import com.simplechat.app.notes.StickyNoteRules
import com.simplechat.app.notes.StickyNoteState
import com.simplechat.app.notes.StickyNoteStore
import com.simplechat.app.ui.chat.BackupCustomStickers
import com.simplechat.app.ui.chat.CustomStickerStore
import com.simplechat.app.zine.ClippedZinePolaroid
import com.simplechat.app.zine.ZineIssue
import com.simplechat.app.zine.ZineExcerpt
import com.simplechat.app.zine.ZineScheduler
import com.simplechat.app.zine.ZineSettings
import com.simplechat.app.zine.ZineState
import com.simplechat.app.zine.ZineStore
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/*
 * JSON 另存长期记忆、公共仓库和便签。ZIP 还携带打卡、周刊、画室与个人设置，
 * 图片以独立条目保存在 personal/ 下。个人记录按各模块规则去重，独立于会话导入模式。
 */

@Serializable
data class BackupMemory(
    val enabled: Boolean = true,
    val entries: List<MemoryEntry> = emptyList(),
    val writeMode: String = MemoryWriteMode.HYBRID,
    val remindersEnabled: Boolean = true,
    val backgroundReminderCloud: Boolean = false,
    val pausedConversationIds: Set<String> = emptySet(),
    val globalTurnCounter: Long = 0L,
    val warehouseEntries: List<WarehouseEntry> = emptyList(),
    val compressedClusters: List<CompressedCluster> = emptyList(),
)

@Serializable
data class BackupStickyNotes(
    val notes: List<StickyNote> = emptyList(),
)

@Serializable
data class BackupMedication(
    val enabled: Boolean = false,
    /** 一天中的第几分钟；-1 = 默认。 */
    val reminderMinutes: Int = -1,
    val gate: String = MedicationGate.STRICT.name,
    val graceHours: Int = -1,
    val projectName: String = "",
    val checkIns: List<BackupCheckIn> = emptyList(),
    val reward: BackupReward = BackupReward(),
)

/** @property photo 照片文件名；字节在归档的 [PersonalArchive.PHOTO_DIR] 下。 */
@Serializable
data class BackupCheckIn(val day: String, val at: Long, val photo: String)

/**
 * 参考图都只存文件名；字节在归档的 [PersonalArchive.REWARD_DIR] 下。
 *
 * [characterRef] / [styleRef] / [styleNote] 是只有一张角色图、一套画风时的旧字段：
 * 新导出不再写，读旧备份时由 [PersonalArchive.planMedication] 折算成 [characterRefs] / [styles]。
 */
@Serializable
data class BackupReward(
    val enabled: Boolean = false,
    val characterRefs: List<String> = emptyList(),
    val characterNote: String = "",
    val styles: List<BackupStyle> = emptyList(),
    val watermark: Boolean = true,
    val place: BackupPlace? = null,
    val images: List<BackupRewardImage> = emptyList(),
    val downloadedDays: List<String> = emptyList(),
    val characterRef: String? = null,
    val styleRef: String? = null,
    val styleNote: String = "",
) {
    /** 新旧字段合起来的角色图。 */
    val allCharacterRefs: List<String>
        get() = (characterRefs + listOfNotNull(characterRef)).distinct()

    /** 新旧字段合起来的画风；旧字段折成一套 id 为 `legacy` 的。 */
    val allStyles: List<BackupStyle>
        get() = styles + listOfNotNull(
            BackupStyle("legacy", styleRef, styleNote).takeIf {
                (styleRef != null || styleNote.isNotBlank()) && styles.none { s -> s.id == "legacy" }
            },
        )
}

@Serializable
data class BackupStyle(val id: String, val ref: String? = null, val note: String = "")

@Serializable
data class BackupPlace(
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val label: String = name,
)

@Serializable
data class BackupRewardImage(
    val day: String,
    val file: String,
    val scene: String,
    /** [WeatherNow.encode] 的形式，如 `RAIN:12`。 */
    val weather: String? = null,
)

@Serializable
data class BackupZine(
    val settings: ZineSettings = ZineSettings(),
    val issues: List<ZineIssue> = emptyList(),
    val clippedPolaroids: List<ClippedZinePolaroid> = emptyList(),
    val pendingCovers: Map<String, String> = emptyMap(),
    val pendingExcerpts: List<ZineExcerpt> = emptyList(),
)

@Serializable
data class BackupImageHistory(
    val records: List<ImageGeneration> = emptyList(),
)

/**
 * 纯函数部分：快照 ↔ 备份模型、合并计划。不碰 Android，有单测。
 */
internal object PersonalArchive {

    const val PHOTO_DIR = "personal/medication/"
    const val REWARD_DIR = "personal/reward/"
    const val ZINE_DIR = "personal/zine/"
    const val IMAGE_HISTORY_DIR = "personal/image-history/"
    const val VISUAL_VAULT_DIR = "personal/visual-vault/"
    const val CUSTOM_STICKERS_DIR = "personal/custom-stickers/"

    /**
     * 备份里的文件名会被拼进 `filesDir` 下的路径 —— 一个 `../` 就能写到别处去。
     * 本应用自己起的名字只有日期、时间戳、字母和 `.jpg`，白名单之外一律不认。
     */
    private val SafeName = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,119}")

    fun isSafeName(name: String?): Boolean = name != null && SafeName.matches(name) && ".." !in name

    // ── 导出 ──────────────────────────────────────────────

    fun memoryOf(
        state: MemoryState,
        warehouse: MemoryWarehouseState = MemoryWarehouseState(),
    ): BackupMemory = BackupMemory(
        enabled = state.enabled,
        entries = state.entries,
        writeMode = state.writeMode,
        remindersEnabled = state.remindersEnabled,
        backgroundReminderCloud = state.backgroundReminderCloud,
        pausedConversationIds = state.pausedConversationIds,
        globalTurnCounter = state.globalTurnCounter,
        warehouseEntries = warehouse.entries,
        compressedClusters = warehouse.clusters,
    )

    fun stickyNotesOf(
        state: StickyNoteState,
        nowMs: Long = System.currentTimeMillis(),
    ): BackupStickyNotes? {
        val pruned = StickyNoteRules.pruneRecycleBin(state.notes, nowMs)
        return if (pruned.isEmpty()) null else BackupStickyNotes(notes = pruned)
    }

    fun medicationOf(state: MedicationState, reward: RewardState): BackupMedication = BackupMedication(
        enabled = state.enabled,
        reminderMinutes = state.reminderTime.hour * 60 + state.reminderTime.minute,
        gate = state.gate.name,
        graceHours = state.graceHours,
        projectName = state.projectName,
        checkIns = state.records.entries.sortedBy { it.key }
            .map { (day, record) -> BackupCheckIn(day.toString(), record.at, record.photo) },
        reward = BackupReward(
            enabled = reward.settings.enabled,
            characterRefs = reward.settings.characterRefs,
            characterNote = reward.settings.characterNote,
            styles = reward.settings.styles.map { BackupStyle(it.id, it.ref, it.note) },
            watermark = reward.settings.watermark,
            place = reward.settings.place?.let { BackupPlace(it.name, it.latitude, it.longitude, it.label) },
            images = reward.images.entries.sortedBy { it.key }.map { (day, image) ->
                BackupRewardImage(day.toString(), image.file, image.scene, image.weather?.encode())
            },
            downloadedDays = reward.downloadedDays
                .filter { it in reward.images }
                .sorted()
                .map(LocalDate::toString),
        ),
    )

    /** 归档里要带上的照片：`条目名 → 本机文件名`（只列安全的名字；跳过 30 天归档默认打卡占位）。 */
    fun photoEntries(medication: BackupMedication): List<Pair<String, String>> {
        val photos = medication.checkIns
            .map { it.photo }
            .filterNot(MedicationRetention::isDefaultPillPlaceholder)
            .filter(::isSafeName)
            .distinct()
            .map { PHOTO_DIR + it to it }
        val rewards = (
            medication.reward.allCharacterRefs + medication.reward.allStyles.mapNotNull { it.ref } +
                medication.reward.images.map { it.file }
            ).filter(::isSafeName).distinct()
            .map { REWARD_DIR + it to it }
        return photos + rewards
    }

    fun zineEntries(zine: BackupZine): List<Pair<String, String>> {
        val names = buildList {
            zine.settings.customPawFile?.takeIf(ZineStore::isPawName)?.let(::add)
            zine.settings.customSeasonStamps.values.filter(ZineStore::isSeasonStampName).forEach(::add)
            zine.issues.mapNotNull { it.coverFile }
                .filter { ZineStore.isCoverName(it) || ZineStore.isClipName(it) }
                .forEach(::add)
            zine.issues.mapNotNull { it.magazineCoverFile }.filter(ZineStore::isCoverName).forEach(::add)
            zine.issues.flatMap { it.polaroids }.mapNotNull { it.imageFile }.filter(ZineStore::isClipName).forEach(::add)
            zine.issues.flatMap { it.days }.flatMap { listOfNotNull(it.rewardFile, it.photoFile) }
                .filter(ZineStore::isClipName).forEach(::add)
            zine.clippedPolaroids.map { it.imageFile }.filter(ZineStore::isClipName).forEach(::add)
            zine.pendingCovers.filterKeys(ZineStore::isWeekId).values.filter(ZineStore::isCoverName).forEach(::add)
        }.distinct()
        return names.map { ZINE_DIR + it to it }
    }

    internal data class ZinePlan(
        val issues: List<ZineIssue> = emptyList(),
        val settings: ZineSettings? = null,
        val clips: List<ClippedZinePolaroid> = emptyList(),
        val pendingCovers: Map<String, String> = emptyMap(),
        val excerpts: List<ZineExcerpt> = emptyList(),
        val files: List<Pair<String, String>> = emptyList(),
    )

    /** 导入副本时对话和消息都会换 ID。跳过或失败的对话不能借同名本机数据定位。 */
    internal fun remapExcerptSources(
        incoming: BackupZine,
        conversationIds: Map<String, String>,
        messageIds: Map<String, String>,
        importedIds: Set<String>,
    ): BackupZine {
        fun remap(entry: ZineExcerpt): ZineExcerpt {
            val source = entry.source ?: return entry
            if (!source.canLocate) return entry
            val newConversation = conversationIds[source.conversationId]
            val conversation = newConversation ?: source.conversationId
            val message = if (newConversation == null) source.messageId else messageIds[source.messageId]
            if (conversation !in importedIds || message == null) return entry.copy(source = source.copy(canLocate = false))
            return entry.copy(source = source.copy(conversationId = conversation, messageId = message))
        }
        return incoming.copy(
            pendingExcerpts = incoming.pendingExcerpts.map(::remap),
            issues = incoming.issues.map { issue -> issue.copy(excerpts = issue.excerpts.map(::remap)) },
        )
    }

    internal fun planZine(local: ZineState, incoming: BackupZine): ZinePlan {
        val localById = local.issues.associateBy { it.id }
        val localIds = localById.keys
        // 同期保留本地内容，只让导入器补回双方仍引用的同名文件。
        val sharedFiles = incoming.issues.flatMap { issue ->
            val existing = localById[issue.id] ?: return@flatMap emptyList()
            zineEntries(BackupZine(issues = listOf(existing)))
                .intersect(zineEntries(BackupZine(issues = listOf(issue))))
        }
        val addedIssues = incoming.issues.distinctBy { it.id }.filter { it.id !in localIds }
        val localClipIds = local.clippedPolaroids.mapTo(HashSet()) { it.id }
        val addedClips = incoming.clippedPolaroids.filter {
            ZineStore.isWeekId(it.weekId) && ZineStore.isClipName(it.imageFile) && localClipIds.add(it.id)
        }
        val addedPendingCovers = incoming.pendingCovers.filter { (id, name) ->
            ZineStore.isWeekId(id) && id !in localIds && id !in local.pendingCovers && ZineStore.isCoverName(name)
        }
        val restoreSettings = local.issues.isEmpty() && local.settings == ZineSettings() && incoming.settings != ZineSettings()
        val settings = if (restoreSettings) incoming.settings else null
        val excerpts = incoming.pendingExcerpts + incoming.issues.filter { it.id in localIds }.flatMap { it.excerpts }
        val files = zineEntries(
            BackupZine(
                settings = settings ?: ZineSettings(),
                issues = addedIssues,
                clippedPolaroids = addedClips,
                pendingCovers = addedPendingCovers,
            ),
        )
        return ZinePlan(
            issues = addedIssues,
            settings = settings,
            clips = addedClips,
            pendingCovers = addedPendingCovers,
            excerpts = excerpts,
            files = (files + sharedFiles).distinct(),
        )
    }

    /** 生图历史条目名 → `filesDir/attachments/image-history/` 下的安全文件名。 */
    fun imageHistoryEntries(history: BackupImageHistory): List<Pair<String, String>> {
        val names = buildList {
            history.records.forEach { raw ->
                val record = raw.normalized()
                (listOfNotNull(record.image, record.anchorImage) + record.referenceImages)
                    .mapNotNull { it.path?.takeIf { path -> path.startsWith("image-history/") }?.substringAfter("/") }
                    .filter(::isSafeName)
                    .forEach(::add)
            }
        }.distinct()
        return names.map { IMAGE_HISTORY_DIR + it to it }
    }

    /** 视觉记忆库条目名 → `filesDir/visual-vault/` 下的安全文件名。 */
    fun visualVaultEntries(vault: BackupVisualVault): List<Pair<String, String>> {
        val names = vault.cards
            .filterNot { it.fromReward }
            .flatMap { it.imageFiles }
            .filter(VisualVaultStore::isCustomImageName)
            .distinct()
        return names.map { VISUAL_VAULT_DIR + it to it }
    }

    fun customStickerEntries(stickers: BackupCustomStickers): List<Pair<String, String>> =
        stickers.stickers.map { it.file }.filter(CustomStickerStore::isImageName).distinct()
            .map { CUSTOM_STICKERS_DIR + it to it }

    // ── 恢复 ──────────────────────────────────────────────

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
        val addedSnapshotCount: Int,
        val overLimit: Int,
    ) {
        val totalAdded: Int get() = addedEntries + addedSnapshotCount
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
     * `ImportMode.RENAME` 为冲突会话和消息分配了新 id；同步重映射导入记忆（活跃层、公共记忆仓库、压缩簇快照）的来源引用，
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

    private fun sanitizeMemoryEntry(entry: MemoryEntry): Pair<MemoryEntry, String>? {
        if (entry.id.isBlank()) return null
        val content = runCatching { MemoryRules.clean(entry.content) }.getOrNull() ?: return null
        val key = MemoryRules.key(content)
        val topic = MemoryRules.cleanTopic(entry.topic)
        val category = entry.category.takeIf { it in MemoryRules.CATEGORIES }.orEmpty()
        return entry.copy(
            content = content,
            topic = topic,
            category = category,
            createdAt = entry.createdAt.coerceAtLeast(0L),
            origin = entry.origin.trim(),
        ) to key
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
            localWarehouse.clusters.flatMap { it.rawSnapshots }
        val ids = existing.mapTo(HashSet()) { it.id }
        val keys = existing.mapTo(HashSet()) { MemoryRules.key(it.content) }
        val candidates = mutableListOf<MemoryEntry>()
        val mergedTurnCounter = maxOf(local.globalTurnCounter, incoming.globalTurnCounter.coerceAtLeast(0L))
        for (entry in incoming.entries) {
            val (sanitized, key) = sanitizeMemoryEntry(entry) ?: continue
            if (sanitized.id in ids || key in keys) continue
            ids += sanitized.id
            keys += key
            candidates += sanitized
        }
        val free = (MemoryRules.MAX_ENTRIES - local.entries.size).coerceAtLeast(0)
        if (candidates.size > free) candidates.sortByDescending(MemoryTiering::isHardProtected)
        val added = candidates.take(free)
        val overflow = candidates.drop(free)
        val overflowToWarehouse = overflow.filterNot(MemoryTiering::isHardProtected).map { entry ->
            WarehouseEntry(
                entry = entry,
                archivedAt = nowMs,
                archivedAtTurn = mergedTurnCounter,
                reason = WarehouseReason.CAPACITY_EVICTED,
            )
        }
        val restoreSettings = existing.isEmpty()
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

    /**
     * 合并公共记忆仓库与可逆遗忘压缩簇（含活跃层溢出的条目）：
     * - 未压缩仓库条目按 id 与内容键对（活跃层 + 本机仓库 + 全部原始快照）去重，上限 [MemoryTiering.MAX_WAREHOUSE_ENTRIES]（400）；
     * - 压缩簇按 cluster.id 去重，过滤已存在于活跃层或仓库的快照；仅剩 1 条快照时自动拆回未压缩条目，0 条丢弃；上限 [MemoryTiering.MAX_COMPRESSED_CLUSTERS]（200）。
     */
    fun mergeWarehouse(
        local: MemoryWarehouseState,
        mergedActive: List<MemoryEntry>,
        incoming: BackupMemory,
        overflowEntries: List<WarehouseEntry> = emptyList(),
        nowMs: Long = System.currentTimeMillis(),
    ): WarehouseMerge {
        val activeIds = mergedActive.mapTo(HashSet(mergedActive.size)) { it.id }
        val base = MemoryWarehouseStore.deduplicateAgainstActive(local, activeIds)
        val occupiedIds = HashSet<String>(activeIds)
        val occupiedKeys = mergedActive.mapTo(HashSet(mergedActive.size)) { MemoryRules.key(it.content) }
        base.entries.forEach { item ->
            occupiedIds += item.entry.id
            occupiedKeys += MemoryRules.key(item.entry.content)
        }
        base.clusters.forEach { cluster ->
            cluster.rawSnapshots.forEach { snap ->
                occupiedIds += snap.id
                occupiedKeys += MemoryRules.key(snap.content)
            }
        }

        val addedEntries = mutableListOf<WarehouseEntry>()
        var overLimit = 0
        for (raw in overflowEntries + incoming.warehouseEntries) {
            val (sanitized, key) = sanitizeMemoryEntry(raw.entry) ?: continue
            if (sanitized.id in occupiedIds || key in occupiedKeys) continue
            if (base.entries.size + addedEntries.size >= MemoryTiering.MAX_WAREHOUSE_ENTRIES) {
                overLimit++
                continue
            }
            addedEntries += raw.copy(
                entry = sanitized,
                archivedAt = raw.archivedAt.takeIf { it > 0L } ?: nowMs,
                archivedAtTurn = raw.archivedAtTurn.coerceAtLeast(0L),
                reason = raw.reason.ifBlank { WarehouseReason.STALE_UNREFERENCED },
            )
            occupiedIds += sanitized.id
            occupiedKeys += key
        }

        val existingClusterIds = base.clusters.mapTo(HashSet(base.clusters.size)) { it.id }
        val addedClusters = mutableListOf<CompressedCluster>()
        var addedSnapshotCount = 0

        for (cluster in incoming.compressedClusters) {
            if (cluster.id.isBlank() || cluster.id in existingClusterIds) continue
            val clusterLocalIds = HashSet<String>()
            val clusterLocalKeys = HashSet<String>()
            val keptSnapshots = mutableListOf<MemoryEntry>()
            for (snap in cluster.rawSnapshots) {
                val (sanitized, key) = sanitizeMemoryEntry(snap) ?: continue
                if (sanitized.id in occupiedIds || key in occupiedKeys) continue
                if (!clusterLocalIds.add(sanitized.id) || !clusterLocalKeys.add(key)) continue
                keptSnapshots += sanitized
                if (keptSnapshots.size >= MemoryTiering.MAX_RAW_SNAPSHOTS_PER_CLUSTER) break
            }
            if (keptSnapshots.isEmpty()) continue
            if (keptSnapshots.size == 1 && base.entries.size + addedEntries.size < MemoryTiering.MAX_WAREHOUSE_ENTRIES) {
                val survivor = keptSnapshots.single()
                val key = MemoryRules.key(survivor.content)
                addedEntries += WarehouseEntry(
                    entry = survivor,
                    archivedAt = cluster.compressedAt.takeIf { it > 0L } ?: nowMs,
                    archivedAtTurn = cluster.compressedAtTurn.coerceAtLeast(0L),
                    reason = cluster.snapshotReasons[survivor.id]?.ifBlank { null }
                        ?: WarehouseReason.STALE_UNREFERENCED,
                )
                occupiedIds += survivor.id
                occupiedKeys += key
                continue
            }
            val retained = if (keptSnapshots.size == cluster.rawSnapshots.size) cluster
                else cluster.withRemainingSnapshots(keptSnapshots)
            val cleanedSummary = retained.summary.trim().replace(whitespaceRegex, " ")
            val cleanedTopic = MemoryRules.cleanTopic(retained.topic)
            if (cleanedSummary.isBlank() ||
                cleanedSummary.length > MemoryWarehouseCompression.MAX_SUMMARY_LENGTH ||
                MemoryRules.containsCredential(cleanedSummary) ||
                MemoryRules.containsCredential(cleanedTopic)
            ) {
                continue
            }
            if (base.clusters.size + addedClusters.size >= MemoryTiering.MAX_COMPRESSED_CLUSTERS) {
                overLimit += keptSnapshots.size
                continue
            }
            val keptIds = keptSnapshots.mapTo(HashSet(keptSnapshots.size)) { it.id }
            val cleanedCategory = retained.category.takeIf { it in MemoryRules.CATEGORIES }.orEmpty()
            val cleanedKeywords = retained.keywords
                .map { it.trim().replace(whitespaceRegex, " ") }
                .filter {
                    it.isNotEmpty() &&
                        it.length <= MemoryWarehouseCompression.MAX_KEYWORD_LENGTH &&
                        !MemoryRules.containsCredential(it)
                }
                .distinct()
                .take(MemoryWarehouseCompression.MAX_KEYWORDS)
            addedClusters += retained.copy(
                topic = cleanedTopic,
                category = cleanedCategory,
                summary = cleanedSummary,
                keywords = cleanedKeywords,
                compressedAt = cluster.compressedAt.takeIf { it > 0L } ?: nowMs,
                compressedAtTurn = cluster.compressedAtTurn.coerceAtLeast(0L),
                rawSnapshots = keptSnapshots,
                snapshotReasons = cluster.snapshotReasons.filterKeys { it in keptIds },
                recallCount = cluster.recallCount.coerceAtLeast(0),
            )
            existingClusterIds += cluster.id
            keptSnapshots.forEach { snap ->
                occupiedIds += snap.id
                occupiedKeys += MemoryRules.key(snap.content)
            }
            addedSnapshotCount += keptSnapshots.size
        }

        return WarehouseMerge(
            state = base.copy(
                entries = base.entries + addedEntries,
                clusters = base.clusters + addedClusters,
            ),
            addedEntries = addedEntries.size,
            addedClusters = addedClusters.size,
            addedSnapshotCount = addedSnapshotCount,
            overLimit = overLimit,
        )
    }

    /** 只补不删合并导入的便签（跳过不合规/含凭据/已过期的回收站便签，按 id 与活便签正文去重）。 */
    fun mergeStickyNotes(
        local: List<StickyNote>,
        incoming: BackupStickyNotes,
        nowMs: Long = System.currentTimeMillis(),
    ): StickyNoteMergeResult = StickyNoteRules.mergeNotes(local, incoming.notes, nowMs)

    data class MedicationPlan(
        /** 要补进来的打卡（本机没有的那几天）。 */
        val checkIns: Map<LocalDate, MedicationRecord> = emptyMap(),
        /** 非空 = 本机还没用过，连提醒设置一起恢复（records 字段不用）。 */
        val settings: MedicationState? = null,
        val rewardImages: Map<LocalDate, RewardImage> = emptyMap(),
        /** 备份里记录过的已下载奖励图日期（仅含有效恢复或本机已有的日期）。 */
        val rewardDownloadedDays: Set<LocalDate> = emptySet(),
        /** 非空 = 本机奖励图还没设置过，恢复设置与参考图。 */
        val rewardSettings: RewardSettings? = null,
        val missingFiles: Int = 0,
        val missingReferences: Int = 0,
    ) {
        /** 要从归档拷出来的文件：`条目名 → 本机文件名`（默认打卡占位无需拷文件）。 */
        val photoFiles: List<Pair<String, String>>
            get() = checkIns.values
                .filterNot { it.isPlaceholder }
                .map { PHOTO_DIR + it.photo to it.photo }
        val rewardFiles: List<Pair<String, String>>
            get() = (
                rewardImages.values.map { it.file } +
                    rewardSettings?.characterRefs.orEmpty() + rewardSettings?.styles.orEmpty().mapNotNull { it.ref }
                ).distinct().map { REWARD_DIR + it to it }
    }

    /**
     * 算出要恢复什么。只做决定，不写任何东西。
     *
     * @param hasEntry 归档里有没有这个条目（参数是完整条目名）
     */
    fun planMedication(
        local: MedicationState,
        localReward: RewardState,
        incoming: BackupMedication,
        hasEntry: (String) -> Boolean,
    ): MedicationPlan {
        var missing = 0
        fun available(dir: String, name: String): Boolean =
            (isSafeName(name) && hasEntry(dir + name)).also { if (!it) missing++ }

        val checkIns = buildMap {
            for (item in incoming.checkIns) {
                val day = runCatching { LocalDate.parse(item.day) }.getOrNull() ?: continue
                if (day in local.records || day in this) continue
                if (!MedicationRetention.isDefaultPillPlaceholder(item.photo) && !available(PHOTO_DIR, item.photo)) {
                    continue
                }
                put(day, MedicationRecord(item.at, item.photo))
            }
        }

        val rewardImages = buildMap {
            for (item in incoming.reward.images) {
                val day = runCatching { LocalDate.parse(item.day) }.getOrNull() ?: continue
                // 场景 key 会被拼进 `=` 分隔的记录里，带 `=` 的一定不是本应用写的
                if (day in localReward.images || day in this || '=' in item.scene) continue
                if (!available(REWARD_DIR, item.file)) continue
                put(day, RewardImage(item.file, item.scene, item.weather?.let { WeatherNow.decode(it) }))
            }
        }
        val rewardDownloadedDays = incoming.reward.downloadedDays
            .mapNotNullTo(LinkedHashSet()) { runCatching { LocalDate.parse(it) }.getOrNull() }
            .filterTo(LinkedHashSet()) { it in rewardImages || it in localReward.images }

        val medicationUnused = !local.enabled && local.records.isEmpty() && local.projectName.isBlank()
        val settings = if (medicationUnused) {
            MedicationState(
                enabled = incoming.enabled,
                reminderTime = MedicationRecords.decodeTime(incoming.reminderMinutes),
                gate = MedicationGate.entries.firstOrNull { it.name == incoming.gate } ?: MedicationGate.STRICT,
                graceHours = MedicationRecords.decodeGrace(incoming.graceHours),
                projectName = incoming.projectName.trim(),
            )
        } else null

        val reward = incoming.reward
        val rewardUnused = localReward.settings == RewardSettings() && localReward.images.isEmpty()
        val missingReferences = mutableSetOf<String>()
        val rewardSettings = if (rewardUnused) {
            fun ref(name: String?): String? = name?.takeIf {
                (isSafeName(it) && hasEntry(REWARD_DIR + it)).also { available ->
                    if (!available) missingReferences += it
                }
            }
            RewardSettings(
                enabled = reward.enabled,
                characterRefs = reward.allCharacterRefs.mapNotNull(::ref).take(RewardSettings.MAX_CHARACTER_REFS),
                characterNote = reward.characterNote,
                // 图缺了的那套画风只留描述；连描述也没有就整套不要
                styles = reward.allStyles.asSequence()
                    .filter { it.id.isNotBlank() }
                    .distinctBy { it.id }
                    .map { RewardStyle(it.id, ref(it.ref), it.note) }
                    .filterNot { it.isEmpty }
                    .take(RewardSettings.MAX_STYLES)
                    .toList(),
                watermark = reward.watermark,
                place = reward.place?.let { WeatherPlace(it.name, it.latitude, it.longitude, it.label) },
            ).takeIf { it != RewardSettings() }
        } else null

        return MedicationPlan(
            checkIns = checkIns,
            settings = settings?.takeIf { it != MedicationState() },
            rewardImages = rewardImages,
            rewardDownloadedDays = rewardDownloadedDays,
            rewardSettings = rewardSettings,
            missingFiles = missing,
            missingReferences = missingReferences.size,
        )
    }
}

/**
 * 读归档条目。参数是完整条目名（如 `personal/medication/2026-11-17-…jpg`），
 * 没有这个条目时返回 null。调用方负责关闭流。
 */
fun interface ArchiveEntryReader {
    fun open(name: String): InputStream?
}

/**
 * Android 侧：从三个 Store 取快照、把恢复计划写回去。
 */
class PersonalBackup(
    private val context: Context,
    private val memory: MemoryStore,
    private val medication: MedicationStore,
    private val reward: RewardStore,
    private val zine: ZineStore? = null,
    private val imageHistory: ImageHistoryStore? = null,
    private val onImageHistoryRestored: suspend () -> Unit = {},
    private val visualVault: VisualVaultStore? = null,
    private val customStickers: CustomStickerStore? = null,
    private val assets: PersonalAssetStore? = null,
    private val stickyNotes: StickyNoteStore? = null,
    private val warehouse: MemoryWarehouseStore? = memory.warehouseStore,
) {

    /**
     * 读取长期记忆快照供全量备份导出。
     *
     * 读取或解密失败时直接抛出异常，不再静默写 `memory = null` 误导界面提示「导出完成」。
     */
    suspend fun assetsSnapshot(includeUsage: Boolean = false): BackupPersonalAssets? = assets?.snapshot(includeUsage)

    fun avatarArchiveFiles(snapshot: BackupPersonalAssets?): List<ChatArchive.ExtraFile> =
        if (snapshot?.hasAvatar == true) listOf(ChatArchive.ExtraFile(PersonalAssetStore.AVATAR_ENTRY, File(context.filesDir, "assistant/avatar.png"))) else emptyList()

    suspend fun memorySnapshot(): BackupMemory? = try {
        memory.withLockedState { state ->
            val activeIds = state.entries.mapTo(HashSet(state.entries.size)) { it.id }
            val snapshot = warehouse?.readDeduplicated(activeIds) ?: MemoryWarehouseState()
            PersonalArchive.memoryOf(state, snapshot)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: AppTextException) {
        android.util.Log.w(LogTag, "长期记忆读取失败，中止全量备份导出", e)
        throw e
    } catch (e: Exception) {
        android.util.Log.w(LogTag, "长期记忆读取失败，中止全量备份导出", e)
        throw AppTextException(R.string.err_memory_read_failed)
    }

    /** 读取便签板快照（含活跃、已完成与未过期回收站便签；不含未确认临时提案）；解密失败中止导出。 */
    suspend fun stickyNotesSnapshot(): BackupStickyNotes? {
        val store = stickyNotes ?: return null
        return try {
            PersonalArchive.stickyNotesOf(store.read())
        } catch (e: CancellationException) {
            throw e
        } catch (e: AppTextException) {
            android.util.Log.w(LogTag, "便签板读取失败，中止全量备份导出", e)
            throw e
        } catch (e: Exception) {
            android.util.Log.w(LogTag, "便签板读取失败，中止全量备份导出", e)
            throw AppTextException(R.string.err_file_read)
        }
    }

    internal suspend fun removePausedConversations(ids: Collection<String>) {
        if (ids.isEmpty()) return
        try {
            memory.removePausedConversations(ids)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w(LogTag, "清理已删除会话的记忆暂停状态失败", e)
        }
    }

    internal suspend fun clearPausedConversations() {
        try {
            memory.clearPausedConversations()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w(LogTag, "清空会话记忆暂停状态失败", e)
        }
    }

    internal suspend fun inheritConversationPause(sourceId: String, newId: String) {
        memory.restore { state ->
            val next = if (sourceId in state.pausedConversationIds) {
                state.copy(pausedConversationIds = state.pausedConversationIds + newId)
            } else state
            next to Unit
        }
    }

    /** 从没用过打卡与奖励图时返回 null，备份里就不出现这一段。 */
    fun medicationSnapshot(): BackupMedication? {
        val state = medication.read()
        val rewardState = reward.read()
        val unused = !state.enabled && state.records.isEmpty() && state.projectName.isBlank() &&
            rewardState.settings == RewardSettings() && rewardState.images.isEmpty()
        return if (unused) null else PersonalArchive.medicationOf(state, rewardState)
    }

    fun zineSnapshot(): BackupZine? {
        val state = zine?.readOrThrow() ?: return null
        if (state.issues.isEmpty() && state.settings == ZineSettings() && state.clippedPolaroids.isEmpty() && state.pendingCovers.isEmpty() && state.pendingExcerpts.isEmpty()) return null
        return BackupZine(state.settings, state.issues, state.clippedPolaroids, state.pendingCovers, state.pendingExcerpts)
    }

    /** 归档里要附带的照片文件（本机已经不存在的跳过 —— 恢复时会按"照片缺失"如实报告）。 */
    fun archiveFiles(snapshot: BackupMedication): List<ChatArchive.ExtraFile> =
        PersonalArchive.photoEntries(snapshot).mapNotNull { (entry, name) ->
            val dir = if (entry.startsWith(PersonalArchive.PHOTO_DIR)) medication.photoDir else reward.dir
            File(dir, name).takeIf { it.isFile }?.let { ChatArchive.ExtraFile(entry, it) }
        }

    fun zineArchiveFiles(snapshot: BackupZine): List<ChatArchive.ExtraFile> {
        val store = zine ?: return emptyList()
        return PersonalArchive.zineEntries(snapshot).mapNotNull { (entry, name) ->
            ZineStore.imageFile(store.dir, name)?.takeIf { it.isFile }?.let { ChatArchive.ExtraFile(entry, it) }
        }
    }

    suspend fun imageHistorySnapshot(): BackupImageHistory? {
        val store = imageHistory ?: return null
        val records = store.snapshotForBackup()
        return if (records.isEmpty()) null else BackupImageHistory(records)
    }

    fun imageHistoryArchiveFiles(snapshot: BackupImageHistory): List<ChatArchive.ExtraFile> {
        val store = imageHistory ?: return emptyList()
        return PersonalArchive.imageHistoryEntries(snapshot).mapNotNull { (entry, name) ->
            File(store.ownedImagesDir, name).takeIf { it.isFile }?.let { ChatArchive.ExtraFile(entry, it) }
        }
    }

    fun visualVaultSnapshot(): BackupVisualVault? = visualVault?.snapshotForBackup()

    fun visualVaultArchiveFiles(snapshot: BackupVisualVault): List<ChatArchive.ExtraFile> {
        val store = visualVault ?: return emptyList()
        return PersonalArchive.visualVaultEntries(snapshot).mapNotNull { (entry, name) ->
            File(store.dir, name).takeIf { it.isFile }?.let { ChatArchive.ExtraFile(entry, it) }
        }
    }

    fun customStickersSnapshot(): BackupCustomStickers? = customStickers?.snapshotForBackup()

    fun customStickersArchiveFiles(snapshot: BackupCustomStickers): List<ChatArchive.ExtraFile> {
        val store = customStickers ?: return emptyList()
        return PersonalArchive.customStickerEntries(snapshot).mapNotNull { (entry, name) ->
            File(store.dir, name).takeIf { it.isFile }?.let { ChatArchive.ExtraFile(entry, it) }
        }
    }

    /**
     * 按 [PersonalArchive] 的规则把备份里的个人数据补进本机。
     *
     * @param reader 归档条目；单文件 JSON 没有归档，传 null（本应用的 JSON 含记忆和便签）
     */
    suspend fun restore(
        file: BackupFile,
        reader: ArchiveEntryReader?,
        conversationIdMap: Map<String, String> = emptyMap(),
        messageIdMap: Map<String, String> = emptyMap(),
        importedConversationIds: Set<String> = emptySet(),
    ): PersonalRestoreReport =
        withContext(Dispatchers.IO) {
            var report = PersonalRestoreReport(
                expectedRecords = file.personalRecordCount(),
                missingArchive = reader == null && (file.medication != null || file.imageHistory != null ||
                    file.visualVault != null || file.customStickers != null),
            )
            file.personalAssets?.let { incoming ->
                val result = assets?.restore(incoming, reader, conversationIdMap, messageIdMap)
                if (result != null) report = report.copy(assetsRestored = result.first, missingMediaFiles = result.second)
            }

            file.memory?.let { rawIncoming ->
                val remapped = PersonalArchive.remapMemorySources(rawIncoming, conversationIdMap, messageIdMap)
                val incoming = remapped.copy(pausedConversationIds = remapped.pausedConversationIds.intersect(importedConversationIds))
                report = try {
                    val nowMs = System.currentTimeMillis()
                    var restoredWarehouse: PersonalArchive.WarehouseMerge? = null
                    val merge = memory.restore { local ->
                        // 同时持有活跃区和仓库的写锁，先核对两侧已有记录再决定导入项和偏好。
                        val active = warehouse?.restore { localWh ->
                            val result = PersonalArchive.mergeMemory(local, incoming, nowMs, localWh)
                            val cold = PersonalArchive.mergeWarehouse(
                                localWh, result.state.entries, incoming, result.overflowToWarehouse, nowMs,
                            )
                            restoredWarehouse = cold
                            cold.state to result
                        } ?: PersonalArchive.mergeMemory(local, incoming, nowMs)
                        active.state to active
                    }
                    report.copy(
                        memoriesAdded = merge.added,
                        warehouseMemoriesAdded = restoredWarehouse?.totalAdded ?: 0,
                        memoriesOverLimit = merge.overLimit + (restoredWarehouse?.overLimit ?: merge.overflowToWarehouse.size),
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.w(LogTag, "长期记忆恢复失败", e)
                    report.copy(memoryFailed = true)
                }
            }

            val incomingStickyNotes = file.stickyNotes
            val noteStore = stickyNotes
            if (incomingStickyNotes != null && noteStore != null) {
                val remappedNotes = PersonalArchive.remapStickyNoteSources(incomingStickyNotes, conversationIdMap, messageIdMap)
                try {
                    val nowMs = System.currentTimeMillis()
                    val mergedNotes = noteStore.restore { local ->
                        val result = PersonalArchive.mergeStickyNotes(local.notes, remappedNotes, nowMs)
                        local.copy(notes = result.notes) to result
                    }
                    report = report.copy(
                        stickyNotesAdded = mergedNotes.added,
                        stickyNotesOverLimit = mergedNotes.skippedOverLimit,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.w(LogTag, "便签板恢复失败", e)
                    report = report.copy(stickyNotesFailed = true)
                }
            }

            val incoming = file.medication
            if (incoming != null && reader != null) {
                val plan = PersonalArchive.planMedication(
                    local = medication.read(),
                    localReward = reward.read(),
                    incoming = incoming,
                    hasEntry = { name -> reader.open(name)?.use { true } ?: false },
                )
                // 先落照片、再写记录：反过来的话中途失败会留下"有记录、没照片"的打卡
                val copiedPhotos = copy(reader, plan.photoFiles, medication.photoDir)
                val copiedRewards = copy(reader, plan.rewardFiles, reward.dir)
                val localRewardDays = reward.read().images.keys
                val checkIns = plan.checkIns.filterValues { it.isPlaceholder || it.photo in copiedPhotos }
                val rewardImages = plan.rewardImages.filterValues { it.file in copiedRewards }
                val rewardDownloadedDays = plan.rewardDownloadedDays
                    .filterTo(LinkedHashSet()) { it in rewardImages || it in localRewardDays }
                val rewardSettings = plan.rewardSettings?.let { settings ->
                    settings.copy(
                        characterRefs = settings.characterRefs.filter { it in copiedRewards },
                        styles = settings.styles
                            .map { style -> style.copy(ref = style.ref?.takeIf { it in copiedRewards }) }
                            .filterNot { it.isEmpty },
                    )
                }
                val failedCopies = (plan.checkIns.size - checkIns.size) + (plan.rewardImages.size - rewardImages.size)
                val failedReferences = plan.rewardSettings?.let { settings ->
                    (settings.characterRefs + settings.styles.mapNotNull { it.ref }).distinct().count { it !in copiedRewards }
                } ?: 0

                medication.restore(checkIns, plan.settings)
                reward.restore(rewardImages, rewardSettings, rewardDownloadedDays)

                // 提醒与奖励图预生成都靠闹钟：设置回来了，闹钟也要跟着排上
                when {
                    plan.settings?.enabled == true -> MedicationReminder.schedule(context)
                    rewardSettings != null -> RewardPrefetch.sync(context)
                }

                report = report.copy(
                    checkIns = checkIns.size,
                    rewardImages = rewardImages.size,
                    missingFiles = plan.missingFiles + failedCopies,
                    missingMediaFiles = report.missingMediaFiles + plan.missingReferences + failedReferences,
                    settingsRestored = plan.settings != null || rewardSettings != null,
                )
            }

            val incomingZine = file.zine
            val zineStore = zine
            if (incomingZine != null && zineStore != null) {
                try {
                    val before = zineStore.readOrThrow()
                    val remapped = PersonalArchive.remapExcerptSources(
                        incomingZine, conversationIdMap, messageIdMap, importedConversationIds,
                    )
                    val plan = PersonalArchive.planZine(before, remapped)
                    if (plan.files.isNotEmpty()) {
                        val copied = if (reader == null) emptySet() else copy(reader, plan.files, zineStore.dir)
                        report = report.copy(missingMediaFiles = report.missingMediaFiles + plan.files.size - copied.size)
                    }
                    zineStore.restore(plan.issues, plan.settings, plan.clips, plan.pendingCovers, plan.excerpts)
                    val after = zineStore.readOrThrow()
                    report = report.copy(
                        issues = after.issues.size - before.issues.size,
                        polaroids = after.clippedPolaroids.size - before.clippedPolaroids.size,
                        pendingCovers = (after.pendingCovers.keys - before.pendingCovers.keys).size,
                        excerpts = (after.excerptIds() - before.excerptIds()).size,
                        zineSettingsRestored = plan.settings != null && after.settings != before.settings,
                    )
                } catch (e: IOException) {
                    android.util.Log.w(LogTag, "手账恢复失败", e)
                    report = report.copy(zineFailed = true)
                }
                if (!report.zineFailed) ZineScheduler.sync(context)
            }

            val incomingImages = file.imageHistory
            val imageStore = imageHistory
            if (incomingImages != null && imageStore != null && reader != null) {
                val imageEntries = PersonalArchive.imageHistoryEntries(incomingImages)
                val copied = copy(reader, imageEntries, imageStore.ownedImagesDir)
                val restoredCount = imageStore.restoreRecords(incomingImages.records)
                report = report.copy(imageRecords = restoredCount, missingMediaFiles = report.missingMediaFiles + imageEntries.size - copied.size)
                if (restoredCount > 0) onImageHistoryRestored()
            }

            val incomingVault = file.visualVault
            val vaultStore = visualVault
            if (incomingVault != null && vaultStore != null && reader != null) {
                val vaultEntries = PersonalArchive.visualVaultEntries(incomingVault)
                val copied = copy(reader, vaultEntries, vaultStore.dir)
                report = report.copy(vaultCards = vaultStore.restore(incomingVault),
                    missingMediaFiles = report.missingMediaFiles + vaultEntries.size - copied.size)
            }

            val incomingStickers = file.customStickers
            val stickerStore = customStickers
            if (incomingStickers != null && stickerStore != null && reader != null) {
                val stickerEntries = PersonalArchive.customStickerEntries(incomingStickers)
                val copied = copy(reader, stickerEntries, stickerStore.dir)
                report = report.copy(customStickers = stickerStore.restore(incomingStickers),
                    missingMediaFiles = report.missingMediaFiles + stickerEntries.size - copied.size)
            }
            report
        }

    /** 把条目拷到 [dir]，返回拷成功（或本来就在）的文件名。 */
    private fun copy(reader: ArchiveEntryReader, files: List<Pair<String, String>>, dir: File): Set<String> {
        if (files.isEmpty()) return emptySet()
        dir.mkdirs()
        return files.mapNotNullTo(HashSet()) { (entry, name) ->
            val target = File(dir, name)
            if (target.isFile) return@mapNotNullTo name
            val partial = File(dir, "$name.part")
            runCatching {
                val input = reader.open(entry) ?: return@runCatching null
                input.use { source -> partial.outputStream().use { source.copyTo(it) } }
                if (!partial.renameTo(target)) error("rename failed")
                name
            }.onFailure {
                partial.delete()
                android.util.Log.w(LogTag, "照片恢复失败：$name", it)
            }.getOrNull()
        }
    }

    private companion object {
        const val LogTag = "PersonalBackup"
    }
}
