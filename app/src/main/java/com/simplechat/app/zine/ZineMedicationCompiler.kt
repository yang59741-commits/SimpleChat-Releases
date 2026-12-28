package com.simplechat.app.zine

import com.simplechat.app.medication.MedicationRecord
import com.simplechat.app.medication.MedicationState
import com.simplechat.app.medication.RewardState
import com.simplechat.app.zine.ZineCompiler.DATE_MD
import com.simplechat.app.zine.ZineCompiler.MedicationWeekSlice
import com.simplechat.app.zine.ZineCompiler.TIME_HM
import com.simplechat.app.zine.ZineCompiler.WEEKDAYS_ZH
import com.simplechat.app.zine.ZineCompiler.WeekWindow
import com.simplechat.app.zine.ZineCompiler.circularMeanMinute
import com.simplechat.app.zine.ZineCompiler.sanitizeIssueStickers
import com.simplechat.app.zine.ZineCompiler.weatherLabel
import com.simplechat.app.zine.ZineCompiler.weekWindow
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

internal object ZineMedicationCompiler {
    private val FALLBACK_EPIGRAPH_MED_REGEX = Regex("""^这周一共聊了 (\d+) 轮，盖下 \d+ 枚印章，把零碎日常装订成册。$""")
    private val FALLBACK_LETTER_MED_REGEX = Regex("""^(?:最棒的是这周 7 天打卡印章全部集齐了，给自己鼓鼓掌吧。|这周也稳稳盖下了 \d+ 枚印章，照顾好自己比什么都重要。|不管这周节奏快还是慢，先好好休息一下，把心放轻松。)(.*)$""")

    // 奖励会预先生成。按打卡所属日揭晓，文字补记不解锁，实拍凭证归档后仍算有效。
    fun RewardState.revealed(day: LocalDate, record: MedicationRecord?) =
        if (record?.selfReported == false) images[day] else null

    internal fun buildMedicationSlice(
        window: WeekWindow,
        medicationState: MedicationState,
        rewardState: RewardState,
        zone: ZoneId = ZoneId.systemDefault(),
        previousDays: List<ZineDayStamp> = emptyList(),
    ): MedicationWeekSlice {
        val checkedTimes = mutableListOf<Int>()
        val days = (0..6).map { offset ->
            val day = window.start.plusDays(offset.toLong())
            val record = medicationState.records[day]
            val reward = rewardState.revealed(day, record)
            // 清理原图前周刊已把引用换成自己的归档副本。补记同周其他日期时仍须保留它。
            val previous = if (record?.selfReported == false) previousDays.find { it.isoDate == day.toString() } else null
            val archivedPhoto = previous?.photoFile?.takeIf { record?.isPlaceholder == true && ZineStore.isClipName(it) }
            val archivedReward = previous?.takeIf { reward == null && it.rewardFile?.let(ZineStore::isClipName) == true }
            val done = record != null
            val timeStr = if (record != null) {
                val local = Instant.ofEpochMilli(record.at).atZone(zone).toLocalTime()
                checkedTimes += local.hour * 60 + local.minute
                local.format(TIME_HM)
            } else {
                ""
            }
            val wxLabel = reward?.weather?.let { weatherLabel(it.kind) }.orEmpty()
            val tempStr = reward?.weather?.let { "${it.temperature}°" }.orEmpty()
            val milestone = reward?.milestone != null
            ZineDayStamp(
                wd = WEEKDAYS_ZH[offset],
                date = day.format(DATE_MD),
                isoDate = day.toString(),
                done = done,
                time = timeStr,
                weather = archivedReward?.weather ?: wxLabel,
                temp = archivedReward?.temp ?: tempStr,
                milestone = archivedReward?.milestone ?: milestone,
                rewardFile = reward?.file ?: archivedReward?.rewardFile,
                photoFile = record?.photo?.takeUnless { record.isPlaceholder } ?: archivedPhoto,
                rewardTitle = archivedReward?.rewardTitle ?: reward?.milestone?.let { "连签第 $it 天纪念" }
                    ?: reward?.weather?.let { "${day.format(DATE_MD)} · ${weatherLabel(it.kind)}夜打卡" }
                    ?: if (record?.isPlaceholder == false) "${day.format(DATE_MD)} 打卡留念" else "",
            )
        }
        val medDone = days.count { it.done }
        val avgTime = circularMeanMinute(checkedTimes)?.let { avg ->
            String.format(Locale.US, "%02d:%02d", avg / 60, avg % 60)
        }.orEmpty()
        val medHeadline = when {
            medDone >= 7 -> "本周 7/7 满勤 · 每一天都认真按时打卡"
            medDone >= 5 -> "本周 $medDone/7 打卡 · 稳稳守住自己的节奏"
            medDone > 0 -> "本周 $medDone/7 打卡 · 慢慢来，每一笔都算数"
            else -> "本周尚未开启每日打卡记录"
        }
        val medSummary = ZineMedSummary(
            done = medDone,
            total = 7,
            avgTime = avgTime,
            headline = medHeadline,
        )
        val rewardPolaroids = days.filter { it.done && (it.rewardFile != null || it.photoFile != null) }
            .sortedByDescending { if (it.milestone) 2 else if (it.rewardFile != null) 1 else 0 }
            .take(4)
            .map { d ->
                ZinePolaroid(
                    day = d.wd,
                    date = d.date,
                    title = d.rewardTitle.ifBlank { "${d.wd} 打卡留念" },
                    weather = listOf(d.weather, d.temp).filter { it.isNotBlank() }.joinToString(" "),
                    milestone = d.milestone,
                    imageFile = d.rewardFile ?: d.photoFile,
                    isReward = d.rewardFile != null,
                )
            }
        return MedicationWeekSlice(days = days, medSummary = medSummary, rewardPolaroids = rewardPolaroids)
    }

