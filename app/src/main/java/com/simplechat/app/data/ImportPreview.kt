package com.simplechat.app.data

import com.simplechat.app.data.archive.StreamingChatArchive
import com.simplechat.app.data.import.ExternalBackup
import com.simplechat.app.db.LinkedConversationRow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class ImportPreview(
    val mode: ImportMode,
    val source: ExternalBackup.Source,
    val added: Int,
    val replaced: Int,
    val titleConflicts: Int,
    val skipped: Int,
    val unavailable: Int,
    val missingAttachments: Int?,
    val presets: Int,
    val personalSections: List<Int>,
)

/** 只保留 ID 和标题，按输入顺序模拟事务。损坏会话不消费本机的同名候选。 */
internal suspend fun ImportSource.preview(
    mode: ImportMode,
    local: List<LinkedConversationRow>,
    onProgress: (Float) -> Unit,
    missingFiles: () -> Int,
): ImportPreview {
    val current = local.associateTo(HashMap()) { it.id to it.title }
    val counts = local.groupingBy { it.title }.eachCount().toMutableMap()
    val targets = ImportTargets(
        candidates = if (mode == ImportMode.REPLACE_SAME) local else emptyList(),
        titles = if (mode == ImportMode.RENAME) counts.keys.toList() else emptyList(),
    )
    val own = parsed.source == ExternalBackup.Source.SIMPLE_CHAT
    var added = 0
    var replaced = 0
    var conflicts = 0
    var skipped = 0
    var unavailable = 0
    var missing = 0
    val task = currentCoroutineContext()
    for ((index, item) in conversations.withIndex()) {
        task.ensureActive()
        if (parsed.source != ExternalBackup.Source.DEEPSEEK && parsed.expected > 0) {
            onProgress((index + 1f) / parsed.expected)
        }
        val existingTitle = current[item.id]
        if (counts.getOrDefault(item.title, 0) > (if (existingTitle == item.title) 1 else 0)) conflicts++
        val decision = targets.decide(mode, item.id, item.title, existingTitle != null) { current[it] }
        var missingEntry = false
        if (own) {
            for (message in item.messages) for (attachment in message.attachments) {
                if (!attachment.isBinary) continue
                val path = attachment.path
                if (streamingImages && path != null) {
                    val limit = if (attachment.isOriginal) OriginalFileImport.MAX_BYTES.toLong() else ImportLimits.IMAGE.toLong()
                    if (!StreamingChatArchive.isAttachmentEntry(attachment, path) || !hasFile(path, limit)) {
                        missing++
                        missingEntry = true
                    }
                } else if (attachment.data.isBlank()) missing++
            }
        }
        when {
            decision == null -> skipped++
            missingEntry -> unavailable++
            else -> {
                val old = decision.replaceId
                if (old == null) added++ else {
                    replaced++
                    targets.reserveReplacement(old)
                    val oldTitle = current.remove(old)!!
                    counts[oldTitle] = counts.getValue(oldTitle) - 1
                }
                val title = decision.copyTitle ?: item.title
                if (mode == ImportMode.RENAME) targets.reserveTitle(title)
                // 副本会换成新 ID，因此不能占用归档里的原始 ID。
                if (decision.copyTitle == null) current[item.id] = title
                counts[title] = counts.getOrDefault(title, 0) + 1
            }
        }
    }
    val file = parsed.file
    val personal = if (own) file.personalSections() else emptyList()
    if (personal.isNotEmpty()) missing += missingPersonalFiles(file)
    missing += droppedImages() + missingFiles()
    unavailable += parsed.failures.size
    return ImportPreview(
        mode, parsed.source, added, replaced, conflicts, skipped, unavailable,
        // 解析失败的会话没有完整的附件清单，不能据此断言零缺失。
        missing.takeUnless { it == 0 && parsed.failures.isNotEmpty() }, file.presets.size, personal,
    )
}

private fun ImportSource.hasFile(path: String, limit: Long = ImportLimits.IMAGE.toLong()): Boolean =
    zip?.getEntry(path)?.let { !it.isDirectory && it.size in 1L..limit } == true

private fun ImportSource.missingPersonalFiles(file: BackupFile): Int {
    fun missing(entries: List<Pair<String, String>>?) = entries.orEmpty().count { !hasFile(it.first) }
    val avatar = file.personalAssets?.hasAvatar == true && !hasFile(PersonalAssetStore.AVATAR_ENTRY)
    return missing(file.medication?.let(PersonalArchive::photoEntries)) +
        missing(file.zine?.let(PersonalArchive::zineEntries)) +
        missing(file.imageHistory?.let(PersonalArchive::imageHistoryEntries)) +
        missing(file.visualVault?.let(PersonalArchive::visualVaultEntries)) +
        missing(file.customStickers?.let(PersonalArchive::customStickerEntries)) +
        (if (avatar) 1 else 0)
}
