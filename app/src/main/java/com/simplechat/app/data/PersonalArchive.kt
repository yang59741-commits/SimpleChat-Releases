package com.simplechat.app.data

import com.simplechat.app.medication.MedicationGate
import com.simplechat.app.medication.MedicationRecord
import com.simplechat.app.medication.MedicationRecords
import com.simplechat.app.medication.MedicationRetention
import com.simplechat.app.medication.MedicationState
import com.simplechat.app.medication.RewardImage
import com.simplechat.app.medication.RewardSettings
import com.simplechat.app.medication.RewardState
import com.simplechat.app.medication.RewardStyle
import com.simplechat.app.medication.WeatherNow
import com.simplechat.app.medication.WeatherPlace
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.memory.MemoryWarehouseState
import com.simplechat.app.media.BackupVisualVault
import com.simplechat.app.media.VisualVaultStore
import com.simplechat.app.notes.StickyNoteRules
import com.simplechat.app.notes.StickyNoteState
import com.simplechat.app.stickers.BackupCustomStickers
import com.simplechat.app.stickers.CustomStickerStore
import com.simplechat.app.zine.ClippedZinePolaroid
import com.simplechat.app.zine.ZineIssue
import com.simplechat.app.zine.ZineExcerpt
import com.simplechat.app.zine.ZineSettings
import com.simplechat.app.zine.ZineState
import com.simplechat.app.zine.ZineStore
import java.time.LocalDate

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
        warehouseVersion = 2,
        warehouseEntries = warehouse.entries.map { it.copy(entry = it.entry.copy(evidence = "")) },
        pendingWarehouseEntries = warehouse.pending,
        compressedClusters = warehouse.clusters,
        compressionPending = warehouse.compressionPending,
    )

    fun stickyNotesOf(
        state: StickyNoteState,
        nowMs: Long = System.currentTimeMillis(),
    ): BackupStickyNotes = BackupStickyNotes(
        notes = StickyNoteRules.pruneRecycleBin(state.notes, nowMs),
        remindersEnabled = state.remindersEnabled,
    )

    fun medicationOf(state: MedicationState, reward: RewardState): BackupMedication = BackupMedication(
        enabled = state.enabled,
        anytime = state.anytime,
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

    fun zineOf(state: ZineState, includeUsage: Boolean = false): BackupZine {
        val issues = if (includeUsage) state.issues else state.issues.map {
            if (it.weeklyCost == null) it else it.copy(weeklyCost = null)
        }
        return BackupZine(state.settings, issues, state.clippedPolaroids, state.pendingCovers, state.pendingExcerpts)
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

        val settings = if (!local.hasCheckInData) {
            MedicationState(
                enabled = incoming.enabled,
                anytime = incoming.anytime,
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
