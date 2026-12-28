package com.simplechat.app.data

import com.simplechat.app.adventure.AdventureBlueprint
import com.simplechat.app.db.CompactionEntity
import com.simplechat.app.db.ConversationEntity
import com.simplechat.app.db.MessageDigestEntity
import com.simplechat.app.db.MessageEntity
import com.simplechat.app.db.PresetEntity
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.ReplyBlocks
import java.util.UUID
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 备份专用的 Json 实例。
 *
 * 与网络层的 `ChatApi.defaultJson()` 刻意分开：
 * 网络层要"紧凑 + 未知字段容忍"，备份要"**缩进好读** + 默认值补齐"——
 * 导出的文件是给人看的，一行 JSON 没法读也没法 diff。
 */
internal val backupJson: Json = Json {
    prettyPrint = true
    encodeDefaults = true
    ignoreUnknownKeys = true
}

/**
 * 备份文件格式。
 *
 * 刻意**扁平**：会话下面直接挂消息数组，而不是两张平行表。
 * 导出文件是给人看、给别的工具读的，嵌套结构比「外键 + 表连接」直观得多。
 * 导入时再把嵌套拆回两张表。
 *
 * 不带 `notification`/`UI` 之类的派生字段 —— 只存数据，不存状态。
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class BackupFile(
    val format: String = FORMAT,
    val version: Int = VERSION,
    val exportedAt: Long,
    val conversations: List<BackupConversation> = emptyList(),
    val presets: List<BackupPreset> = emptyList(),
    /** 长期记忆（见 [PersonalBackup]）。旧备份没有这一段，新增字段不升版本号。 */
    val memory: BackupMemory? = null,
    /** 每日打卡与奖励图；只出现在 ZIP 归档里（照片作为独立条目）。 */
    val medication: BackupMedication? = null,
    /** 每周手账周刊与印章设置；封面与自定义爪印放在 ZIP 的 `personal/zine/` 下。 */
    val zine: BackupZine? = null,
    /** 独立生图与聊天生图历史记录；图片文件放在 ZIP 的 `personal/image-history/` 下。 */
    val imageHistory: BackupImageHistory? = null,
    /** 全 App 角色卡与画风卡视觉记忆库；图片放在 ZIP 的 `personal/visual-vault/` 下。 */
    val visualVault: com.simplechat.app.media.BackupVisualVault? = null,
    /** 自制透明贴纸库；图片放在 ZIP 的 `personal/custom-stickers/` 下。 */
    val customStickers: com.simplechat.app.stickers.BackupCustomStickers? = null,
    val personalAssets: BackupPersonalAssets? = null,
    /** ZIP v2 stores each conversation separately. Plain JSON backups keep the inline list. */
    val conversationEntries: List<String> = emptyList(),
    /** 便签板（含活跃、已完成与未过期回收站便签；不含未确认临时提案）。旧备份无此字段，默认 null。 */
    val stickyNotes: BackupStickyNotes? = null,
    /** 书架独立于聊天记录。已移除的剧本只随关联会话归档。 */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val adventureShelf: List<AdventureBlueprint> = emptyList(),
) {
    companion object {
        const val FORMAT = "simplechat-backup"

        /**
         * v1：槽位模型（`slotIndex`）。
         * v2：**树**（`parentId`）—— 语义变了，老文件不再兼容。
         */
        const val VERSION = 2
    }
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class BackupConversation(
    val id: String,
    val title: String,
    /** CREATIVE | ROLEPLAY */
    val mode: String,
    val provider: String = "DEEPSEEK",
    val model: String = "",
    val systemPrompt: String? = null,
    val pinned: Boolean = false,
    val pinnedAt: Long? = null,
    val createdAt: Long,
    val updatedAt: Long,
    /** 挂载的预设 id，按拼接顺序。 */
    val enabledPresetIds: List<String> = emptyList(),
    val messages: List<BackupMessage> = emptyList(),
    val imageChat: Boolean? = null,
    /** 上下文压缩摘要。旧备份没有该字段，默认空列表以保持完全向后兼容。 */
    val compactions: List<BackupCompaction> = emptyList(),
    /** 单会话上下文档位覆写（null 表示跟随全局设置）。旧备份无此字段，默认 null 向后兼容。 */
    val contextCapOverride: Int? = null,
    /** 单会话压缩风格覆写（AUTO | GENERAL | LITERARY；null 表示跟随全局设置）。 */
    val compactionModeOverride: String? = null,
    val modelLock: ConversationModelLock? = null,
    val branchLabels: Map<String, String> = emptyMap(),
    /** 消息级持久化口语摘要（Room v15）。旧备份无此字段，默认空列表。 */
    val messageDigests: List<BackupMessageDigest> = emptyList(),
    /** 沉浸模式首次开启的毫秒时间戳；旧备份没有这一字段，导入时不改变已有边界。 */
    val immersiveRoleplaySince: Long? = null,
    val tavernChat: Boolean? = null,
    val adventureState: String? = null,
    val adventureEndedAt: Long? = null,
    /** 仅完整备份携带本局剧本与结局，分享单会话不输出这些字段。 */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val adventureBlueprint: AdventureBlueprint? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val adventureEndingId: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val adventureArchived: Boolean = false,
)

@Serializable
data class BackupMessageDigest(
    val messageId: String,
    val contentHash: String,
    val spokenSummary: String,
    val updatedAt: Long,
)

@Serializable
data class BackupCompaction(
    val id: String,
    val throughMessageId: String,
    val summary: String,
    val createdAt: Long,
    val updatedAt: Long,
    val scopeMessageId: String? = null,
    val segments: List<com.simplechat.app.db.RecapSegment> = emptyList(),
)

/** 旧备份里，生图面板的回复会保留原提示词、生成图片，并且没有聊天模型名。 */
internal fun BackupConversation.restoredImageChat(): Boolean? {
    imageChat?.let { return it }
    val first = messages.firstOrNull {
        it.parentId.isEmpty() && it.variantIndex == 0 && it.role == "user"
    } ?: return null
    val reply = messages.firstOrNull {
        it.parentId == first.id && it.variantIndex == 0 && it.role == "assistant"
    } ?: return null
    if (!reply.model.isNullOrEmpty() || reply.content != first.content) return null
    return if (reply.attachments.any { it.isImage && it.name.startsWith("generated-") }) true else null
}

@Serializable
data class BackupMessage(
    val id: String,
    /** 父亲消息 id；空串为根。 */
    val parentId: String = "",
    val variantIndex: Int = 0,
    val active: Boolean = true,
    /** user | assistant */
    val role: String,
    val content: String,
    /**
     * 附件（图片 / 纯文本文件）。
     *
     * 直接复用 [Attachment]：它是 `@Serializable` 的，而备份与数据库里存的是
     * 同一个东西 —— 再定义一套"备份专用"的镜像类，只会多一处要同步的字段。
     *
     * 旧版本的备份没有这个字段，读进来是空列表；新备份被旧版本读到也只是忽略
     * （`ignoreUnknownKeys = true`），所以**不需要**升版本号。
     */
    val attachments: List<Attachment> = emptyList(),
    val reasoning: String? = null,
    val status: String = "DONE",
    val errorMessage: String? = null,
    /** 这条由哪个模型产生；用户消息与老备份为 null。 */
    val model: String? = null,
    val thinkingMs: Long? = null,
    val ttftMs: Long? = null,
    val tps: Float? = null,
    /**
     * 内容块时间线（扩展通道：思考 / 搜索 / 引用 / 网页）。
     *
     * 与附件同一个道理：**备份里丢了它，搜索过程与引用角标就永久没了** ——
     * 正文还在，但它凭什么这么说、看了哪几个网页全没了。
     * 旧版本读到这一列会忽略（`ignoreUnknownKeys = true`），不需要升版本号。
     */
    val timeline: List<com.simplechat.app.net.ReplyBlock> = emptyList(),
    /** 结束原因（`end_turn` / `max_tokens` / `refusal` 等）。 */
    val stopReason: String? = null,
    val createdAt: Long,
    val companionScope: String? = null,
)

@Serializable
data class BackupPreset(
    val id: String,
    val name: String,
    val content: String,
    val sortOrder: Int = 0,
    val createdAt: Long,
    val updatedAt: Long = 0L,
)

// ── 实体 ↔ 备份模型 ──────────────────────────────────────

internal fun ConversationEntity.toBackup(
    messages: List<MessageEntity>,
    presetIds: List<String>,
    compactions: List<CompactionEntity> = emptyList(),
    contextCapOverride: Int? = null,
    compactionModeOverride: String? = null,
    messageDigests: List<MessageDigestEntity> = emptyList(),
    immersiveRoleplaySince: Long? = null,
): BackupConversation = BackupConversation(
    id = id,
    title = title,
    mode = mode,
    provider = provider,
    model = model,
    systemPrompt = systemPrompt,
    pinned = pinned,
    pinnedAt = pinnedAt,
    createdAt = createdAt,
    updatedAt = updatedAt,
    enabledPresetIds = presetIds,
    messages = messages.map { it.toBackup() },
    imageChat = imageChat,
    compactions = compactions.map { it.toBackup() },
    contextCapOverride = contextCapOverride,
    compactionModeOverride = compactionModeOverride,
    messageDigests = messageDigests.map { it.toBackup() },
    immersiveRoleplaySince = immersiveRoleplaySince,
    tavernChat = fictionalChat.takeIf { it },
    adventureState = adventureState,
    adventureEndedAt = adventureEndedAt,
)

internal fun MessageDigestEntity.toBackup(): BackupMessageDigest = BackupMessageDigest(
    messageId = messageId,
    contentHash = contentHash,
    spokenSummary = spokenSummary,
    updatedAt = updatedAt,
)

internal fun BackupMessageDigest.toEntity(conversationId: String): MessageDigestEntity = MessageDigestEntity(
    messageId = messageId,
    conversationId = conversationId,
    contentHash = contentHash,
    spokenSummary = spokenSummary,
    updatedAt = updatedAt,
)

internal fun CompactionEntity.toBackup(): BackupCompaction = BackupCompaction(
    id = id,
    throughMessageId = throughMessageId,
    summary = summary,
    createdAt = createdAt,
    updatedAt = updatedAt,
    scopeMessageId = scopeMessageId,
    segments = segments,
)

internal fun BackupCompaction.toEntity(conversationId: String): CompactionEntity = CompactionEntity(
    id = id,
    conversationId = conversationId,
    throughMessageId = throughMessageId,
    summary = summary,
    createdAt = createdAt,
    updatedAt = updatedAt,
    scopeMessageId = scopeMessageId,
    segments = com.simplechat.app.db.RecapSegments.validated(segments, throughMessageId, summary),
)

internal fun PresetEntity.toBackup(): BackupPreset = BackupPreset(
    id = id,
    name = name,
    content = content,
    sortOrder = sortOrder,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

internal fun MessageEntity.toBackup(): BackupMessage = BackupMessage(
    id = id,
    parentId = parentId,
    variantIndex = variantIndex,
    active = active,
    role = role,
    content = content,
    attachments = Attachments.decode(attachments),
    reasoning = reasoning,
    status = status,
    errorMessage = errorMessage,
    model = model,
    thinkingMs = thinkingMs,
    ttftMs = ttftMs,
    tps = tps,
    timeline = com.simplechat.app.net.ReplyBlocks.decode(timeline),
    stopReason = stopReason,
    createdAt = createdAt,
    companionScope = companionScope,
)

internal fun BackupMessage.toEntity(conversationId: String): MessageEntity = MessageEntity(
    id = id,
    conversationId = conversationId,
    parentId = parentId,
    variantIndex = variantIndex,
    active = active,
    role = role,
    content = content,
    attachments = Attachments.encode(attachments),
    reasoning = reasoning,
    status = status,
    errorMessage = errorMessage,
    model = model,
    thinkingMs = thinkingMs,
    ttftMs = ttftMs,
    tps = tps,
    timeline = com.simplechat.app.net.ReplyBlocks.encode(timeline),
    stopReason = stopReason,
    createdAt = createdAt,
    companionScope = companionScope?.takeIf { role == "assistant" && it.length == 64 },
)

/**
 * 导入策略。
 *
 * 三种**都只影响会话**：预设一律按 id 覆盖，从不清理 —— 那是用户长期积累的资产，
 * 不该因为恢复一份备份就被删掉。
 */
enum class ImportMode {
    /** 增量：本机已有这个会话（按 id 判定）就跳过，只补新数据。多设备汇总用。 */
    MERGE,

    /**
     * 优先替换同 id 的会话（包括本机已改名的会话）；id 不存在时按标题匹配。
     */
    REPLACE_SAME,

    /** 同名新命名：本机已有同名会话时，导入的这条改名「…（副本 N）」并换新 id，两条并存。 */
    RENAME,
}

/**
 * 给导入 / 分叉出来的会话起一个不撞名的副本标题。纯函数，有单测。
 *
 * 顺序：原名 → 原名（副本）→ 原名（副本 2）→ …
 * 后缀文案由调用方给（[suffix] / [suffixN]），因为它要随界面语言变。
 */
internal fun uniqueCopyTitle(
    title: String,
    taken: Set<String>,
    suffix: String,
    suffixN: (Int) -> String,
): String {
    if (title !in taken) return title
    val first = title + suffix
    if (first !in taken) return first
    var n = 2
    while (title + suffixN(n) in taken) n++
    return title + suffixN(n)
}

/**
 * 换掉会话与**全部消息**的 id，父子引用同步重映射。
 *
 * 同名副本必须换 id：不换的话 `upsert` 会把原会话覆盖掉 —— 那正好变成"覆盖同名"，
 * 而用户选的是"两条都留着"。消息同理，主键是全局的。
 */
internal fun BackupConversation.withFreshIds(newId: String): BackupConversation {
    fun remap(old: String): String = if (old.isBlank()) "" else "$newId#$old"
    return copy(
        id = newId,
        messages = messages.map { message ->
            message.copy(
                id = remap(message.id),
                parentId = remap(message.parentId),
                timeline = message.timeline.map { block ->
                    if (block !is ReplyBlock.Text) block else block.copy(
                        localReferences = block.localReferences.map { ref ->
                            if (ref.conversationId != id) ref else ref.copy(
                                conversationId = newId,
                                sourceMessageId = remap(ref.sourceMessageId),
                                id = if (ref.kind == "conversation") remap(ref.id) else ref.id,
                            )
                        },
                        // The copy can display history, but only the original reply owns the live undo.
                        memoryMutations = block.memoryMutations.map { it.copy(operationId = "") },
                    )
                },
            )
        },
        compactions = compactions.map {
            it.copy(
                id = remap(it.id),
                throughMessageId = remap(it.throughMessageId),
                scopeMessageId = it.scopeMessageId?.let(::remap),
                segments = it.segments.map { segment -> segment.remap(::remap) },
            )
        },
        messageDigests = messageDigests.map {
            it.copy(messageId = remap(it.messageId))
        },
    )
}

/** 将原会话中落入分叉路径的消息级持久化口语摘要重映射到新会话与新消息 id。 */
internal fun forkMessageDigests(
    digests: List<MessageDigestEntity>,
    newConversationId: String,
    oldToNewMessageId: Map<String, String>,
): List<MessageDigestEntity> = digests.mapNotNull { digest ->
    val remappedMessageId = oldToNewMessageId[digest.messageId] ?: return@mapNotNull null
    digest.copy(
        messageId = remappedMessageId,
        conversationId = newConversationId,
    )
}

/**
 * 将原会话中落入分叉路径的压缩摘要重映射到新会话与新消息 id。
 *
 * `throughMessageId` 不在分叉路径中的摘要（例如分叉点之后或其他分支上的摘要）自动忽略。
 */
internal fun forkCompactions(
    compactions: List<CompactionEntity>,
    newConversationId: String,
    oldToNewMessageId: Map<String, String>,
    newId: () -> String,
): List<CompactionEntity> = compactions.mapNotNull { compaction ->
    val remappedThrough = oldToNewMessageId[compaction.throughMessageId] ?: return@mapNotNull null
    val remappedScope = compaction.scopeMessageId?.let { oldToNewMessageId[it] ?: return@mapNotNull null }
    compaction.copy(
        id = newId(),
        conversationId = newConversationId,
        throughMessageId = remappedThrough,
        scopeMessageId = remappedScope,
        segments = compaction.segments.map { segment ->
            segment.remap { id -> oldToNewMessageId[id] ?: return@mapNotNull null }
        },
    )
}

/**
 * 校验并隔离待导入的压缩摘要：
 * - 校验覆盖锚点与分支归属；有分支范围的空摘要是用户清除摘要的标记；
 * - 若主键为空、在本批次内重复、或已被库中其他会话占用，则分配全新 id，杜绝跨会话覆写。
 */
internal suspend fun prepareImportedCompactions(
    conversationId: String,
    compactions: List<BackupCompaction>,
    validMessageIds: Set<String>,
    findOwnerConversationId: suspend (String) -> String?,
    newId: () -> String = { UUID.randomUUID().toString() },
): List<CompactionEntity> {
    if (compactions.isEmpty() || validMessageIds.isEmpty()) return emptyList()
    val assignedIds = HashSet<String>()
    val result = ArrayList<CompactionEntity>(compactions.size)
    for (compaction in compactions) {
        val scope = compaction.scopeMessageId
        if ((scope == null && compaction.summary.isBlank()) ||
            (scope != null && (scope.isBlank() || scope !in validMessageIds)) ||
            compaction.throughMessageId.isBlank() ||
            compaction.throughMessageId !in validMessageIds
        ) {
            continue
        }
        val rawId = compaction.id.trim()
        val existingOwner = if (rawId.isNotEmpty()) findOwnerConversationId(rawId) else null
        val resolvedId = if (
            rawId.isEmpty() ||
            rawId in assignedIds ||
            (existingOwner != null && existingOwner != conversationId)
        ) {
            var candidate = newId()
            while (
                candidate.isBlank() ||
                candidate in assignedIds ||
                findOwnerConversationId(candidate).let { it != null && it != conversationId }
            ) {
                candidate = newId()
            }
            candidate
        } else {
            rawId
        }
        assignedIds += resolvedId
        val imported = compaction.toEntity(conversationId)
        val valid = imported.segments.all { it.startId in validMessageIds && it.endId in validMessageIds }
        result += imported.copy(id = resolvedId, segments = if (valid) imported.segments else emptyList())
    }
    return result
}

/** 按最终会话 ID 恢复覆写。沉浸模式只增不减，包括用旧备份覆盖同 ID 时。 */
internal fun applyImportedConversationOverrides(
    conversationId: String,
    replacedConversationId: String?,
    mode: ImportMode,
    contextCapOverride: Int?,
    compactionModeOverride: String?,
    setContextCap: (String, Int?) -> Unit,
    setCompactionMode: (String, String?) -> Unit,
    immersiveRoleplaySince: Long?,
    enableImmersiveRoleplay: (String, Long) -> Unit,
) {
    immersiveRoleplaySince?.let { enableImmersiveRoleplay(conversationId, it) }
    when (mode) {
        ImportMode.REPLACE_SAME -> {
            if (replacedConversationId != null && replacedConversationId != conversationId) {
                setContextCap(replacedConversationId, null)
                setCompactionMode(replacedConversationId, null)
            }
            setContextCap(conversationId, contextCapOverride)
            setCompactionMode(conversationId, compactionModeOverride)
        }

        ImportMode.MERGE, ImportMode.RENAME -> {
            if (contextCapOverride != null) setContextCap(conversationId, contextCapOverride)
            if (compactionModeOverride != null) setCompactionMode(conversationId, compactionModeOverride)
        }
    }
}

/** 分叉会话继承上下文档位、压缩风格和沉浸模式。 */
internal fun copyConversationOverridesForFork(
    originConversationId: String,
    forkedConversationId: String,
    getContextCap: (String) -> Int?,
    getCompactionMode: (String) -> String?,
    setContextCap: (String, Int?) -> Unit,
    setCompactionMode: (String, String?) -> Unit,
    immersiveRoleplaySince: (String) -> Long?,
    enableImmersiveRoleplay: (String, Long) -> Unit,
) {
    immersiveRoleplaySince(originConversationId)?.let { enableImmersiveRoleplay(forkedConversationId, it) }
    getContextCap(originConversationId)?.let { setContextCap(forkedConversationId, it) }
    getCompactionMode(originConversationId)?.let { setCompactionMode(forkedConversationId, it) }
}

/**
 * 单会话导出脱敏：剥除 [ReplyBlock.Text] 中的私密本地引用回执（跨会话片段与长期记忆列表）
 * 以及长期记忆变动记录（含 `previousEntry` / `evidence`），并丢弃剥除后变空的纯回执载体块。
 */
internal fun stripPrivateMemoryReceipts(blocks: List<ReplyBlock>): List<ReplyBlock> {
    if (blocks.none { it is ReplyBlock.Text && (it.localReferences.isNotEmpty() || it.memoryMutations.isNotEmpty()) }) {
        return blocks
    }
    return blocks.mapNotNull { block ->
        if (block !is ReplyBlock.Text) return@mapNotNull block
        if (block.localReferences.isEmpty() && block.memoryMutations.isEmpty()) return@mapNotNull block
        val stripped = block.copy(localReferences = emptyList(), memoryMutations = emptyList())
        if (stripped.text.isEmpty() && stripped.citations.isEmpty()) null else stripped
    }
}

internal fun stripPrivateMemoryReceipts(timeline: String?): String? {
    if (timeline.isNullOrBlank()) return timeline
    val decoded = ReplyBlocks.decode(timeline)
    if (decoded.isEmpty()) return timeline
    val stripped = stripPrivateMemoryReceipts(decoded)
    return if (stripped == decoded) timeline else ReplyBlocks.encode(stripped)
}

/**
 * 分叉会话时剥除 [ReplyBlock.Text.memoryMutations]（并丢弃因此变空的纯回执载体块），
 * 防止在副本中点击撤销而误回滚原会话的长期记忆。
 */
internal fun stripMemoryMutationsForFork(blocks: List<ReplyBlock>): List<ReplyBlock> {
    if (blocks.none { it is ReplyBlock.Text && it.memoryMutations.isNotEmpty() }) return blocks
    return blocks.mapNotNull { block ->
        if (block !is ReplyBlock.Text || block.memoryMutations.isEmpty()) return@mapNotNull block
        val stripped = block.copy(memoryMutations = emptyList())
        if (stripped.text.isEmpty() && stripped.citations.isEmpty() && stripped.localReferences.isEmpty()) null else stripped
    }
}

internal fun stripMemoryMutationsForFork(timeline: String?): String? {
    if (timeline.isNullOrBlank()) return timeline
    val decoded = ReplyBlocks.decode(timeline)
    if (decoded.isEmpty()) return timeline
    val stripped = stripMemoryMutationsForFork(decoded)
    return if (stripped == decoded) timeline else ReplyBlocks.encode(stripped)
}

/** 导入结果见 [ImportReport]（对账模型：声明数 / 导入数 / 失败原因）。 */