    /**
     * 周日打卡（或奖励图到达、撤销打卡）后，将当周已出刊周刊的 7 日印章、满勤圆章与拍立得同步刷新，
     * 保留已拆封/已盖章状态、自定义封面与模型撰写的正文；若是离线兜底文案则同步升级为满勤措辞。
     */
    fun syncIssueWithMedication(
        issue: ZineIssue,
        medicationState: MedicationState,
        rewardState: RewardState,
        clippedPolaroids: List<ClippedZinePolaroid> = emptyList(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): ZineIssue {
        val start = runCatching { LocalDate.parse(issue.weekStartIso) }.getOrNull() ?: return issue
        val window = weekWindow(start, zone)
        val slice = buildMedicationSlice(window, medicationState, rewardState, zone, previousDays = issue.days)
        if (issue.isFinalized()) return issue.withoutWithdrawnImages(slice.days)
        val manualFromClips = clippedPolaroids
            .filter { it.weekId == issue.id }
            .sortedByDescending { it.createdAt }
            .map { it.toPolaroid() }
        // 实拍图与手动夹图都可能标记为非奖励；实拍图由最新打卡记录重建。
        val oldProofs = issue.days.mapNotNull { it.photoFile }
        val retained = issue.polaroids.filter { !it.isReward && it.imageFile !in oldProofs }
        val mergedPolaroids = (manualFromClips + retained + slice.rewardPolaroids)
            .distinctBy { it.imageFile }
            .take(6)

        val nextStats = issue.stats.copy(
            medDone = slice.medSummary.done,
            medTotal = slice.medSummary.total,
        )
        val nextCover = issue.coverAfterCheckIns(slice.days)
            ?: mergedPolaroids.firstOrNull()?.imageFile?.takeUnless { issue.isCoverLocked() }
        val nextEpigraph = FALLBACK_EPIGRAPH_MED_REGEX.matchEntire(issue.epigraph)?.let { m ->
            val turns = m.groupValues[1].toIntOrNull() ?: nextStats.turns
            if (slice.medSummary.done > 0) {
                "这周一共聊了 ${turns} 轮，盖下 ${slice.medSummary.done} 枚印章，把零碎日常装订成册。"
            } else {
                "这周一起留下了 ${turns} 轮对话，每一句认真聊过的事都在纸页里发着光。"
            }
        } ?: issue.epigraph
        val nextMoods = issue.moods.map { mood ->
            when {
                slice.medSummary.full && mood == "认真打卡" -> "七日满勤"
                !slice.medSummary.full && mood == "七日满勤" -> "认真打卡"
                else -> mood
            }
        }.distinct()
        val nextParagraphs = issue.letter.paragraphs.map { para ->
            FALLBACK_LETTER_MED_REGEX.matchEntire(para)?.let { m ->
                val tail = m.groupValues[1]
                val lead = when {
                    slice.medSummary.full -> "最棒的是这周 7 天打卡印章全部集齐了，给自己鼓鼓掌吧。"
                    slice.medSummary.done > 0 -> "这周也稳稳盖下了 ${slice.medSummary.done} 枚印章，照顾好自己比什么都重要。"
                    else -> "不管这周节奏快还是慢，先好好休息一下，把心放轻松。"
                }
                lead + tail
            } ?: para
        }
        val nextLetter = if (nextParagraphs == issue.letter.paragraphs) {
            issue.letter
        } else {
            issue.letter.copy(paragraphs = nextParagraphs)
        }
        val nextMagazine = issue.magazineForCover(nextCover)
        val nextIssue = issue.copy(
            coverFile = nextCover,
            coverIsArtwork = if (nextCover == issue.coverFile) issue.coverIsArtwork
                else nextCover != null && manualFromClips.any { it.imageFile == nextCover },
            magazineCoverFile = nextMagazine,
            magazineCoverIsFull = nextMagazine != null && issue.magazineCoverIsFull,
            epigraph = nextEpigraph,
            moods = nextMoods,
            stats = nextStats,
            days = slice.days,
            medSummary = slice.medSummary,
            polaroids = mergedPolaroids,
            letter = nextLetter,
        )
        return sanitizeIssueStickers(nextIssue.keepEditorialFrom(issue, scheduled = true))
    }

    // 定稿后不再补印章、改文稿或换图，但仍须撤回失效的打卡实拍、奖励图及其派生封面。
    private fun ZineIssue.withoutWithdrawnImages(current: List<ZineDayStamp>): ZineIssue {
        val visible = current.flatMap { listOfNotNull(it.photoFile, it.rewardFile) }.toSet()
        val withdrawn = days.flatMap { listOfNotNull(it.photoFile, it.rewardFile) }.toSet() - visible
        if (withdrawn.isEmpty()) return this
        val cover = coverFile?.takeUnless { it in withdrawn }
        val magazine = magazineForCover(cover)
        return copy(
            days = days.map { day ->
                day.copy(
                    photoFile = day.photoFile?.takeUnless { it in withdrawn },
                    rewardFile = day.rewardFile?.takeUnless { it in withdrawn },
                )
            },
            polaroids = polaroids.filterNot { it.imageFile in withdrawn },
            coverFile = cover,
            coverIsArtwork = cover != null && coverIsArtwork,
            magazineCoverFile = magazine,
            magazineCoverIsFull = magazine != null && magazineCoverIsFull,
        )
    }

}
