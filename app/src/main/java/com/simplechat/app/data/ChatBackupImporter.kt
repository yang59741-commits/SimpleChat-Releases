package com.simplechat.app.data

import android.content.Context
import androidx.room.withTransaction
import com.simplechat.app.R
import com.simplechat.app.adventure.AdventureBlueprint
import com.simplechat.app.adventure.AdventureStore
import com.simplechat.app.adventure.forCustomImport
import com.simplechat.app.data.import.ExternalBackup
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.db.ConversationEntity
import com.simplechat.app.db.PresetEntity
import com.simplechat.app.embedding.SemanticIndexer
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal class ChatBackupImporter(
    private val db: AppDatabase,
    private val context: Context,
    private val personal: PersonalBackup?,
    private val branchLabelStore: BranchLabelStore?,
    private val semanticIndexer: SemanticIndexer?,
    private val assets: ChatMessageAssets,
    private val presetStore: ChatPresetStore,
    private val deletion: ChatConversationDeletion,
    private val adventureStore: AdventureStore?,
) {
    private val conversations = db.conversationDao()
    private val messages = db.messageDao()
    private val presets = db.presetDao()
    private val compactionDao = db.compactionDao()
    private val messageDigests = db.messageDigestDao()
    private val drafts = db.draftDao()
    private val attachmentRefs = db.attachmentRefDao()

    /**
     * 从 JSON 文本导入。
     *
     * 同名处理由 [ImportMode] 决定。预设按 id 覆盖，不删除其他本地预设。
     */
    suspend fun importBackup(text: String, mode: ImportMode): ImportReport {
        val file = backupJson.decodeFromString<BackupFile>(text)
        if (file.format != BackupFile.FORMAT) throw AppTextException(R.string.err_not_our_backup, file.format)
        return importExternal(ImportSource(ExternalBackup.Parsed(ExternalBackup.Source.SIMPLE_CHAT, file)), mode).first
    }

    /**
     * 从**任意**备份文件导入：认得本应用的 JSON，也认得 Chatbox 的 ZIP / JSON。
     *
     * 识别与翻译交给 `ExternalBackup`（它只做"怎么读"），
     * 落库复用下面这段（它只管"怎么写"）—— 两条路径共用一套写入逻辑，
     * 就不会出现"从 A 导入加了新字段、从 B 导入忘了加"这种分叉。
     *
     * @param scratchDir ZIP 形态要落临时文件才能读（见 `ExternalBackup.parseZip`），传 `cacheDir`。
     */
    suspend fun importExternal(
        bytes: ByteArray,
        scratchDir: File,
        mode: ImportMode,
    ): Pair<ImportReport, String> {
        if (!ExternalBackup.isZip(bytes)) return importExternal(ImportSource(ExternalBackup.parse(bytes, scratchDir)), mode)
        return withContext(Dispatchers.IO) {
            val archive = File.createTempFile("personal-import-", ".zip", scratchDir)
            try {
                archive.writeBytes(bytes)
                importExternal(archive, scratchDir, mode)
            } finally {
                archive.delete()
            }
        }
    }

    /**
     * 从**磁盘上的文件**导入 —— 大文件（几百 MB 的 DeepSeek 导出）必须走这条。
     *
     * 整包读进 `ByteArray` 会 OOM 或长时间无响应，而 `ZipFile` 只需要文件本身。
     * 调用方负责在导入结束后删掉临时文件。
     */
    suspend fun importExternal(
        file: File,
        scratchDir: File,
        mode: ImportMode,
        password: CharArray? = null,
        onProgress: (Float) -> Unit = {},
    ): Pair<ImportReport, String> = assets.withStagedImport { images ->
        withImportSource(file, scratchDir, password, images.naming, onProgress) { source ->
            val attachments = if (source.streamingImages) ImportImages(context, source.reader) else images
            importExternal(source, mode, onProgress, attachments)
        }
    }

    suspend fun previewImport(
        file: File,
        scratchDir: File,
        mode: ImportMode,
        password: CharArray?,
        onProgress: (Float) -> Unit,
    ): ImportPreview {
        var missingFiles = 0
        val naming = ExternalBackup.ImportNaming(previewOnly = true, missingAttachment = { missingFiles++; "" })
        return withImportSource(file, scratchDir, password, naming, onProgress) { source ->
            source.preview(mode, conversations.importCandidates(), onProgress) { missingFiles }
        }
    }

    private suspend fun importExternal(
        source: ImportSource,
        mode: ImportMode,
        onProgress: (Float) -> Unit = {},
        images: ImportImages = ImportImages(context),
    ): Pair<ImportReport, String> {
        val parsed = source.parsed
        val shelf = if (parsed.source == ExternalBackup.Source.SIMPLE_CHAT) parsed.file.adventureShelf else emptyList()
        val previousBooks = if (shelf.isEmpty()) emptySet() else
            adventureStore?.read()?.customStories.orEmpty().mapTo(hashSetOf()) { it.id }
        val remappedConversations = LinkedHashMap<String, String>()
        val remappedMessages = LinkedHashMap<String, String>()
        val importedConversationIds = mutableSetOf<String>()
        val report = importStream(
            conversationsSeq = source.conversations,
            presetsToWrite = parsed.file.presets,
            mode = mode,
            expected = parsed.expected,
            failures = parsed.failures,
            droppedImages = source.droppedImages,
            images = images,
            onProgress = if (parsed.source == ExternalBackup.Source.DEEPSEEK) ({ _ -> }) else onProgress,
            onConversationWritten = { write ->
                if (parsed.source != ExternalBackup.Source.SIMPLE_CHAT || personal == null) return@importStream
                write.overrideRestore?.let { restore ->
                    restore.replacedConversationId?.let(importedConversationIds::remove)
                    importedConversationIds += restore.conversationId
                }
                write.idRemap?.let { remap ->
                    remappedConversations[remap.oldConversationId] = remap.newConversationId
                    remappedMessages.putAll(remap.messageIds)
                }
            },
        )
        // 个人数据与会话的导入模式无关：永远只补不删，本机已有的为准（见 PersonalBackup）
        val books = adventureStore?.restoreBackupShelf(shelf).orEmpty()
        val personalReport = if (parsed.source == ExternalBackup.Source.SIMPLE_CHAT && personal != null) {
            personal.restore(parsed.file, source.reader, remappedConversations, remappedMessages, importedConversationIds).copy(
                adventureStoriesAdded = books.distinctBy { it.id }.count { it.id !in previousBooks },
                adventureStoriesInvalid = books.size != shelf.size,
            )
        } else null
        if (report.conversations > 0 || (personalReport?.memoriesAdded ?: 0) > 0) {
            semanticIndexer?.request()
        }
        val result = report.copy(personal = personalReport)
        return result to importSummary(
            sourceName = Res.get(parsed.source.nameRes),
            report = result,
            warnings = parsed.warnings,
        ) + personalReport?.summary().orEmpty()
    }

    /**
     * 从解析好的备份模型落库。
     *
     * - [ImportMode.MERGE]：按 `id` 去重，已存在的一律跳过。多设备汇总时不会覆盖本地改动。
     * - [ImportMode.REPLACE_SAME]：优先替换同 id 会话，找不到才替换同名会话。
     *
     * 预设**各模式都不删本地已有项**，只按 id 覆盖 —— 预设是用户长期积累的资产，
     * 不该因为恢复一份旧备份就被清掉。
     */
    suspend fun importParsed(file: BackupFile, mode: ImportMode): ImportReport =
        importStream(file.conversations.asSequence(), file.presets, mode, expected = file.conversations.size).also {
            adventureStore?.restoreBackupShelf(file.adventureShelf)
            if (it.conversations > 0) semanticIndexer?.request()
        }

    /**
     * **流式**导入：逐批取会话、逐批写库。
     *
     * 为什么不能"先建好整个 `BackupFile` 再写"：那个模型的峰值内存 = 全部会话 +
     * 全部图片 base64 之和。实测 2106 个会话 / 24535 条消息的 DeepSeek 归档解压后
     * 是几百兆，堆里放不下 —— 报错形如
     * `Failed to allocate a 893424 byte allocation with 424432 free bytes`。
     * 改成流式 + 分批事务之后，峰值只与"单条最大的会话"有关，与归档总量无关。
     *
     * ### 写库的底线：一条坏数据不许毁掉整次导入
     *
     * 一批 50 条共用**一个事务**（快）。但只要有一条写不进去，整个事务回滚 ——
     * 前面的 49 条也跟着没了，而用户看到的只是"导入失败"。所以这里在整批失败时
     * **退化成逐条重试**：坏的那条被隔离、记进 [ImportReport.failures]，其余照常入库。
     * 正常路径没有额外开销（一次事务），只有真出问题时才多花一点时间。
     */
    private suspend fun importStream(
        conversationsSeq: Sequence<BackupConversation>,
        presetsToWrite: List<BackupPreset>,
        mode: ImportMode,
        expected: Int? = null,
        failures: List<ImportFailure> = emptyList(),
        droppedImages: () -> Int = { 0 },
        images: ImportImages = ImportImages(context),
        onProgress: (Float) -> Unit = {},
        onConversationWritten: (ConversationWrite) -> Unit = {},
    ): ImportReport {
        var alreadyPresent = 0
        var importedMessages = 0
        var importedConversations = 0
        var preservedTitleConflicts = 0
        val writeFailures = mutableListOf<ImportFailure>()
        val removedConversationIds = mutableSetOf<String>()

        val targets = when (mode) {
            ImportMode.REPLACE_SAME -> ImportTargets(candidates = conversations.importCandidates())
            ImportMode.RENAME -> ImportTargets(titles = conversations.allTitles())
            ImportMode.MERGE -> ImportTargets()
        }

        suspend fun writeBatch(items: List<BackupConversation>) = targets.batch {
            assets.withAttachmentCleanup { files -> items.map { writeConversation(it, mode, targets, files, images) } }
        }

        fun count(outcome: ConversationWrite) {
            if (outcome.skipped) alreadyPresent++ else {
                importedConversations++
                importedMessages += outcome.messages
                if (outcome.preservedTitleConflict) preservedTitleConflicts++
                onConversationWritten(outcome)
                outcome.overrideRestore?.let { restore ->
                    restore.replacedConversationId?.let { removedConversationIds += it }
                    removedConversationIds.remove(restore.conversationId)
                    if (restore.keepAdventureMapping) {
                        adventureStore?.resetMappedRun(restore.conversationId, restore.completed, restore.updatedAt)
                    } else if (restore.replacedConversationId == restore.conversationId) {
                        adventureStore?.removeConversations(listOf(restore.conversationId))
                    }
                    restore.blueprint?.let { blueprint ->
                        adventureStore?.restoreBackupRun(
                            restore.conversationId, blueprint, restore.completed, restore.endingId, restore.updatedAt,
                            archived = restore.archived,
                        )
                    }
                    branchLabelStore?.let { store ->
                        restore.labels.forEach(store::setLabel)
                        restore.modelLock?.let { store.setConversationModelLock(restore.conversationId, it.profileId, it.modelId) }
                        applyImportedConversationOverrides(
                            conversationId = restore.conversationId,
                            replacedConversationId = restore.replacedConversationId,
                            mode = restore.mode,
                            contextCapOverride = restore.contextCapOverride,
                            compactionModeOverride = restore.compactionModeOverride,
                            setContextCap = store::setConversationContextCap,
                            setCompactionMode = store::setConversationCompactionMode,
                            immersiveRoleplaySince = restore.immersiveRoleplaySince,
                            enableImmersiveRoleplay = store::enableImmersiveRoleplay,
                        )
                    }
                }
            }
        }

        val batch = ArrayList<BackupConversation>(ImportBatchSize)
        suspend fun flush() {
            if (batch.isEmpty()) return
            val items = ArrayList(batch)
            batch.clear()

            // 先整批一个事务（快路径）；计数放在事务**提交之后**，回滚时不会多算
            val outcomes = try {
                writeBatch(items)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.w(ImportLogTag, "一批 ${items.size} 条写入失败，改为逐条重试", error)
                null
            }
            if (outcomes != null) {
                outcomes.forEach(::count)
                return
            }

            // 逐条重试，隔离失败的会话。
            for (item in items) {
                val outcome = try {
                    writeBatch(listOf(item)).single()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    writeFailures += ImportFailure(
                        title = item.title,
                        reference = item.id,
                        reason = ImportFailure.Reason.WRITE_FAILED,
                    )
                    android.util.Log.w(ImportLogTag, "会话写入失败，已隔离：${item.title}", error)
                    continue
                }
                count(outcome)
            }
        }

        // 会话关联表有即刻生效的外键。导入新设备时，首批会话写入前必须先建好预设。
        if (presetsToWrite.isNotEmpty()) {
            db.withTransaction {
                for (preset in presetsToWrite) {
                    presets.upsert(
                        PresetEntity(
                            id = preset.id,
                            name = preset.name,
                            content = preset.content,
                            sortOrder = preset.sortOrder,
                            createdAt = preset.createdAt,
                            updatedAt = preset.updatedAt.takeIf { it > 0L } ?: preset.createdAt,
                        ),
                    )
                }
            }
        }

        val batchSize = if (images.streamsFromArchive) 1 else ImportBatchSize
        for (conversation in conversationsSeq) {
            currentCoroutineContext().ensureActive()
            batch += conversation
            if (batch.size >= batchSize) {
                flush()
                if (expected != null && expected > 0) onProgress((alreadyPresent + importedConversations + writeFailures.size).toFloat() / expected)
            }
        }
        flush()

        if (removedConversationIds.isNotEmpty()) {
            val container = (context.applicationContext as? com.simplechat.app.App)?.container
            deletion.removeConversationReferences(removedConversationIds, container)
        }
        return ImportReport(
            conversations = importedConversations,
            messages = importedMessages,
            presets = presetsToWrite.size,
            alreadyPresent = alreadyPresent,
            expected = expected,
            failures = failures + writeFailures,
            droppedImages = droppedImages(),
            preservedTitleConflicts = preservedTitleConflicts,
        )
    }

    /**
     * 把 [ImportReport] 拼成一句**能对账**的话。
     *
     * 结果页是用户判断"迁移成没成"的唯一依据，所以这里按"声明 → 结果 → 差额 → 原因"
     * 的顺序说完整：会话 4 个（归档共 5 个）· 1 个未能导入：会话文件损坏 ×1。
     * 宁可句子长一点，也不要一句"导入完成"然后少一条。
     */
    private fun importSummary(
        sourceName: String,
        report: ImportReport,
        warnings: List<AppText>,
    ): String = buildString {
        val heading = if (report.hasLoss) R.string.backup_import_partial else R.string.import_done
        append(Res.get(heading, sourceName, report.conversations, report.messages))
        if (report.presets > 0) append(Res.get(R.string.backup_presets_count, report.presets))
        report.expected?.let { expected ->
            if (expected != report.conversations + report.alreadyPresent) {
                append(Res.get(R.string.import_done_expected, expected))
            }
        }
        if (report.alreadyPresent > 0) {
            append(Res.get(R.string.import_done_duplicates, report.alreadyPresent))
        }
        if (report.preservedTitleConflicts > 0) {
            append(Res.get(R.string.import_done_preserved_title_conflicts, report.preservedTitleConflicts))
        }
        if (report.failures.isNotEmpty()) {
            append(
                Res.get(
                    R.string.import_done_failed,
                    report.failures.size,
                    failureReasons(report.failures),
                ),
            )
            /*
             * 能说出**是哪一条**就尽量说：DeepSeek 归档的索引里有标题，
             * 用户看到"《夏萧因重逢对话》没能导入"才知道该重建哪一个，
             * 一个光秃秃的"1 个未能导入"帮不上忙。最多列 3 个，再多就把提示撑成一段日志了。
             */
            val titles = report.failures
                .mapNotNull { failure -> failure.title?.trim()?.takeIf { it.isNotEmpty() } }
                .distinct()
                .take(MaxFailedTitlesInSummary)
            if (titles.isNotEmpty()) {
                append(
                    Res.get(
                        R.string.import_failed_titles,
                        titles.joinToString(Res.get(R.string.list_separator)),
                    ),
                )
            }
        }
        if (report.droppedImages > 0) {
            append(Res.get(R.string.import_note_separator))
            append(Res.get(R.string.warn_dropped_images, report.droppedImages))
        }
        if (warnings.isNotEmpty()) {
            append(Res.get(R.string.import_note_separator))
            append(warnings.joinToString(Res.get(R.string.list_separator)) { it.resolve() })
        }
    }

    /** 失败原因按"一句话 × 条数"归并：`会话文件损坏 ×3、会话文件过大 ×1`。 */
    private fun failureReasons(failures: List<ImportFailure>): String =
        failures.groupingBy { it.reason }.eachCount()
            .entries
            .sortedBy { it.key.ordinal }
            .joinToString(Res.get(R.string.list_separator)) { (reason, count) ->
                Res.get(R.string.import_fail_item, Res.get(reason.labelRes()), count)
            }

    private data class ConversationOverrideRestore(
        val conversationId: String,
        val replacedConversationId: String?,
        val mode: ImportMode,
        val contextCapOverride: Int?,
        val compactionModeOverride: String?,
        val labels: Map<String, String>,
        val modelLock: ConversationModelLock?,
        val immersiveRoleplaySince: Long?,
        val blueprint: AdventureBlueprint?,
        val keepAdventureMapping: Boolean,
        val archived: Boolean,
        val completed: Boolean,
        val endingId: String?,
        val updatedAt: Long,
    )

    private data class ConversationIdRemap(
        val oldConversationId: String,
        val newConversationId: String,
        val messageIds: Map<String, String>,
    )

    private data class ConversationWrite(
        val messages: Int = 0,
        val skipped: Boolean = false,
        val preservedTitleConflict: Boolean = false,
        val overrideRestore: ConversationOverrideRestore? = null,
        val idRemap: ConversationIdRemap? = null,
    )

    private suspend fun writeConversation(
        raw: BackupConversation,
        mode: ImportMode,
        targets: ImportTargets,
        files: AttachmentChanges,
        images: ImportImages,
    ): ConversationWrite {
        val decision = targets.decide(
            mode, raw.id, raw.title, exists = conversations.findExistingId(raw.id) != null,
        ) { conversations.findTitle(it) } ?: return ConversationWrite(skipped = true)
        val replacedConversationId = decision.replaceId
        val isStory = raw.adventureState in setOf("active", "ended", "returned")
        // 先校验再覆盖。已存在的有效会话不能被无效的外来节点图替换掉。
        if (isStory && raw.adventureBlueprint?.builtIn == false) {
            requireNotNull(raw.adventureBlueprint.forCustomImport()) { "Invalid adventure blueprint" }
        }
        val keepAdventureMapping = isStory && raw.adventureBlueprint == null && replacedConversationId == raw.id &&
            conversations.findById(raw.id)?.adventureState in setOf("active", "ended", "returned")
        if (replacedConversationId != null) {
            targets.reserveReplacement(replacedConversationId)
            files.released += attachmentRefs.pathsOf(replacedConversationId)
            files.deletedMessages += messages.idsInConversations(listOf(replacedConversationId))
            deleteConversationRecords(replacedConversationId)
        }
        val conversation = decision.copyTitle?.let { title ->
            raw.copy(title = title).withFreshIds("${raw.id}~${System.currentTimeMillis()}")
        } ?: raw
        val idRemap = if (decision.copyTitle == null) null else ConversationIdRemap(
            oldConversationId = raw.id,
            newConversationId = conversation.id,
            messageIds = raw.messages.zip(conversation.messages)
                .mapNotNull { (old, new) -> old.id.takeIf { it.isNotBlank() }?.to(new.id) }
                .toMap(),
        )

        if (mode == ImportMode.RENAME) targets.reserveTitle(conversation.title)
        conversations.upsert(
            ConversationEntity(
                id = conversation.id,
                title = conversation.title,
                mode = conversation.mode,
                imageChat = conversation.restoredImageChat(),
                provider = conversation.provider,
                model = conversation.model,
                systemPrompt = conversation.systemPrompt,
                createdAt = conversation.createdAt,
                updatedAt = conversation.updatedAt,
                pinned = conversation.pinned,
                pinnedAt = conversation.pinnedAt,
                fictionalChat = conversation.tavernChat == true || isStory,
                adventureState = conversation.adventureState?.takeIf {
                    it in setOf("active", "ended", "returned") || (it == "home" && conversation.tavernChat != true)
                },
                adventureEndedAt = conversation.adventureEndedAt?.takeIf { conversation.adventureState in setOf("ended", "returned") },
            ),
        )

        var written = 0
        val paths = mutableSetOf<String>()
        val labels = mutableMapOf<String, String>()
        val incomingDigests = conversation.messageDigests.associateBy { it.messageId }
        val importedDigests = mutableListOf<com.simplechat.app.db.MessageDigestEntity>()
        val incomingLabels = raw.branchLabels.mapKeys { (id, _) -> idRemap?.messageIds?.get(id) ?: id }
        for (message in conversation.messages) {
            // 消息主键是全局的：已存在就跳过（增量的常规情形；换 id 后不会撞）
            if (messages.findExistingId(message.id) != null) continue
            val attachments = message.attachments.map { images.resolve(it, files.created) }
            val entity = message.copy(attachments = assets.offload(attachments, files.created)).toEntity(conversation.id)
            messages.upsert(entity)
            incomingDigests[message.id]?.let { digest ->
                if (MessageDigests.validateImported(message, digest)) importedDigests += digest.toEntity(conversation.id)
            }
            incomingLabels[message.id]?.let { labels[message.id] = it }
            paths += entity.storedPaths()
            written++
        }

        // 恢复挂载的预设（顺序有意义：拼接顺序会影响模型对主次的判断）
        presetStore.writePresetLinks(conversation.id, conversation.enabledPresetIds)

        if (conversation.compactions.isNotEmpty()) {
            val importedCompactions = prepareImportedCompactions(
                conversationId = conversation.id,
                compactions = conversation.compactions,
                validMessageIds = messages.idsInConversations(listOf(conversation.id)).toHashSet(),
                findOwnerConversationId = compactionDao::findConversationId,
            )
            importedCompactions.forEach { compactionDao.upsert(it) }
        }
        if (importedDigests.isNotEmpty()) messageDigests.upsertAll(importedDigests)

        /*
         * 登记落盘图片的引用。
         *
         * 只记 path（几十字节），删除会话时据此删文件 —— 避开 messages.attachments
         * 那一列的大 JSON（读它会撞 CursorWindow）。
         */
        attachmentRefs.registerAttachmentPaths(conversation.id, paths)
        return ConversationWrite(
            messages = written,
            preservedTitleConflict = decision.preservedTitleConflict,
            overrideRestore = ConversationOverrideRestore(
                conversationId = conversation.id,
                replacedConversationId = replacedConversationId,
                mode = mode,
                contextCapOverride = conversation.contextCapOverride,
                compactionModeOverride = conversation.compactionModeOverride,
                labels = labels,
                modelLock = conversation.modelLock,
                immersiveRoleplaySince = conversation.immersiveRoleplaySince,
                blueprint = conversation.adventureBlueprint?.takeIf { isStory },
                keepAdventureMapping = keepAdventureMapping,
                archived = conversation.adventureArchived,
                completed = conversation.adventureState in setOf("ended", "returned"),
                endingId = conversation.adventureEndingId,
                updatedAt = conversation.updatedAt,
            ),
            idRemap = idRemap,
        )
    }
    /**
     * 删掉一条会话及其附属记录 —— 「覆盖同名」用。
     *
     * 消息 / 预设挂载 / 压缩摘要有外键级联，会跟着走；**草稿不会**，
     * 所以要手动清：留着就是一条指向已不存在会话的死数据。
     */
    private suspend fun deleteConversationRecords(id: String) {
        compactionDao.deleteForConversation(id)
        messageDigests.deleteForConversation(id)
        conversations.delete(id)
        drafts.clearAll(listOf(id))
        attachmentRefs.clear(id)
    }
}

/**
 * 流式导入每批写多少条会话。
 *
 * 太小则事务开销高（每条会话一次 fsync），太大又回到占内存 —— 一批里带着
 * 各会话的图片 base64，所以取 50 而不是 100。
 */
private const val ImportBatchSize = 50

/**
 * 导入链路的日志 tag。
 *
 * 用户看不到日志，但"哪条会话被跳过 / 为什么"必须留痕 —— 否则用户说
 * "少了两个对话"时，我们只能猜。
 */
internal const val ImportLogTag = "SimpleChat/Import"

/** 导入结果里最多列出几个失败会话的标题（再多就把提示撑成一段日志了）。 */
private const val MaxFailedTitlesInSummary = 3
