package com.simplechat.app.memory

import android.content.Context
import android.content.SharedPreferences
import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.LocaleHelper
import com.simplechat.app.data.SecretBox
import com.simplechat.app.net.MemoryMutation
import java.text.Normalizer
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

object MemoryWriteMode {
    const val HYBRID = "hybrid"
    const val AUTO = "auto"
    const val READ_ONLY = "read_only"

    val ALL = setOf(HYBRID, AUTO, READ_ONLY)
}

object MemoryOrigin {
    const val MODEL_CHAT = "model_chat"
    const val MODEL_SUGGEST = "model_suggest"
    const val VOICE = "voice"
    const val MANUAL = "manual"
}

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
    /** 可选的时间轻提醒时刻（epochMillis）；null = 不设主动轻触达。 */
    val remindAt: Long? = null,
    /** 上一次已触达通知的时刻；当 `remindedAt >= remindAt` 时视为该次提醒已完成。 */
    val remindedAt: Long? = null,
    val createdAt: Long = 0L,
    val origin: String = "",
)

@Serializable
data class MemoryState(
    val enabled: Boolean = true,
    val entries: List<MemoryEntry> = emptyList(),
    val lastError: String = "",
    /** Current undoable tool write per ID, including deletes whose entry no longer exists. */
    val undoOperations: Map<String, String> = emptyMap(),
    val writeMode: String = MemoryWriteMode.HYBRID,
    val remindersEnabled: Boolean = true,
    val backgroundReminderCloud: Boolean = false,
    val pausedConversationIds: Set<String> = emptySet(),
    val consolidationUndoEntries: List<MemoryEntry>? = null,
)

data class MemoryBatchSaveResult(
    val savedCount: Int,
    val firstError: String? = null,
    val processedCandidates: List<VoiceMemoryExtractor.Candidate> = emptyList(),
)

internal fun MemoryState.allowsToolWrite(conversationId: String, sessionMode: String): Boolean =
    enabled && conversationId !in pausedConversationIds && sessionMode != MemoryWriteMode.READ_ONLY &&
        (writeMode.takeIf { it in MemoryWriteMode.ALL } ?: MemoryWriteMode.HYBRID) == sessionMode

internal data class MemorySaveResult(
    val status: String,
    val entry: MemoryEntry? = null,
    val mutation: MemoryMutation? = null,
)

