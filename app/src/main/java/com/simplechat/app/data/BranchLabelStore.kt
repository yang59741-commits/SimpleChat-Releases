package com.simplechat.app.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Looper
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 单会话锁定的服务商与模型。 */
@Serializable
data class ConversationModelLock(
    val profileId: String,
    val modelId: String,
)

/**
 * 轻量分支元数据与单会话覆写存储（SharedPreferences + JSON，零 Room 迁移）。
 *
 * - [labels]：`messageId -> 自定义分支名`（例如「反转线」「温柔版」）；
 * - [conversationModels]：`conversationId -> 锁定的 profileId + modelId`；
 * - [conversationContextCaps]：`conversationId -> 单会话上下文档位`（0=自动，-1=模型上限，>0=手动档）；
 * - [conversationCompactionModes]：`conversationId -> 单会话压缩风格`（`AUTO` / `GENERAL` / `LITERARY`）。
 */
class BranchLabelStore(context: Context) {

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences by lazy {
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
    private val json = Json { ignoreUnknownKeys = true }
    private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val loadLock = Any()

    @Volatile
    private var loaded = false

    @Volatile
    private var pendingWriteJob: Job? = null

    private val replyProfilesCache = ConcurrentHashMap<String, String>()

    private val _labels = MutableStateFlow<Map<String, String>>(emptyMap())
    val labels: StateFlow<Map<String, String>> = _labels.asStateFlow()

    private val _conversationModels = MutableStateFlow<Map<String, ConversationModelLock>>(emptyMap())
    val conversationModels: StateFlow<Map<String, ConversationModelLock>> = _conversationModels.asStateFlow()

    private val _conversationContextCaps = MutableStateFlow<Map<String, Int>>(emptyMap())
    val conversationContextCaps: StateFlow<Map<String, Int>> = _conversationContextCaps.asStateFlow()

    private val _conversationCompactionModes = MutableStateFlow<Map<String, String>>(emptyMap())
    val conversationCompactionModes: StateFlow<Map<String, String>> = _conversationCompactionModes.asStateFlow()

    // 导入可能一次写入多条会话。观察者只需在版本变化时重新读取当前会话的时间边界。
    private val _immersiveRoleplayChanges = MutableStateFlow(0L)
    val immersiveRoleplayChanges: StateFlow<Long> = _immersiveRoleplayChanges.asStateFlow()

    init {
        persistScope.launch(Dispatchers.IO) { ensureLoaded() }
    }

    private fun ensureLoaded() {
        if (loaded) return
        synchronized(loadLock) {
            if (loaded) return
            _labels.value = readLabels()
            _conversationModels.value = readModelLocks()
            _conversationContextCaps.value = readContextCaps()
            _conversationCompactionModes.value = readCompactionModes()
            loaded = true
        }
    }

    fun labelFor(messageId: String): String? {
        ensureLoaded()
        return _labels.value[messageId]
    }

    fun setLabel(messageId: String, label: String?) {
        val next = synchronized(loadLock) {
            ensureLoaded()
            val clean = label?.trim()?.take(MAX_LABEL_LENGTH).orEmpty()
            val updated = LinkedHashMap(_labels.value)
            if (clean.isEmpty()) {
                updated.remove(messageId)
            } else {
                updated[messageId] = clean
            }
            _labels.value = updated
            updated
        }
        persistValue(KEY_LABELS) { json.encodeToString(next) }
    }

    fun replyProfile(messageId: String): String? {
        replyProfilesCache[messageId]?.let { return it.takeUnless { v -> v == MISSING_SENTINEL } }
        val stored = prefs.getString("rewrite_profile:$messageId", null)
        replyProfilesCache[messageId] = stored ?: MISSING_SENTINEL
        return stored
    }

    fun setReplyProfile(messageId: String, profileId: String) {
        replyProfilesCache[messageId] = profileId
        persistValue("rewrite_profile:$messageId") { profileId }
    }

    fun modelLockFor(conversationId: String): ConversationModelLock? {
        ensureLoaded()
        return _conversationModels.value[conversationId]
    }

    fun immersiveRoleplaySince(conversationId: String): Long? = synchronized(loadLock) {
        val key = IMMERSIVE_PREFIX + conversationId
        if (prefs.contains(key)) prefs.getLong(key, 0L) else null
    }

    fun isImmersiveRoleplay(conversationId: String): Boolean = immersiveRoleplaySince(conversationId) != null

    /** 每个会话独立写入；只有会话本身被删除时才清理。 */
    fun enableImmersiveRoleplay(conversationId: String, since: Long) {
        if (conversationId.isBlank()) return
        synchronized(loadLock) {
            val key = IMMERSIVE_PREFIX + conversationId
            if (prefs.contains(key)) return
            prefs.edit().putLong(key, since).apply()
            _immersiveRoleplayChanges.value += 1L
        }
    }

    internal fun removeDeletedConversations(ids: Collection<String>) {
        synchronized(loadLock) {
            val keys = ids.map { IMMERSIVE_PREFIX + it }.filter(prefs::contains)
            if (keys.isEmpty()) return
            val editor = prefs.edit()
            keys.forEach { editor.remove(it) }
            editor.apply()
            _immersiveRoleplayChanges.value += 1L
        }
    }

    fun setConversationModelLock(conversationId: String, profileId: String, modelId: String) {
        if (conversationId.isBlank() || profileId.isBlank() || modelId.isBlank()) return
        val next = synchronized(loadLock) {
            ensureLoaded()
            val updated = LinkedHashMap(_conversationModels.value)
            updated[conversationId] = ConversationModelLock(profileId = profileId, modelId = modelId)
            _conversationModels.value = updated
            updated
        }
        persistValue(KEY_MODEL_LOCKS) { json.encodeToString(next) }
    }

    fun clearConversationModelLock(conversationId: String) {
        val next = synchronized(loadLock) {
            ensureLoaded()
            if (conversationId !in _conversationModels.value) return
            val updated = LinkedHashMap(_conversationModels.value)
            updated.remove(conversationId)
            _conversationModels.value = updated
            updated
        }
        persistValue(KEY_MODEL_LOCKS) { json.encodeToString(next) }
    }

    /** 单会话上下文档位覆写；`null` 表示跟随全局设置。 */
    fun contextCapFor(conversationId: String): Int? {
        ensureLoaded()
        return _conversationContextCaps.value[conversationId]
    }

    /** 设置单会话上下文档位覆写；`cap == null` 表示恢复跟随全局。 */
    fun setConversationContextCap(conversationId: String, cap: Int?) {
        if (conversationId.isBlank()) return
        val next = synchronized(loadLock) {
            ensureLoaded()
            val updated = LinkedHashMap(_conversationContextCaps.value)
            if (cap == null) {
                if (updated.remove(conversationId) == null) return
            } else {
                updated[conversationId] = ContextBudget.snapCap(cap)
            }
            _conversationContextCaps.value = updated
            updated
        }
        persistValue(KEY_CONTEXT_CAPS) { json.encodeToString(next) }
    }

    /** 单会话压缩风格覆写；`null` 表示跟随全局设置。 */
    fun compactionModeFor(conversationId: String): String? {
        ensureLoaded()
        return _conversationCompactionModes.value[conversationId]
    }

    /** 设置单会话压缩风格覆写；`modeId == null` 或空白表示恢复跟随全局。 */
    fun setConversationCompactionMode(conversationId: String, modeId: String?) {
        if (conversationId.isBlank()) return
        val next = synchronized(loadLock) {
            ensureLoaded()
            val updated = LinkedHashMap(_conversationCompactionModes.value)
            val clean = modeId?.trim()?.uppercase().orEmpty()
            if (clean.isEmpty()) {
                if (updated.remove(conversationId) == null) return
            } else if (clean in VALID_COMPACTION_MODES) {
                updated[conversationId] = clean
            } else {
                return
            }
            _conversationCompactionModes.value = updated
            updated
        }
        persistValue(KEY_COMPACTION_MODES) { json.encodeToString(next) }
    }

    internal suspend fun pruneOrphans(
        hasMessage: suspend (String) -> Boolean,
        hasConversation: suspend (String) -> Boolean,
    ) {
        ensureLoaded()
        val profilePrefix = "rewrite_profile:"
        val keys = prefs.all.keys
        val replyIds = keys.filter { it.startsWith(profilePrefix) }.map { it.removePrefix(profilePrefix) }
        val immersiveIds = keys.filter { it.startsWith(IMMERSIVE_PREFIX) }.map { it.removePrefix(IMMERSIVE_PREFIX) }
        val messageIds = _labels.value.keys + replyIds
        val conversationIds = _conversationModels.value.keys + _conversationContextCaps.value.keys +
            _conversationCompactionModes.value.keys + immersiveIds
        for (id in messageIds) {
            if (hasMessage(id)) continue
            if (id in _labels.value) setLabel(id, null)
            if (id in replyIds) {
                replyProfilesCache.remove(id)
                prefs.edit().remove(profilePrefix + id).apply()
            }
        }
        val orphans = mutableListOf<String>()
        for (id in conversationIds) {
            if (hasConversation(id)) continue
            orphans += id
            clearConversationModelLock(id)
            setConversationContextCap(id, null)
            setConversationCompactionMode(id, null)
        }
        if (orphans.isNotEmpty()) removeDeletedConversations(orphans)
    }

    private fun persistValue(key: String, encode: () -> String) {
        if (isMainThread()) {
            pendingWriteJob = persistScope.launch {
                prefs.edit().putString(key, encode()).apply()
            }
        } else {
            val previous = pendingWriteJob
            if (previous?.isActive == true) {
                runBlocking { previous.join() }
            }
            prefs.edit().putString(key, encode()).apply()
        }
    }

    private fun isMainThread(): Boolean = try {
        Looper.getMainLooper()?.thread === Thread.currentThread()
    } catch (_: Throwable) {
        false
    }

    private fun readLabels(): Map<String, String> =
        prefs.getString(KEY_LABELS, null)?.let { raw ->
            runCatching { json.decodeFromString<Map<String, String>>(raw) }.getOrNull()
        }.orEmpty()

    private fun readModelLocks(): Map<String, ConversationModelLock> =
        prefs.getString(KEY_MODEL_LOCKS, null)?.let { raw ->
            runCatching { json.decodeFromString<Map<String, ConversationModelLock>>(raw) }.getOrNull()
        }.orEmpty()

    private fun readContextCaps(): Map<String, Int> =
        prefs.getString(KEY_CONTEXT_CAPS, null)?.let { raw ->
            runCatching { json.decodeFromString<Map<String, Int>>(raw) }.getOrNull()
        }.orEmpty().mapValues { (_, v) -> ContextBudget.snapCap(v) }

    private fun readCompactionModes(): Map<String, String> =
        prefs.getString(KEY_COMPACTION_MODES, null)?.let { raw ->
            runCatching { json.decodeFromString<Map<String, String>>(raw) }.getOrNull()
        }.orEmpty().filterValues { it in VALID_COMPACTION_MODES }

    companion object {
        private const val PREFS_NAME = "simplechat_branch_meta"
        private const val KEY_LABELS = "branch_labels"
        private const val KEY_MODEL_LOCKS = "conversation_model_locks"
        private const val IMMERSIVE_PREFIX = "immersive_roleplay_since:"
        private const val KEY_CONTEXT_CAPS = "conversation_context_caps"
        private const val KEY_COMPACTION_MODES = "conversation_compaction_modes"
        private const val MISSING_SENTINEL = "\u0000"
        val VALID_COMPACTION_MODES: Set<String> = setOf("AUTO", "GENERAL", "LITERARY")
        const val MAX_LABEL_LENGTH = 24
    }
}
