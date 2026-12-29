package com.simplechat.app.memory

import com.simplechat.app.net.MemoryMutation
import com.simplechat.app.net.MemoryTools
import com.simplechat.app.net.ToolDto
import java.util.Collections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The model sees the complete small memory library before choosing a topic to change. */
internal class MemoryToolSession(
    private val conversationId: String,
    private val messageId: String,
    private val userText: String,
    private val read: suspend () -> MemoryState,
    private val save: suspend (MemoryWrite, List<MemoryEntry>) -> MemorySaveResult,
    private val reportError: suspend (String) -> Unit,
    private val delete: suspend (String, List<MemoryEntry>) -> MemorySaveResult = { _, _ -> MemorySaveResult("unavailable") },
    private val previousUserText: String? = null,
    private val aliasOf: ((MemoryEntry) -> String)? = null,
    private val onMutation: (MemoryMutation) -> Unit = {},
    private val writeMode: String = MemoryWriteMode.AUTO,
    private val preseededSnapshot: List<MemoryEntry>? = null,
    private val aliasResolver: ((String) -> String?)? = null,
    private val onStatus: ((String?) -> Unit)? = null,
    private val onSuggestion: ((VoiceMemoryExtractor.Candidate) -> Unit)? = null,
    private val remindersEnabled: Boolean = true,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val readOnly: Boolean = false,
    previousAssistantText: String? = null,
    private val readWarehouse: (suspend () -> MemoryWarehouseState)? = null,
    private val restore: (suspend (String) -> PromoteResult)? = null,
    private val onActiveRecalled: ((Set<String>) -> Unit)? = null,
    private val onActiveUpdated: ((String) -> Unit)? = null,
    private val immersive: Boolean = false,
    private val userDescription: String = "",
) : MemoryTools {
    private val responses = MemoryToolResponses(aliasOf, nowMs, readOnly, immersive)
    private val explicitWrite = MemoryRules.isExplicitMemoryIntent(userText, previousUserText, previousAssistantText)
    private var snapshot: List<MemoryEntry>? = preseededSnapshot
    private var visibleIds = preseededSnapshot.orEmpty().mapTo(mutableSetOf()) { it.id }
    private var snapshotVisibleToModel: Boolean = preseededSnapshot != null
    private val visibleArchiveEntries = linkedMapOf<String, WarehouseEntry>()
    private var archiveSnapshotVisibleToModel: Boolean = false
    private var inBatch: Boolean = false
    private var readCompletedInCurrentBatch: Boolean = false
    private var archiveReadCompletedInCurrentBatch: Boolean = false
    private var reads = 0
    private var saves = 0
    private var saveAttempts = 0
    private var deletes = 0
    private var deleteAttempts = 0
    private var restores = 0
    private var restoreAttempts = 0
    private val recalledOrUpdatedIds = Collections.synchronizedSet(mutableSetOf<String>())

    internal fun trackedRecalledOrUpdatedIds(): Set<String> = synchronized(recalledOrUpdatedIds) {
        recalledOrUpdatedIds.toSet()
    }

    override val cacheablePolicy: String = MemoryToolContract.buildPolicy(readOnly, writeMode, immersive)
    override val dynamicPolicy: String = ""
    override val policy: String get() = cacheablePolicy
    override val definitions: List<ToolDto> =
        if (readOnly) MemoryToolContract.READ_ONLY_DEFINITIONS else MemoryToolContract.FULL_DEFINITIONS

    override fun isReadOnly(name: String): Boolean = false

    override fun onToolBatchStart() {
        inBatch = true
        readCompletedInCurrentBatch = false
        archiveReadCompletedInCurrentBatch = false
    }

    override fun onToolBatchEnd() {
        if (readCompletedInCurrentBatch && snapshot != null) {
            snapshotVisibleToModel = true
        }
        if (archiveReadCompletedInCurrentBatch) {
            archiveSnapshotVisibleToModel = true
        }
        inBatch = false
        readCompletedInCurrentBatch = false
        archiveReadCompletedInCurrentBatch = false
    }

    override suspend fun execute(name: String, arguments: String): String {
        val args = if (arguments.isBlank()) {
            JsonObject(emptyMap())
        } else {
            try { Json.parseToJsonElement(arguments) as? JsonObject } catch (_: Exception) { null }
        } ?: return result("invalid_arguments", "工具参数必须是 JSON 对象；未执行操作。")

        if (readOnly && name != "read_memories") {
            return result("unavailable", "当前为只读记忆模式，仅可查阅记忆，未执行写入、删除或恢复。")
        }

        val statusLabel = when (name) {
            "read_memories" -> "正在查阅记忆…"
            "save_memory" -> if (writeMode == MemoryWriteMode.HYBRID && !explicitWrite) {
                "正在整理记忆建议…"
            } else {
                "正在更新记忆…"
            }
            "delete_memory" -> "正在删除记忆…"
            "restore_memory" -> "正在恢复记忆…"
            else -> null
        }
        if (statusLabel != null) onStatus?.invoke(statusLabel)
        return try {
            when (name) {
                "read_memories" -> readMemories(args)
                "save_memory" -> saveMemory(args)
                "delete_memory" -> deleteMemory(args)
                "restore_memory" -> restoreMemory(args)
                else -> result("unavailable", "未提供此工具；未保存。")
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            reportError(if (name == "read_memories") MemoryErrors.CONTEXT_FAILED else MemoryErrors.LEARN_FAILED)
            result("error", "记忆操作失败，不得声称操作成功。")
        } finally {
            if (statusLabel != null) onStatus?.invoke(null)
        }
    }

    private suspend fun readMemories(args: JsonObject): String {
        val known = setOf("query", "category", "include_archive")
        val unknown = args.keys.filter { it !in known }
        if (unknown.isNotEmpty()) {
            return result(
                "invalid_arguments",
                "read_memories 包含未支持的字段：${unknown.joinToString("、")}；允许字段：query、category、include_archive（均可省略）。",
            )
        }
        val queryFilter = if ("query" in args && args["query"] !is JsonNull) {
            val prim = args["query"] as? JsonPrimitive
            if (prim == null || !prim.isString) {
                return result("invalid_arguments", "query 必须为字符串。")
            }
            prim.content.trim().takeIf { it.isNotEmpty() }
        } else null
        val categoryFilter = if ("category" in args && args["category"] !is JsonNull) {
            val prim = args["category"] as? JsonPrimitive
            if (prim == null || !prim.isString) {
                return result("invalid_arguments", "category 必须为字符串。")
            }
            val value = prim.content.trim()
            if (value.isNotEmpty() && value !in MemoryRules.CATEGORIES && value != "daily") {
                return result("invalid_arguments", "category 仅支持 preference、profile、goal、agreement 或 daily，亦可省略。")
            }
            value.takeIf { it.isNotEmpty() }
        } else null
        val includeArchive = if ("include_archive" in args && args["include_archive"] !is JsonNull) {
            val prim = args["include_archive"] as? JsonPrimitive
            prim?.takeIf { !it.isString }?.booleanOrNull
                ?: return result("invalid_arguments", "include_archive 必须为布尔值（true 或 false）。")
        } else queryFilter != null || categoryFilter == "daily"

        if (reads++ >= MAX_READS) return result("limit", "本轮读取次数已用尽。")
        val alreadyVisible = snapshot.orEmpty().filter { it.id in visibleIds }.toSet()
        snapshot = null
        visibleIds.clear()
        snapshotVisibleToModel = false
        readCompletedInCurrentBatch = false
        if (includeArchive) {
            archiveSnapshotVisibleToModel = false
            archiveReadCompletedInCurrentBatch = false
        }
        val state = read()
        if (!state.enabled || conversationId in state.pausedConversationIds) return result("disabled", "长期记忆已关闭或本对话已暂停。")
        val warehouse = if (includeArchive) {
            val activeIds = state.entries.mapTo(HashSet(state.entries.size)) { it.id }
            MemoryWarehouseStore.deduplicateAgainstActive(readWarehouse?.invoke() ?: MemoryWarehouseState(), activeIds)
        } else null
        val search = warehouse?.let { MemoryWarehouseSearch.search(it, queryFilter, categoryFilter) }
        val isFiltered = queryFilter != null || categoryFilter != null
        val filtered = if (!isFiltered) {
            state.entries
        } else {
            state.entries.filter { entry ->
                val matchCat = categoryFilter == null ||
                    (if (entry.isAdventureMemory) "daily" else entry.category) == categoryFilter
                val matchQuery = queryFilter == null || entry.matchesRecallQuery(queryFilter)
                matchCat && matchQuery
            }
        }
        val response = responses.readResponse(
            state, filtered, isFiltered, warehouse, search, allowRestore = !readOnly && restore != null,
        )

        // Publish only successfully serialized results. Sibling tool calls cannot use these IDs yet.
        if (isFiltered && filtered.isNotEmpty()) {
            // 按分类浏览不代表逐条回忆，真正引用的条目仍由引用记录计分。
            val recalled = filtered.asSequence()
                .filterNot { it.isAdventureMemory && (queryFilter == null || queryFilter == "奇遇") }
                .mapTo(hashSetOf()) { it.id }
            if (recalled.isNotEmpty()) {
                recalledOrUpdatedIds.addAll(recalled)
                onActiveRecalled?.invoke(recalled)
            }
        }
        snapshot = state.entries
        readCompletedInCurrentBatch = inBatch
        snapshotVisibleToModel = !inBatch
        visibleIds = filtered.mapTo(mutableSetOf()) { it.id }
        state.entries.filter { it in alreadyVisible }.mapTo(visibleIds) { it.id }
        if (warehouse != null && search != null) {
            // Drop earlier hits that were edited, promoted or compressed in the meantime.
            val stillVisible = warehouse.entries.asSequence()
                .filter { visibleArchiveEntries[it.entry.id] == it }
                .map { it.entry.id }.toSet()
            visibleArchiveEntries.keys.retainAll(stillVisible)
            search.warehouseEntries.associateByTo(visibleArchiveEntries) { it.entry.id }
            archiveReadCompletedInCurrentBatch = inBatch
            archiveSnapshotVisibleToModel = !inBatch
        }
        return response
    }

    private suspend fun saveMemory(args: JsonObject): String {
        val known = setOf("content", "topic", "category", "evidence", "memory_id", "remind_at", "clear_reminder")
        val unknown = args.keys.filter { it !in known }
        if (unknown.isNotEmpty()) {
            return result(
                "invalid_arguments",
                "save_memory 包含未支持的字段：${unknown.joinToString("、")}；允许字段：content、topic、category、evidence、memory_id、remind_at、clear_reminder；未保存。",
            )
        }
        val content = args.requireString("content", "未保存") { return it }
        val topic = args.requireString("topic", "未保存") { return it }
        val category = args.requireString("category", "未保存") { return it }
        val evidence = args.requireString("evidence", "未保存") { return it }

        val rawMemoryId = if ("memory_id" in args && args["memory_id"] !is JsonNull) {
            val prim = args["memory_id"] as? JsonPrimitive
            if (prim == null || !prim.isString) {
                return result("invalid_arguments", "memory_id 必须为字符串（已有编号；新增时省略或传空）；未保存。")
            }
            prim.content.trim().takeIf { it.isNotEmpty() }
        } else null
        val aliasResolvedId = rawMemoryId?.let { id ->
            aliasResolver?.invoke(id)?.takeIf { it.isNotBlank() } ?: id
        }

        var clearReminder = false
        if ("clear_reminder" in args && args["clear_reminder"] !is JsonNull) {
            val prim = args["clear_reminder"] as? JsonPrimitive
            val boolVal = prim?.takeIf { !it.isString }?.booleanOrNull
                ?: return result("invalid_arguments", "clear_reminder 必须为布尔值（true 或 false）；未保存。")
            clearReminder = boolVal
        }

        var remindAt: Long? = null
        if ("remind_at" in args) {
            val elem = args["remind_at"]
            when {
                elem is JsonNull -> {
                    if (aliasResolvedId != null) clearReminder = true
                }
                elem is JsonPrimitive && elem.isString -> {
                    val rawRemind = elem.content.trim()
                    if (rawRemind.isEmpty()) {
                        if (aliasResolvedId != null) clearReminder = true
                    } else {
                        val parsed = MemoryReminderTime.parseIsoDateTime(rawRemind)
                            ?: return result("invalid_arguments", "remind_at 须为 YYYY-MM-DD 或 YYYY-MM-DD HH:mm 格式；未保存。")
                        val now = nowMs()
                        if (parsed <= now + MIN_REMINDER_LEAD_MS) {
                            return result(
                                "invalid_arguments",
                                "remind_at 必须是未来时间（当前时间：${MemoryReminderTime.formatDateTime(now)}）；未保存。",
                            )
                        }
                        remindAt = parsed
                    }
                }
                else -> return result("invalid_arguments", "remind_at 必须为字符串格式 YYYY-MM-DD 或 YYYY-MM-DD HH:mm；未保存。")
            }
        }
        if (clearReminder && remindAt != null) {
            return result("invalid_arguments", "不能同时设置 clear_reminder=true 和新的 remind_at；未保存。")
        }

        MemoryRules.requestRejection(userText, content, evidence, category, previousUserText)?.let {
            return result("rejected", it)
        }
        if (topic.isBlank() || topic.trim().length > MemoryRules.MAX_TOPIC_LENGTH) {
            return result("invalid_topic", "话题必须为 1–80 字。")
        }
        // Also validate the model-generated topic; it is persisted just like content.
        MemoryRules.requestRejection(userText, topic, evidence, category, previousUserText)?.let {
            return result("rejected", it)
        }

        val entries = snapshot ?: return result("read_required", "请先调用 read_memories 查重和读取完整旧条目。")
        if (!snapshotVisibleToModel) {
            return result("read_required", "请先等待 read_memories 返回结果后再决定保存或删除。")
        }

        val resolvedMemoryId = aliasResolvedId?.let { id -> resolveAgainstSnapshot(id, entries) }
        if (resolvedMemoryId != null && entries.any { it.id == resolvedMemoryId } && resolvedMemoryId !in visibleIds) {
            return result("read_required", "请读取目标记忆的完整条目再更新。")
        }

        if (saves >= MAX_MUTATIONS) return result("limit", "本轮最多完成两次记忆写入；未保存。")
        if (saveAttempts >= MAX_ATTEMPTS) return result("limit", "本轮保存尝试次数已达上限；未保存。")

        val reminderDroppedBySetting = !remindersEnabled && remindAt != null
        val effectiveRemindAt = if (remindersEnabled) remindAt else null

        if (writeMode == MemoryWriteMode.HYBRID && !explicitWrite) {
            val current = read()
            if (!current.allowsToolWrite(conversationId, writeMode)) return result("disabled", "记忆设置已更改，本轮未记录建议。")
            saveAttempts++
            val write = MemoryWrite(
                content = content,
                topic = topic,
                category = category,
                evidence = evidence,
                conversationId = conversationId,
                messageId = messageId,
                memoryId = resolvedMemoryId,
                remindAt = effectiveRemindAt,
                clearReminder = clearReminder,
                origin = MemoryOrigin.MODEL_SUGGEST,
            )
            val (_, preview) = MemoryRules.saveFromTool(current, write, entries)
            if (preview.status !in setOf("saved", "updated")) {
                return responses.saveResponse(preview, previousEntry = null, resolvedMemoryId = resolvedMemoryId, reminderDropped = false)
            }
            val targetEntry = resolvedMemoryId?.let { id -> entries.firstOrNull { it.id == id } }
            val candidate = VoiceMemoryExtractor.Candidate(
                topic = preview.entry?.topic ?: MemoryRules.cleanTopic(topic),
                category = category,
                content = preview.entry?.content ?: content.trim(),
                sourceConversationId = conversationId,
                sourceMessageId = messageId,
                existingId = targetEntry?.id,
                evidence = evidence,
                previousContent = targetEntry?.content.orEmpty(),
                origin = MemoryOrigin.MODEL_SUGGEST,
                previousEntry = targetEntry,
                remindAt = effectiveRemindAt,
                clearReminder = clearReminder,
            )
            if (userDescription.isNotBlank() && DescribedFacts(userDescription).covers(candidate)) {
                return result("already_described", "「关于我」已包含这项资料。未保存，也无需再请求确认，请继续正常回复。")
            }
            saves++
            onSuggestion?.invoke(candidate)
            return result(
                "queued_for_confirmation",
                "已转为待用户确认的记忆建议，回复完成后由用户决定是否保存；请继续正常回复，不要声称已保存。",
            )
        }

        saveAttempts++
        val previousEntry = resolvedMemoryId?.let { id -> entries.firstOrNull { it.id == id } }
        currentCoroutineContext().ensureActive()
        val write = MemoryWrite(
            content = content,
            topic = topic,
            category = category,
            evidence = evidence,
            conversationId = conversationId,
            messageId = messageId,
            memoryId = resolvedMemoryId,
            remindAt = effectiveRemindAt,
            clearReminder = clearReminder,
            origin = MemoryOrigin.MODEL_CHAT,
        )
        val saved = save(write, entries)
        saved.mutation?.let(onMutation)
        saved.entry?.let { visibleIds += it.id }
        if (saved.status == "conflict") {
            snapshot = null
            snapshotVisibleToModel = false
            readCompletedInCurrentBatch = false
        }
        val savedEntry = saved.entry
        if (saved.status in setOf("saved", "updated") && savedEntry != null) {
            saves++
            val evicted = saved.evictedEntry
            val base = if (evicted != null) {
                entries.filterNot { it.id == evicted.id }
            } else {
                entries
            }
            if (evicted != null) visibleIds -= evicted.id
            snapshot = if (base.any { it.id == savedEntry.id }) {
                base.map { if (it.id == savedEntry.id) savedEntry else it }
            } else {
                base + savedEntry
            }
            if (saved.status == "updated") {
                recalledOrUpdatedIds += savedEntry.id
                onActiveUpdated?.invoke(savedEntry.id)
            }
        }
        return responses.saveResponse(saved, previousEntry, resolvedMemoryId, reminderDroppedBySetting)
    }

    private suspend fun deleteMemory(args: JsonObject): String {
        val known = setOf("memory_id", "evidence")
        val unknown = args.keys.filter { it !in known }
        if (unknown.isNotEmpty()) {
            return result(
                "invalid_arguments",
                "delete_memory 包含未支持的字段：${unknown.joinToString("、")}；允许字段：memory_id、evidence；未删除。",
            )
        }
        val rawMemoryId = args.requireString("memory_id", "未删除") { return it }.trim()
        if (rawMemoryId.isEmpty()) return result("invalid_arguments", "缺少 memory_id；未删除。")
        val evidence = args.requireString("evidence", "未删除") { return it }

        if (writeMode == MemoryWriteMode.HYBRID && !MemoryRules.isExplicitDeleteIntent(userText, previousUserText)) {
            return result("rejected", "当前为混合确认模式，仅在用户明确要求遗忘或删除记忆时才执行删除。")
        }

        val entries = snapshot ?: return result("read_required", "请先调用 read_memories 核对已有条目编号。")
        if (!snapshotVisibleToModel) {
            return result("read_required", "请先等待 read_memories 返回结果后再决定保存或删除。")
        }

        if (deletes >= MAX_MUTATIONS) return result("limit", "本轮最多完成两次记忆删除；未删除。")
        if (deleteAttempts >= MAX_ATTEMPTS) return result("limit", "本轮删除尝试次数已达上限；未删除。")

        MemoryRules.deleteRejection(userText, evidence, previousUserText)?.let {
            return result("rejected", it)
        }

        val aliasResolvedId = aliasResolver?.invoke(rawMemoryId)?.takeIf { it.isNotBlank() } ?: rawMemoryId
        val resolvedMemoryId = resolveAgainstSnapshot(aliasResolvedId, entries)
        if (entries.any { it.id == resolvedMemoryId } && resolvedMemoryId !in visibleIds) {
            return result("read_required", "请读取目标记忆的完整条目再删除。")
        }

        deleteAttempts++
        currentCoroutineContext().ensureActive()
        val deleted = delete(resolvedMemoryId, entries)
        deleted.mutation?.let(onMutation)
        if (deleted.status == "conflict") {
            snapshot = null
            snapshotVisibleToModel = false
            readCompletedInCurrentBatch = false
        }
        if (deleted.status == "deleted" && deleted.entry != null) {
            deletes++
            visibleIds -= deleted.entry.id
            snapshot = entries.filterNot { it.id == deleted.entry.id }
        }
        return responses.deleteResponse(deleted)
    }

    private suspend fun restoreMemory(args: JsonObject): String {
        val known = setOf("memory_id", "reason")
        val unknown = args.keys.filter { it !in known }
        if (unknown.isNotEmpty()) {
            return result(
                "invalid_arguments",
                "restore_memory 包含未支持的字段：${unknown.joinToString("、")}；允许字段：memory_id、reason；未还原。",
            )
        }
        val rawMemoryId = args.requireString("memory_id", "未还原") { return it }.trim()
        if (rawMemoryId.isEmpty()) return result("invalid_arguments", "缺少 memory_id；未还原。")
        if ("reason" in args && args["reason"] !is JsonNull) {
            val prim = args["reason"] as? JsonPrimitive
            if (prim == null || !prim.isString) {
                return result("invalid_arguments", "reason 必须为字符串；未还原。")
            }
            if (prim.content.trim().length > 120) {
                return result("invalid_arguments", "reason 不能超过 120 字；未还原。")
            }
        }

        if (!archiveSnapshotVisibleToModel || !snapshotVisibleToModel) {
            return result("read_required", "请先用 read_memories 查询仓库简记，等待结果后再调用 restore_memory。")
        }

        if (restores >= MAX_RESTORES) return result("limit", "本轮最多恢复两次仓库记忆；未还原。")
        if (restoreAttempts >= MAX_RESTORE_ATTEMPTS) return result("limit", "本轮恢复尝试次数已达上限；未还原。")

        val item = visibleBrief(rawMemoryId)
            ?: return result("read_required", "请核对 read_memories 返回的仓库简记编号。压缩摘要不能恢复。")
        val resolvedId = item.entry.id
        restoreAttempts++
        if (!item.canRestoreAt(nowMs())) {
            return result("expired", "简记已满七天，仅可查阅。")
        }
        currentCoroutineContext().ensureActive()
        val promote = restore?.invoke(resolvedId) ?: PromoteResult("unavailable")
        if (promote.status == "expired" || promote.status == "not_found") {
            visibleArchiveEntries.remove(resolvedId)
            return if (promote.status == "expired") result("expired", "简记已满七天，仅可查阅。")
            else result("not_found", "简记已不存在或已压缩，无法恢复。")
        }
        promote.mutation?.let(onMutation)
        val promotedEntry = promote.entry
        val evictedEntry = promote.evictedEntry
        if (promote.status == "promoted" && promotedEntry != null) {
            restores++
            visibleArchiveEntries.remove(resolvedId)
            visibleIds += promotedEntry.id
            if (evictedEntry != null) visibleIds -= evictedEntry.id
            snapshot = snapshot?.let { current ->
                val base = if (evictedEntry != null) {
                    current.filterNot { it.id == evictedEntry.id }
                } else {
                    current
                }
                base.filterNot { it.id == promotedEntry.id } + promotedEntry
            }
            recalledOrUpdatedIds += promotedEntry.id
            onActiveUpdated?.invoke(promotedEntry.id)
        } else if (promote.status == "already_active" && promotedEntry != null) {
            visibleArchiveEntries.remove(resolvedId)
            recalledOrUpdatedIds += promotedEntry.id
            onActiveUpdated?.invoke(promotedEntry.id)
        }

        return responses.restoreResponse(promote)
    }

    private fun visibleBrief(raw: String): WarehouseEntry? {
        visibleArchiveEntries[raw]?.let { return it }
        aliasResolver?.invoke(raw)?.let { return visibleArchiveEntries[it] }
        val resolver = aliasOf ?: return null
        return visibleArchiveEntries.values.firstOrNull { resolver(it.entry).equals(raw, ignoreCase = true) }
    }

    private fun resolveAgainstSnapshot(id: String, entries: List<MemoryEntry>): String {
        if (entries.any { it.id == id }) return id
        return aliasOf?.let { resolver ->
            entries.firstOrNull { it.id in visibleIds && resolver(it).equals(id, ignoreCase = true) }?.id
        } ?: id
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

    companion object {
        private const val MAX_READS = 3
        private const val MAX_MUTATIONS = 2
        private const val MAX_ATTEMPTS = 4
        private const val MAX_RESTORES = 2
        private const val MAX_RESTORE_ATTEMPTS = 4
        private const val MIN_REMINDER_LEAD_MS = 60_000L

        private fun result(status: String, reason: String) =
            buildJsonObject { put("status", status); put("reason", reason) }.toString()
    }
}
