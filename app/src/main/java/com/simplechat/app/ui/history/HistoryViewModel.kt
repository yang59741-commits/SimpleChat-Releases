package com.simplechat.app.ui.history

import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.ChatRepository
import com.simplechat.app.data.HistorySearchResult
import java.time.Instant
import java.time.ZoneId
import com.simplechat.app.data.Res
import com.simplechat.app.db.ConversationEntity
import com.simplechat.app.media.ImageGeneration
import com.simplechat.app.media.ImageGenerationState
import com.simplechat.app.media.ImageGenerationStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

// 恢复的旧会话、分支副本和已从画册删除的消息可能只剩聊天附件。
internal fun ImageGenerationState.hasStudioHistoryTarget(conversation: ConversationEntity, messageId: String?): Boolean {
    if (conversation.imageChat != true) return false
    fun matches(record: ImageGeneration): Boolean =
        record.sourceConversationId == conversation.id &&
            (messageId == null || record.sourceMessageId == messageId || record.resultMessageId == messageId)
    return records.any(::matches) || pendingRequests.any(::matches)
}

/**
 * 从生图历史记录里为每个会话选出**最早生成**的一张有效图片，用作侧边栏「生图聊天」封面。
 */
internal fun firstGeneratedImageByConversation(
    records: List<ImageGeneration>,
): Map<String, Attachment> = buildMap {
    val ordered = records
        .asSequence()
        .filter {
            it.sourceConversationId.isNotBlank() &&
                it.status == ImageGenerationStatus.SUCCEEDED &&
                it.image?.isImage == true
        }
        .sortedWith(compareBy<ImageGeneration> { it.createdAt }.thenBy { it.id })
    for (record in ordered) {
        val image = record.image ?: continue
        if (record.sourceConversationId !in this) {
            put(record.sourceConversationId, image)
        }
    }
}