class MemoryStore internal constructor(
    private val prefs: SharedPreferences,
    private val encrypt: (String) -> String?,
    private val decrypt: (String) -> String,
    private val appContext: Context? = null,
) {
    constructor(context: Context) : this(
        prefs = context.applicationContext.getSharedPreferences("simplechat_memory", Context.MODE_PRIVATE),
        encrypt = SecretBox::encrypt,
        decrypt = SecretBox::decrypt,
        appContext = context.applicationContext,
    )

    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    // 初始界面无需等待读写锁，只读已确认密文对应的快照。
    @Volatile
    private var cachedState: Pair<String, MemoryState>? = null

    val flow: Flow<MemoryState> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> if (key == STATE_KEY) trySend(Unit) }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        trySend(Unit)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.map { read() }

    fun cachedStateOrNull(): MemoryState? =
        cachedState?.takeIf { (encrypted, _) -> prefs.getString(STATE_KEY, null) == encrypted }?.second

    suspend fun read(): MemoryState = withContext(Dispatchers.IO) { mutex.withLock { readLocked() } }

    suspend fun setEnabled(enabled: Boolean) = update { it.copy(enabled = enabled) }

    suspend fun setWriteMode(mode: String) {
        if (mode !in MemoryWriteMode.ALL) return
        update { if (it.writeMode == mode) it else it.copy(writeMode = mode) }
    }

    suspend fun setRemindersEnabled(enabled: Boolean) = update {
        if (it.remindersEnabled == enabled) it else it.copy(remindersEnabled = enabled)
    }

    suspend fun setBackgroundReminderCloud(enabled: Boolean) = update {
        if (it.backgroundReminderCloud == enabled) it else it.copy(backgroundReminderCloud = enabled)
    }

    suspend fun setConversationPaused(conversationId: String, paused: Boolean) {
        val id = conversationId.trim()
        if (id.isEmpty()) return
        update { state ->
            val next = if (paused) state.pausedConversationIds + id else state.pausedConversationIds - id
            if (next == state.pausedConversationIds) state else state.copy(pausedConversationIds = next)
        }
    }

    suspend fun removePausedConversations(ids: Collection<String>) {
        if (ids.isEmpty()) return
        val toRemove = ids.toSet()
        update { state ->
            val next = state.pausedConversationIds - toRemove
            if (next == state.pausedConversationIds) state else state.copy(pausedConversationIds = next)
        }
    }

    suspend fun clearPausedConversations() = update { state ->
        if (state.pausedConversationIds.isEmpty()) state else state.copy(pausedConversationIds = emptySet())
    }

    suspend fun undoConsolidation(): Boolean = restore { state ->
        val snapshot = state.consolidationUndoEntries ?: return@restore state to false
        state.copy(entries = snapshot, consolidationUndoEntries = null, lastError = "") to true
    }

    suspend fun upsert(entry: MemoryEntry, original: MemoryEntry? = null) = update { state ->
        val content = MemoryRules.clean(entry.content)
        val topic = MemoryRules.cleanTopic(entry.topic)
        val category = entry.category.takeIf { it in MemoryRules.CATEGORIES }.orEmpty()
        if (entry.id.isBlank()) throw AppTextException(R.string.err_memory_id_empty)
        val duplicate = state.entries.firstOrNull { it.id != entry.id && MemoryRules.key(it.content) == MemoryRules.key(content) }
        if (duplicate != null) throw AppTextException(R.string.err_memory_duplicate)
        val current = state.entries.firstOrNull { it.id == entry.id }
        if (current == null && state.entries.size >= MemoryRules.MAX_ENTRIES) throw AppTextException(R.string.err_memory_full)
        val preserveReminder = original != null && current != null && entry.remindAt == original.remindAt
        val now = System.currentTimeMillis()
        val createdAt = current?.createdAt?.takeIf { it > 0L }
            ?: entry.createdAt.takeIf { it > 0L }
            ?: now
        val origin = entry.origin.ifBlank {
            current?.origin?.ifBlank { MemoryOrigin.MANUAL } ?: MemoryOrigin.MANUAL
        }
        val next = entry.copy(
            content = content,
            topic = topic,
            category = category,
            updatedAt = now,
            remindAt = if (preserveReminder) current.remindAt else entry.remindAt,
            remindedAt = if (preserveReminder) current.remindedAt else entry.remindedAt,
            createdAt = createdAt,
            origin = origin,
        )
        state.copy(
            entries = if (current != null) state.entries.map { if (it.id == entry.id) next else it } else state.entries + next,
            lastError = "",
        )
    }

    internal suspend fun saveSuggestions(
        candidates: List<VoiceMemoryExtractor.Candidate>,
        origin: String,
    ): MemoryBatchSaveResult {
        return restore { initialState ->
            var state = initialState
            var savedCount = 0
            var firstError: String? = null
            val processed = mutableListOf<VoiceMemoryExtractor.Candidate>()
            for (item in candidates) {
                val (next, result) = try {
                    MemoryRules.confirmSuggestion(state, item, origin)
                } catch (error: AppTextException) {
                    if (firstError == null) firstError = resolveError(error)
                    continue
                }
                if (next != state) {
                    state = next
                    savedCount++
                    processed += item
                } else if (result.status == "existing") {
                    processed += item
                } else if (firstError == null) {
                    val error = when (result.status) {
                        "update_required" -> R.string.err_memory_duplicate
                        "full" -> R.string.err_memory_full
                        "conflict", "not_found" -> R.string.memory_consolidate_conflict
                        else -> R.string.memory_op_failed
                    }
                    firstError = resolveError(AppTextException(error))
                }
            }
            state to MemoryBatchSaveResult(savedCount, firstError, processed)
        }
    }

    suspend fun setPinned(id: String, pinned: Boolean) = update { state ->
        state.copy(entries = state.entries.map { if (it.id == id) it.copy(pinned = pinned) else it })
    }

    internal suspend fun applyReminderAction(id: String, expectedAt: Long, snooze: Boolean) = update { state ->
        if (!state.enabled || !state.remindersEnabled) return@update state
        state.copy(entries = state.entries.map { entry ->
            if (entry.id == id) MemoryReminderTime.applyAction(entry, expectedAt, snooze, System.currentTimeMillis()) else entry
        })
    }

    internal suspend fun applyConsolidation(plan: MemoryConsolidation.Plan): Boolean = restore { state ->
        val next = plan.applyTo(state)?.copy(consolidationUndoEntries = state.entries)
        (next ?: state) to (next != null)
    }

    internal suspend fun undoMutation(mutation: MemoryMutation): Boolean = restore { state ->
        val next = MemoryRules.undoMutation(state, mutation)
        (next ?: state) to (next != null)
    }

    suspend fun delete(id: String) = update { it.copy(entries = it.entries.filterNot { entry -> entry.id == id }) }
    internal suspend fun deleteStaleGoals(reviewed: List<MemoryEntry>): Int = restore { state ->
        MemoryStaleness.removeReviewed(state, reviewed, System.currentTimeMillis())
    }

    internal suspend fun keepStaleGoal(reviewed: MemoryEntry): Boolean = restore { state ->
        MemoryStaleness.keepReviewed(state, reviewed, System.currentTimeMillis())
    }

    suspend fun clear() = update {
        it.copy(entries = emptyList(), undoOperations = emptyMap(), consolidationUndoEntries = null, lastError = "")
    }

    suspend fun recordError(message: String) = update { it.copy(lastError = message) }

    internal suspend fun saveFromTool(
        request: MemoryWrite,
        snapshot: List<MemoryEntry>,
        sessionMode: String,
        onCommitted: ((MemoryMutation) -> Unit)? = null,
    ): MemorySaveResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            val state = readLocked()
            if (!state.allowsToolWrite(request.conversationId, sessionMode) ||
                (request.remindAt != null && !state.remindersEnabled)) return@withLock MemorySaveResult("disabled")
            val (next, result) = MemoryRules.saveFromTool(state, request, snapshot)
            currentCoroutineContext().ensureActive()
            if (next != state) {
                withContext(NonCancellable) {
                    writeLocked(state, next)
                    result.mutation?.let { onCommitted?.invoke(it) }
                }
            }
            result
        }
    }

    internal suspend fun deleteFromTool(
        memoryId: String,
        snapshot: List<MemoryEntry>,
        conversationId: String,
        sessionMode: String,
        onCommitted: ((MemoryMutation) -> Unit)? = null,
    ): MemorySaveResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            val state = readLocked()
            if (!state.allowsToolWrite(conversationId, sessionMode)) return@withLock MemorySaveResult("disabled")
            val (next, result) = MemoryRules.deleteFromTool(state, memoryId, snapshot)
            currentCoroutineContext().ensureActive()
            if (next != state) {
                withContext(NonCancellable) {
                    writeLocked(state, next)
                    result.mutation?.let { onCommitted?.invoke(it) }
                }
            }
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
            if (next != state) writeLocked(state, MemoryRules.invalidateChangedReceipts(state, next))
            result
        }
    }

    private fun resolveError(error: AppTextException): String = appContext?.let { context ->
        runCatching {
            val localized = LocaleHelper.localizedContext(context)
            val args = error.text.args.toTypedArray()
            if (args.isEmpty()) localized.getString(error.text.resId)
            else localized.getString(error.text.resId, *args)
        }.getOrNull()
    } ?: error.message ?: "Memory error"

    private fun writeLocked(previous: MemoryState, state: MemoryState) {
        val persisted = MemoryRules.invalidateConsolidationUndo(previous, state)
        val encrypted = encrypt(json.encodeToString(persisted)) ?: throw AppTextException(R.string.err_memory_encrypt_failed)
        if (!prefs.edit().putString(STATE_KEY, encrypted).commit()) throw AppTextException(R.string.err_memory_save_failed)
        cachedState = encrypted to persisted
        val context = appContext ?: return
        for (old in previous.entries) {
            val time = old.remindAt ?: continue
            if (MemoryReminderTime.isPendingReminder(old)) continue
            val current = state.entries.firstOrNull { it.id == old.id }
            if (!state.enabled || !state.remindersEnabled || current == null || current.remindAt != time || current.remindedAt != old.remindedAt) {
                MemoryReminderScheduler.dismissNotification(context, old.id, time)
            }
        }
        runCatching { MemoryReminderScheduler.syncAsync(context) }
    }

    private fun readLocked(): MemoryState {
        val encrypted = prefs.getString(STATE_KEY, null)
        cachedState?.let { (cachedCiphertext, state) ->
            if (encrypted == cachedCiphertext) return state
            cachedState = null
        }
        if (encrypted == null) return MemoryState()
        val plain = decrypt(encrypted)
        if (plain.isEmpty()) throw AppTextException(R.string.err_memory_decrypt_failed)
        val state = try { json.decodeFromString<MemoryState>(plain) }
        catch (_: Exception) { throw AppTextException(R.string.err_memory_read_failed) }
        cachedState = encrypted to state
        return state
    }

    companion object {
        private const val STATE_KEY = "state"
        private val mutex = Mutex()
    }
}

