package com.simplechat.app.data

import android.content.Context
import android.util.Base64
import com.simplechat.app.R
import com.simplechat.app.data.archive.ArchiveEncryption
import com.simplechat.app.data.archive.StreamingChatArchive
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.db.CompactionEntity
import com.simplechat.app.db.ConversationEntity
import com.simplechat.app.db.MessageEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal class ChatBackupExporter(
    db: AppDatabase,
    private val context: Context,
    private val personal: PersonalBackup?,
    private val branchLabelStore: BranchLabelStore?,
    private val branches: ChatBranches,
    private val adventureStore: com.simplechat.app.adventure.AdventureStore?,
) {
    private val conversations = db.conversationDao()
    private val messages = db.messageDao()
    private val presets = db.presetDao()
    private val conversationPresets = db.conversationPresetDao()
    private val compactionDao = db.compactionDao()
    private val messageDigests = db.messageDigestDao()

    /**
     * 导出为可读的 JSON 文本。含**所有版本**，不只当前激活的，外加长期记忆。
     * 打卡记录不进 JSON（照片没法合理内联），只进 [exportArchive]。
     */
    suspend fun exportBackup(): String = java.io.ByteArrayOutputStream().also {
        exportBackup(it)
    }.toString(Charsets.UTF_8.name())

    suspend fun exportBackup(out: java.io.OutputStream, onProgress: (Float) -> Unit = {}) = withContext(Dispatchers.IO) {
        val rows = conversations.getAllRaw()
        val task = currentCoroutineContext()
        StreamingBackupJson.write(
            metadata = BackupFile(
                exportedAt = System.currentTimeMillis(),
                presets = presets.getAll().map { it.toBackup() },
                memory = personal?.memorySnapshot(),
                stickyNotes = personal?.stickyNotesSnapshot(),
                adventureShelf = adventureStore?.backupShelf().orEmpty(),
            ),
            count = rows.size,
            out = out,
            load = { rows[it].loadFullConversationBackup() },
            resolve = { AttachmentFiles.resolveFile(context, it) },
            progress = { task.ensureActive(); onProgress(it) },
        )
    }

    /**
     * 导出为 **ZIP 归档**：`manifest.json` + `backup.json` + 每个会话的 Markdown 文稿，
     * 外加长期记忆、每日打卡与奖励图（照片作为 `personal/` 下的独立条目）。
     *
     * 会话部分与 [exportBackup] 是**同一份数据**的两种形态 —— 消息、附件、预设、分支一个不少，
     * 只是多了压缩外壳与可读文稿。图省事少写一套模型的收益在于：
     * 以后加字段只改一处，不会出现"JSON 备份有、ZIP 备份没有"这种分叉。
     *
     * 直接流式写进 [out]（写完关闭）：带几百张打卡照片时整包可能上百 MB。
     */
    suspend fun exportArchive(
        out: java.io.OutputStream,
        password: CharArray?,
        includeUsage: Boolean,
        onProgress: (Float) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val medication = personal?.medicationSnapshot()
        val zine = personal?.zineSnapshot(includeUsage)
        val imageHistory = personal?.imageHistorySnapshot()
        val visualVault = personal?.visualVaultSnapshot()
        val customStickers = personal?.customStickersSnapshot()
        val backup = BackupFile(
            exportedAt = System.currentTimeMillis(),
            presets = presets.getAll().map { it.toBackup() },
            memory = personal?.memorySnapshot(),
            stickyNotes = personal?.stickyNotesSnapshot(),
            medication = medication,
            zine = zine,
            imageHistory = imageHistory,
            visualVault = visualVault,
            customStickers = customStickers,
            personalAssets = personal?.assetsSnapshot(includeUsage),
            adventureShelf = adventureStore?.backupShelf().orEmpty(),
        )
        val extras = personal?.avatarArchiveFiles(backup.personalAssets).orEmpty() + (medication?.let(personal::archiveFiles).orEmpty()) +
            (zine?.let(personal::zineArchiveFiles).orEmpty()) +
            (imageHistory?.let(personal::imageHistoryArchiveFiles).orEmpty()) +
            (visualVault?.let(personal::visualVaultArchiveFiles).orEmpty()) +
            (customStickers?.let(personal::customStickersArchiveFiles).orEmpty())
        val rows = conversations.getAllRaw()
        val task = currentCoroutineContext()
        val destination = if (password == null) out else ArchiveEncryption.encrypt(out, password)
        StreamingChatArchive.write(
            metadata = backup,
            count = rows.size,
            out = destination,
            load = { rows[it].loadFullConversationBackup() },
            markdown = ::exportConversationMarkdown,
            image = { a ->
                if (a.isStored) AttachmentFiles.resolveFile(context, a)?.inputStream()
                else android.util.Base64InputStream(a.data.byteInputStream(Charsets.US_ASCII), Base64.DEFAULT)
            },
            extras = extras,
            progress = { task.ensureActive(); onProgress(it) },
        )
    }

    /** 完整 JSON 与 ZIP 共用。分享单会话时不携带本机模型锁和自定义分支名。 */
    private fun ConversationEntity.fullConversationBackup(
        body: List<MessageEntity>,
        presetIds: List<String>,
        compactions: List<CompactionEntity>,
        digests: List<com.simplechat.app.db.MessageDigestEntity> = emptyList(),
    ): BackupConversation {
        val blueprint = if (fictionalChat && adventureState in setOf("active", "ended", "returned")) {
            adventureStore?.backupBlueprint(id)
        } else null
        val ending = if (blueprint != null && adventureState != "active") {
            adventureStore?.endingIdForConversation(id)?.takeIf { key -> blueprint.endingNodes().any { it.id == key } }
        } else null
        return toBackup(
            body, presetIds, compactions, branchLabelStore?.contextCapFor(id), branchLabelStore?.compactionModeFor(id), digests,
            immersiveRoleplaySince = branchLabelStore?.immersiveRoleplaySince(id),
        ).copy(
            adventureBlueprint = blueprint,
            adventureEndingId = ending,
            adventureArchived = blueprint != null && adventureStore?.isArchivedRun(id) == true,
            modelLock = branchLabelStore?.modelLockFor(id),
            branchLabels = body.mapNotNull { m -> branchLabelStore?.labelFor(m.id)?.let { m.id to it } }.toMap(),
        )
    }

    private suspend fun ConversationEntity.loadFullConversationBackup() = fullConversationBackup(
        messages.getAllFor(id),
        conversationPresets.getFor(id).sortedBy { it.sortOrder }.map { it.presetId },
        compactionDao.getFor(id),
        messageDigests.getForConversation(id),
    )

    /**
     * 导出**单个会话**。
     *
     * 复用完整备份的格式 —— 这样导出的文件仍能被「导入所有数据」读回去，
     * 不必再维护第二套解析逻辑。
     */
    suspend fun exportConversation(conversationId: String): String? {
        val row = conversations.findById(conversationId) ?: return null
        val exported = row.toBackup(
            messages = messages.getAllFor(conversationId).withInlineAttachments(),
            presetIds = conversationPresets.getFor(conversationId)
                .sortedBy { it.sortOrder }
                .map { it.presetId },
            compactions = compactionDao.getFor(conversationId),
            contextCapOverride = branchLabelStore?.contextCapFor(row.id),
            compactionModeOverride = branchLabelStore?.compactionModeFor(row.id),
            messageDigests = messageDigests.getForConversation(conversationId),
            immersiveRoleplaySince = branchLabelStore?.immersiveRoleplaySince(row.id),
        )
        // 单会话导出剥除本地记忆/跨会话回执与记忆变动记录，避免夹带整库隐私记忆与 previousEntry/evidence。
        val sanitized = exported.copy(
            messages = exported.messages.map { message ->
                message.copy(timeline = stripPrivateMemoryReceipts(message.timeline), companionScope = null)
            },
        )
        val file = BackupFile(
            exportedAt = System.currentTimeMillis(),
            conversations = listOf(sanitized),
            // 单会话导出**不带全局预设** —— 导入方的预设库里未必有这些 id，
            // 带过去只会制造一堆孤儿项
            presets = emptyList(),
        )
        return backupJson.encodeToString(file)
    }

    /**
     * 把当前对话导出为 **Markdown 文稿**。
     *
     * 与 [exportConversation]（JSON 备份）是两回事，**服务的是两种人**：
     *
     * | | JSON 备份 | Markdown 文稿 |
     * |---|---|---|
     * | 给谁看 | 机器 | 人 |
     * | 内容 | 全部分支、全部版本、时间戳、性能数据 | 当前分支当前选中版本的正文 |
     * | 用途 | 导入回来一模一样 | 贴进任何编辑器继续写 |
     *
     * 因此这里**刻意不做**三件事：不带分支版本、不带思考内容、不带性能数据 ——
     * 对着一份稿子，那些都是噪音。
     */
    suspend fun exportConversationMarkdown(conversationId: String): String? {
        val conversation = conversations.findById(conversationId) ?: return null
        val path = branches.loadActivePath(conversationId)
        if (path.isEmpty()) return null
        return formatConversationMarkdown(conversation.title, conversation.model, path)
    }

    suspend fun exportConversationText(conversationId: String): String? {
        val conversation = conversations.findById(conversationId) ?: return null
        val path = branches.loadActivePath(conversationId)
        if (path.isEmpty()) return null
        return formatConversationText(conversation.title, path)
    }

    /**
     * 导出的前置处理：把落盘附件的字节读回 base64。
     *
     * 备份格式没变（图片仍是内联 base64），所以"导入 → 导出 → 再导入"这条链路
     * 与原来自洽；区别只在**运行期**的存储位置。
     */
    private suspend fun List<MessageEntity>.withInlineAttachments(): List<MessageEntity> =
        withContext(Dispatchers.IO) {
            // 单会话分享仍需要内联字符串，和分批导出沿用同一个原件大小上限。
            var total = 0L
            for (message in this@withInlineAttachments) {
                for (item in Attachments.decode(message.attachments)) {
                    if (!item.isOriginal) continue
                    val size = AttachmentFiles.sizeOf(context, item)
                    if (size <= 0) throw AppTextException(R.string.backup_missing_attachment, item.name)
                    total += size
                    if (total > OriginalFileImport.MAX_INLINE_BYTES) throw AppTextException(R.string.chat_original_json_limit)
                }
            }
            map { message ->
                val attachments = Attachments.decode(message.attachments)
                if (attachments.none { it.isStored }) message
                else {
                    val inline = AttachmentFiles.materialize(context, attachments)
                    inline.firstOrNull { it.isStored && it.isOriginal }?.let {
                        throw AppTextException(R.string.backup_missing_attachment, it.name)
                    }
                    message.copy(attachments = Attachments.encode(inline))
                }
            }
        }
}
