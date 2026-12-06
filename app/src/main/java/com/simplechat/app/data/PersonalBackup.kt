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
import com.simplechat.app.memory.MemoryEntry
import com.simplechat.app.memory.MemoryRules
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.memory.MemoryStore
import com.simplechat.app.memory.MemoryWriteMode
import com.simplechat.app.media.BackupVisualVault
import com.simplechat.app.media.ImageGeneration
import com.simplechat.app.media.ImageHistoryStore
import com.simplechat.app.media.VisualVaultStore
import com.simplechat.app.ui.chat.BackupCustomStickers
import com.simplechat.app.ui.chat.CustomStickerStore
import com.simplechat.app.zine.ClippedZinePolaroid
import com.simplechat.app.zine.ZineIssue
import com.simplechat.app.zine.ZineScheduler
import com.simplechat.app.zine.ZineSettings
import com.simplechat.app.zine.ZineState
import com.simplechat.app.zine.ZineStore
import java.io.File
import java.io.InputStream
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/*
 * 「个人数据」进备份：长期记忆、每日事宜打卡、奖励图。
 *
 * 这三样原来只在本机（SharedPreferences + filesDir），换手机或重装就没了 ——
 * 而它们恰恰是**再也生成不回来**的东西：打卡照片是那一晚拍的，记忆是几个月攒的。
 *
 * ### 放在哪
 * | 形态 | 长期记忆 | 打卡记录 / 奖励图 |
 * |---|---|---|
 * | JSON 备份 | ✓（纯文本，体积小） | ✗ |
 * | ZIP 归档 | ✓ | ✓ 照片作为独立条目放在 `personal/` 下 |
 *
 * 打卡**必须有照片才算数**（见 [MedicationRecords.decode]），而照片一年几百张，
 * 内联成 base64 会把 JSON 撑到上百 MB —— 所以只走 ZIP。
 *
 * ### 恢复规则（与会话的三种导入模式无关，永远是「只补不删」）
 * - 记忆：按 id 与内容去重补进来，本机已有的不动；满 80 条后多出来的如实报告。
 * - 打卡 / 奖励图：按天补进本机**没有**的那几天；同一天本机有就以本机为准。
 * - 设置（提醒时间、开关、奖励图参考图……）：只在本机**还没用过**这项功能时恢复 ——
 *   本机已经在用，说明用户已经重新设过，不该被一份旧备份改掉。
 */

@Serializable
data class BackupMemory(
    val enabled: Boolean = true,
    val entries: List<MemoryEntry> = emptyList(),
    val writeMode: String = MemoryWriteMode.HYBRID,
    val remindersEnabled: Boolean = true,
    val backgroundReminderCloud: Boolean = false,
    val pausedConversationIds: Set<String> = emptySet(),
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
)

@Serializable
data class BackupImageHistory(
    val records: List<ImageGeneration> = emptyList(),
)

