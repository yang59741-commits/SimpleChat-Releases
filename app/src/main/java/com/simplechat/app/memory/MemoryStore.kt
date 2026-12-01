package com.simplechat.app.memory

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import android.content.Context
import android.content.SharedPreferences
import com.simplechat.app.data.SecretBox
import com.simplechat.app.net.MemoryMutation
import java.text.Normalizer
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class MemoryEntry(
    val id: String = UUID.randomUUID().toString(),
    val content: String,
    val updatedAt: Long = System.currentTimeMillis(),
    val sourceConversationId: String = "",
    val topic: String = "",
    val category: String = "",
    val sourceMessageId: String = "",
    val evidence: String = "",
    val pinned: Boolean = false,
)

@Serializable
data class MemoryState(
    val enabled: Boolean = true,
    val entries: List<MemoryEntry> = emptyList(),
    val lastError: String = "",
    /** Current undoable tool write per ID, including deletes whose entry no longer exists. */
    val undoOperations: Map<String, String> = emptyMap(),
)

internal data class MemorySaveResult(
    val status: String,
    val entry: MemoryEntry? = null,
    val mutation: MemoryMutation? = null,
)

class MemoryStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("simplechat_memory", Context.MODE_PRIVATE)
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    val flow: Flow<MemoryState> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> if (key == "state") trySend(Unit) }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        trySend(Unit)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.map { read() }

    suspend fun read(): MemoryState = withContext(Dispatchers.IO) { mutex.withLock { readLocked() } }

    suspend fun setEnabled(enabled: Boolean) = update { it.copy(enabled = enabled) }

    suspend fun upsert(entry: MemoryEntry) = update { state ->
        val content = MemoryRules.clean(entry.content)
        val topic = MemoryRules.cleanTopic(entry.topic)
        val category = entry.category.takeIf { it in MemoryRules.CATEGORIES }.orEmpty()
        if (entry.id.isBlank()) throw AppTextException(R.string.err_memory_id_empty)
        val duplicate = state.entries.firstOrNull { it.id != entry.id && MemoryRules.key(it.content) == MemoryRules.key(content) }
        if (duplicate != null) throw AppTextException(R.string.err_memory_duplicate)
        val exists = state.entries.any { it.id == entry.id }
        if (!exists && state.entries.size >= MemoryRules.MAX_ENTRIES) throw AppTextException(R.string.err_memory_full)
        val next = entry.copy(content = content, topic = topic, category = category, updatedAt = System.currentTimeMillis())
        state.copy(entries = if (exists) state.entries.map { if (it.id == entry.id) next else it } else state.entries + next, lastError = "")
    }

    suspend fun setPinned(id: String, pinned: Boolean) = update { state ->
        state.copy(entries = state.entries.map { if (it.id == id) it.copy(pinned = pinned) else it })
    }

    internal suspend fun applyConsolidation(plan: MemoryConsolidation.Plan): Boolean = restore { state ->
        val next = plan.applyTo(state)
        (next ?: state) to (next != null)
    }

    internal suspend fun undoMutation(mutation: MemoryMutation): Boolean = restore { state ->
        val next = MemoryRules.undoMutation(state, mutation)
        (next ?: state) to (next != null)
    }

    suspend fun delete(id: String) = update { it.copy(entries = it.entries.filterNot { entry -> entry.id == id }) }
    suspend fun clear() = update { it.copy(entries = emptyList(), undoOperations = emptyMap(), lastError = "") }
    suspend fun recordError(message: String) = update { it.copy(lastError = message) }

    internal suspend fun saveFromTool(request: MemoryWrite, snapshot: List<MemoryEntry>): MemorySaveResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            val state = readLocked()
            val (next, result) = MemoryRules.saveFromTool(state, request, snapshot)
            currentCoroutineContext().ensureActive()
            if (next != state) writeLocked(next)
            result
        }
    }

    internal suspend fun deleteFromTool(memoryId: String, snapshot: List<MemoryEntry>): MemorySaveResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            val state = readLocked()
            val (next, result) = MemoryRules.deleteFromTool(state, memoryId, snapshot)
            currentCoroutineContext().ensureActive()
            if (next != state) writeLocked(next)
            result
        }
    }

    private suspend fun update(transform: (MemoryState) -> MemoryState) =
        restore { state -> transform(state) to Unit }

    /**
     * 备份恢复：在同一把锁里读本机、算合并结果、写回去（见 `PersonalArchive.mergeMemory`）。
     * 本机读不出来时抛 [AppTextException] —— 绝不能拿空状态去覆盖一份只是暂时解不开的记忆。
     */
    internal suspend fun <T> restore(plan: (MemoryState) -> Pair<MemoryState, T>): T = withContext(Dispatchers.IO) {
        mutex.withLock {
            val state = readLocked()
            val (next, result) = plan(state)
            if (next != state) writeLocked(MemoryRules.invalidateChangedReceipts(state, next))
            result
        }
    }

    private fun writeLocked(state: MemoryState) {
        val encrypted = SecretBox.encrypt(json.encodeToString(state)) ?: throw AppTextException(R.string.err_memory_encrypt_failed)
        if (!prefs.edit().putString("state", encrypted).commit()) throw AppTextException(R.string.err_memory_save_failed)
    }

    private fun readLocked(): MemoryState {
        val encrypted = prefs.getString("state", null) ?: return MemoryState()
        val plain = SecretBox.decrypt(encrypted)
        if (plain.isEmpty()) throw AppTextException(R.string.err_memory_decrypt_failed)
        return try { json.decodeFromString<MemoryState>(plain) }
        catch (_: Exception) { throw AppTextException(R.string.err_memory_read_failed) }
    }

    companion object { private val mutex = Mutex() }
}

