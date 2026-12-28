package com.simplechat.app.data

import com.simplechat.app.R
import com.simplechat.app.zine.ZineState

/** 根据实际出现的区段展示旧包和精简包，不能从文件扩展名推断。 */
internal fun BackupFile.personalSections(): List<Int> = buildList {
    if (memory != null) {
        add(R.string.backup_section_memory)
        if (memory.warehouseEntries.isNotEmpty() || memory.pendingWarehouseEntries.isNotEmpty() || memory.compressedClusters.isNotEmpty()) {
            add(R.string.backup_section_warehouse)
        }
    }
    if (adventureShelf.isNotEmpty()) add(R.string.adventure_shelf_title)
    if (stickyNotes != null) add(R.string.backup_section_notes)
    if (medication != null) add(R.string.backup_section_checkins)
    if (zine != null) {
        add(R.string.backup_section_zine)
        if (zine.pendingExcerpts.isNotEmpty() || zine.issues.any { it.excerpts.isNotEmpty() }) {
            add(R.string.backup_section_excerpts)
        }
    }
    if (imageHistory != null) add(R.string.backup_section_images)
    if (visualVault != null) add(R.string.backup_section_vault)
    if (customStickers != null) add(R.string.backup_section_stickers)
    personalAssets?.let {
        if (it.copy(endpoints = emptyList(), tokens = emptyList(), images = emptyList(), balances = emptyMap()) != BackupPersonalAssets()) {
            add(R.string.backup_section_preferences)
        }
        if (it.endpoints.isNotEmpty()) add(R.string.backup_section_mcp)
        if (it.tokens.isNotEmpty() || it.images.isNotEmpty() || it.balances.isNotEmpty()) add(R.string.backup_section_usage)
    }
}

/** 和 addedRecords 按相同单位计数，设置、附件及可选用量单独报告。 */
internal fun BackupFile.personalRecordCount(): Int {
    var count = stickyNotes?.notes.orEmpty().size + adventureShelf.size
    memory?.let { count += it.entries.size + it.warehouseEntries.size + it.pendingWarehouseEntries.size + it.compressedClusters.size }
    medication?.let { count += it.checkIns.size + it.reward.images.size }
    zine?.let {
        count += it.issues.size + it.clippedPolaroids.size + it.pendingCovers.size +
            it.pendingExcerpts.size + it.issues.sumOf { issue -> issue.excerpts.size }
    }
    return count + imageHistory?.records.orEmpty().size + visualVault?.cards.orEmpty().size + customStickers?.stickers.orEmpty().size
}

internal fun ZineState.excerptIds(): Set<String> = buildSet {
    pendingExcerpts.mapTo(this) { it.id }
    issues.forEach { issue -> issue.excerpts.mapTo(this) { it.id } }
}

/** 恢复结果，拼进导入对账那句话里。 */
data class PersonalRestoreReport(
    val memoriesAdded: Int = 0,
    /** 活跃区已满且不能转入仓库的条数。 */
    val memoriesOverLimit: Int = 0,
    /** 本机记忆读取或写入失败。 */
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
    val issues: Int = 0,
    val polaroids: Int = 0,
    val assetsRestored: Int = 0,
    val warehouseMemoriesAdded: Int = 0,
    val stickyNotesAdded: Int = 0,
    val stickyNotesOverLimit: Int = 0,
    val stickyNotesFailed: Boolean = false,
    val expectedRecords: Int = 0,
    val excerpts: Int = 0,
    val pendingCovers: Int = 0,
    val zineSettingsRestored: Boolean = false,
    val zineFailed: Boolean = false,
    val missingArchive: Boolean = false,
    val adventureStoriesAdded: Int = 0,
    val adventureStoriesInvalid: Boolean = false,
) {
    val addedRecords: Int
        get() = memoriesAdded + warehouseMemoriesAdded + stickyNotesAdded + checkIns + rewardImages +
            imageRecords + vaultCards + customStickers + issues + polaroids + excerpts + pendingCovers + adventureStoriesAdded

    val hasLoss: Boolean
        get() = memoryFailed || stickyNotesFailed || zineFailed || missingArchive || adventureStoriesInvalid ||
            memoriesOverLimit > 0 || stickyNotesOverLimit > 0 || missingFiles > 0 || missingMediaFiles > 0

    val isEmpty: Boolean
        get() = addedRecords == 0 && expectedRecords == 0 && assetsRestored == 0 &&
            !settingsRestored && !zineSettingsRestored && !hasLoss

    /** 对账句的后缀。已存在的记录没有新增，也不等于导入失败。 */
    fun summary(): String = buildString {
        val isCjk by lazy { runCatching { Res.bool(R.bool.ui_is_cjk) }.getOrDefault(true) }
        if (expectedRecords > 0) {
            append(Res.get(R.string.backup_personal_counts, expectedRecords, addedRecords, expectedRecords - addedRecords))
        }
        if (adventureStoriesInvalid) append(" " + Res.get(R.string.adventure_import_failed))
        if (missingArchive) append(Res.get(R.string.backup_needs_zip))
        if (excerpts > 0) append(Res.get(R.string.backup_excerpts_count, excerpts))
        if (pendingCovers > 0) append(Res.get(R.string.backup_covers_count, pendingCovers))
        if (zineSettingsRestored) append(Res.get(R.string.backup_zine_settings))
        if (zineFailed) append(Res.get(R.string.backup_zine_failed))
        if (issues + polaroids > 0) append(Res.get(R.string.backup_restored_zine, issues, polaroids))
        if (assetsRestored > 0) append(Res.get(R.string.backup_restored_assets, assetsRestored))
        if (memoriesAdded > 0) append(Res.get(R.string.import_personal_memory, memoriesAdded))
        if (warehouseMemoriesAdded > 0) {
            append(if (isCjk) " · 记忆仓库 ${warehouseMemoriesAdded} 条" else " · Warehouse entries restored · $warehouseMemoriesAdded")
        }
        if (stickyNotesAdded > 0) {
            append(if (isCjk) " · 便签 ${stickyNotesAdded} 条" else " · Sticky notes restored · $stickyNotesAdded")
        }
        if (stickyNotesOverLimit > 0) {
            append(if (isCjk) " · 便签容量不足，跳过 $stickyNotesOverLimit 条" else " · Sticky notes skipped (storage limit) · $stickyNotesOverLimit")
        }
        if (stickyNotesFailed) {
            append(if (isCjk) " · 便签恢复失败" else " · Sticky note restore failed")
        }
        if (memoriesOverLimit > 0) {
            append(Res.get(R.string.backup_memory_skipped, memoriesOverLimit))
        }
        if (memoryFailed) append(Res.get(R.string.backup_memory_failed))
        if (checkIns > 0) append(Res.get(R.string.import_personal_checkins, checkIns))
        if (rewardImages > 0) append(Res.get(R.string.import_personal_rewards, rewardImages))
        if (missingFiles > 0) append(Res.get(R.string.backup_checkin_missing, missingFiles))
        if (settingsRestored) append(Res.get(R.string.backup_checkin_settings))
        if (imageRecords + vaultCards + customStickers > 0) {
            append(Res.get(R.string.import_personal_artwork, imageRecords, vaultCards, customStickers))
        }
        if (missingMediaFiles > 0) append(Res.get(R.string.import_personal_artwork_missing, missingMediaFiles))
    }
}
