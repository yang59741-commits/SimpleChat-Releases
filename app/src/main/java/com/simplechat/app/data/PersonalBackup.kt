package com.simplechat.app.data

import android.content.Context
import com.simplechat.app.R
import com.simplechat.app.data.archive.ChatArchive
import com.simplechat.app.checkin.CheckInGate
import com.simplechat.app.checkin.CheckInRecord
import com.simplechat.app.checkin.CheckInRecords
import com.simplechat.app.checkin.CheckInReminder
import com.simplechat.app.checkin.CheckInState
import com.simplechat.app.checkin.CheckInStore
import com.simplechat.app.checkin.RewardImage
import com.simplechat.app.checkin.RewardPrefetch
import com.simplechat.app.checkin.RewardSettings
import com.simplechat.app.checkin.RewardState
import com.simplechat.app.checkin.RewardStore
import com.simplechat.app.checkin.RewardStyle
import com.simplechat.app.checkin.WeatherNow
import com.simplechat.app.checkin.WeatherPlace
import com.simplechat.app.memory.MemoryEntry
import com.simplechat.app.memory.MemoryRules
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.memory.MemoryStore
import java.io.File
import java.io.InputStream
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/*
 * 「个人数据」进备份：长期记忆、每日打卡、奖励图。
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
 * 打卡**必须有照片才算数**（见 [CheckInRecords.decode]），而照片一年几百张，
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
)

@Serializable
data class BackupCheckInProject(
    val enabled: Boolean = false,
    /** 一天中的第几分钟；-1 = 默认。 */
    val reminderMinutes: Int = -1,
    val gate: String = CheckInGate.STRICT.name,
    val graceHours: Int = -1,
    val checkIns: List<BackupCheckIn> = emptyList(),
    val reward: BackupReward = BackupReward(),
    val projectName: String = "",
)

/** @property photo 照片文件名；字节在归档的 [PersonalArchive.PHOTO_DIR] 下。 */
@Serializable
data class BackupCheckIn(val day: String, val at: Long, val photo: String)

/**
 * 参考图都只存文件名；字节在归档的 [PersonalArchive.REWARD_DIR] 下。
 *
 * [characterRef] / [styleRef] / [styleNote] 是只有一张角色图、一套画风时的旧字段：
 * 新导出不再写，读旧备份时由 [PersonalArchive.planCheckIn] 折算成 [characterRefs] / [styles]。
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
) {
    val isEmpty: Boolean
        get() = memoriesAdded == 0 && memoriesOverLimit == 0 && !memoryFailed &&
            checkIns == 0 && rewardImages == 0 && missingFiles == 0 && !settingsRestored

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
    }
}

/**
 * 纯函数部分：快照 ↔ 备份模型、合并计划。不碰 Android，有单测。
 */
internal object PersonalArchive {

    const val PHOTO_DIR = "personal/medication/"
    const val REWARD_DIR = "personal/reward/"

