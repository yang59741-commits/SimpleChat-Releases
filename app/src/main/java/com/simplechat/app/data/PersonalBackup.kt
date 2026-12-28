package com.simplechat.app.data

import android.content.Context
import com.simplechat.app.R
import com.simplechat.app.data.archive.ChatArchive
import com.simplechat.app.medication.MedicationReminder
import com.simplechat.app.medication.MedicationStore
import com.simplechat.app.medication.RewardPrefetch
import com.simplechat.app.medication.RewardSettings
import com.simplechat.app.medication.RewardStore
import com.simplechat.app.memory.MemoryStore
import com.simplechat.app.memory.MemoryWarehouseState
import com.simplechat.app.memory.MemoryWarehouseStore
import com.simplechat.app.media.BackupVisualVault
import com.simplechat.app.media.ImageHistoryStore
import com.simplechat.app.media.VisualVaultStore
import com.simplechat.app.notes.StickyNoteStore
import com.simplechat.app.stickers.BackupCustomStickers
import com.simplechat.app.stickers.CustomStickerStore
import com.simplechat.app.zine.ZineScheduler
import com.simplechat.app.zine.ZineSettings
import com.simplechat.app.zine.ZineStore
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
        val unused = !state.hasCheckInData && rewardState.settings == RewardSettings() && rewardState.images.isEmpty()
        return if (unused) null else PersonalArchive.medicationOf(state, rewardState)
    }

    fun zineSnapshot(includeUsage: Boolean = false): BackupZine? {
        val state = zine?.readOrThrow() ?: return null
        if (state.issues.isEmpty() && state.settings == ZineSettings() && state.clippedPolaroids.isEmpty() && state.pendingCovers.isEmpty() && state.pendingExcerpts.isEmpty()) return null
        return PersonalArchive.zineOf(state, includeUsage)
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
                val remapped = MemoryArchive.remapMemorySources(rawIncoming, conversationIdMap, messageIdMap)
                val incoming = remapped.copy(pausedConversationIds = remapped.pausedConversationIds.intersect(importedConversationIds))
                report = try {
                    val nowMs = System.currentTimeMillis()
                    var restoredWarehouse: MemoryArchive.WarehouseMerge? = null
                    val merge = memory.restore { local ->
                        // 同时持有活跃区和仓库的写锁，先核对两侧已有记录再决定导入项和偏好。
                        val active = warehouse?.restore { localWh ->
                            val result = MemoryArchive.mergeMemory(local, incoming, nowMs, localWh)
                            val cold = MemoryArchive.mergeWarehouse(
                                localWh, result.state.entries, incoming, result.overflowToWarehouse, nowMs,
                            )
                            restoredWarehouse = cold
                            cold.state to result
                        } ?: MemoryArchive.mergeMemory(local, incoming, nowMs)
                        active.state to active
                    }
                    report.copy(
                        memoriesAdded = merge.added,
                        warehouseMemoriesAdded = restoredWarehouse?.totalAdded ?: 0,
                        memoriesOverLimit = merge.overLimit + if (restoredWarehouse == null) merge.overflowToWarehouse.size else 0,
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
                val remappedNotes = MemoryArchive.remapStickyNoteSources(incomingStickyNotes, conversationIdMap, messageIdMap)
                try {
                    val nowMs = System.currentTimeMillis()
                    val mergedNotes = noteStore.restore { local ->
                        MemoryArchive.restoreStickyNotes(local, remappedNotes, nowMs)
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
                input.limitedImport(ImportLimits.IMAGE).use { source -> partial.outputStream().use { source.copyTo(it) } }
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
