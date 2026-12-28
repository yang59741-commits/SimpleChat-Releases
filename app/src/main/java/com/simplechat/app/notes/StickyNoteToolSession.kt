package com.simplechat.app.notes

import com.simplechat.app.notes.StickyNoteToolContract.result
import com.simplechat.app.notes.StickyNoteToolVisibility.TargetLookup
import com.simplechat.app.memory.MemoryReminderTime
import com.simplechat.app.net.MemoryTools
import com.simplechat.app.net.ToolDto
import java.time.ZoneId
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 单轮对话内的便签板工具会话，实现 [MemoryTools] 接入 `combineClientTools(...)`，
 * 在 OpenAI 与 Anthropic 双协议下共享完全一致的工具定义、并发门控与批次可见性纪律。
 *
 * 关键不变量：
 * - `definitions` 跨工具轮次字节级恒定，规则全部置于 `cacheablePolicy`，保障 KV Cache 命中；
 * - 仅 `read_notes` 为只读可并发，其余 4 个工具一律串行执行；
 * - 单独划去与移入回收站即时生效并通知侧栏，其他新增和修改需用户确认；
 * - 锁定及本轮尚未看到的版本禁止修改与删除。
 */
class StickyNoteToolSession(
    private val conversationId: String,
    private val messageId: String,
    private val store: StickyNoteStore,
    preseededNotes: List<StickyNote> = emptyList(),
    preseededAliases: Map<String, String> = emptyMap(),
    private val onProposal: (PendingNoteProposal) -> Unit = {},
    private val onDeleted: (StickyNote, String) -> Unit = { _, _ -> },
    private val onShowBoard: (String) -> Unit = {},
    private val onStatus: ((String?) -> Unit)? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val onCrossedOff: (StickyNote) -> Unit = {},
    private val immersive: Boolean = false,
) : MemoryTools {

    private val executeMutex = Mutex()

    /** 本轮全部 `delete_note` 共享同一批次 ID，聚合到单条 8 秒撤回条。 */
    val turnDeleteBatchId: String = UUID.randomUUID().toString()

    private val visibility = StickyNoteToolVisibility(store, preseededNotes, preseededAliases, clock, zone)
    private var proposals = 0
    private var shows = 0
    private val turnAddedKeys = mutableSetOf<String>()

    override val cacheablePolicy: String = if (immersive) POLICY + IMMERSIVE_POLICY_CAUTION else POLICY
    override val dynamicPolicy: String = ""
    override val policy: String get() = cacheablePolicy
    override val definitions: List<ToolDto> = DEFINITIONS

    override fun isReadOnly(name: String): Boolean = name == READ_NOTES

    override fun onToolBatchStart() = visibility.onToolBatchStart()

    override fun onToolBatchEnd() = visibility.onToolBatchEnd()

    override suspend fun execute(name: String, arguments: String): String = executeMutex.withLock {
        val args = if (arguments.isBlank()) {
            JsonObject(emptyMap())
        } else {
            try {
                Json.parseToJsonElement(arguments) as? JsonObject
            } catch (_: Exception) {
                null
            }
        } ?: return@withLock result("invalid_arguments", "工具参数必须是 JSON 对象；未执行操作。")

        val statusLabel = when (name) {
            READ_NOTES -> "正在查看便签板…"
            PROPOSE_ADD_NOTE, PROPOSE_EDIT_NOTE -> "正在整理便签建议…"
            DELETE_NOTE -> "正在删除便签…"
            SHOW_NOTE_BOARD -> "正在打开便签板…"
            else -> null
        }
        if (statusLabel != null) onStatus?.invoke(statusLabel)
        try {
            when (name) {
                READ_NOTES -> visibility.readNotes(args)
                PROPOSE_ADD_NOTE -> proposeAddNote(args)
                PROPOSE_EDIT_NOTE -> proposeEditNote(args)
                DELETE_NOTE -> deleteNote(args)
                SHOW_NOTE_BOARD -> showNoteBoard(args)
                else -> result("unavailable", "未提供此工具；未执行操作。")
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            result("error", "便签板操作失败，不得声称操作成功。")
        } finally {
            if (statusLabel != null) onStatus?.invoke(null)
        }
    }

    private suspend fun proposeAddNote(args: JsonObject): String {
        val known = setOf("content", "due_at", "reason")
        val unknown = args.keys.filter { it !in known }
        if (unknown.isNotEmpty()) {
            return result(
                "invalid_arguments",
                "propose_add_note 包含未支持的字段：${unknown.joinToString("、")}；允许字段：content、due_at、reason。",
            )
        }
        val rawContent = args.requireString("content", "未提交便签建议") { return it }
        val cleanedContent = StickyNoteRules.normalizeContent(rawContent)
        if (cleanedContent.isEmpty() || cleanedContent.length > StickyNoteRules.MAX_CONTENT_LENGTH) {
            return result("invalid_arguments", "便签正文须为 1–${StickyNoteRules.MAX_CONTENT_LENGTH} 字；未提交建议。")
        }
        val dueAt = if ("due_at" in args && args["due_at"] !is JsonNull) {
            val prim = args["due_at"] as? JsonPrimitive
            if (prim == null || !prim.isString) {
                return result("invalid_arguments", "due_at 必须为字符串格式 YYYY-MM-DD 或 YYYY-MM-DD HH:mm。")
            }
            val rawDue = prim.content.trim()
            if (rawDue.isEmpty()) {
                null
            } else {
                MemoryReminderTime.parseIsoDateTime(rawDue, zone)
                    ?: return result("invalid_arguments", "due_at 须为 YYYY-MM-DD 或 YYYY-MM-DD HH:mm 格式；未提交建议。")
            }
        } else {
            null
        }
        val reason = args.optionalString("reason", "未提交便签建议") { return it }
            .let(StickyNoteRules::cleanReason)

        if (StickyNoteRules.containsCredential(cleanedContent) || StickyNoteRules.containsCredential(reason)) {
            return result("rejected", "不能在便签中保存密码、密钥或认证信息。")
        }
        if (proposals >= MAX_PROPOSALS) {
            return result("limit", "本轮最多提交 $MAX_PROPOSALS 条便签新增/修改建议。")
        }

        val state = store.read()
        val live = state.notes.filter(StickyNoteRules::isLive)
        val contentKey = StickyNoteRules.contentKey(cleanedContent)
        if (live.any { StickyNoteRules.contentKey(it.content) == contentKey } || contentKey in turnAddedKeys) {
            return result("existing", "便签板中已有相同内容的便签，未重复提交建议。")
        }
        if (live.size >= StickyNoteRules.MAX_LIVE_NOTES) {
            return result("full", "便签板已满（最多 ${StickyNoteRules.MAX_LIVE_NOTES} 条），无法继续新增。")
        }

        val proposal = PendingNoteProposal(
            action = NoteProposalAction.ADD,
            targetNoteId = null,
            expectedTargetUpdatedAt = null,
            proposedContent = cleanedContent,
            proposedStatus = StickyNoteStatus.ACTIVE,
            proposedDueAt = dueAt,
            clearDueAt = false,
            previousContent = "",
            previousStatus = null,
            previousDueAt = null,
            reason = reason,
            conversationId = conversationId,
            messageId = messageId,
            createdAt = clock(),
        )
        proposals++
        turnAddedKeys += contentKey
        onProposal(proposal)
        return buildJsonObject {
            put("status", "queued_for_confirmation")
            put("proposal_id", proposal.id)
            put("reason", "已提交便签新增建议，需用户点击确认后才会写入便签板；请如实说明已准备好确认卡片，切勿声称已保存。")
        }.toString()
    }

    private suspend fun proposeEditNote(args: JsonObject): String {
        val known = setOf("note_id", "content", "status", "due_at", "clear_due_at", "reason")
        val unknown = args.keys.filter { it !in known }
        if (unknown.isNotEmpty()) {
            return result(
                "invalid_arguments",
                "propose_edit_note 包含未支持的字段：${unknown.joinToString("、")}；允许字段：note_id、content、status、due_at、clear_due_at、reason。",
            )
        }
        val rawNoteId = args.requireString("note_id", "未提交修改建议") { return it }.trim()
        if (rawNoteId.isEmpty()) {
            return result("invalid_arguments", "缺少 note_id；未提交修改建议。")
        }

        val newContent: String? = if ("content" in args && args["content"] !is JsonNull) {
            val prim = args["content"] as? JsonPrimitive
            if (prim == null || !prim.isString) {
                return result("invalid_arguments", "content 必须为字符串；未提交修改建议。")
            }
            val cleaned = StickyNoteRules.normalizeContent(prim.content)
            if (cleaned.isEmpty() || cleaned.length > StickyNoteRules.MAX_CONTENT_LENGTH) {
                return result("invalid_arguments", "便签正文须为 1–${StickyNoteRules.MAX_CONTENT_LENGTH} 字；未提交修改建议。")
            }
            cleaned
        } else {
            null
        }

        val newStatus: StickyNoteStatus? = if ("status" in args && args["status"] !is JsonNull) {
            val prim = args["status"] as? JsonPrimitive
            if (prim == null || !prim.isString) {
                return result("invalid_arguments", "status 必须为 ACTIVE 或 DONE；未提交修改建议。")
            }
            when (prim.content.trim()) {
                "ACTIVE" -> StickyNoteStatus.ACTIVE
                "DONE" -> StickyNoteStatus.DONE
                else -> return result("invalid_arguments", "status 仅支持 ACTIVE 或 DONE；未提交修改建议。")
            }
        } else {
            null
        }

        var clearDueAt = false
        if ("clear_due_at" in args && args["clear_due_at"] !is JsonNull) {
            val prim = args["clear_due_at"] as? JsonPrimitive
            clearDueAt = prim?.takeIf { !it.isString }?.booleanOrNull
                ?: return result("invalid_arguments", "clear_due_at 必须为布尔值（true 或 false）；未提交修改建议。")
        }

        var parsedDueAt: Long? = null
        if ("due_at" in args) {
            when (val elem = args["due_at"]) {
                is JsonNull -> clearDueAt = true
                is JsonPrimitive -> {
                    if (!elem.isString) {
                        return result("invalid_arguments", "due_at 必须为字符串格式 YYYY-MM-DD 或 YYYY-MM-DD HH:mm。")
                    }
                    val rawDue = elem.content.trim()
                    if (rawDue.isEmpty()) {
                        clearDueAt = true
                    } else {
                        parsedDueAt = MemoryReminderTime.parseIsoDateTime(rawDue, zone)
                            ?: return result("invalid_arguments", "due_at 须为 YYYY-MM-DD 或 YYYY-MM-DD HH:mm 格式；未提交修改建议。")
                    }
                }
                else -> return result("invalid_arguments", "due_at 必须为字符串格式 YYYY-MM-DD 或 YYYY-MM-DD HH:mm。")
            }
        }
        if (clearDueAt && parsedDueAt != null) {
            return result("invalid_arguments", "不能同时设置 clear_due_at=true 和新的 due_at；未提交修改建议。")
        }

        val reason = args.optionalString("reason", "未提交修改建议") { return it }
            .let(StickyNoteRules::cleanReason)

        if ((newContent != null && StickyNoteRules.containsCredential(newContent)) ||
            StickyNoteRules.containsCredential(reason)
        ) {
            return result("rejected", "不能在便签中保存密码、密钥或认证信息。")
        }

        val state = store.read()
        val live = state.notes.filter(StickyNoteRules::isLive)
        val lookup = visibility.resolveVisibleTarget(rawNoteId, live)
        val target = when (lookup) {
            is TargetLookup.ReadRequired -> return result("read_required", lookup.reason)
            is TargetLookup.NotFound -> return result("not_found", lookup.reason)
            is TargetLookup.Found -> lookup.note
        }

        if (target.locked) {
            return result("locked_protected", "该便签已被用户锁定，模型无权修改；如需改动请提示用户在便签管理中解锁。")
        }

        val nextContent = newContent ?: target.content
        val nextStatus = newStatus ?: target.status
        val nextDueAt = if (clearDueAt) null else parsedDueAt ?: target.dueAt

        val contentChanged = nextContent != target.content
        val statusChanged = nextStatus != target.status
        val dueChanged = nextDueAt != target.dueAt
        if (!contentChanged && !statusChanged && !dueChanged) {
            return result("no_change", "便签内容、状态与截止时间均无变化，未提交修改建议。")
        }

        if (statusChanged && nextStatus == StickyNoteStatus.DONE && !contentChanged && !dueChanged) {
            return applyDirectChange(target, delete = false)
        }
        if (proposals >= MAX_PROPOSALS) {
            return result("limit", "本轮最多提交 $MAX_PROPOSALS 条便签新增/修改建议。")
        }
        if (contentChanged && live.any {
                it.id != target.id && StickyNoteRules.contentKey(it.content) == StickyNoteRules.contentKey(nextContent)
            }
        ) {
            return result("duplicate", "另一条便签已包含相同内容，未提交修改建议。")
        }

        val proposal = PendingNoteProposal(
            action = NoteProposalAction.EDIT,
            targetNoteId = target.id,
            expectedTargetUpdatedAt = target.updatedAt,
            proposedContent = nextContent,
            proposedStatus = nextStatus,
            proposedDueAt = nextDueAt,
            clearDueAt = clearDueAt,
            previousContent = target.content,
            previousStatus = target.status,
            previousDueAt = target.dueAt,
            reason = reason,
            conversationId = conversationId,
            messageId = messageId,
            createdAt = clock(),
        )
        proposals++
        onProposal(proposal)
        return buildJsonObject {
            put("status", "queued_for_confirmation")
            put("proposal_id", proposal.id)
            put("note_id", target.id)
            put("reason", "已提交便签修改建议，需用户点击确认后生效；切勿声称已完成修改。")
        }.toString()
    }

    private suspend fun deleteNote(args: JsonObject): String {
        val known = setOf("note_id", "reason")
        val unknown = args.keys.filter { it !in known }
        if (unknown.isNotEmpty()) {
            return result(
                "invalid_arguments",
                "delete_note 包含未支持的字段：${unknown.joinToString("、")}；允许字段：note_id、reason。",
            )
        }
        val rawNoteId = args.requireString("note_id", "未删除") { return it }.trim()
        if (rawNoteId.isEmpty()) {
            return result("invalid_arguments", "缺少 note_id；未删除。")
        }
        // 校验可选 reason 字段类型
        args.optionalString("reason", "未删除") { return it }

        val state = store.read()
        val live = state.notes.filter(StickyNoteRules::isLive)
        val lookup = visibility.resolveVisibleTarget(rawNoteId, live)
        val target = when (lookup) {
            is TargetLookup.ReadRequired -> return result("read_required", lookup.reason)
            is TargetLookup.NotFound -> return result("not_found", lookup.reason)
            is TargetLookup.Found -> lookup.note
        }

        return applyDirectChange(target, delete = true)
    }

    private suspend fun applyDirectChange(target: StickyNote, delete: Boolean): String {
        currentCoroutineContext().ensureActive()
        val outcome = if (delete) {
            store.deleteNoteFromToolChecked(target, turnDeleteBatchId)
        } else {
            store.crossOffFromTool(target)
        }
        val updated = outcome.note ?: return when (outcome.status) {
            "locked_protected" -> result("locked_protected", "该便签已被用户锁定，模型无法操作。")
            "read_required" -> result("read_required", STALE_NOTE)
            else -> result("not_found", "未找到对应的活跃或已完成便签。")
        }
        visibility.recordDirectChange(target, updated, delete)
        if (delete) onDeleted(updated, turnDeleteBatchId) else onCrossedOff(updated)
        return buildJsonObject {
            put("status", outcome.status)
            put("note_id", updated.id)
            put("content", updated.content)
            put("reason", if (delete) "已移入回收站，用户可撤回或在 14 天内恢复。" else "已划去并标记完成，用户可手动恢复。")
        }.toString()
    }

    private suspend fun showNoteBoard(args: JsonObject): String {
        val known = setOf("filter")
        val unknown = args.keys.filter { it !in known }
        if (unknown.isNotEmpty()) {
            return result(
                "invalid_arguments",
                "show_note_board 包含未支持的字段：${unknown.joinToString("、")}；允许字段：filter。",
            )
        }
        val filter = if ("filter" in args && args["filter"] !is JsonNull) {
            val prim = args["filter"] as? JsonPrimitive
            if (prim == null || !prim.isString) {
                return result("invalid_arguments", "filter 必须为字符串：active、upcoming 或 all。")
            }
            val normalized = prim.content.trim().lowercase(Locale.ROOT)
            if (normalized !in StickyNoteRules.VALID_FILTERS) {
                return result("invalid_arguments", "filter 仅支持 active、upcoming 或 all。")
            }
            normalized
        } else {
            "active"
        }

        if (shows >= MAX_SHOW) {
            return result("limit", "本轮已展示过便签板，无需重复打开。")
        }

        val state = store.read()
        val now = clock()
        val activeNotes = state.notes.filter { it.status == StickyNoteStatus.ACTIVE }
        val upcomingCount = activeNotes.count { note ->
            val due = note.dueAt
            due != null && due <= now + StickyNoteRules.UPCOMING_WINDOW_MS
        }
        shows++
        onShowBoard(filter)
        return buildJsonObject {
            put("status", "shown")
            put("filter", filter)
            put("active_count", activeNotes.size)
            put("upcoming_count", upcomingCount)
        }.toString()
    }

    private inline fun JsonObject.requireString(
        name: String,
        actionSuffix: String,
        onError: (String) -> Nothing,
    ): String {
        val elem = this[name]
        if (elem == null || elem is JsonNull) {
            onError(result("invalid_arguments", "缺少 $name；$actionSuffix。"))
        }
        val prim = elem as? JsonPrimitive
        if (prim == null || !prim.isString) {
            onError(result("invalid_arguments", "$name 必须为字符串；$actionSuffix。"))
        }
        return prim.content
    }

    private inline fun JsonObject.optionalString(
        name: String,
        actionSuffix: String,
        onError: (String) -> Nothing,
    ): String? {
        if (name !in this || this[name] is JsonNull) return null
        val prim = this[name] as? JsonPrimitive
        if (prim == null || !prim.isString) {
            onError(result("invalid_arguments", "$name 必须为字符串；$actionSuffix。"))
        }
        return prim.content
    }

    companion object {
        const val READ_NOTES = StickyNoteToolContract.READ_NOTES
        const val PROPOSE_ADD_NOTE = StickyNoteToolContract.PROPOSE_ADD_NOTE
        const val PROPOSE_EDIT_NOTE = StickyNoteToolContract.PROPOSE_EDIT_NOTE
        const val DELETE_NOTE = StickyNoteToolContract.DELETE_NOTE
        const val SHOW_NOTE_BOARD = StickyNoteToolContract.SHOW_NOTE_BOARD

        const val MAX_READS = StickyNoteToolContract.MAX_READS
        const val MAX_PROPOSALS = StickyNoteToolContract.MAX_PROPOSALS
        private const val STALE_NOTE = StickyNoteToolContract.STALE_NOTE
        const val MAX_SHOW = StickyNoteToolContract.MAX_SHOW
        const val MAX_QUERY_LENGTH = StickyNoteToolContract.MAX_QUERY_LENGTH

        const val POLICY = StickyNoteToolContract.POLICY
        internal const val IMMERSIVE_POLICY_CAUTION = StickyNoteToolContract.IMMERSIVE_POLICY_CAUTION

        /** 字节级恒定的 5 个便签工具声明列表，供 OpenAI 与 Anthropic 双协议直接使用。 */
        val DEFINITIONS: List<ToolDto> = StickyNoteToolContract.DEFINITIONS

        /** 按无痕/角色扮演/续写门控创建本轮工具会话；受限轮次返回 null（零工具声明）。 */
        fun createForTurn(
            conversationId: String,
            messageId: String,
            store: StickyNoteStore,
            memoryPaused: Boolean?,
            roleplay: Boolean,
            isContinuation: Boolean = false,
            preseededContext: StickyNoteContextPayload = StickyNoteContextPayload(),
            onProposal: (PendingNoteProposal) -> Unit = {},
            onDeleted: (StickyNote, String) -> Unit = { _, _ -> },
            onShowBoard: (String) -> Unit = {},
            onStatus: ((String?) -> Unit)? = null,
            clock: () -> Long = System::currentTimeMillis,
            zone: ZoneId = ZoneId.systemDefault(),
            onCrossedOff: (StickyNote) -> Unit = {},
            immersive: Boolean = false,
        ): StickyNoteToolSession? {
            if (!StickyNoteContext.isAllowedForTurn(memoryPaused, roleplay, isContinuation)) return null
            return StickyNoteToolSession(
                conversationId = conversationId,
                messageId = messageId,
                store = store,
                preseededNotes = preseededContext.injectedNotes,
                preseededAliases = preseededContext.aliases,
                onProposal = onProposal,
                onDeleted = onDeleted,
                onCrossedOff = onCrossedOff,
                onShowBoard = onShowBoard,
                onStatus = onStatus,
                clock = clock,
                zone = zone,
                immersive = immersive,
            )
        }
    }
}