    /**
     * 备份里的文件名会被拼进 `filesDir` 下的路径 —— 一个 `../` 就能写到别处去。
     * 本应用自己起的名字只有日期、时间戳、字母和 `.jpg`，白名单之外一律不认。
     */
    private val SafeName = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,119}")

    fun isSafeName(name: String?): Boolean = name != null && SafeName.matches(name) && ".." !in name

    // ── 导出 ──────────────────────────────────────────────

    fun memoryOf(state: MemoryState): BackupMemory = BackupMemory(state.enabled, state.entries)

    fun checkInOf(state: CheckInState, reward: RewardState): BackupCheckInProject = BackupCheckInProject(
        enabled = state.enabled,
        projectName = state.projectName,
        reminderMinutes = state.reminderTime.hour * 60 + state.reminderTime.minute,
        gate = state.gate.name,
        graceHours = state.graceHours,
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
        ),
    )

    /** 归档里要带上的照片：`条目名 → 本机文件名`（只列安全的名字）。 */
    fun photoEntries(checkIn: BackupCheckInProject): List<Pair<String, String>> {
        val photos = checkIn.checkIns.map { it.photo }.filter(::isSafeName).distinct()
            .map { PHOTO_DIR + it to it }
        val rewards = (
            checkIn.reward.allCharacterRefs + checkIn.reward.allStyles.mapNotNull { it.ref } +
                checkIn.reward.images.map { it.file }
            ).filter(::isSafeName).distinct()
            .map { REWARD_DIR + it to it }
        return photos + rewards
    }

    // ── 恢复 ──────────────────────────────────────────────

    data class MemoryMerge(val state: MemoryState, val added: Int, val overLimit: Int)

    /**
     * 把备份里的记忆补进本机。
     *
     * 去重按 id 与内容（[MemoryRules.key]，与手动新增同一把尺子）；内容不合规的跳过。
     * 开关只在本机一条记忆都没有时跟随备份 —— 否则说明本机已经在用，以本机为准。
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
            added += entry.copy(content = content)
            ids += entry.id
            keys += key
        }
        val enabled = if (local.entries.isEmpty()) incoming.enabled else local.enabled
        return MemoryMerge(
            state = local.copy(enabled = enabled, entries = local.entries + added),
            added = added.size,
            overLimit = overLimit,
        )
    }

    data class CheckInPlan(
        /** 要补进来的打卡（本机没有的那几天）。 */
        val checkIns: Map<LocalDate, CheckInRecord> = emptyMap(),
        /** 非空 = 本机还没用过，连提醒设置一起恢复（records 字段不用）。 */
        val settings: CheckInState? = null,
        val rewardImages: Map<LocalDate, RewardImage> = emptyMap(),
        /** 非空 = 本机奖励图还没设置过，恢复设置与参考图。 */
        val rewardSettings: RewardSettings? = null,
        val missingFiles: Int = 0,
    ) {
        /** 要从归档拷出来的文件：`条目名 → 本机文件名`。 */
        val photoFiles: List<Pair<String, String>>
            get() = checkIns.values.map { PHOTO_DIR + it.photo to it.photo }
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
    fun planCheckIn(
        local: CheckInState,
        localReward: RewardState,
        incoming: BackupCheckInProject,
        hasEntry: (String) -> Boolean,
    ): CheckInPlan {
        var missing = 0
        fun available(dir: String, name: String): Boolean =
            (isSafeName(name) && hasEntry(dir + name)).also { if (!it) missing++ }

        val checkIns = buildMap {
            for (item in incoming.checkIns) {
                val day = runCatching { LocalDate.parse(item.day) }.getOrNull() ?: continue
                if (day in local.records || day in this) continue
                if (!available(PHOTO_DIR, item.photo)) continue
                put(day, CheckInRecord(item.at, item.photo))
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

        val checkInUnused = local == CheckInState()
        val settings = if (checkInUnused) {
            CheckInState(
                enabled = incoming.enabled,
                projectName = incoming.projectName.trim(),
                reminderTime = CheckInRecords.decodeTime(incoming.reminderMinutes),
                gate = CheckInGate.entries.firstOrNull { it.name == incoming.gate } ?: CheckInGate.STRICT,
                graceHours = CheckInRecords.decodeGrace(incoming.graceHours),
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

        return CheckInPlan(
            checkIns = checkIns,
            settings = settings?.takeIf { it != CheckInState() },
            rewardImages = rewardImages,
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
    private val checkIn: CheckInStore,
    private val reward: RewardStore,
) {

    /**
     * 本机记忆读不出来（密钥库坏了）时返回 null：那份数据本机自己也用不了，
     * 不能因为它让整份聊天备份导不出来。
     */
    suspend fun memorySnapshot(): BackupMemory? = try {
        PersonalArchive.memoryOf(memory.read())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        android.util.Log.w(LogTag, "长期记忆读取失败，本次备份不含记忆", e)
        null
    }

    /** 从没用过打卡与奖励图时返回 null，备份里就不出现这一段。 */
    fun checkInSnapshot(): BackupCheckInProject? {
        val state = checkIn.read()
        val rewardState = reward.read()
        val unused = state == CheckInState() &&
            rewardState.settings == RewardSettings() && rewardState.images.isEmpty()
        return if (unused) null else PersonalArchive.checkInOf(state, rewardState)
    }

    /** 归档里要附带的照片文件（本机已经不存在的跳过 —— 恢复时会按"照片缺失"如实报告）。 */
    fun archiveFiles(snapshot: BackupCheckInProject): List<ChatArchive.ExtraFile> =
        PersonalArchive.photoEntries(snapshot).mapNotNull { (entry, name) ->
            val dir = if (entry.startsWith(PersonalArchive.PHOTO_DIR)) checkIn.photoDir else reward.dir
            File(dir, name).takeIf { it.isFile }?.let { ChatArchive.ExtraFile(entry, it) }
        }

    /**
     * 按 [PersonalArchive] 的规则把备份里的个人数据补进本机。
     *
     * @param reader 归档条目；单文件 JSON 没有归档，传 null（此时只恢复记忆）
     */
    suspend fun restore(file: BackupFile, reader: ArchiveEntryReader?): PersonalRestoreReport =
        withContext(Dispatchers.IO) {
            var report = PersonalRestoreReport()

            file.memory?.let { incoming ->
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

            val incoming = file.checkIn
            if (incoming != null && reader != null) {
                val plan = PersonalArchive.planCheckIn(
                    local = checkIn.read(),
                    localReward = reward.read(),
                    incoming = incoming,
                    hasEntry = { name -> reader.open(name)?.use { true } ?: false },
                )
                // 先落照片、再写记录：反过来的话中途失败会留下"有记录、没照片"的打卡
                val copiedPhotos = copy(reader, plan.photoFiles, checkIn.photoDir)
                val copiedRewards = copy(reader, plan.rewardFiles, reward.dir)
                val checkIns = plan.checkIns.filterValues { it.photo in copiedPhotos }
                val rewardImages = plan.rewardImages.filterValues { it.file in copiedRewards }
                val rewardSettings = plan.rewardSettings?.let { settings ->
                    settings.copy(
                        characterRefs = settings.characterRefs.filter { it in copiedRewards },
                        styles = settings.styles
                            .map { style -> style.copy(ref = style.ref?.takeIf { it in copiedRewards }) }
                            .filterNot { it.isEmpty },
                    )
                }
                val failedCopies = (plan.checkIns.size - checkIns.size) + (plan.rewardImages.size - rewardImages.size)

                checkIn.restore(checkIns, plan.settings)
                reward.restore(rewardImages, rewardSettings)

                // 提醒与奖励图预生成都靠闹钟：设置回来了，闹钟也要跟着排上
                when {
                    plan.settings?.enabled == true -> CheckInReminder.schedule(context)
                    rewardSettings != null -> RewardPrefetch.sync(context)
                }

                report = report.copy(
                    checkIns = checkIns.size,
                    rewardImages = rewardImages.size,
                    missingFiles = plan.missingFiles + failedCopies,
                    settingsRestored = plan.settings != null || rewardSettings != null,
                )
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
