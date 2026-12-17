package com.simplechat.app.medication

import java.time.LocalDate

/**
 * 每日事宜打卡图像的生命周期与清理策略（纯 Kotlin，可直接单测）。
 *
 * 1. **打卡证明图（30 天）**：超过 [PROOF_PHOTO_RETENTION_DAYS] 天的实拍图自动删原图，
 *    记录中的 `photo` 改为内置占位标记 [DEFAULT_PILL_PLACEHOLDER]，保留完整打卡历史与连续天数。
 * 2. **奖励图（按年清理往年 1–9 月）**：
 *    - 每年 1 月 1 日起，将「上一年 1–9 月」以及「更早年份仍未清理」的已揭晓普通奖励图纳入清理批次，
 *      保底留住最近 3 个月（上一年 10–12 月）与当年的全部奖励图；
 *    - **里程碑纪念图永久豁免**（[RewardImage.milestone] 非空，永不进入清理批次）；
 *    - 仅当批次内**全部**奖励图都已保存到相册时静默自动清理，否则交由界面弹窗提醒用户先批量下载。
 * 3. **漏打卡过期预生成图**：补打卡窗口已过且未打卡的预生成奖励图永远无法揭晓，可静默清理。
 */
object MedicationRetention {

    /** 超过 30 天归档后的打卡证明图占位标识（不对应磁盘文件，且兼容备份安全文件名白名单）。 */
    const val DEFAULT_PILL_PLACEHOLDER = "default-pill-placeholder"

    /** 打卡证明实拍图保留天数（保留 `today - 30 .. today`，更早替换为默认打卡徽章）。 */
    const val PROOF_PHOTO_RETENTION_DAYS = 30L

    /** 每年清理往年前几个月（1..9 月，保留 10..12 月作为最近 3 个月缓冲）。 */
    const val ANNUAL_CLEANUP_LAST_MONTH = 9

    const val TEXT_ONLY = "self-reported"
    const val TEXT_STREAK = "self-reported-streak"

    fun isDefaultPillPlaceholder(photo: String?): Boolean =
        photo == DEFAULT_PILL_PLACEHOLDER || photo == TEXT_ONLY || photo == TEXT_STREAK

    /**
     * 找出需要把实拍图替换为默认打卡徽章的日期（按日期升序）。
     *
     * 严格早于 `today.minusDays(30)` 的非占位记录才会被归档。
     */
    fun expiredProofDays(
        records: Map<LocalDate, MedicationRecord>,
        today: LocalDate,
    ): List<LocalDate> {
        val cutoff = today.minusDays(PROOF_PHOTO_RETENTION_DAYS)
        return records.entries
            .asSequence()
            .filter { (day, record) -> !isDefaultPillPlaceholder(record.photo) && day.isBefore(cutoff) }
            .map { it.key }
            .sorted()
            .toList()
    }

    /**
     * 找出漏打卡过期且永远无法揭晓的预生成奖励图日期（按日期升序）。
     *
     * 仅清理「不在已打卡集合」且严格早于 [currentDoseDay] 的记录。
     */
    fun expiredUnrevealedRewardDays(
        images: Map<LocalDate, RewardImage>,
        checkedInDays: Set<LocalDate>,
        currentDoseDay: LocalDate,
    ): List<LocalDate> = images.keys
        .asSequence()
        .filter { day -> day !in checkedInDays && day.isBefore(currentDoseDay) }
        .sorted()
        .toList()

    /**
     * 某一天是否落入年度奖励图清理窗口（方案 A）：
     * - 上一年 1 月～9 月（保留 10～12 月作为 3 个月缓冲）；
     * - 更早年份（`day.year < today.year - 1`）遗留未清的日期。
     */
    fun isAnnualCleanupCandidateDay(day: LocalDate, today: LocalDate): Boolean =
        day.year < today.year - 1 ||
            (day.year == today.year - 1 && day.monthValue in 1..ANNUAL_CLEANUP_LAST_MONTH)

    /** 年度奖励图清理计划。 */
    data class AnnualRewardCleanupPlan(
        /** 待清理的普通奖励图日期（已排除永久豁免的里程碑纪念图），按日期升序。 */
        val candidates: List<LocalDate>,
        /** [candidates] 中已保存到系统相册的日期。 */
        val downloaded: List<LocalDate>,
        /** [candidates] 中尚未保存到系统相册的日期。 */
        val undownloaded: List<LocalDate>,
        /** 落入清理时间窗口但因里程碑纪念版而被永久豁免的日期。 */
        val exemptedMilestones: List<LocalDate>,
    ) {
        val hasWork: Boolean get() = candidates.isNotEmpty()
        val canAutoCleanSilently: Boolean get() = candidates.isNotEmpty() && undownloaded.isEmpty()
        val needsWarning: Boolean get() = undownloaded.isNotEmpty()
    }

    /**
     * 计算年度奖励图清理计划。
     *
     * 只考察已打卡揭晓（`day in checkedInDays`）且落入年度清理窗口的奖励图；
     * 里程碑纪念图永久豁免，绝不进入 [AnnualRewardCleanupPlan.candidates]。
     */
    fun planAnnualRewardCleanup(
        images: Map<LocalDate, RewardImage>,
        downloadedDays: Set<LocalDate>,
        checkedInDays: Set<LocalDate>,
        today: LocalDate,
    ): AnnualRewardCleanupPlan {
        val candidates = mutableListOf<LocalDate>()
        val downloaded = mutableListOf<LocalDate>()
        val undownloaded = mutableListOf<LocalDate>()
        val exempted = mutableListOf<LocalDate>()

        val matchingDays = images.keys
            .asSequence()
            .filter { day -> day in checkedInDays && isAnnualCleanupCandidateDay(day, today) }
            .sorted()

        for (day in matchingDays) {
            val image = images[day] ?: continue
            if (image.milestone != null) {
                exempted += day
                continue
            }
            candidates += day
            if (day in downloadedDays) {
                downloaded += day
            } else {
                undownloaded += day
            }
        }
        return AnnualRewardCleanupPlan(
            candidates = candidates,
            downloaded = downloaded,
            undownloaded = undownloaded,
            exemptedMilestones = exempted,
        )
    }

    /** 所有已揭晓但尚未保存到系统相册的奖励图日期（按日期升序），供手动批量保存使用。 */
    fun undownloadedRevealedRewardDays(
        images: Map<LocalDate, RewardImage>,
        downloadedDays: Set<LocalDate>,
        checkedInDays: Set<LocalDate>,
    ): List<LocalDate> = images.keys
        .asSequence()
        .filter { day -> day in checkedInDays && day !in downloadedDays }
        .sorted()
        .toList()
}