internal data class MemoryWrite(
    val content: String,
    val topic: String,
    val category: String,
    val evidence: String,
    val conversationId: String,
    val messageId: String,
    val memoryId: String? = null,
)

internal object MemoryRules {
    const val MAX_ENTRIES = 80
    const val MAX_LENGTH = 500
    const val MAX_TOPIC_LENGTH = 80
    private val confirmation = Regex(
        """(?:是的?|对的?|好[的啊]?|嗯+|没错|确认|可以)(?:[ ,]*(?:记住(?:吧)?|请记住))?|(?:请)?记住(?:吧)?|yes(?:[ ,]please)?|yep|yeah|correct|ok(?:ay)?|please remember(?: that)?""",
    )
    val CATEGORIES = setOf("preference", "profile", "goal", "agreement")
    private val whitespace = Regex("[\\s\\p{Z}]+")
    fun key(value: String): String = value.trim().replace(whitespace, " ").uppercase(Locale.ROOT).lowercase(Locale.ROOT)
    fun clean(value: String): String {
        val result = value.trim().replace(whitespace, " ")
        if (result.isBlank() || result.length > MAX_LENGTH) throw AppTextException(R.string.err_memory_entry_length)
        return result
    }

    fun cleanTopic(value: String): String = value.trim().replace(whitespace, " ").take(MAX_TOPIC_LENGTH)

    private val punctuationPadding = Regex("\\s*([,.:;!?\"'])\\s*")

    /** NFKC + 空白折叠 + 常见中英标点与标点邻接空格归一，避免全半角或换行差异导致合法证据被误拒。 */
    internal fun normalizeForEvidence(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT)
        .replace('，', ',')
        .replace('。', '.')
        .replace('：', ':')
        .replace('；', ';')
        .replace('！', '!')
        .replace('？', '?')
        .replace('“', '"')
        .replace('”', '"')
        .replace('‘', '\'')
        .replace('’', '\'')
        .replace('、', ',')
        .replace(whitespace, " ")
        .replace(punctuationPadding, "$1")
        .trim()

