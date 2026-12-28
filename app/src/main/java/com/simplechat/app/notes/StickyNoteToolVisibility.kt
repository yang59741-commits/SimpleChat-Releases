package com.simplechat.app.notes

import com.simplechat.app.memory.MemoryReminderTime
import com.simplechat.app.notes.StickyNoteToolContract.MAX_QUERY_LENGTH
import com.simplechat.app.notes.StickyNoteToolContract.MAX_READS
import com.simplechat.app.notes.StickyNoteToolContract.STALE_NOTE
import com.simplechat.app.notes.StickyNoteToolContract.result
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** 可见便签、别名和批次内待发布的读取结果共享同一个状态锁。 */
internal class StickyNoteToolVisibility(
    private val store: StickyNoteStore,
    preseededNotes: List<StickyNote>,
    preseededAliases: Map<String, String>,
    private val clock: () -> Long,
    private val zone: ZoneId,
) {
    private val stateLock = Any()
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

    fun onToolBatchStart() {
        synchronized(stateLock) {
            inBatch = true
            readCompletedInCurrentBatch = false
            pendingBatchNotes.clear()
            pendingBatchAliases.clear()
        }
    }

    fun onToolBatchEnd() {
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

    suspend fun readNotes(args: JsonObject): String {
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

    fun recordDirectChange(target: StickyNote, updated: StickyNote, delete: Boolean) {
        synchronized(stateLock) {
            if (delete) {
                visibleNotes.remove(target.id)
            } else {
                visibleNotes[target.id] = updated
            }
            pendingBatchNotes.remove(target.id)
        }
    }

    sealed class TargetLookup {
        data class Found(val note: StickyNote) : TargetLookup()
        data class ReadRequired(val reason: String) : TargetLookup()
        data class NotFound(val reason: String) : TargetLookup()
    }

    fun resolveVisibleTarget(rawNoteId: String, liveNotes: List<StickyNote>): TargetLookup {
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
}