internal data class MemoryWrite(
    val content: String,
    val topic: String,
    val category: String,
    val evidence: String,
    val conversationId: String,
    val messageId: String,
    val memoryId: String? = null,
    val remindAt: Long? = null,
    val clearReminder: Boolean = false,
    val origin: String = MemoryOrigin.MODEL_CHAT,
)

internal object MemoryRules {
    const val MAX_ENTRIES = 80
    const val MAX_LENGTH = 500
    const val MAX_TOPIC_LENGTH = 80
    private val stickerNoise = Regex("""\[\[sticker:[^\]\r\n]+]]|[（(]\s*发送了「[^」\r\n]*」表情\s*[）)]""")
    private val trailingSentencePunctuation = Regex("""[。.!！?？]+$""")
    private val confirmation = Regex(
        """(?:是的?|对的?|好(?:的?[啊呀哒呢]?|的)|行[吧呀啊]?|嗯+|没错|确认|可以|没问题)(?:[ ,]*(?:(?:请|帮我)?(?:记住|记一下|记下来)吧?|谢谢你?|感谢))?""" +
            """|(?:请|帮我)?(?:记住|记一下|记下来)吧?""" +
            """|(?:yes|yep|yeah|sure|ok(?:ay)?|correct|go ahead|got it)(?:[ ,]*(?:please|thanks|thank you|remember(?: that)?|go ahead))?""" +
            """|please remember(?: that)?""",
    )
    private val denySaveRegex = Regex(
        "(?i)(?:不要|不用|不需要|无需|请勿|切勿|别)(?:帮我)?(?:记(?:住|下来|一下|录|进记忆|入记忆)?(?![错混漏丢恨仇挂])|记录)|" +
            "(?:不要|不用|不需要|无需|请勿|别)(?:帮我)?(?:保?存|写|放|录)[^。！？.!?\\n]{0,16}记忆|" +
            "\\b(?:don['’]?t|do\\s+not|never)\\s+(?:remember|memorize|record)(?:\\s+(?:this|that|it))?\\b|" +
            "\\b(?:don['’]?t|do\\s+not|never)\\s+(?:save|store|write|add|put|keep)\\b[^.!?\\n]{0,32}\\bmemor(?:y|ies)\\b|" +
            "\\b(?:don['’]?t|do\\s+not)\\s+save\\s+(?:this|that|it)\\b",
    )
    private val explicitDeleteRegex = Regex(
        "(?i)(?:忘掉|忘记|删掉[^。！？.!?\\n]{0,12}记忆|删除[^。！？.!?\\n]{0,12}记忆|清除[^。！？.!?\\n]{0,12}记忆|抹掉[^。！？.!?\\n]{0,12}记忆|去掉[^。！？.!?\\n]{0,12}记忆|把[^。！？.!?\\n]{0,16}记忆(?:删|清|去|忘))|" +
            "\\b(?:forget|(?:delete|remove|clear|erase)\\s+(?:this\\s+|that\\s+|the\\s+|my\\s+)?memor(?:y|ies))\\b",
    )
    private val denyDeleteRegex = Regex(
        """(?:别|不要|请勿|不用|不必)(?:帮我)?(?:忘|删|清除|抹掉|去掉)|\b(?:don't|do not|never)\s+(?:forget|delete|remove|clear|erase)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val explicitWriteOrRemindRegex = Regex(
        "(?i)(?:记住|记一下|记下来|帮我记|记到记忆|记进记忆|记入记忆|存进记忆|存入记忆|存到记忆|写进记忆|写入记忆|保存到记忆|保存进记忆|加入记忆|更新记忆|修改记忆|改一下记忆|别忘了|不要忘了|" +
            "提醒我|设(?:一个|置|定)?[^。！？.!?\\n]{0,10}提醒|定时提醒|取消[^。！？.!?\\n]{0,8}提醒|关闭[^。！？.!?\\n]{0,8}提醒|删掉?[^。！？.!?\\n]{0,8}提醒|改(?:一下|个|成)?[^。！？.!?\\n]{0,10}提醒|换(?:个|成)?[^。！？.!?\\n]{0,10}提醒|把提醒(?:改|换|取消|删))|" +
            "(?<!do\\syou\\s)(?<!did\\syou\\s)\\b(?:remember|memorize|keep\\s+in\\s+mind|note\\s+that|save\\s+(?:this\\s+|that\\s+|it\\s+)?(?:to\\s+|in\\s+)?memor(?:y|ies)|update\\s+(?:my\\s+)?memor(?:y|ies)|remind\\s+me|set\\s+(?:a\\s+)?reminder|(?:cancel|change|reschedule|clear|remove)\\s+(?:the\\s+|my\\s+|that\\s+)?reminder)\\b",
    )
    val CATEGORIES = setOf("preference", "profile", "goal", "agreement")
    private val whitespace = Regex("[\\s\\p{Z}]+")

    fun key(value: String): String {
        val collapsed = Normalizer.normalize(value, Normalizer.Form.NFKC)
            .trim()
            .replace(whitespace, " ")
        val withoutTrailingPunct = collapsed.replace(trailingSentencePunctuation, "").trimEnd().ifEmpty { collapsed }
        return withoutTrailingPunct.uppercase(Locale.ROOT).lowercase(Locale.ROOT)
    }

    fun clean(value: String): String {
        val result = value.trim().replace(whitespace, " ")
        if (result.isBlank() || result.length > MAX_LENGTH) throw AppTextException(R.string.err_memory_entry_length)
        return result
    }

    fun cleanTopic(value: String): String = value.trim().replace(whitespace, " ").take(MAX_TOPIC_LENGTH)

    internal fun stripStickerNoise(value: String): String = value.replace(stickerNoise, " ")

    private val punctuationPadding = Regex("\\s*([,.:;!?\"'])\\s*")

    /** NFKC + 去贴纸噪声 + 空白折叠 + 常见中英标点与标点邻接空格归一，避免全半角或换行差异导致合法证据被误拒。 */
    internal fun normalizeForEvidence(value: String): String = Normalizer.normalize(stripStickerNoise(value), Normalizer.Form.NFKC)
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

    internal fun isConfirmation(userText: String): Boolean {
        val reply = normalizeForEvidence(userText).trimEnd('.', '!', ' ')
        return reply.isNotEmpty() && confirmation.matches(reply)
    }

    fun deniesMemorySave(userText: String): Boolean {
        val cleaned = Normalizer.normalize(stripStickerNoise(userText), Normalizer.Form.NFKC).trim()
        return cleaned.isNotEmpty() && denySaveRegex.containsMatchIn(cleaned)
    }

    private val quotedIntentText = Regex("""“[^”]*”|「[^」]*」|『[^』]*』|"[^"]*"|‘[^’]*’|(?<!\w)'[^'\n]*'(?!\w)|\x60[^\x60]*\x60""")
    private val intentSentences = Regex("""[.!?;\n]+""")
    private val reportedSpeech = Regex("""(?:他|她|老师|同事|朋友|对方|妈妈|爸爸|有人|你刚才|我刚才)(?:曾经|之前|刚刚)?(?:说|写|问|告诉)|(?:上|里|中)(?:写着|说)|\b(?:said|says|told|asked|wrote|reads)\b""")
    private val directivePrefix = Regex(
        """^(?:(?:明天|后天|今天|下周[一二三四五六日天]?|每天|以后)(?:(?:早上|中午|下午|晚上)?[零一二两三四五六七八九十\d:点时分半]+)?)?(?:(?:请你?|麻烦你?|帮我|替我|我(?:希望|想请|想让|需要)你|你(?:能不能|可以|能)|能不能|能否|可以)(?:帮我|替我)?\s*)?(?:(?:把|将)[^,]{1,32}?)?$|^(?:(?:please|could you|can you|would you|i(?:'d like| want) you to)\s+){0,2}$""",
    )
    private val saveAction = """(?:记住|记下(?:来)?|记一下|(?:保?存|写|记|加)(?:入|进|到)(?:你的|我的)?(?:长期)?记忆|保存(?:这个|这条)?(?:偏好|记忆))"""
    private val asksToSave = Regex(
        """^(?:(?:你?(?:要不要|是否(?:需要|希望)?|需要|想让|希望|要))我(?:帮你|替你)?|要不要(?:帮你|替你)|我(?:帮你|替你|(?:可以|能|来)(?:帮你|替你)?))(?:(?:把|将)[^,]{1,32}?)?$saveAction[^,]*(?:,?(?:可以吗|好吗|好不好))?$|""" +
            """^(?:shall i|should i|may i|can i|would you like me to|do you want me to)\s+(?:remember\b|memorize\b|(?:save|store)\b.*\b(?:memory|preference|future chats)\b).*""",
    )
    private val offersToSave = Regex(
        """^(?:如果你愿意,)?我可以(?:帮你|替你)(?:(?:把|将)[^,]{1,32}?)?$saveAction[^,]*$|""" +
            """^if you(?:'d like| want),i can (?:remember\b|memorize\b|(?:save|store)\b.*\b(?:memory|preference|future chats)\b).*""",
    )

    private fun intentText(text: String): String = normalizeForEvidence(quotedIntentText.replace(text, " "))

    private fun hasDirectedCommand(text: String, actionPattern: Regex): Boolean =
        intentText(text).split(intentSentences).any { sentence ->
            !reportedSpeech.containsMatchIn(sentence) && sentence.split(',').any { raw ->
                val clause = raw.trim()
                actionPattern.findAll(clause).any { action ->
                    directivePrefix.matches(clause.substring(0, action.range.first))
                }
            }
        }

    private fun offeredToSave(text: String): Boolean {
        // Keep the question mark attached to its own clause. A different follow-up question is not consent.
        val normalized = intentText(text)
        val last = normalized.trimEnd('?', '.', '!').substringAfterLast('.').substringAfterLast('!')
            .substringAfterLast(';').substringAfterLast('?').trim()
        if (reportedSpeech.containsMatchIn(last)) return false
        if (offersToSave.matches(last)) return true
        return asksToSave.matches(last) && (normalized.endsWith('?') || last.endsWith("吗") ||
            last.endsWith("么") || last.startsWith("要不要") || last.startsWith("是否") ||
            last.startsWith("shall i ") || last.startsWith("should i ") || last.startsWith("would you like me to "))
    }

    fun isExplicitMemoryIntent(userText: String, previousUserText: String? = null, previousAssistantText: String? = null): Boolean {
        val cleaned = Normalizer.normalize(stripStickerNoise(userText), Normalizer.Form.NFKC).trim()
        if (cleaned.isEmpty()) return false
        if (deniesMemorySave(userText)) return false
        if (hasDirectedCommand(cleaned, explicitWriteOrRemindRegex)) return true
        if (!previousUserText.isNullOrBlank() && isConfirmation(userText) && !deniesMemorySave(previousUserText)) {
            return hasDirectedCommand(previousUserText, explicitWriteOrRemindRegex) ||
                (!previousAssistantText.isNullOrBlank() && offeredToSave(previousAssistantText))
        }
        return false
    }

    fun isExplicitDeleteIntent(userText: String, previousUserText: String?): Boolean {
        val source = if (isConfirmation(userText) && !previousUserText.isNullOrBlank()) previousUserText else userText
        val text = normalizeForEvidence(source)
        return !denyDeleteRegex.containsMatchIn(text) && hasDirectedCommand(source, explicitDeleteRegex)
    }

    internal fun isEvidenceGrounded(evidence: String, userText: String, previousUserText: String? = null): Boolean {
        if (evidence.isBlank()) return false
        val normEvidence = normalizeForEvidence(evidence)
        if (normEvidence.isEmpty() || normEvidence.none { it.isLetterOrDigit() }) return false
        val strippedUser = stripStickerNoise(userText)
        val normUser = normalizeForEvidence(userText)
        val matchesCurrent = strippedUser.contains(evidence) || normUser.contains(normEvidence)
        if (matchesCurrent && (normEvidence.length >= 4 || normEvidence == normUser)) return true
        // Only allow referencing the immediately preceding user turn when the current turn is a short confirmation.
        if (!previousUserText.isNullOrBlank() && isConfirmation(userText)) {
            val strippedPrev = stripStickerNoise(previousUserText)
            val normPrev = normalizeForEvidence(previousUserText)
            val matchesPrev = strippedPrev.contains(evidence) || normPrev.contains(normEvidence)
            if (matchesPrev && (normEvidence.length >= 4 || normEvidence == normPrev)) return true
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
        if (deniesMemorySave(userText)) return "用户明确表示不要保存该记忆。"
        if (!previousUserText.isNullOrBlank() && isConfirmation(userText) && deniesMemorySave(previousUserText)) {
            return "用户明确表示不要保存该记忆。"
        }
        if (category !in CATEGORIES) return "仅支持长期偏好、个人资料、长期目标或约定。"
        if (content.isBlank() || content.trim().replace(whitespace, " ").length > MAX_LENGTH) return "记忆内容必须为 1–500 字。"
        if (!isEvidenceGrounded(evidence, userText, previousUserText)) return "证据必须是本轮用户消息中的原文（至少 4 字或整句匹配）。"
        if (evidence.length > 2000) return "请引用不超过 2000 字的直接依据。"
        if (containsCredential(content) || containsCredential(evidence)) return "不能保存密码、密钥或认证信息。"
        return null
    }

    fun deleteRejection(userText: String, evidence: String, previousUserText: String? = null): String? {
        if (denyDeleteRegex.containsMatchIn(normalizeForEvidence(userText)) ||
            (isConfirmation(userText) && previousUserText != null && denyDeleteRegex.containsMatchIn(normalizeForEvidence(previousUserText)))) {
            return "用户明确要求保留记忆，未删除。"
        }
        if (!isEvidenceGrounded(evidence, userText, previousUserText)) return "证据必须是用户明确要求删除或更正的原话。"
        if (evidence.length > 2000) return "请引用不超过 2000 字的直接依据。"
        if (containsCredential(evidence)) return "不能保存密码、密钥或认证信息。"
        return null
    }

    fun containsCredential(text: String): Boolean = credential.containsMatchIn(text)

    private val credential = Regex(
        "(?i)(?:(?<![A-Za-z0-9_])(?:sk|tvly|ghp|github_pat)[-_][A-Za-z0-9_-]{8,}|" +
            "(?<![A-Za-z0-9_])(?-i:AIza[0-9A-Za-z_-]{20,}|AKIA[0-9A-Z]{16}|eyJ[A-Za-z0-9_-]{10,}\\.eyJ[A-Za-z0-9_-]{10,})|" +
            "(?<![A-Za-z0-9_])xox[baprs]-[0-9A-Za-z-]{10,}|" +
            "(?<![A-Za-z0-9_])hf_[0-9A-Za-z]{16,}|" +
            "(?<![A-Za-z0-9_])glpat-[0-9A-Za-z_-]{12,}|" +
            "(?<![A-Za-z0-9_])Bearer\\s+[A-Za-z0-9._-]{12,}|" +
            "-----BEGIN [A-Z ]*PRIVATE KEY-----|" +
            "(?:password|passwd|api[_ -]?key|access[_ -]?token|密码|口令|密钥|令牌)\\s*(?:是|为|[:：=])\\s*\\S+|" +
            "(?:密码|口令|密钥)\\s+\\S{6,}|" +
            "(?:密码|口令|密钥)[A-Za-z0-9_!@#\u0024%^&*+=.-]{6,})",
    )

    fun confirmSuggestion(
        state: MemoryState, item: VoiceMemoryExtractor.Candidate, origin: String,
    ): Pair<MemoryState, MemorySaveResult> {
        if (!state.enabled || item.sourceConversationId in state.pausedConversationIds ||
            state.writeMode == MemoryWriteMode.READ_ONLY ||
            (origin == MemoryOrigin.MODEL_SUGGEST && state.writeMode != MemoryWriteMode.HYBRID) ||
            (item.remindAt != null && !state.remindersEnabled)) return state to MemorySaveResult("disabled")
        val previous = item.existingId?.let { id -> state.entries.firstOrNull { it.id == id } }
        if (previous != null && previous.content == item.content && previous.topic == item.topic &&
            previous.category == item.category && (!item.clearReminder || previous.remindAt == null) &&
            (item.remindAt == null || item.remindAt == previous.remindAt)) {
            return state to MemorySaveResult("existing", previous)
        }
        if (item.existingId != null && (previous == null ||
                (item.previousEntry != null && item.previousEntry != previous.copy(remindedAt = item.previousEntry.remindedAt)) ||
                (item.previousContent.isNotEmpty() && item.previousContent != previous.content))) {
            return state to MemorySaveResult("conflict")
        }
        val write = MemoryWrite(
            item.content, item.topic, item.category, item.evidence.ifBlank { previous?.evidence.orEmpty() },
            item.sourceConversationId.ifBlank { previous?.sourceConversationId.orEmpty() },
            item.sourceMessageId.ifBlank { previous?.sourceMessageId.orEmpty() },
            memoryId = item.existingId, remindAt = item.remindAt, clearReminder = item.clearReminder,
            origin = origin.ifBlank { item.origin }.ifBlank { MemoryOrigin.MODEL_SUGGEST },
        )
        val (next, result) = saveFromTool(state, write, state.entries)
        if (result.status == "existing" && item.existingId != null && result.entry?.id != item.existingId) {
            return state to MemorySaveResult("conflict")
        }
        // Confirmed suggestions have no inline undo pill; keep receipts only for untouched entries.
        return next.copy(undoOperations = state.undoOperations) to result
    }

    fun saveFromTool(state: MemoryState, request: MemoryWrite, snapshot: List<MemoryEntry>): Pair<MemoryState, MemorySaveResult> {
        fun unchanged(status: String, entry: MemoryEntry? = null) = state to MemorySaveResult(status, entry)
        if (!state.enabled) return unchanged("disabled")
        val content = clean(request.content)
        val topic = request.topic.trim().replace(whitespace, " ")
        if (topic.isBlank() || topic.length > MAX_TOPIC_LENGTH) return unchanged("invalid_topic")
        val previous = request.memoryId?.let { id -> snapshot.firstOrNull { it.id == id } }
        if (request.memoryId != null) {
            if (previous == null) return unchanged("not_found")
            if (state.entries.firstOrNull { it.id == previous.id } != previous) return unchanged("conflict")
        } else if (state.entries != snapshot) {
            // A new topic was chosen against the full list. Re-read if that list changed.
            return unchanged("conflict")
        }
        val nextRemindAt = if (request.clearReminder) null else request.remindAt ?: previous?.remindAt
        val nextRemindedAt = when {
            request.clearReminder -> null
            request.remindAt != null && request.remindAt != previous?.remindAt -> null
            else -> previous?.remindedAt
        }
        val sameContent = state.entries.firstOrNull { key(it.content) == key(content) }
        if (sameContent != null) {
            if (previous == null || sameContent.id != previous.id) {
                val wantsReminderChange = (request.clearReminder && sameContent.remindAt != null) ||
                    (request.remindAt != null && request.remindAt != sameContent.remindAt)
                return if (wantsReminderChange) unchanged("update_required", sameContent)
                else unchanged("existing", sameContent)
            }
            val reminderChanged = nextRemindAt != previous.remindAt
            val topicChanged = topic != previous.topic
            val categoryChanged = request.category != previous.category
            if (!reminderChanged && !topicChanged && !categoryChanged) {
                return unchanged("existing", sameContent)
            }
        }
        val sameTopic = state.entries.firstOrNull {
            it.id != request.memoryId && it.topic.isNotBlank() && key(it.topic) == key(topic)
        }
        if (sameTopic != null) {
            val keepingOwnTopic = previous != null && previous.topic.isNotBlank() && key(previous.topic) == key(topic)
            if (!keepingOwnTopic) return unchanged("update_required", sameTopic)
        }
        if (previous == null && state.entries.size >= MAX_ENTRIES) return unchanged("full")
        val now = System.currentTimeMillis()
        val entry = (previous ?: MemoryEntry(content = content, createdAt = now)).copy(
            content = content,
            topic = topic,
            category = request.category,
            evidence = request.evidence,
            sourceConversationId = request.conversationId,
            sourceMessageId = request.messageId,
            updatedAt = now,
            remindAt = nextRemindAt,
            remindedAt = nextRemindedAt,
            createdAt = previous?.createdAt?.takeIf { it > 0L } ?: now,
            origin = request.origin.ifBlank {
                previous?.origin?.ifBlank { MemoryOrigin.MODEL_CHAT } ?: MemoryOrigin.MODEL_CHAT
            },
        )
        val entries = if (previous == null) state.entries + entry else state.entries.map { if (it.id == entry.id) entry else it }
        return recordMutation(state, entries, if (previous == null) "saved" else "updated", entry, previous)
    }

    fun deleteFromTool(state: MemoryState, memoryId: String, snapshot: List<MemoryEntry>): Pair<MemoryState, MemorySaveResult> {
        fun unchanged(status: String, entry: MemoryEntry? = null) = state to MemorySaveResult(status, entry)
        if (!state.enabled) return unchanged("disabled")
        val previous = snapshot.firstOrNull { it.id == memoryId } ?: return unchanged("not_found")
        if (state.entries.firstOrNull { it.id == previous.id } != previous) return unchanged("conflict")
        if (previous.pinned) return unchanged("pinned_protected", previous)
        val entries = state.entries.filterNot { it.id == memoryId }
        return recordMutation(state, entries, "deleted", previous, previous)
    }

    private fun recordMutation(
        state: MemoryState, entries: List<MemoryEntry>, action: String, entry: MemoryEntry, before: MemoryEntry?,
    ): Pair<MemoryState, MemorySaveResult> {
        val operationId = UUID.randomUUID().toString()
        val mutation = MemoryMutation(
            action = action,
            memoryId = entry.id,
            topic = entry.topic,
            content = entry.content,
            category = entry.category,
            previousContent = before?.content.orEmpty(),
            previousTopic = before?.topic.orEmpty(),
            previousCategory = before?.category.orEmpty(),
            sourceConversationId = entry.sourceConversationId,
            sourceMessageId = entry.sourceMessageId,
            pinned = entry.pinned,
            operationId = operationId,
            previousEntry = before,
            remindAt = entry.remindAt,
            previousRemindAt = before?.remindAt,
            evidence = entry.evidence,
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
        val old = before.entries.associateBy({ it.id }) { it.copy(remindedAt = null) }
        val current = after.entries.associateBy({ it.id }) { it.copy(remindedAt = null) }
        return after.copy(undoOperations = after.undoOperations.filterKeys { old[it] == current[it] })
    }

    fun invalidateConsolidationUndo(before: MemoryState, after: MemoryState): MemoryState =
        if (before.consolidationUndoEntries != null && before.consolidationUndoEntries == after.consolidationUndoEntries &&
            before.entries != after.entries) after.copy(consolidationUndoEntries = null) else after

    fun undoMutation(state: MemoryState, mutation: MemoryMutation): MemoryState? {
        val id = mutation.memoryId
        if (!mutation.canUndo || state.undoOperations[id] != mutation.operationId) return null
        val old = mutation.previousEntry
        if (old != null && state.entries.any { it.id != id && key(it.content) == key(old.content) }) return null
        val current = state.entries.firstOrNull { it.id == id }
        val entries = when (mutation.action) {
            "saved" -> if (current != null) state.entries.filterNot { it.id == id } else return null
            "updated" -> if (current != null && old != null) state.entries.map {
                if (it.id != id) it else if (old.remindAt == current.remindAt) old.copy(remindedAt = current.remindedAt) else old
            } else return null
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