/**
 * 会话列表（侧拉抽屉）的状态与管理操作。
 *
 * 列表数据直接来自 Room 的 `Flow`，因此重命名 / 置顶 / 删除会自动反映到 UI，
 * 不需要手动刷新。
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class HistoryViewModel(
    private val repository: ChatRepository,
    imageHistoryState: StateFlow<ImageGenerationState>? = null,
) : ViewModel() {

    private val queryFlow = MutableStateFlow("")

    /** 搜索关键词。空串即全量列表。 */
    var query by mutableStateOf("")
        private set

    /**
     * 抽屉列表：**全量**，不受搜索框影响。
     *
     * 搜索框只是个入口按钮（点了进搜索页），抽屉本身没有过滤态。
     */
    val conversations: StateFlow<List<ConversationEntity>> = repository.observeConversations()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val fallbackCoverCache = mutableMapOf<String, Pair<Long, Attachment?>>()

    /**
     * 每个生图会话对应的**第一张生成图**封面。
     *
     * 优先实时读取 [ImageGenerationState.records] 中该会话最早成功生成的图片；
     * 若会话来自备份恢复、分支复制或图库记录被单独删除，则按会话 `updatedAt` 缓存回落到 Room 助手消息附件查询。
     */
    val imageChatCovers: StateFlow<Map<String, Attachment>> = combine(
        conversations.map { list ->
            list.filter { it.imageChat == true }.map { it.id to it.updatedAt }
        }.distinctUntilChanged(),
        (imageHistoryState ?: flowOf(ImageGenerationState(loading = false, loaded = true)))
            .map { (it.loaded || it.error != null) to it.records }
            .distinctUntilChanged(),
    ) { imageConvs, (historySettled, records) ->
        Triple(imageConvs, historySettled, firstGeneratedImageByConversation(records))
    }.mapLatest { (imageConvs, historySettled, primary) ->
        val validIds = imageConvs.mapTo(hashSetOf()) { it.first }
        fallbackCoverCache.keys.retainAll(validIds)
        if (!historySettled) return@mapLatest primary
        buildMap {
            putAll(primary)
            for ((convId, updatedAt) in imageConvs) {
                if (convId in primary) continue
                val cached = fallbackCoverCache[convId]
                val resolved = if (cached != null && cached.first == updatedAt) {
                    cached.second
                } else {
                    repository.findFirstGeneratedImageAttachment(convId).also { found ->
                        fallbackCoverCache[convId] = updatedAt to found
                    }
                }
                if (resolved != null) {
                    put(convId, resolved)
                }
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /**
     * 搜索页结果：**标题、消息正文、文本附件或摘要同义词**命中。
     *
     * 关键词为空时立即返回空列表，非空输入轻微防抖（120ms）避免连续击键反复查库。
     */
    internal val searchResult = queryFlow
        .debounce { keyword -> if (keyword.isBlank()) 0L else 120L }
        .flatMapLatest { keyword ->
            if (keyword.isBlank()) {
                flowOf(HistorySearchResult())
            } else {
                repository.searchProgress(keyword)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HistorySearchResult())

    /** 多选模式。 */
    var selectionMode by mutableStateOf(false)
        private set

    val selectedIds = mutableStateListOf<String>()

    fun updateQuery(value: String) {
        query = value
        queryFlow.value = value
    }

    // ── 多选 ──────────────────────────────────────────────

    fun enterSelection(initialId: String) {
        selectionMode = true
        if (initialId !in selectedIds) selectedIds.add(initialId)
    }

    fun toggleSelection(id: String) {
        if (id in selectedIds) selectedIds.remove(id) else selectedIds.add(id)
    }

    fun exitSelection() {
        selectionMode = false
        selectedIds.clear()
    }

    // ── 单条操作 ──────────────────────────────────────────

    fun rename(id: String, title: String) {
        viewModelScope.launch { repository.renameConversation(id, title) }
    }

    fun togglePin(conversation: ConversationEntity) {
        viewModelScope.launch { repository.setPinned(conversation.id, !conversation.pinned) }
    }

    internal var pendingDeleteIds by mutableStateOf(emptySet<String>())
        private set
    internal var committingDeleteIds by mutableStateOf(emptySet<String>())
        private set
    internal var deletionFailed by mutableStateOf(false)
        private set
    private var deletionTimer: Job? = null

    fun delete(ids: List<String>, beforeCommit: (Set<String>) -> Unit) {
        if (ids.isEmpty()) return
        deletionFailed = false
        deletionTimer?.cancel()
        pendingDeleteIds = pendingDeleteIds + ids
        exitSelection()
        deletionTimer = viewModelScope.launch {
            delay(5_000)
            val batch = pendingDeleteIds
            deletionTimer = null
            committingDeleteIds = committingDeleteIds + batch
            pendingDeleteIds = emptySet()
            try {
                beforeCommit(batch)
                repository.deleteConversations(batch.toList())
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                deletionFailed = true
            } finally {
                committingDeleteIds = committingDeleteIds - batch
            }
        }
    }

    internal fun undoDelete() {
        deletionFailed = false
        deletionTimer?.cancel()
        deletionTimer = null
        pendingDeleteIds = emptySet()
    }

    // ── 批量操作 ──────────────────────────────────────────

    fun pinSelected(pinned: Boolean) {
        val ids = selectedIds.toList()
        viewModelScope.launch {
            repository.setPinned(ids, pinned)
            exitSelection()
        }
    }

    internal fun selectVisible(ids: List<String>) {
        val allSelected = ids.all { it in selectedIds }
        selectedIds.clear()
        if (!allSelected) selectedIds.addAll(ids)
    }

    /** 首次启动播种内置预设。 */
    fun seedPresets() {
        viewModelScope.launch { repository.reconcileBuiltInPresets() }
    }

    companion object {
        fun factory(
            repository: ChatRepository,
            imageHistoryState: StateFlow<ImageGenerationState>? = null,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { HistoryViewModel(repository, imageHistoryState) }
        }
    }
}

/** 列表分组：置顶 / 今天 / 昨天 / 7 天内 / 更早。文案随界面语言取（`group_*`）。 */
enum class HistoryGroup(@StringRes private val labelRes: Int) {
    PINNED(R.string.group_pinned),
    TODAY(R.string.group_today),
    YESTERDAY(R.string.group_yesterday),
    LAST_7_DAYS(R.string.group_week),
    EARLIER(R.string.group_older),
    ;

    val label: String get() = Res.get(labelRes)
}

fun groupOf(conversation: ConversationEntity, now: Long): HistoryGroup {
    if (conversation.pinned) return HistoryGroup.PINNED
    val zone = ZoneId.systemDefault()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val date = Instant.ofEpochMilli(conversation.updatedAt).atZone(zone).toLocalDate()
    return when {
        date >= today -> HistoryGroup.TODAY
        date == today.minusDays(1) -> HistoryGroup.YESTERDAY
        date > today.minusDays(7) -> HistoryGroup.LAST_7_DAYS
        else -> HistoryGroup.EARLIER
    }
}
