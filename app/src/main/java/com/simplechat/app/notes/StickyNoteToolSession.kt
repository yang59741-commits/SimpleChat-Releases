package com.simplechat.app.notes

import com.simplechat.app.memory.MemoryReminderTime
import com.simplechat.app.net.MemoryTools
import com.simplechat.app.net.ToolDto
import java.time.Instant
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
import kotlinx.serialization.json.buildJsonArray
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
    private val stateLock = Any()

    /** 本轮全部 `delete_note` 共享同一批次 ID，聚合到单条 8 秒撤回条。 */
    val turnDeleteBatchId: String = UUID.randomUUID().toString()

    private val visibleNotes = preseededNotes.associateByTo(mutableMapOf()) { it.id }
    private val idToAlias = linkedMapOf<String, String>().apply { putAll(preseededAliases) }
    private val aliasToId = linkedMapOf<String, String>().apply {
        preseededAliases.forEach { (id, alias) -> put(alias.uppercase(Locale.ROOT), id) }
    }
    private var nextAliasNumber: Int =
        (preseededAliases.values.mapNotNull { it.removePrefix("N").removePrefix("n").toIntOrNull() }.maxOrNull() ?: 0) + 1
    private val hasPreseeded: Boolean = preseededNotes.isNotEmpty()
    private var completedRead: Boolean = false

    private var inBatch: Boolean = false
    private var readCompletedInCurrentBatch: Boolean = false
    private val pendingBatchNotes = mutableMapOf<String, StickyNote>()
    private val pendingBatchAliases = linkedMapOf<String, String>()

    private var reads = 0
    private var proposals = 0
    private var shows = 0
    private val turnAddedKeys = mutableSetOf<String>()

    override val cacheablePolicy: String = if (immersive) POLICY + IMMERSIVE_POLICY_CAUTION else POLICY
    override val dynamicPolicy: String = ""
    override val policy: String get() = cacheablePolicy
    override val definitions: List<ToolDto> = DEFINITIONS

    override fun isReadOnly(name: String): Boolean = name == READ_NOTES

    override fun onToolBatchStart() {
        synchronized(stateLock) {
            inBatch = true
            readCompletedInCurrentBatch = false
            pendingBatchNotes.clear()
            pendingBatchAliases.clear()
        }
    }

    override fun onToolBatchEnd() {
        synchronized(stateLock) {
            if (readCompletedInCurrentBatch) {
                visibleNotes += pendingBatchNotes
                aliasToId.putAll(pendingBatchAliases)
                completedRead = true
            }
            pendingBatchNotes.clear()
            pendingBatchAliases.clear()
            readCompletedInCurrentBatch = false
            inBatch = false
        }
    }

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
                READ_NOTES -> readNotes(args)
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

    private suspend fun readNotes(args: JsonObject): String {
        val known = setOf("include_done", "query")
        val unknown = args.keys.filter { it !in known }
        if (unknown.isNotEmpty()) {
            return result(
                "invalid_arguments",
                "read_notes 包含未支持的字段：${unknown.joinToString("、")}；允许字段：include_done、query。",
            )
        }
        val includeDone = if ("include_done" in args && args["include_done"] !is JsonNull) {
            val prim = args["include_done"] as? JsonPrimitive
            prim?.takeIf { !it.isString }?.booleanOrNull
                ?: return result("invalid_arguments", "include_done 必须为布尔值（true 或 false）。")
        } else {
            false
        }
        val query = if ("query" in args && args["query"] !is JsonNull) {
            val prim = args["query"] as? JsonPrimitive
            if (prim == null || !prim.isString) {
                return result("invalid_arguments", "query 必须为字符串。")
            }
            val cleaned = prim.content.trim()
            if (cleaned.length > MAX_QUERY_LENGTH) {
                return result("invalid_arguments", "query 长度不能超过 $MAX_QUERY_LENGTH 字。")
            }
            cleaned.takeIf { it.isNotEmpty() }
        } else {
            null
        }

        if (reads >= MAX_READS) {
            return result("limit", "本轮读取便签板次数已用尽。")
        }
        reads++

        val state = store.read()
        val now = clock()
        val live = state.notes.filter(StickyNoteRules::isLive)
        val activeOrdered = StickyNoteContext.orderActiveNotes(live, now)
        val doneOrdered = live
            .filter { it.status == StickyNoteStatus.DONE }
            .sortedWith(compareByDescending<StickyNote> { it.updatedAt }.thenBy { it.id })
        val candidates = if (includeDone) activeOrdered + doneOrdered else activeOrdered
        val matched = if (query == null) {
            candidates
        } else {
            candidates.filter { it.content.contains(query, ignoreCase = true) }
        }

        val assignedAliases = synchronized(stateLock) {
            val resultAliases = linkedMapOf<String, String>()
            for (note in matched) {
                val alias = idToAlias.getOrPut(note.id) { "N${nextAliasNumber++}" }
                resultAliases[note.id] = alias
                if (inBatch) {
                    pendingBatchNotes[note.id] = note
                    pendingBatchAliases[alias.uppercase(Locale.ROOT)] = note.id
                } else {
                    visibleNotes[note.id] = note
                    aliasToId[alias.uppercase(Locale.ROOT)] = note.id
                }
            }
            if (inBatch) {
                readCompletedInCurrentBatch = true
            } else {
                completedRead = true
            }
            resultAliases
        }

        return buildJsonObject {
            put("status", "ok")
            put("active_count", activeOrdered.size)
            put("done_count", doneOrdered.size)
            put(
                "notes",
                buildJsonArray {
                    matched.forEach { note ->
                        add(noteJson(note, assignedAliases[note.id].orEmpty()))
                    }
                },
            )
        }.toString()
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
        val lookup = resolveVisibleTarget(rawNoteId, live)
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
        val lookup = resolveVisibleTarget(rawNoteId, live)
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
        synchronized(stateLock) {
            if (delete) {
                visibleNotes.remove(target.id)
            } else {
                visibleNotes[target.id] = updated
            }
            pendingBatchNotes.remove(target.id)
        }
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

    private sealed class TargetLookup {
        data class Found(val note: StickyNote) : TargetLookup()
        data class ReadRequired(val reason: String) : TargetLookup()
        data class NotFound(val reason: String) : TargetLookup()
    }

    private fun resolveVisibleTarget(rawNoteId: String, liveNotes: List<StickyNote>): TargetLookup {
        val token = rawNoteId.trim()
        val upper = token.uppercase(Locale.ROOT)
        val (resolvedId, seenNote, hasVisibility) = synchronized(stateLock) {
            val id = aliasToId[upper] ?: pendingBatchAliases[upper] ?: token
            Triple(id, visibleNotes[id], hasPreseeded || completedRead)
        }
        val liveTarget = liveNotes.firstOrNull { it.id == resolvedId }
        if (seenNote == null) {
            return when {
                liveTarget != null -> TargetLookup.ReadRequired("请先调用 read_notes 并等待返回结果后再操作该便签。")
                !hasVisibility -> TargetLookup.ReadRequired("请先调用 read_notes 核对便签编号后再操作。")
                else -> TargetLookup.NotFound("未找到对应的活跃或已完成便签。")
            }
        }
        return when {
            liveTarget == null -> TargetLookup.NotFound("未找到对应的活跃或已完成便签（可能已被删除）。")
            liveTarget.contentIdentity() != seenNote.contentIdentity() -> TargetLookup.ReadRequired(STALE_NOTE)
            else -> TargetLookup.Found(seenNote)
        }
    }

    private fun noteJson(note: StickyNote, alias: String): JsonObject = buildJsonObject {
        put("note_id", note.id)
        if (alias.isNotBlank()) put("ref_id", alias)
        put("content", note.content)
        put("status", note.status.name)
        put("locked", note.locked)
        note.dueAt?.let { put("due_at", MemoryReminderTime.formatDateTime(it, zone)) }
        if (note.updatedAt > 0L) {
            put("updated_at", Instant.ofEpochMilli(note.updatedAt).atZone(zone).toLocalDate().toString())
        }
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
        const val READ_NOTES = "read_notes"
        const val PROPOSE_ADD_NOTE = "propose_add_note"
        const val PROPOSE_EDIT_NOTE = "propose_edit_note"
        const val DELETE_NOTE = "delete_note"
        const val SHOW_NOTE_BOARD = "show_note_board"

        const val MAX_READS = 2
        const val MAX_PROPOSALS = 3
        private const val STALE_NOTE = "便签已变更，请重新调用 read_notes 核对后再操作。"
        const val MAX_SHOW = 1
        const val MAX_QUERY_LENGTH = 200

        /** 积极捕获大约半年以内的未来计划与待办（提案仅弹轻量确认条），同时保留防刷屏边界与自主完成/清理规则。 */
        const val POLICY =
            "便签板专用于管理大约半年以内的短期与中期目标、阶段计划、具体待办、临时想法与日程安排；周期超过半年左右的长期目标与大方向才存入长期记忆（goal）。半年是结合语境自然判断的参考界限而非硬性日期限制，切勿把同一目标或待办重复写入便签板和长期记忆（goal）。" +
                "与极度克制的长期记忆不同，便签的新增与修改提案仅在输入区弹出轻量确认条，绝不会未经用户点击确认就静默保存——因此请更积极主动：只要用户表达了大约半年以内的具体未来计划、明确打算、近期安排、待办事项、约会或截止任务（如「打算/准备/计划/想开始/下周要/周五前/记得要/别忘了/约了/要交/要去…」或对话中共同敲定的具体下一步），无需等待用户明说「帮我记进便签」，就应主动调用 propose_add_note 提交建议。" +
                "当用户对已有活跃便签改期、更新截止时间或调整安排时，也应主动调用 propose_edit_note 提交修改建议。" +
                "填写 due_at 时，只要用户提到或隐含任何目标日期、具体时刻或截止期限（如「明天下午3点」「周五前」「下周一」「后天晚上8点」「月底」），务必结合上下文中的「当前本地时间」换算为精确的 YYYY-MM-DD 或 YYYY-MM-DD HH:mm 并填入 due_at；填写 due_at 后系统会自动开启到期弹窗提醒，切勿遗漏。" +
                "克制边界：对缺乏具体行动承诺的泛泛感慨或空想（如「好累」「好想去玩」）、纯当前问答排错、已发生的过去事件、第三方安排、密码/密钥/令牌，以及与已有活跃便签重复的内容不要提交建议。" +
                "可自主划去已完成事项（propose_edit_note 仅传 note_id 与 status=DONE），或清理不再需要的便签（delete_note 移入回收站），直接生效，无需询问，客户端自动展开侧栏展示划去动画。其他新增与编辑须等用户确认，切勿提前声称已保存或已修改。locked=true 的锁定便签禁止修改或删除。" +
                "一聊到用户的计划、安排、待办或已有便签的进度，就主动调用 show_note_board 展开侧栏；即便只是接着上文讨论、调整时间或优先级，也不用等用户要求查看。已提交便签操作时客户端会自动展开，无需重复调用。闲聊或无关的引用不展示。"

        internal const val IMMERSIVE_POLICY_CAUTION =
            "当前对话处于沉浸式角色扮演模式：调用 propose_add_note / propose_edit_note / delete_note 处理便签的写入与更新时请保持谨慎，仔细区分虚构剧情中的角色安排与用户现实生活中的真实计划、待办或截止事项，避免将纯剧情情节误写入用户的现实便签板；若用户表达了现实中的真实安排或明确要求记录，仍可正常使用便签工具。"

        private val READ_NOTES_DEFINITION = ToolDto(
            function = buildJsonObject {
                put("name", READ_NOTES)
                put("description", "读取当前便签板中的活跃或已完成便签，支持按关键词筛选；不会返回回收站中的已删除条目。")
                put(
                    "parameters",
                    buildJsonObject {
                        put("type", "object")
                        put(
                            "properties",
                            buildJsonObject {
                                put(
                                    "include_done",
                                    buildJsonObject {
                                        put("type", "boolean")
                                        put("description", "可选：是否包含已完成便签，默认 false（仅返回进行中便签）。")
                                    },
                                )
                                put(
                                    "query",
                                    buildJsonObject {
                                        put("type", "string")
                                        put("description", "可选：按便签正文关键词子串筛选（最多 200 字）；省略则返回全部匹配状态条目。")
                                    },
                                )
                            },
                        )
                        put("additionalProperties", false)
                    },
                )
            },
        )

        private val PROPOSE_ADD_NOTE_DEFINITION = ToolDto(
            function = buildJsonObject {
                put("name", PROPOSE_ADD_NOTE)
                put(
                    "description",
                    "主动提交一条新增便签的待确认建议（仅在输入区弹出轻量确认条，须用户点击确认后才保存，不会静默写入）。只要用户表达大约半年以内的具体未来计划、明确打算、待办事项、日程约会、截止任务或对话中敲定的具体下一步，无需等用户明说「帮我记进便签」即可主动调用；不要用于泛泛感慨、已发生的过去事件或与现有便签重复的内容。",
                )
                put(
                    "parameters",
                    buildJsonObject {
                        put("type", "object")
                        put(
                            "properties",
                            buildJsonObject {
                                put(
                                    "content",
                                    buildJsonObject {
                                        put("type", "string")
                                        put("description", "便签正文（大约半年以内的短期与中期目标、阶段计划、具体待办、临时想法与日程，1–300 字；简明清晰、可执行）。")
                                    },
                                )
                                put(
                                    "due_at",
                                    buildJsonObject {
                                        put("type", "string")
                                        put("description", "可选但有时间线索时务必填写：截止或目标时间，格式 YYYY-MM-DD 或 YYYY-MM-DD HH:mm。请结合「当前本地时间」将相对时间（如明天下午3点、周五前、下周一、月底）换算为精确格式；填入后会自动开启到期弹窗提醒。")
                                    },
                                )
                                put(
                                    "reason",
                                    buildJsonObject {
                                        put("type", "string")
                                        put("description", "可选：简短说明为何建议新增该便签（不超过 120 字）。")
                                    },
                                )
                            },
                        )
                        put("required", buildJsonArray { add(JsonPrimitive("content")) })
                        put("additionalProperties", false)
                    },
                )
            },
        )

        private val PROPOSE_EDIT_NOTE_DEFINITION = ToolDto(
            function = buildJsonObject {
                put("name", PROPOSE_EDIT_NOTE)
                put(
                    "description",
                    "修改已有便签。单独将状态改为 DONE 会立即划去并展开便签板，无需确认。当用户对已有活跃便签改期、更新截止时间或调整计划安排时，主动调用本工具提交修改建议（仅弹出轻量确认条，须用户确认后生效）。锁定便签禁止修改。",
                )
                put(
                    "parameters",
                    buildJsonObject {
                        put("type", "object")
                        put(
                            "properties",
                            buildJsonObject {
                                put(
                                    "note_id",
                                    buildJsonObject {
                                        put("type", "string")
                                        put("description", "要修改的便签编号（UUID 或 N 开头简短引用编号，如 N1）。")
                                    },
                                )
                                put(
                                    "content",
                                    buildJsonObject {
                                        put("type", "string")
                                        put("description", "可选：修改后的完整便签正文（1–300 字）；省略则保留原内容。")
                                    },
                                )
                                put(
                                    "status",
                                    buildJsonObject {
                                        put("type", "string")
                                        put("enum", buildJsonArray { add(JsonPrimitive("ACTIVE")); add(JsonPrimitive("DONE")) })
                                        put("description", "可选：修改状态为 ACTIVE（进行中）或 DONE（已完成）。")
                                    },
                                )
                                put(
                                    "due_at",
                                    buildJsonObject {
                                        put("type", "string")
                                        put("description", "可选：更新截止或目标时间（YYYY-MM-DD 或 YYYY-MM-DD HH:mm），请结合「当前本地时间」将相对时间换算为精确格式，填入后会自动更新到期弹窗提醒；传空串可清除截止时间。")
                                    },
                                )
                                put(
                                    "clear_due_at",
                                    buildJsonObject {
                                        put("type", "boolean")
                                        put("description", "可选：传 true 清除截止时间；不能与非空 due_at 同时传入。")
                                    },
                                )
                                put(
                                    "reason",
                                    buildJsonObject {
                                        put("type", "string")
                                        put("description", "可选：简短说明修改原因（不超过 120 字）。")
                                    },
                                )
                            },
                        )
                        put("required", buildJsonArray { add(JsonPrimitive("note_id")) })
                        put("additionalProperties", false)
                    },
                )
            },
        )

        private val DELETE_NOTE_DEFINITION = ToolDto(
            function = buildJsonObject {
                put("name", DELETE_NOTE)
                put("description", "将指定便签直接移入回收站（附带 8 秒限时撤回与 14 天回收站恢复），无需确认，自动展开侧栏。锁定便签不可删除。")
                put(
                    "parameters",
                    buildJsonObject {
                        put("type", "object")
                        put(
                            "properties",
                            buildJsonObject {
                                put(
                                    "note_id",
                                    buildJsonObject {
                                        put("type", "string")
                                        put("description", "要删除的便签编号（UUID 或 N 开头简短引用编号，如 N1）。")
                                    },
                                )
                                put(
                                    "reason",
                                    buildJsonObject {
                                        put("type", "string")
                                        put("description", "可选：简短说明删除原因（不超过 120 字）。")
                                    },
                                )
                            },
                        )
                        put("required", buildJsonArray { add(JsonPrimitive("note_id")) })
                        put("additionalProperties", false)
                    },
                )
            },
        )

        private val SHOW_NOTE_BOARD_DEFINITION = ToolDto(
            function = buildJsonObject {
                put("name", SHOW_NOTE_BOARD)
                put("description", "聊到计划、日程、具体待办或跟进已有事项时主动展示并保持侧边便签板展开，无需等用户要求查看。此操作不会修改便签。")
                put(
                    "parameters",
                    buildJsonObject {
                        put("type", "object")
                        put(
                            "properties",
                            buildJsonObject {
                                put(
                                    "filter",
                                    buildJsonObject {
                                        put("type", "string")
                                        put(
                                            "enum",
                                            buildJsonArray {
                                                add(JsonPrimitive("active"))
                                                add(JsonPrimitive("upcoming"))
                                                add(JsonPrimitive("all"))
                                            },
                                        )
                                        put("description", "可选：侧边便签板默认筛选视角（active 进行中 / upcoming 近期截止 / all 全部未删除），默认 active。")
                                    },
                                )
                            },
                        )
                        put("additionalProperties", false)
                    },
                )
            },
        )

        /** 字节级恒定的 5 个便签工具声明列表，供 OpenAI 与 Anthropic 双协议直接使用。 */
        val DEFINITIONS: List<ToolDto> = listOf(
            READ_NOTES_DEFINITION,
            PROPOSE_ADD_NOTE_DEFINITION,
            PROPOSE_EDIT_NOTE_DEFINITION,
            DELETE_NOTE_DEFINITION,
            SHOW_NOTE_BOARD_DEFINITION,
        )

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

        private fun result(status: String, reason: String): String =
            buildJsonObject {
                put("status", status)
                put("reason", reason)
            }.toString()
    }
}
