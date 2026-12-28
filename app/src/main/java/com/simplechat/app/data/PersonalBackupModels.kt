package com.simplechat.app.data

import com.simplechat.app.medication.MedicationGate
import com.simplechat.app.medication.MedicationState
import com.simplechat.app.medication.WeatherNow
import com.simplechat.app.memory.CompressedCluster
import com.simplechat.app.memory.MemoryEntry
import com.simplechat.app.memory.MemoryWriteMode
import com.simplechat.app.memory.WarehouseEntry
import com.simplechat.app.media.ImageGeneration
import com.simplechat.app.notes.StickyNote
import com.simplechat.app.zine.ClippedZinePolaroid
import com.simplechat.app.zine.ZineIssue
import com.simplechat.app.zine.ZineExcerpt
import com.simplechat.app.zine.ZineSettings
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
    /** 未标版本的旧备份中，warehouseEntries 是未提炼的原文。 */
    val warehouseVersion: Int = 1,
    val pendingWarehouseEntries: List<WarehouseEntry> = emptyList(),
    val compressionPending: Boolean = false,
)

@Serializable
data class BackupStickyNotes(
    val notes: List<StickyNote> = emptyList(),
    /** 旧备份没有总开关，恢复时保留本机设置。 */
    val remindersEnabled: Boolean? = null,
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
    val anytime: Boolean = false,
)

// 隐私开关仅留在本机。即使没有记录、没开提醒，单独设过打卡时段也要保留。
internal val MedicationState.hasCheckInData: Boolean
    get() = copy(privacyEnabled = false) != MedicationState()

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
