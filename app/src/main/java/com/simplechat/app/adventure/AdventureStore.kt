package com.simplechat.app.adventure

import android.content.Context
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 奇遇书架与剧情节点进度独立持久化存储（`filesDir/adventure/adventure_store.json`）。
 *
 * - 只保存剧本蓝图、节点访问锚点（不存正文）与结局解锁记录；
 * - 独立于 `SettingsStore`，不触碰设置助手覆盖测试；
 * - 原子写入，并发安全。
 */
class AdventureStore(
    val dir: File,
) {
    constructor(context: Context) : this(File(context.applicationContext.filesDir, "adventure"))

    private val storeFile = File(dir, STORE_FILE_NAME)
    private val coversDir = File(dir, COVERS_DIR_NAME)
    private val lock = Any()

    @Volatile
    private var loaded = false
    private var unreadableFile = false

    private val _state = MutableStateFlow(AdventureStoreState())
    val state: StateFlow<AdventureStoreState> = _state.asStateFlow()

    init {
        ensureLoaded()
    }

    fun read(): AdventureStoreState {
        ensureLoaded()
        return _state.value
    }

    fun allStories(): List<AdventureBlueprint> =
        AdventureCatalog.builtInStories + read().customStories

    fun storyById(storyId: String): AdventureBlueprint? =
        allStories().firstOrNull { it.id == storyId }

    private fun AdventureStoreState.savedStory(id: String): AdventureBlueprint? =
        AdventureCatalog.builtInById(id) ?: customStories.firstOrNull { it.id == id } ?: archivedStories[id]

    fun storyForConversation(conversationId: String?, fallbackTitle: String? = null): AdventureBlueprint {
        val state = read()
        val mappedId = conversationId?.let { state.storyIdByConversation[it] }
        if (mappedId != null) state.savedStory(mappedId)?.let { return it }
        val title = fallbackTitle?.trim()?.replace(COPY_SUFFIX, "").orEmpty()
        if (title.isBlank() || title == "The Last Train to Cloud Castle") return AdventureCatalog.legacyCloudStory()
        AdventureCatalog.matchesForTitle(title, state.customStories).singleOrNull()?.let { return it }
        // 仅含会话的旧备份可能缺失自建蓝图。不能把同名的其他存档或云端列车剧情套进来。
        return AdventureLegacyStories.restoredStory(mappedId ?: "restored_$conversationId", title)
    }

    /** 备份只认本局显式映射，不用可重名、可修改的会话标题猜剧本。 */
    internal fun backupBlueprint(conversationId: String): AdventureBlueprint? {
        val state = read()
        val id = state.storyIdByConversation[conversationId] ?: return null
        return state.savedStory(id)?.copy(customCoverFile = null, coverArtId = null)
    }

    internal fun backupShelf(): List<AdventureBlueprint> =
        read().customStories.map { it.copy(customCoverFile = null, coverArtId = null) }

    fun importCustomStories(blueprints: List<AdventureBlueprint>): List<AdventureBlueprint> =
        if (blueprints.isEmpty()) emptyList() else mutate { it.mergeImportedStories(blueprints) }

    internal fun restoreBackupShelf(books: List<AdventureBlueprint>): List<AdventureBlueprint> =
        if (books.isEmpty()) emptyList() else mutate { it.mergeImportedStories(books, fromBackup = true) }

    internal fun isArchivedRun(conversationId: String): Boolean {
        val state = read()
        val id = state.storyIdByConversation[conversationId] ?: return false
        return id in state.archivedStories
    }

    /** 旧备份/分享覆盖同一局：保留本机剧本和归档，只清理依赖旧消息树的锚点与结局。 */
    internal fun resetMappedRun(conversationId: String, completed: Boolean, updatedAt: Long) {
        mutate { state ->
            val id = state.storyIdByConversation[conversationId] ?: return@mutate state to Unit
            val previous = state.progressByStory[id] ?: AdventureBookProgress(id)
            val next = previous.withoutVisits(setOf(conversationId)).copy(
                activeConversationId = if (completed) previous.activeConversationId.takeUnless { it == conversationId }
                    else conversationId,
                latestConversationId = conversationId,
                conversationIds = (previous.conversationIds + conversationId).distinct(),
                updatedAt = updatedAt,
            )
            state.copy(
                progressByStory = state.progressByStory + (id to next),
                endingIdByConversation = state.endingIdByConversation - conversationId,
                pendingBranchHintByConversation = state.pendingBranchHintByConversation - conversationId,
            ) to Unit
        }
    }

    /** 消息事务提交后绑定最终会话 ID；节点锚点由首次打开时的活跃消息路径重建。 */
    internal fun restoreBackupRun(
        conversationId: String,
        blueprint: AdventureBlueprint,
        completed: Boolean,
        endingId: String?,
        updatedAt: Long,
        archived: Boolean = false,
    ) {
        val story = if (blueprint.builtIn) {
            AdventureCatalog.builtInById(blueprint.id.trim()) ?: return
        } else {
            mutate { it.mergeImportedStories(listOf(blueprint), archive = archived, fromBackup = true) }.singleOrNull() ?: return
        }
        if (completed) {
            val ending = story.endingNodes().firstOrNull { it.id == endingId }
            markRunCompleted(story.id, conversationId, ending, null, updatedAt)
        } else {
            registerSilentBranch(story.id, conversationId, emptyList(), null, updatedAt)
        }
    }

    fun progressFor(storyId: String): AdventureBookProgress =
        read().progressByStory[storyId] ?: AdventureBookProgress(storyId = storyId)

    fun endingIdForConversation(conversationId: String?): String? =
        conversationId?.let { read().endingIdByConversation[it] }

    fun pendingBranchHintFor(conversationId: String?): String? =
        conversationId?.let { read().pendingBranchHintByConversation[it] }

    /** 新建奇遇开局后注册会话与开端节点锚点。 */
    fun registerNewRun(
        story: AdventureBlueprint,
        conversationId: String,
        openingMessageId: String,
        now: Long = System.currentTimeMillis(),
    ) {
        val opening = story.openingNode()
        val initialVisit = opening?.let {
            AdventureNodeVisit(
                nodeId = it.id,
                title = it.title,
                kind = it.kind,
                anchorMessageId = openingMessageId,
                reachedAt = now,
            )
        }
        mutate { current ->
            val prev = current.progressByStory[story.id] ?: AdventureBookProgress(storyId = story.id)
            val nextVisits = if (initialVisit != null) listOf(initialVisit) else emptyList()
            val updatedProgress = prev.copy(
                activeConversationId = conversationId,
                latestConversationId = conversationId,
                conversationIds = (prev.conversationIds + conversationId).distinct(),
                visitsByConversation = prev.visitsByConversation + (conversationId to nextVisits),
                updatedAt = now,
            )
            current.copy(
                progressByStory = current.progressByStory + (story.id to updatedProgress),
                storyIdByConversation = current.storyIdByConversation + (conversationId to story.id),
            ) to Unit
        }
    }

    /**
     * 记录剧情推进到达的新节点（只存节点 ID + 锚点消息 ID，不存对话内容）。
     * 若同一会话里该节点尚未记录，则追加；若是结局节点，同步记入解锁结局集合。
     */
    fun recordNodeVisits(
        storyId: String,
        conversationId: String,
        visits: List<AdventureNodeVisit>,
        now: Long = System.currentTimeMillis(),
        consumePendingHint: Boolean = false,
    ) {
        mutate { before ->
            // 一轮有效回复即消费引导，即使没有新节点，也只提交一次存档。
            val current = if (consumePendingHint) before.withoutPendingHint(conversationId) else before
            if (visits.isEmpty()) return@mutate current to Unit
            val prev = current.progressByStory[storyId] ?: AdventureBookProgress(storyId = storyId)
            val existing = prev.visitsByConversation[conversationId].orEmpty().toMutableList()
            var changed = false
            var latestEnding = prev.latestEndingId
            val endings = prev.unlockedEndingIds.toMutableSet()
            var endingForConv = current.endingIdByConversation[conversationId]
            for (visit in visits) {
                val idx = existing.indexOfFirst { it.nodeId == visit.nodeId }
                if (idx < 0) {
                    existing += visit
                    changed = true
                } else if (existing[idx].anchorMessageId != visit.anchorMessageId) {
                    existing[idx] = visit
                    changed = true
                }
                if (visit.kind == AdventureNodeKind.ENDING) {
                    endings += visit.nodeId
                    latestEnding = visit.nodeId
                    endingForConv = visit.nodeId
                    changed = true
                }
            }
            if (!changed && current.storyIdByConversation[conversationId] == storyId) {
                return@mutate current to Unit
            }
            val nextProgress = prev.copy(
                latestConversationId = conversationId,
                conversationIds = (prev.conversationIds + conversationId).distinct(),
                visitsByConversation = prev.visitsByConversation + (conversationId to existing),
                unlockedEndingIds = endings,
                latestEndingId = latestEnding,
                updatedAt = now,
            )
            val nextEndingMap = if (endingForConv != null) {
                current.endingIdByConversation + (conversationId to endingForConv)
            } else {
                current.endingIdByConversation
            }
            current.copy(
                progressByStory = current.progressByStory + (storyId to nextProgress),
                storyIdByConversation = current.storyIdByConversation + (conversationId to storyId),
                endingIdByConversation = nextEndingMap,
            ) to Unit
        }
    }

    /** 标记某次奇遇已结束（记录结局并清除 active 书签指向，除非正在探索新分支）。 */
    fun markRunCompleted(
        storyId: String,
        conversationId: String,
        endingNode: AdventureNodeDef?,
        anchorMessageId: String?,
        now: Long = System.currentTimeMillis(),
        visits: List<AdventureNodeVisit> = emptyList(),
    ) {
        mutate { current ->
            val prev = current.progressByStory[storyId] ?: AdventureBookProgress(storyId = storyId)
            val existing = prev.visitsByConversation[conversationId].orEmpty().toMutableList()
            for (visit in visits) {
                val index = existing.indexOfFirst { it.nodeId == visit.nodeId }
                if (index < 0) existing += visit else existing[index] = visit
            }
            val endings = prev.unlockedEndingIds.toMutableSet()
            var latestEnding = prev.latestEndingId
            var endingForConv = current.endingIdByConversation[conversationId]
            if (endingNode != null) {
                endings += endingNode.id
                latestEnding = endingNode.id
                endingForConv = endingNode.id
                if (anchorMessageId != null && existing.none { it.nodeId == endingNode.id }) {
                    existing += AdventureNodeVisit(
                        nodeId = endingNode.id,
                        title = endingNode.title,
                        kind = AdventureNodeKind.ENDING,
                        anchorMessageId = anchorMessageId,
                        reachedAt = now,
                        isHidden = endingNode.isHidden,
                    )
                }
            }
            val nextProgress = prev.copy(
                activeConversationId = prev.activeConversationId.takeUnless { it == conversationId },
                latestConversationId = conversationId,
                conversationIds = (prev.conversationIds + conversationId).distinct(),
                visitsByConversation = prev.visitsByConversation + (conversationId to existing),
                unlockedEndingIds = endings,
                latestEndingId = latestEnding,
                updatedAt = now,
            )
            val nextEndingMap = if (endingForConv != null) {
                current.endingIdByConversation + (conversationId to endingForConv)
            } else {
                current.endingIdByConversation
            }
            current.copy(
                progressByStory = current.progressByStory + (storyId to nextProgress),
                storyIdByConversation = current.storyIdByConversation + (conversationId to storyId),
                endingIdByConversation = nextEndingMap,
                pendingBranchHintByConversation = current.pendingBranchHintByConversation - conversationId,
            ) to Unit
        }
    }

    /**
     * 静默触发会话分支后，为新分支会话登记继承的祖先节点（仅继承所选节点之前的那条最新路径）
     * 以及可选的目标分支提示。
     */
    fun registerSilentBranch(
        storyId: String,
        newConversationId: String,
        inheritedVisits: List<AdventureNodeVisit>,
        pendingBranchNodeId: String?,
        now: Long = System.currentTimeMillis(),
    ) {
        mutate { current ->
            val prev = current.progressByStory[storyId] ?: AdventureBookProgress(storyId = storyId)
            val nextProgress = prev.copy(
                activeConversationId = newConversationId,
                latestConversationId = newConversationId,
                conversationIds = (prev.conversationIds + newConversationId).distinct(),
                visitsByConversation = prev.visitsByConversation + (newConversationId to inheritedVisits),
                updatedAt = now,
            )
            val nextHints = if (pendingBranchNodeId != null) {
                current.pendingBranchHintByConversation + (newConversationId to pendingBranchNodeId)
            } else {
                current.pendingBranchHintByConversation - newConversationId
            }
            current.copy(
                progressByStory = current.progressByStory + (storyId to nextProgress),
                storyIdByConversation = current.storyIdByConversation + (newConversationId to storyId),
                pendingBranchHintByConversation = nextHints,
            ) to Unit
        }
    }

    private fun AdventureStoreState.withoutPendingHint(conversationId: String): AdventureStoreState =
        if (conversationId !in pendingBranchHintByConversation) this
        else copy(pendingBranchHintByConversation = pendingBranchHintByConversation - conversationId)

    fun clearPendingBranchHint(conversationId: String) {
        mutate { it.withoutPendingHint(conversationId) to Unit }
    }

    fun addOrUpdateCustomStory(blueprint: AdventureBlueprint): AdventureBlueprint {
        val clean = blueprint.copy(builtIn = false).normalized()
        return mutate { current ->
            val idx = current.customStories.indexOfFirst { it.id == clean.id }
            val next = if (idx >= 0) {
                current.customStories.toMutableList().apply { set(idx, clean) }
            } else {
                current.customStories + clean
            }
            current.copy(customStories = next, archivedStories = current.archivedStories - clean.id) to clean
        }
    }

    fun deleteCustomStory(storyId: String): Boolean = synchronized(lock) {
        val removed = mutate { current ->
            val next = current.customStories.filterNot { it.id == storyId }
            if (next.size == current.customStories.size) return@mutate current to false
            val hasRuns = storyId in current.storyIdByConversation.values
            current.copy(
                customStories = next,
                archivedStories = if (!hasRuns) current.archivedStories else
                    current.archivedStories + (storyId to current.customStories.first { it.id == storyId }),
                progressByStory = current.progressByStory - storyId,
            ) to true
        }
        if (removed && storyId !in _state.value.archivedStories) coverFile(storyId).delete()
        removed
    }

    fun saveCoverImage(storyId: String, pngBytes: ByteArray): String {
        val safeId = sanitizeId(storyId)
        synchronized(lock) {
            coversDir.mkdirs()
            val file = File(coversDir, "$safeId.png")
            val tmp = File(coversDir, "$safeId.png.tmp")
            tmp.writeBytes(pngBytes)
            try {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: Exception) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        }
        return "$safeId.png"
    }

    fun coverFile(storyId: String): File = File(coversDir, "${sanitizeId(storyId)}.png")

    fun removeConversations(ids: Collection<String>): Unit = synchronized(lock) {
        if (ids.isEmpty()) return@synchronized
        val dead = ids.toSet()
        val expiredIds = mutate { current ->
            val nextMap = current.storyIdByConversation - dead
            val nextEndings = current.endingIdByConversation - dead
            val nextHints = current.pendingBranchHintByConversation - dead
            val expired = current.archivedStories.keys - nextMap.values.toSet()
            val nextProgress = (current.progressByStory - expired).mapValues { (_, progress) ->
                val remainingConvs = progress.conversationIds.filterNot { it in dead }
                progress.withoutVisits(dead).copy(
                    activeConversationId = progress.activeConversationId.takeUnless { it in dead },
                    latestConversationId = progress.latestConversationId.takeUnless { it in dead }
                        ?: remainingConvs.lastOrNull(),
                    conversationIds = remainingConvs,
                )
            }
            current.copy(
                progressByStory = nextProgress,
                archivedStories = current.archivedStories - expired,
                storyIdByConversation = nextMap,
                endingIdByConversation = nextEndings,
                pendingBranchHintByConversation = nextHints,
            ) to expired
        }
        expiredIds.forEach { coverFile(it).delete() }
    }

    fun pruneOrphans(
        liveConversationIds: Set<String>,
        candidates: Set<String> = read().storyIdByConversation.keys,
    ) {
        val dead = candidates.filterNot { it in liveConversationIds }
        if (dead.isNotEmpty()) removeConversations(dead)
    }

    private fun ensureLoaded() {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            if (storeFile.isFile) {
                try {
                    _state.value = AdventureJson.decodeFromString(AdventureStoreState.serializer(), storeFile.readText())
                } catch (_: IllegalArgumentException) {
                    unreadableFile = true
                } catch (_: java.io.IOException) {
                    unreadableFile = true
                }
            }
            loaded = true
        }
    }

    private fun <T> mutate(block: (AdventureStoreState) -> Pair<AdventureStoreState, T>): T {
        ensureLoaded()
        synchronized(lock) {
            val current = _state.value
            val (next, result) = block(current)
            if (next != current) {
                writeLocked(next)
                _state.value = next
            }
            return result
        }
    }

    private fun writeLocked(state: AdventureStoreState) {
        dir.mkdirs()
        // 损坏的书架可以从空页面继续使用。首次写入前先保留原文件，复制失败则不覆盖。
        if (unreadableFile && storeFile.isFile) {
            val original = File.createTempFile("adventure_unreadable_", ".json", dir)
            storeFile.copyTo(original, overwrite = true)
            unreadableFile = false
        }
        val tmp = File(dir, "$STORE_FILE_NAME.tmp")
        tmp.writeText(AdventureJson.encodeToString(AdventureStoreState.serializer(), state))
        try {
            Files.move(tmp.toPath(), storeFile.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: Exception) {
            Files.move(tmp.toPath(), storeFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun sanitizeId(raw: String): String =
        raw.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "cover" }

    companion object {
        private val COPY_SUFFIX = Regex("""(（副本( \d+)?）|\(copy( \d+)?\))$""", RegexOption.IGNORE_CASE)
        private const val STORE_FILE_NAME = "adventure_store.json"
        private const val COVERS_DIR_NAME = "covers"
    }
}