/** 恢复结果，拼进导入对账那句话里。 */
data class PersonalRestoreReport(
    val memoriesAdded: Int = 0,
    /** 记忆已满（[MemoryRules.MAX_ENTRIES]）而没放进去的条数。 */
    val memoriesOverLimit: Int = 0,
    /** 本机记忆读不出来（密钥库异常），整段跳过。 */
    val memoryFailed: Boolean = false,
    val checkIns: Int = 0,
    val rewardImages: Int = 0,
    /** 记录在、照片却不在包里（或文件名不安全）而跳过的条数。 */
    val missingFiles: Int = 0,
    val settingsRestored: Boolean = false,
    val imageRecords: Int = 0,
    val vaultCards: Int = 0,
    val customStickers: Int = 0,
    val missingMediaFiles: Int = 0,
) {
    val isEmpty: Boolean
        get() = memoriesAdded == 0 && memoriesOverLimit == 0 && !memoryFailed &&
            checkIns == 0 && rewardImages == 0 && missingFiles == 0 && !settingsRestored &&
            imageRecords == 0 && vaultCards == 0 && customStickers == 0 && missingMediaFiles == 0

    /** 对账句的后缀；什么都没恢复时为空串。 */
    fun summary(): String = buildString {
        if (memoriesAdded > 0) append(Res.get(R.string.import_personal_memory, memoriesAdded))
        if (memoriesOverLimit > 0) {
            append(Res.get(R.string.import_personal_memory_full, memoriesOverLimit, MemoryRules.MAX_ENTRIES))
        }
        if (memoryFailed) append(Res.get(R.string.import_personal_memory_failed))
        if (checkIns > 0) append(Res.get(R.string.import_personal_checkins, checkIns))
        if (rewardImages > 0) append(Res.get(R.string.import_personal_rewards, rewardImages))
        if (missingFiles > 0) append(Res.get(R.string.import_personal_missing, missingFiles))
        if (settingsRestored) append(Res.get(R.string.import_personal_settings))
        if (imageRecords + vaultCards + customStickers > 0) {
            append(Res.get(R.string.import_personal_artwork, imageRecords, vaultCards, customStickers))
        }
        if (missingMediaFiles > 0) append(Res.get(R.string.import_personal_artwork_missing, missingMediaFiles))
    }
}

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

    fun memoryOf(state: MemoryState): BackupMemory = BackupMemory(
        enabled = state.enabled,
        entries = state.entries,
        writeMode = state.writeMode,
        remindersEnabled = state.remindersEnabled,
        backgroundReminderCloud = state.backgroundReminderCloud,
        pausedConversationIds = state.pausedConversationIds,
    )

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
            zine.issues.mapNotNull { it.coverFile }.filter(ZineStore::isCoverName).forEach(::add)
            zine.issues.flatMap { it.polaroids }.mapNotNull { it.imageFile }.filter(ZineStore::isClipName).forEach(::add)
            zine.issues.flatMap { it.days }.flatMap { listOfNotNull(it.rewardFile, it.photoFile) }
                .filter(ZineStore::isClipName).forEach(::add)
            zine.clippedPolaroids.map { it.imageFile }.filter(ZineStore::isClipName).forEach(::add)
            zine.pendingCovers.filterKeys(ZineStore::isWeekId).values.filter(ZineStore::isCoverName).forEach(::add)
        }.distinct()
        return names.map { ZINE_DIR + it to it }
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

    data class MemoryMerge(val state: MemoryState, val added: Int, val overLimit: Int)

    /**
     * `ImportMode.RENAME` 为冲突会话和消息分配了新 id；同步重映射导入记忆的来源引用，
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
            entries = memory.entries.map { entry ->
                val mappedConv = entry.sourceConversationId
                    .takeIf { it.isNotBlank() }
                    ?.let { conversationIdMap[it] ?: it }
                    .orEmpty()
                val mappedMsg = entry.sourceMessageId
                    .takeIf { it.isNotBlank() }
                    ?.let { messageIdMap[it] ?: it }
                    .orEmpty()
                if (mappedConv == entry.sourceConversationId && mappedMsg == entry.sourceMessageId) {
                    entry
                } else {
                    entry.copy(sourceConversationId = mappedConv, sourceMessageId = mappedMsg)
                }
            },
        )
    }

    /**
     * 把备份里的记忆补进本机。
     *
     * 去重按 id 与内容（[MemoryRules.key]，与手动新增同一把尺子）；内容不合规的跳过。
     * 开关与写入/提醒偏好只在本机一条记忆都没有时跟随备份 —— 否则说明本机已经在用，以本机为准。
     */
    fun mergeMemory(local: MemoryState, incoming: BackupMemory): MemoryMerge {
        val ids = local.entries.mapTo(HashSet()) { it.id }
        val keys = local.entries.mapTo(HashSet()) { MemoryRules.key(it.content) }
        val added = mutableListOf<MemoryEntry>()
        var overLimit = 0
        for (entry in incoming.entries) {
            val content = runCatching { MemoryRules.clean(entry.content) }.getOrNull() ?: continue
            val key = MemoryRules.key(content)
            if (entry.id.isBlank() || entry.id in ids || key in keys) continue
            if (local.entries.size + added.size >= MemoryRules.MAX_ENTRIES) {
                overLimit++
                continue
            }
            val topic = MemoryRules.cleanTopic(entry.topic)
            val category = entry.category.takeIf { it in MemoryRules.CATEGORIES }.orEmpty()
            added += entry.copy(
                content = content,
                topic = topic,
                category = category,
                createdAt = entry.createdAt.coerceAtLeast(0L),
                origin = entry.origin.trim(),
            )
            ids += entry.id
            keys += key
        }
        val restoreSettings = local.entries.isEmpty()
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
            ),
            added = added.size,
            overLimit = overLimit,
        )
    }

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
        val rewardSettings = if (rewardUnused) {
            fun ref(name: String?): String? = name?.takeIf { isSafeName(it) && hasEntry(REWARD_DIR + it) }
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
) {

    /**
     * 读取长期记忆快照供全量备份导出。
     *
     * 读取或解密失败时直接抛出异常，不再静默写 `memory = null` 误导界面提示「导出完成」。
     */
    suspend fun memorySnapshot(): BackupMemory? = try {
        PersonalArchive.memoryOf(memory.read())
    } catch (e: CancellationException) {
        throw e
    } catch (e: AppTextException) {
        android.util.Log.w(LogTag, "长期记忆读取失败，中止全量备份导出", e)
        throw e
    } catch (e: Exception) {
        android.util.Log.w(LogTag, "长期记忆读取失败，中止全量备份导出", e)
        throw AppTextException(R.string.err_memory_read_failed)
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
        val state = zine?.read() ?: return null
        if (state.issues.isEmpty() && state.settings == ZineSettings() && state.clippedPolaroids.isEmpty() && state.pendingCovers.isEmpty()) return null
        return BackupZine(state.settings, state.issues, state.clippedPolaroids, state.pendingCovers)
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
     * @param reader 归档条目；单文件 JSON 没有归档，传 null（此时只恢复记忆）
     */
    suspend fun restore(
        file: BackupFile,
        reader: ArchiveEntryReader?,
        conversationIdMap: Map<String, String> = emptyMap(),
        messageIdMap: Map<String, String> = emptyMap(),
        importedConversationIds: Set<String> = emptySet(),
    ): PersonalRestoreReport =
        withContext(Dispatchers.IO) {
            var report = PersonalRestoreReport()

            file.memory?.let { rawIncoming ->
                val remapped = PersonalArchive.remapMemorySources(rawIncoming, conversationIdMap, messageIdMap)
                val incoming = remapped.copy(pausedConversationIds = remapped.pausedConversationIds.intersect(importedConversationIds))
                report = try {
                    val merge = memory.restore { local ->
                        val result = PersonalArchive.mergeMemory(local, incoming)
                        result.state to result
                    }
                    report.copy(memoriesAdded = merge.added, memoriesOverLimit = merge.overLimit)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.w(LogTag, "长期记忆恢复失败", e)
                    report.copy(memoryFailed = true)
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
                    settingsRestored = plan.settings != null || rewardSettings != null,
                )
            }

            val incomingZine = file.zine
            val zineStore = zine
            if (incomingZine != null && zineStore != null) {
                if (reader != null) {
                    val zineFiles = PersonalArchive.zineEntries(incomingZine)
                    val copied = copy(reader, zineFiles, zineStore.dir)
                    report = report.copy(missingMediaFiles = report.missingMediaFiles + zineFiles.size - copied.size)
                }
                zineStore.restore(incomingZine.issues, incomingZine.settings, incomingZine.clippedPolaroids, incomingZine.pendingCovers)
                ZineScheduler.sync(context)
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