    internal fun isEvidenceGrounded(evidence: String, userText: String, previousUserText: String? = null): Boolean {
        if (evidence.isBlank()) return false
        val normEvidence = normalizeForEvidence(evidence)
        if (normEvidence.isEmpty()) return false
        if (userText.contains(evidence) || normalizeForEvidence(userText).contains(normEvidence)) return true
        // Only allow referencing the immediately preceding user turn when the current turn is a short confirmation.
        val reply = normalizeForEvidence(userText).trimEnd('.', '!', ' ')
        if (!previousUserText.isNullOrBlank() && confirmation.matches(reply)) {
            return previousUserText.contains(evidence) || normalizeForEvidence(previousUserText).contains(normEvidence)
        }
        return false
    }

    fun requestRejection(
        userText: String,
        content: String,
        evidence: String,
        category: String,
        previousUserText: String? = null,
    ): String? {
        if (category !in CATEGORIES) return "仅支持长期偏好、个人资料、长期目标或约定。"
        if (content.isBlank() || content.trim().replace(whitespace, " ").length > MAX_LENGTH) return "记忆内容必须为 1–500 字。"
        if (!isEvidenceGrounded(evidence, userText, previousUserText)) return "证据必须是本轮用户消息中的原文。"
        if (evidence.length > 2000) return "请引用不超过 2000 字的直接依据。"
        if (containsCredential(content) || containsCredential(evidence)) return "不能保存密码、密钥或认证信息。"
        return null
    }

    fun deleteRejection(userText: String, evidence: String, previousUserText: String? = null): String? {
        if (!isEvidenceGrounded(evidence, userText, previousUserText)) return "证据必须是用户明确要求删除或更正的原话。"
        if (evidence.length > 2000) return "请引用不超过 2000 字的直接依据。"
        if (containsCredential(evidence)) return "不能保存密码、密钥或认证信息。"
        return null
    }

    fun containsCredential(text: String): Boolean = credential.containsMatchIn(text)

    private val credential = Regex(
        "(?i)(?:\\b(?:sk|tvly|ghp|github_pat)[-_][A-Za-z0-9_-]{8,}|" +
            "-----BEGIN [A-Z ]*PRIVATE KEY-----|" +
            "(?:password|passwd|api[_ -]?key|access[_ -]?token|密码|密钥|令牌)\\s*(?:是|为|[:：=])\\s*\\S+)",
    )

    fun saveFromTool(state: MemoryState, request: MemoryWrite, snapshot: List<MemoryEntry>): Pair<MemoryState, MemorySaveResult> {
        fun unchanged(status: String, entry: MemoryEntry? = null) = state to MemorySaveResult(status, entry)
        if (!state.enabled) return unchanged("disabled")
        val content = clean(request.content)
        val topic = request.topic.trim().replace(whitespace, " ")
        if (topic.isBlank() || topic.length > MAX_TOPIC_LENGTH) return unchanged("invalid_topic")
        val previous = request.memoryId?.let { id -> snapshot.firstOrNull { it.id == id } }
        if (request.memoryId != null) {
            if (previous == null || state.entries.firstOrNull { it.id == previous.id } != previous) return unchanged("conflict")
        } else if (state.entries != snapshot) {
            // A new topic was chosen against the full list. Re-read if that list changed.
            return unchanged("conflict")
        }
        val sameContent = state.entries.firstOrNull { key(it.content) == key(content) }
        if (sameContent != null) return unchanged("existing", sameContent)
        val sameTopic = state.entries.firstOrNull { it.id != request.memoryId && it.topic.isNotBlank() && key(it.topic) == key(topic) }
        if (sameTopic != null) return unchanged("update_required", sameTopic)
        if (previous == null && state.entries.size >= MAX_ENTRIES) return unchanged("full")
        val entry = (previous ?: MemoryEntry(content = content)).copy(
            content = content, topic = topic, category = request.category,
            evidence = request.evidence, sourceConversationId = request.conversationId,
            sourceMessageId = request.messageId, updatedAt = System.currentTimeMillis(),
        )
        val entries = if (previous == null) state.entries + entry else state.entries.map { if (it.id == entry.id) entry else it }
        return recordMutation(state, entries, if (previous == null) "saved" else "updated", entry, previous)
    }

