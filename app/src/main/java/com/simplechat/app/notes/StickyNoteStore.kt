package com.simplechat.app.notes

import android.content.Context
import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.SecretBox
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

internal data class ToolNoteMutationResult(
    val status: String,
    val note: StickyNote? = null,
)

/**
 * 便签板加密持久化存储（`filesDir/notes/sticky_notes.enc`）。
 *
 * - 使用 [SecretBox.encryptBytes] / [SecretBox.decryptBytes]（AndroidKeyStore AES-256-GCM 二进制直写，
 *   无 Base64 膨胀与 LRU 内存占用）；
 * - 原子临时文件替换写入（`ATOMIC_MOVE` + `REPLACE_EXISTING` 回退）；
 * - 解密或反序列化失败时严格 fail-closed 抛出 [AppTextException]，绝不以空状态覆盖磁盘；
 * - 加载、写入与每日清理均自动淘汰超过 14 天或超出 100 条上限的回收站条目。
 */
class StickyNoteStore(
    private val file: File,
    private val encryptBytes: (ByteArray) -> ByteArray? = SecretBox::encryptBytes,
    private val decryptBytes: (ByteArray) -> ByteArray? = SecretBox::decryptBytes,
    private val clock: () -> Long = System::currentTimeMillis,
    private val appContext: Context? = null,
    private val zone: ZoneId? = null,
) {
    constructor(context: Context) : this(
        file = File(context.applicationContext.filesDir, "notes/sticky_notes.enc"),
        appContext = context.applicationContext,
    )

    private val mutex = Mutex()
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    @Volatile
    private var cachedCiphertext: ByteArray? = null

    private val _state = MutableStateFlow(StickyNoteState())
    val flow: StateFlow<StickyNoteState> = _state.asStateFlow()

    /** 读取最新状态并自动清理已过期回收站条目；磁盘密文损坏或无法解密时 fail-closed 抛 [AppTextException]。 */
    suspend fun read(): StickyNoteState = withContext(Dispatchers.IO) {
        mutex.withLock { readLocked() }
    }

    /** 清理超过 14 天或超出 100 条上限的回收站便签，返回本次清理条数。 */
    suspend fun pruneExpiredRecycleBin(): Int = withContext(Dispatchers.IO) {
        mutex.withLock {
            val current = loadRawLocked()
            val pruned = StickyNoteRules.pruneRecycleBin(current.notes, clock())
            val removed = current.notes.size - pruned.size
            if (removed > 0) {
                currentCoroutineContext().ensureActive()
                withContext(NonCancellable) {
                    writeLocked(current, current.copy(notes = pruned))
                }
            }
            removed
        }
    }

    /** 手动新建便签（用户拥有锁权限，不受模型限制）。 */
    suspend fun createManual(
        content: String,
        colorIndex: Int? = null,
        dueAt: Long? = null,
        locked: Boolean = false,
    ): StickyNote = mutate { state ->
        val cleaned = StickyNoteRules.normalizeContent(content)
        if (cleaned.isEmpty() || cleaned.length > StickyNoteRules.MAX_CONTENT_LENGTH) {
            throw IllegalArgumentException("便签正文须为 1–${StickyNoteRules.MAX_CONTENT_LENGTH} 字")
        }
        if (StickyNoteRules.containsCredential(cleaned)) {
            throw IllegalArgumentException("便签不能保存密码、密钥或认证信息")
        }
        val live = state.notes.filter(StickyNoteRules::isLive)
        if (live.any { StickyNoteRules.contentKey(it.content) == StickyNoteRules.contentKey(cleaned) }) {
            throw IllegalArgumentException("已存在相同内容的便签")
        }
        if (live.size >= StickyNoteRules.MAX_LIVE_NOTES) {
            throw IllegalStateException("便签数量已达上限（${StickyNoteRules.MAX_LIVE_NOTES} 条）")
        }
        val now = clock()
        val id = UUID.randomUUID().toString()
        val resolvedColor = colorIndex?.let(StickyNoteRules::normalizeColorIndex)
            ?: StickyNoteRules.defaultColorIndex(live.size, id)
        val note = StickyNote(
            id = id,
            content = cleaned,
            status = StickyNoteStatus.ACTIVE,
            locked = locked,
            dueAt = dueAt,
            colorIndex = resolvedColor,
            tiltSeed = StickyNoteRules.defaultTiltSeed(id),
            createdAt = now,
            updatedAt = now,
            deletedAt = null,
            deletedBatchId = null,
        )
        state.copy(notes = state.notes + note) to note
    }

    /** 手动编辑便签（绕过模型锁定限制，仅对未删除便签生效）。 */
    suspend fun updateManual(
        id: String,
        content: String,
        colorIndex: Int? = null,
        dueAt: Long? = null,
        clearDueAt: Boolean = false,
        locked: Boolean? = null,
    ): StickyNote? = mutate { state ->
        val existing = state.notes.firstOrNull { it.id == id && StickyNoteRules.isLive(it) }
            ?: return@mutate state to null
        val cleaned = StickyNoteRules.normalizeContent(content)
        if (cleaned.isEmpty() || cleaned.length > StickyNoteRules.MAX_CONTENT_LENGTH) {
            throw IllegalArgumentException("便签正文须为 1–${StickyNoteRules.MAX_CONTENT_LENGTH} 字")
        }
        if (StickyNoteRules.containsCredential(cleaned)) {
            throw IllegalArgumentException("便签不能保存密码、密钥或认证信息")
        }
        val duplicate = state.notes.any {
            it.id != id && StickyNoteRules.isLive(it) &&
                StickyNoteRules.contentKey(it.content) == StickyNoteRules.contentKey(cleaned)
        }
        if (duplicate) {
            throw IllegalArgumentException("已存在相同内容的便签")
        }
        val nextColor = colorIndex?.let(StickyNoteRules::normalizeColorIndex) ?: existing.colorIndex
        val nextDueAt = if (clearDueAt) null else dueAt ?: existing.dueAt
        val nextLocked = locked ?: existing.locked
        if (cleaned == existing.content && nextColor == existing.colorIndex &&
            nextDueAt == existing.dueAt && nextLocked == existing.locked
        ) {
            return@mutate state to existing
        }
        val now = clock()
        val nextUpdatedAt = maxOf(now, existing.updatedAt + 1L)
        val dueChanged = nextDueAt != existing.dueAt
        val updatedBase = existing.copy(
            content = cleaned,
            colorIndex = nextColor,
            dueAt = nextDueAt,
            locked = nextLocked,
            updatedAt = nextUpdatedAt,
            remindedAt = if (dueChanged) null else existing.remindedAt,
            snoozedUntil = if (dueChanged) null else existing.snoozedUntil,
        )
        val updated = if (dueChanged) {
            updatedBase.copy(
                remindedAt = StickyNoteReminderRules.initialRemindedAtForDueChange(updatedBase, now, zone ?: ZoneId.systemDefault()),
            )
        } else {
            updatedBase
        }
        state.copy(notes = state.notes.map { if (it.id == id) updated else it }) to updated
    }

    /** 手动切换 `ACTIVE` ↔ `DONE`（用户拥有锁权限）。 */
    suspend fun toggleDone(id: String): StickyNote? = mutate { state ->
        val existing = state.notes.firstOrNull { it.id == id && StickyNoteRules.isLive(it) }
            ?: return@mutate state to null
        val nextStatus = if (existing.status == StickyNoteStatus.ACTIVE) {
            StickyNoteStatus.DONE
        } else {
            StickyNoteStatus.ACTIVE
        }
        val updated = existing.copy(
            status = nextStatus,
            updatedAt = maxOf(clock(), existing.updatedAt + 1L),
        )
        state.copy(notes = state.notes.map { if (it.id == id) updated else it }) to updated
    }

    /** 手动切换锁定状态（锁定后模型禁止修改或删除）。 */
    suspend fun toggleLocked(id: String): StickyNote? = mutate { state ->
        val existing = state.notes.firstOrNull { it.id == id && StickyNoteRules.isLive(it) }
            ?: return@mutate state to null
        val updated = existing.copy(
            locked = !existing.locked,
            updatedAt = maxOf(clock(), existing.updatedAt + 1L),
        )
        state.copy(notes = state.notes.map { if (it.id == id) updated else it }) to updated
    }

    private fun StickyNote.toRecycleBin(now: Long, batchId: String? = null) = copy(
        status = StickyNoteStatus.DELETED,
        wasDoneBeforeDelete = status == StickyNoteStatus.DONE,
        deletedAt = now,
        deletedBatchId = batchId,
        updatedAt = maxOf(now, updatedAt + 1L),
    )

    private fun StickyNote.fromRecycleBin(now: Long) = copy(
        status = if (wasDoneBeforeDelete) StickyNoteStatus.DONE else StickyNoteStatus.ACTIVE,
        wasDoneBeforeDelete = false,
        deletedAt = null,
        deletedBatchId = null,
        updatedAt = maxOf(now, updatedAt + 1L),
    )

    /** 手动移入回收站（用户拥有锁权限，可删除锁定便签）。 */
    suspend fun softDeleteManual(id: String): StickyNote? = mutate { state ->
        val existing = state.notes.firstOrNull { it.id == id && StickyNoteRules.isLive(it) }
            ?: return@mutate state to null
        val now = clock()
        val deleted = existing.toRecycleBin(now)
        state.copy(notes = state.notes.map { if (it.id == id) deleted else it }) to deleted
    }

    /** 从回收站单条恢复删除前状态；超出 60 条上限或不存在时返回 null。 */
    suspend fun restoreFromRecycleBin(id: String): StickyNote? = mutate { state ->
        val existing = state.notes.firstOrNull { it.id == id && it.status == StickyNoteStatus.DELETED }
            ?: return@mutate state to null
        if (state.notes.count(StickyNoteRules::isLive) >= StickyNoteRules.MAX_LIVE_NOTES) {
            return@mutate state to null
        }
        val now = clock()
        val restored = existing.fromRecycleBin(now)
        state.copy(notes = state.notes.map { if (it.id == id) restored else it }) to restored
    }

    /** 从回收站批量恢复指定 ID 至删除前状态，遵守 60 条活跃+已完成上限。 */
    suspend fun restoreBatch(ids: Collection<String>): List<StickyNote> {
        if (ids.isEmpty()) return emptyList()
        val targetIds = ids.toSet()
        return mutate { state ->
            var liveCount = state.notes.count(StickyNoteRules::isLive)
            val now = clock()
            val restored = mutableListOf<StickyNote>()
            val nextNotes = state.notes.map { note ->
                if (note.id in targetIds && note.status == StickyNoteStatus.DELETED &&
                    liveCount < StickyNoteRules.MAX_LIVE_NOTES
                ) {
                    liveCount++
                    note.fromRecycleBin(now).also { restored += it }
                } else {
                    note
                }
            }
            if (restored.isEmpty()) state to emptyList()
            else state.copy(notes = nextNotes) to restored
        }
    }

    /** 从回收站永久彻底删除单条便签（仅对 `DELETED` 状态生效）。 */
    suspend fun purgeFromRecycleBin(id: String): Boolean = mutate { state ->
        val exists = state.notes.any { it.id == id && it.status == StickyNoteStatus.DELETED }
        if (!exists) return@mutate state to false
        state.copy(notes = state.notes.filterNot { it.id == id && it.status == StickyNoteStatus.DELETED }) to true
    }

    /** 清空回收站中全部已软删除便签，返回永久移除的条数。 */
    suspend fun emptyRecycleBin(): Int = mutate { state ->
        val removed = state.notes.count { it.status == StickyNoteStatus.DELETED }
        if (removed == 0) return@mutate state to 0
        state.copy(notes = state.notes.filterNot { it.status == StickyNoteStatus.DELETED }) to removed
    }

    /** 将所有 `DONE` 已完成便签批量移入回收站（保留 14 天可恢复），返回清理条数。 */
    suspend fun clearDoneNotes(): Int = mutate { state ->
        val doneCount = state.notes.count { it.status == StickyNoteStatus.DONE }
        if (doneCount == 0) return@mutate state to 0
        val now = clock()
        val nextNotes = state.notes.map { note ->
            if (note.status == StickyNoteStatus.DONE) {
                note.toRecycleBin(now)
            } else {
                note
            }
        }
        state.copy(notes = nextNotes) to doneCount
    }

    /** 持久化指定会话的模型待确认提案（按 targetNoteId / 规范化正文去重，最多保留 6 条）。 */
    suspend fun queueProposals(
        conversationId: String,
        proposals: List<PendingNoteProposal>,
        canCommit: suspend () -> Boolean = { true },
    ): List<PendingNoteProposal> {
        val convId = conversationId.trim()
        if (convId.isEmpty() || proposals.isEmpty()) {
            return read().pendingProposals[convId].orEmpty()
        }
        return mutate { state ->
            if (!canCommit()) return@mutate state to state.pendingProposals[convId].orEmpty()
            val sanitized = proposals.mapNotNull { raw ->
                val cleaned = StickyNoteRules.normalizeContent(raw.proposedContent)
                if (cleaned.isEmpty() || cleaned.length > StickyNoteRules.MAX_CONTENT_LENGTH ||
                    StickyNoteRules.containsCredential(cleaned)
                ) {
                    return@mapNotNull null
                }
                raw.copy(
                    proposedContent = cleaned,
                    reason = StickyNoteRules.cleanReason(raw.reason),
                    conversationId = raw.conversationId.ifBlank { convId },
                )
            }
            if (sanitized.isEmpty()) {
                return@mutate state to state.pendingProposals[convId].orEmpty()
            }
            val next = state.withProposals(convId, sanitized)
            next to next.pendingProposals.getValue(convId)
        }
    }

    /** 请求在锁外完成。回包时用同一份最新状态校验目标、去重并入队。 */
    internal suspend fun queueExtractedProposals(
        conversationId: String,
        canCommit: suspend () -> Boolean,
        select: (StickyNoteState) -> List<PendingNoteProposal>,
    ): List<PendingNoteProposal> = mutate { state ->
        if (!canCommit()) return@mutate state to emptyList()
        val accepted = select(state)
        state.withProposals(conversationId, accepted) to accepted
    }

    private fun StickyNoteState.withProposals(
        conversationId: String,
        proposals: List<PendingNoteProposal>,
    ): StickyNoteState {
        if (proposals.isEmpty()) return this
        val merged = StickyNoteRules.mergePendingProposals(pendingProposals[conversationId].orEmpty(), proposals)
        return copy(pendingProposals = pendingProposals + (conversationId to merged))
    }

    /**
     * 用户二次确认一条模型提案并落盘。
     *
     * 强制执行：
     * - 正文长度与凭据校验（`INVALID`）；
     * - 锁保护二次核验（用户入队后锁定目标 → 拦截并移除失效提案，返回 `LOCKED`）；
     * - 乐观并发检查（目标被删除或 `updatedAt != expectedTargetUpdatedAt` → 移除失效提案，返回 `CONFLICT`）；
     * - 60 条活跃+已完成容量上限（`FULL`）与活便签重复正文检查（`DUPLICATE`）。
     */
    suspend fun confirmProposal(
        conversationId: String,
        proposalId: String,
        overrideContent: String? = null,
        overrideColorIndex: Int? = null,
        overrideDueAt: Long? = null,
        overrideClearDueAt: Boolean = false,
    ): NoteConfirmResult = mutate { state ->
        val convList = state.pendingProposals[conversationId].orEmpty()
        val proposal = convList.firstOrNull { it.id == proposalId }
            ?: return@mutate state to NoteConfirmResult.CONFLICT

        fun withoutProposal(base: StickyNoteState): StickyNoteState {
            val remaining = base.pendingProposals[conversationId].orEmpty().filterNot { it.id == proposalId }
            val nextMap = if (remaining.isEmpty()) {
                base.pendingProposals - conversationId
            } else {
                base.pendingProposals + (conversationId to remaining)
            }
            return base.copy(pendingProposals = nextMap)
        }

        val cleanedContent = StickyNoteRules.normalizeContent(overrideContent ?: proposal.proposedContent)
        if (cleanedContent.isEmpty() || cleanedContent.length > StickyNoteRules.MAX_CONTENT_LENGTH ||
            StickyNoteRules.containsCredential(cleanedContent)
        ) {
            val next = if (overrideContent == null) withoutProposal(state) else state
            return@mutate next to NoteConfirmResult.INVALID
        }

        val effectiveClearDueAt = overrideClearDueAt || (overrideDueAt == null && proposal.clearDueAt)
        val now = clock()

        when (proposal.action) {
            NoteProposalAction.ADD -> {
                val live = state.notes.filter(StickyNoteRules::isLive)
                if (live.any { StickyNoteRules.contentKey(it.content) == StickyNoteRules.contentKey(cleanedContent) }) {
                    val next = if (overrideContent == null) withoutProposal(state) else state
                    return@mutate next to NoteConfirmResult.DUPLICATE
                }
                if (live.size >= StickyNoteRules.MAX_LIVE_NOTES) {
                    return@mutate state to NoteConfirmResult.FULL
                }
                val newId = UUID.randomUUID().toString()
                val resolvedColor = overrideColorIndex?.let(StickyNoteRules::normalizeColorIndex)
                    ?: StickyNoteRules.defaultColorIndex(live.size, newId)
                val resolvedStatus = proposal.proposedStatus
                    .takeUnless { it == StickyNoteStatus.DELETED } ?: StickyNoteStatus.ACTIVE
                val resolvedDueAt = if (effectiveClearDueAt) null else overrideDueAt ?: proposal.proposedDueAt
                val created = StickyNote(
                    id = newId,
                    content = cleanedContent,
                    status = resolvedStatus,
                    locked = false,
                    dueAt = resolvedDueAt,
                    colorIndex = resolvedColor,
                    tiltSeed = StickyNoteRules.defaultTiltSeed(newId),
                    createdAt = now,
                    updatedAt = now,
                    deletedAt = null,
                    deletedBatchId = null,
                    sourceConversationId = proposal.conversationId.ifBlank { conversationId },
                    sourceMessageId = proposal.messageId,
                )
                val next = withoutProposal(state).copy(notes = state.notes + created)
                next to NoteConfirmResult.APPLIED
            }

            NoteProposalAction.EDIT -> {
                val targetId = proposal.targetNoteId
                val target = targetId?.let { id -> state.notes.firstOrNull { it.id == id } }
                if (target == null || target.status == StickyNoteStatus.DELETED) {
                    return@mutate withoutProposal(state) to NoteConfirmResult.CONFLICT
                }
                // 先于 updatedAt 冲突检查：用户入队后锁定目标会同时推进 updatedAt，必须明确返回 LOCKED。
                if (target.locked) {
                    return@mutate withoutProposal(state) to NoteConfirmResult.LOCKED
                }
                if (proposal.expectedTargetUpdatedAt != null && target.updatedAt != proposal.expectedTargetUpdatedAt) {
                    return@mutate withoutProposal(state) to NoteConfirmResult.CONFLICT
                }
                val duplicate = state.notes.any {
                    it.id != target.id && StickyNoteRules.isLive(it) &&
                        StickyNoteRules.contentKey(it.content) == StickyNoteRules.contentKey(cleanedContent)
                }
                if (duplicate) {
                    val next = if (overrideContent == null) withoutProposal(state) else state
                    return@mutate next to NoteConfirmResult.DUPLICATE
                }
                val resolvedStatus = proposal.proposedStatus
                    .takeUnless { it == StickyNoteStatus.DELETED } ?: target.status
                val resolvedDueAt = if (effectiveClearDueAt) null else overrideDueAt ?: proposal.proposedDueAt ?: target.dueAt
                val resolvedColor = overrideColorIndex?.let(StickyNoteRules::normalizeColorIndex) ?: target.colorIndex
                val dueChanged = resolvedDueAt != target.dueAt
                val updatedBase = target.copy(
                    content = cleanedContent,
                    status = resolvedStatus,
                    dueAt = resolvedDueAt,
                    colorIndex = resolvedColor,
                    updatedAt = maxOf(now, target.updatedAt + 1L),
                    remindedAt = if (dueChanged) null else target.remindedAt,
                    snoozedUntil = if (dueChanged) null else target.snoozedUntil,
                )
                val updated = if (dueChanged) {
                    updatedBase.copy(
                        remindedAt = StickyNoteReminderRules.initialRemindedAtForDueChange(updatedBase, now, zone ?: ZoneId.systemDefault()),
                    )
                } else {
                    updatedBase
                }
                val next = withoutProposal(state).copy(
                    notes = state.notes.map { if (it.id == target.id) updated else it },
                )
                next to NoteConfirmResult.APPLIED
            }
        }
    }

    /** 忽略单条待确认提案。 */
    suspend fun dismissProposal(conversationId: String, proposalId: String): Boolean = mutate { state ->
        val list = state.pendingProposals[conversationId].orEmpty()
        if (list.none { it.id == proposalId }) return@mutate state to false
        val remaining = list.filterNot { it.id == proposalId }
        val nextMap = if (remaining.isEmpty()) {
            state.pendingProposals - conversationId
        } else {
            state.pendingProposals + (conversationId to remaining)
        }
        state.copy(pendingProposals = nextMap) to true
    }

    /** 只忽略本次展示过的提案，保留折叠项和刚到达的新提案。 */
    suspend fun dismissAllProposals(conversationId: String, reviewed: Set<String>? = null): Int = mutate { state ->
        val current = state.pendingProposals[conversationId].orEmpty()
        val remaining = if (reviewed == null) emptyList() else current.filterNot { it.id in reviewed }
        if (current.size == remaining.size) return@mutate state to 0
        val next = if (remaining.isEmpty()) state.pendingProposals - conversationId
            else state.pendingProposals + (conversationId to remaining)
        state.copy(pendingProposals = next) to (current.size - remaining.size)
    }

    /**
     * 模型工具直接软删除便签并关联到当轮撤回批次 [batchId]。
     *
     * 目标不存在、已在回收站或被用户锁定时返回 `null` 且绝不修改状态。
     */
    suspend fun deleteNoteFromTool(noteId: String, batchId: String): StickyNote? {
        val note = read().notes.firstOrNull { it.id == noteId } ?: return null
        return deleteNoteFromToolChecked(note, batchId).note
    }

    internal suspend fun deleteNoteFromToolChecked(expected: StickyNote, batchId: String) =
        mutateFromTool(expected, "deleted") { note, now -> note.toRecycleBin(now, batchId) }

    internal suspend fun crossOffFromTool(expected: StickyNote) =
        mutateFromTool(expected, "completed") { note, now ->
            note.copy(status = StickyNoteStatus.DONE, updatedAt = maxOf(now, note.updatedAt + 1L))
        }

    /** 开启或关闭便签截止提醒总开关。 */
    suspend fun setRemindersEnabled(enabled: Boolean) {
        mutate { state ->
            if (state.remindersEnabled == enabled) state to Unit
            else state.copy(remindersEnabled = enabled) to Unit
        }
    }

    /**
     * 在单把存储锁内原子认领一次提醒投递（写入 `remindedAt = nowMs` 但不推进 `updatedAt`，
     * 避免触发模型待确认提案的乐观并发冲突）。
     */
    suspend fun claimReminderDelivery(
        noteId: String,
        expectedTriggerAt: Long,
        nowMs: Long = clock(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): StickyNote? = mutate { state ->
        if (!state.remindersEnabled) return@mutate state to null
        val existing = state.notes.firstOrNull { it.id == noteId && it.status == StickyNoteStatus.ACTIVE }
            ?: return@mutate state to null
        val due = StickyNoteReminderRules.latestDueMilestone(existing, nowMs, zone)
            ?: return@mutate state to null
        if (due.triggerAt != expectedTriggerAt) return@mutate state to null
        val claimed = existing.copy(remindedAt = nowMs)
        state.copy(notes = state.notes.map { if (it.id == noteId) claimed else it }) to claimed
    }

    /** 系统通知发出失败时回滚先前认领的 `remindedAt`，确保下次仍有机会触达。 */
    suspend fun rollbackReminderDelivery(
        noteId: String,
        expectedRemindedAt: Long,
        previousRemindedAt: Long? = null,
    ) {
        mutate { state ->
            val existing = state.notes.firstOrNull { it.id == noteId } ?: return@mutate state to Unit
            if (existing.remindedAt != expectedRemindedAt) return@mutate state to Unit
            val rolledBack = existing.copy(remindedAt = previousRemindedAt)
            state.copy(notes = state.notes.map { if (it.id == noteId) rolledBack else it }) to Unit
        }
    }

    /**
     * 提醒通知或弹窗中点击「30 分钟后再提醒」：
     * 写入 `snoozedUntil = snoozeUntil`（保留原 `dueAt`，不推进 `updatedAt`）。
     */
    suspend fun applyReminderSnooze(
        noteId: String,
        expectedTriggerAt: Long,
        snoozeUntil: Long,
        nowMs: Long = clock(),
        zone: ZoneId = ZoneId.systemDefault(),
        expectedUpdatedAt: Long,
    ): Boolean = mutate { state ->
        if (!state.remindersEnabled || snoozeUntil <= nowMs) return@mutate state to false
        val existing = state.notes.firstOrNull { it.id == noteId && it.status == StickyNoteStatus.ACTIVE }
            ?: return@mutate state to false
        if (!StickyNoteReminderRules.matchesDeliveredTrigger(existing, expectedTriggerAt, expectedUpdatedAt, zone)) {
            return@mutate state to false
        }
        val snoozed = existing.copy(snoozedUntil = snoozeUntil)
        state.copy(notes = state.notes.map { if (it.id == noteId) snoozed else it }) to true
    }

    /** 提醒通知或弹窗中点击「已完成」：将便签标为 `DONE` 并记录 `remindedAt = nowMs`、清除 `snoozedUntil`。 */
    suspend fun applyReminderMarkDone(
        noteId: String,
        expectedTriggerAt: Long,
        nowMs: Long = clock(),
        zone: ZoneId = ZoneId.systemDefault(),
        expectedUpdatedAt: Long,
    ): Boolean = mutate { state ->
        if (!state.remindersEnabled) return@mutate state to false
        val existing = state.notes.firstOrNull { it.id == noteId && it.status == StickyNoteStatus.ACTIVE }
            ?: return@mutate state to false
        if (!StickyNoteReminderRules.matchesDeliveredTrigger(existing, expectedTriggerAt, expectedUpdatedAt, zone)) {
            return@mutate state to false
        }
        val completed = existing.copy(
            status = StickyNoteStatus.DONE,
            remindedAt = nowMs,
            snoozedUntil = null,
            updatedAt = maxOf(nowMs, existing.updatedAt + 1L),
        )
        state.copy(notes = state.notes.map { if (it.id == noteId) completed else it }) to true
    }

    /** 读取到工具执行之间用户仍可编辑。校验和写回必须在同一把锁下完成。 */
    private suspend fun mutateFromTool(
        expected: StickyNote,
        success: String,
        change: (StickyNote, Long) -> StickyNote,
    ): ToolNoteMutationResult = mutate { state ->
        val target = state.notes.firstOrNull { it.id == expected.id && StickyNoteRules.isLive(it) }
            ?: return@mutate state to ToolNoteMutationResult("not_found")
        if (target.locked) return@mutate state to ToolNoteMutationResult("locked_protected")
        if (target.contentIdentity() != expected.contentIdentity()) {
            return@mutate state to ToolNoteMutationResult("read_required")
        }
        val updated = change(target, clock())
        val next = state.copy(notes = state.notes.map { if (it.id == target.id) updated else it })
        next to ToolNoteMutationResult(success, updated)
    }

    /** 撤回模型同一轮软删除批次（恢复匹配 [batchId] 的回收站条目至删除前状态，遵守 60 条上限）。 */
    suspend fun undoDeleteBatch(batchId: String): List<StickyNote> {
        if (batchId.isBlank()) return emptyList()
        return mutate { state ->
            var liveCount = state.notes.count(StickyNoteRules::isLive)
            val now = clock()
            val restored = mutableListOf<StickyNote>()
            val nextNotes = state.notes.map { note ->
                if (note.status == StickyNoteStatus.DELETED && note.deletedBatchId == batchId &&
                    liveCount < StickyNoteRules.MAX_LIVE_NOTES
                ) {
                    liveCount++
                    note.fromRecycleBin(now).also { restored += it }
                } else {
                    note
                }
            }
            if (restored.isEmpty()) state to emptyList()
            else state.copy(notes = nextNotes) to restored
        }
    }

    /** 消息子树删除后，只撤掉以这些消息为来源的待确认建议，保留已经确认的便签。 */
    internal suspend fun removeProposalsForMessages(ids: Set<String>) {
        if (ids.isEmpty()) return
        mutate { state ->
            val remaining = state.pendingProposals.mapValues { (_, items) ->
                items.filterNot { it.messageId in ids }
            }.filterValues { it.isNotEmpty() }
            state.copy(pendingProposals = remaining) to Unit
        }
    }

    /** 删除会话时清理关联的待确认提案（已确认的便签属于跨会话资产，保持不动）。 */
    suspend fun removeProposalsForConversations(ids: Collection<String>) {
        if (ids.isEmpty()) return
        val toRemove = ids.toSet()
        mutate { state ->
            val nextMap = state.pendingProposals - toRemove
            if (nextMap.size == state.pendingProposals.size) state to Unit
            else state.copy(pendingProposals = nextMap) to Unit
        }
    }

    /** 删除全部会话时清空所有待确认提案（已确认便签保留）。 */
    suspend fun clearAllProposals() {
        mutate { state ->
            if (state.pendingProposals.isEmpty()) state to Unit
            else state.copy(pendingProposals = emptyMap()) to Unit
        }
    }

    /** 备份恢复写回合并后的便签列表（保留现有未确认提案；磁盘无法读取时 fail-closed 抛异常）。 */
    suspend fun replaceMergedNotes(notes: List<StickyNote>) {
        mutate { state ->
            val normalized = StickyNoteRules.pruneRecycleBin(notes, clock()).map { note ->
                val color = StickyNoteRules.normalizeColorIndex(note.colorIndex)
                if (color == note.colorIndex) note else note.copy(colorIndex = color)
            }
            state.copy(notes = normalized) to Unit
        }
    }

    /** 在单把存储锁内原子执行“读取本机 → 计算合并 → 写回”，供备份导入等跨步操作使用。 */
    suspend fun <T> restore(plan: (StickyNoteState) -> Pair<StickyNoteState, T>): T = mutate { plan(it) }

    private suspend fun <T> mutate(transform: suspend (StickyNoteState) -> Pair<StickyNoteState, T>): T =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val state = readLocked()
                val (next, result) = transform(state)
                currentCoroutineContext().ensureActive()
                if (next != state) {
                    withContext(NonCancellable) {
                        writeLocked(state, next)
                    }
                }
                result
            }
        }

    private fun loadRawLocked(): StickyNoteState {
        if (!file.isFile) {
            cachedCiphertext = null
            val empty = StickyNoteState()
            _state.value = empty
            return empty
        }
        val diskBytes = try {
            file.readBytes()
        } catch (_: Exception) {
            throw AppTextException(R.string.err_file_read)
        }
        cachedCiphertext?.let { cached ->
            if (diskBytes.contentEquals(cached)) return _state.value
            cachedCiphertext = null
        }
        val plainBytes = decryptBytes(diskBytes)
            ?: throw AppTextException(R.string.err_file_read)
        val decoded = try {
            json.decodeFromString(StickyNoteState.serializer(), plainBytes.toString(Charsets.UTF_8))
        } catch (_: Exception) {
            throw AppTextException(R.string.err_file_read)
        }
        val normalizedNotes = decoded.notes.map { note ->
            val normColor = StickyNoteRules.normalizeColorIndex(note.colorIndex)
            if (normColor == note.colorIndex) note else note.copy(colorIndex = normColor)
        }
        val normalizedState = if (normalizedNotes == decoded.notes) {
            decoded
        } else {
            decoded.copy(notes = normalizedNotes)
        }
        cachedCiphertext = diskBytes
        _state.value = normalizedState
        return normalizedState
    }

    private fun readLocked(): StickyNoteState {
        val current = loadRawLocked()
        val prunedNotes = StickyNoteRules.pruneRecycleBin(current.notes, clock())
        if (prunedNotes != current.notes) {
            val next = current.copy(notes = prunedNotes)
            writeLocked(current, next)
            return next
        }
        return current
    }

    private fun writeLocked(previous: StickyNoteState, next: StickyNoteState) {
        val prunedNotes = StickyNoteRules.pruneRecycleBin(next.notes, clock()).map { note ->
            val normColor = StickyNoteRules.normalizeColorIndex(note.colorIndex)
            if (normColor == note.colorIndex) note else note.copy(colorIndex = normColor)
        }
        val persisted = if (prunedNotes == next.notes) next else next.copy(notes = prunedNotes)
        val plainBytes = json.encodeToString(StickyNoteState.serializer(), persisted).toByteArray(Charsets.UTF_8)
        val encrypted = encryptBytes(plainBytes)
            ?: throw AppTextException(R.string.error_write_failed)
        val parent = file.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw AppTextException(R.string.error_write_failed)
        }
        val stagingName = "${file.name}.${UUID.randomUUID().toString().replace("-", "")}.tmp"
        val staging = if (parent != null) File(parent, stagingName) else File(stagingName)
        try {
            staging.writeBytes(encrypted)
            moveAtomically(staging, file)
        } catch (error: Exception) {
            staging.delete()
            if (error is AppTextException) throw error
            throw AppTextException(R.string.error_write_failed)
        }
        cachedCiphertext = encrypted
        _state.value = persisted
        val context = appContext ?: return
        val nextById = persisted.notes.associateBy { it.id }
        for (old in previous.notes) {
            if (old.dueAt == null && old.snoozedUntil == null) continue
            val current = nextById[old.id]
            val invalidated = !persisted.remindersEnabled ||
                current == null ||
                current.status != StickyNoteStatus.ACTIVE ||
                current.updatedAt != old.updatedAt ||
                current.dueAt != old.dueAt ||
                current.snoozedUntil != old.snoozedUntil
            val replacedDelivery = current != null &&
                old.remindedAt != null &&
                current.remindedAt != old.remindedAt
            if (invalidated || replacedDelivery) {
                runCatching { StickyNoteReminderScheduler.dismissAllForNote(context, old.id) }
                StickyNoteReminderEvents.dismissForNote(old.id)
            }
        }
        runCatching { StickyNoteReminderScheduler.syncAsync(context) }
    }

    private fun moveAtomically(source: File, target: File) {
        try {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: Exception) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