    fun deleteFromTool(state: MemoryState, memoryId: String, snapshot: List<MemoryEntry>): Pair<MemoryState, MemorySaveResult> {
        fun unchanged(status: String, entry: MemoryEntry? = null) = state to MemorySaveResult(status, entry)
        if (!state.enabled) return unchanged("disabled")
        val previous = snapshot.firstOrNull { it.id == memoryId } ?: return unchanged("not_found")
        if (state.entries.firstOrNull { it.id == previous.id } != previous) return unchanged("conflict")
        val entries = state.entries.filterNot { it.id == memoryId }
        return recordMutation(state, entries, "deleted", previous, previous)
    }

    private fun recordMutation(
        state: MemoryState, entries: List<MemoryEntry>, action: String, entry: MemoryEntry, before: MemoryEntry?,
    ): Pair<MemoryState, MemorySaveResult> {
        val operationId = UUID.randomUUID().toString()
        val mutation = MemoryMutation(
            action = action, memoryId = entry.id, topic = entry.topic, content = entry.content, category = entry.category,
            previousContent = before?.content.orEmpty(), previousTopic = before?.topic.orEmpty(),
            previousCategory = before?.category.orEmpty(), sourceConversationId = entry.sourceConversationId,
            sourceMessageId = entry.sourceMessageId, pinned = entry.pinned, operationId = operationId, previousEntry = before,
        )
        val undoOperations = state.undoOperations.toMutableMap()
        // Keep insertion order by the latest operation, including when a live entry becomes a deletion.
        undoOperations.remove(entry.id)
        undoOperations[entry.id] = operationId
        if (action == "deleted" && undoOperations.size > MAX_ENTRIES) {
            val liveIds = entries.mapTo(HashSet()) { it.id }
            val deletedIds = undoOperations.keys.filterNot(liveIds::contains)
            deletedIds.dropLast(MAX_ENTRIES).forEach(undoOperations::remove)
        }
        val next = state.copy(entries = entries, lastError = "", undoOperations = undoOperations)
        return next to MemorySaveResult(action, entry, mutation)
    }

    fun invalidateChangedReceipts(before: MemoryState, after: MemoryState): MemoryState {
        if (after.undoOperations.isEmpty() || before.entries == after.entries) return after
        val old = before.entries.associateBy { it.id }
        val current = after.entries.associateBy { it.id }
        return after.copy(undoOperations = after.undoOperations.filterKeys { old[it] == current[it] })
    }

    fun undoMutation(state: MemoryState, mutation: MemoryMutation): MemoryState? {
        val id = mutation.memoryId
        if (!mutation.canUndo || state.undoOperations[id] != mutation.operationId) return null
        val old = mutation.previousEntry
        if (old != null && state.entries.any { it.id != id && key(it.content) == key(old.content) }) return null
        val current = state.entries.firstOrNull { it.id == id }
        val entries = when (mutation.action) {
            "saved" -> if (current != null) state.entries.filterNot { it.id == id } else return null
            "updated" -> if (current != null && old != null) state.entries.map { if (it.id == id) old else it } else return null
            "deleted" -> if (current == null && old != null && state.entries.size < MAX_ENTRIES) state.entries + old else return null
            else -> return null
        }
        return state.copy(entries = entries, undoOperations = state.undoOperations - id, lastError = "")
    }
}

/** Stable persisted codes; resource IDs and translated text are resolved only for display. */
internal object MemoryErrors {
    const val CONTEXT_FAILED = "memory.context_failed"
    const val LEARN_FAILED = "memory.learn_failed"

    fun resource(code: String): Int = when (code) {
        CONTEXT_FAILED, "长期记忆暂时无法读取，普通聊天不受影响。" -> R.string.err_memory_context_failed
        LEARN_FAILED, "长期记忆学习失败，请检查服务配置；已有记忆未删除。" -> R.string.err_memory_learn_failed
        else -> R.string.err_memory_learn_failed
    }
}
