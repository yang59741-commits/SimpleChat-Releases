package com.simplechat.app.adventure

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal val AdventureJson: Json = Json {
    encodeDefaults = true
    ignoreUnknownKeys = true
    explicitNulls = false
    prettyPrint = true
}

/** 奇遇脑洞题材分类。 */
@Serializable
enum class AdventureGenre(val defaultLabel: String) {
    ZOMBIE("丧尸"),
    APOCALYPSE("末日"),
    SPACE("太空"),
    COMEDY("喜剧"),
    HORROR("恐怖"),
    MYSTERY("悬疑"),
    FUNNY("搞笑"),
    SCIFI("科幻"),
    HEALING("治愈"),
    ABSURD("荒诞"),
    CLASSIC("奇幻"),
    CUSTOM("自定义"),
}

/** 登场 NPC（0～3 人，名字保持简短好记）。 */
@Serializable
data class AdventureNpc(
    val name: String,
    val role: String,
)

/** 菱形微剧本节点类型。 */
@Serializable
enum class AdventureNodeKind {
    OPENING,
    EXPLORE,
    BRANCH,
    CORE_EVENT,
    ENDING,
}

/** 菱形剧情图中的单个节点定义。 */
@Serializable
data class AdventureNodeDef(
    val id: String,
    val kind: AdventureNodeKind,
    val title: String,
    val summary: String,
    val parentIds: List<String> = emptyList(),
    val isHidden: Boolean = false,
    val triggerHint: String = "",
)

/**
 * 脑洞微剧本完整蓝图（既驱动内置故事，也作为用户自写/导入/导出的标准格式）。
 *
 * 推荐规模：背景 100～300 字、NPC 0～3 人、主要场景 2～5 个、核心事件 1 个、关键分支 2～3 个、故事结局 2～4 个、15 轮（约 15～30 分钟）。
 */
@Serializable
data class AdventureBlueprint(
    val id: String,
    val genre: AdventureGenre = AdventureGenre.CUSTOM,
    val genreLabel: String = genre.defaultLabel,
    val title: String,
    val hook: String,
    val background: String,
    val goal: String,
    val firstStepExample: String = "",
    val npcs: List<AdventureNpc> = emptyList(),
    val scenes: List<String> = emptyList(),
    val nodes: List<AdventureNodeDef> = emptyList(),
    val turns: Int = DEFAULT_TURNS,
    val estimatedMinutes: String = "15～30 分钟",
    val homeTitle: String = "",
    val ticketFooter: String = "",
    val spineColorHex: Long = 0xFFE8D5BE,
    /** 内置封面浅色手绘图案标识；用户导入剧本默认 null（使用统一简洁封面，除非用户自选图片）。 */
    val coverArtId: String? = null,
    val customCoverFile: String? = null,
    val builtIn: Boolean = false,
    val createdAt: Long = 0L,
) {
    fun openingNode(): AdventureNodeDef? = nodes.firstOrNull { it.kind == AdventureNodeKind.OPENING }
    fun exploreNode(): AdventureNodeDef? = nodes.firstOrNull { it.kind == AdventureNodeKind.EXPLORE }
    fun branchNodes(): List<AdventureNodeDef> = nodes.filter { it.kind == AdventureNodeKind.BRANCH }
    fun coreEventNode(): AdventureNodeDef? = nodes.firstOrNull { it.kind == AdventureNodeKind.CORE_EVENT }
    fun endingNodes(): List<AdventureNodeDef> = nodes.filter { it.kind == AdventureNodeKind.ENDING }
    fun nodeById(nodeId: String): AdventureNodeDef? = nodes.firstOrNull { it.id == nodeId }

    fun resolvedHomeTitle(): String =
        homeTitle.trim().ifEmpty { "从《$title》回来以后" }

    fun resolvedTicketFooter(): String =
        ticketFooter.trim().ifEmpty { "把这张票根夹进书页里，翻开时，那场奇遇就又有了回声。" }

    fun normalized(): AdventureBlueprint {
        val cleanId = id.trim().ifEmpty { "custom_${System.currentTimeMillis()}" }
        val cleanTitle = title.trim().ifEmpty { "未命名奇遇" }
        val cleanGenreLabel = genreLabel.trim().ifEmpty { genre.defaultLabel }
        val safeNodes = if (nodes.isNotEmpty()) nodes else defaultDiamondNodes(cleanTitle)
        return copy(
            id = cleanId,
            genreLabel = cleanGenreLabel,
            title = cleanTitle,
            hook = hook.trim().ifEmpty { background.trim().take(60) },
            background = background.trim(),
            goal = goal.trim().ifEmpty { "一起探索这场奇遇，按你们自己的方式走到结局。" },
            npcs = npcs.filter { it.name.isNotBlank() }.take(3),
            scenes = scenes.map(String::trim).filter(String::isNotBlank).take(5),
            nodes = safeNodes,
            turns = turns.coerceIn(8, 24),
        )
    }

    companion object {
        const val DEFAULT_TURNS = 15
        const val LEGACY_CLOUD_ID = "classic_cloud_train"

        fun defaultDiamondNodes(title: String): List<AdventureNodeDef> = listOf(
            AdventureNodeDef("opening", AdventureNodeKind.OPENING, "故事开端", "踏入《$title》的异样瞬间"),
            AdventureNodeDef("explore", AdventureNodeKind.EXPLORE, "初次探索", "观察周围并寻找第一批线索", parentIds = listOf("opening")),
            AdventureNodeDef("branch_a", AdventureNodeKind.BRANCH, "分支 A · 正面查探", "主动追寻核心异常的来源", parentIds = listOf("explore")),
            AdventureNodeDef("branch_b", AdventureNodeKind.BRANCH, "分支 B · 另辟蹊径", "从意想不到的侧面切入局势", parentIds = listOf("explore")),
            AdventureNodeDef("core_event", AdventureNodeKind.CORE_EVENT, "核心事件", "一切线索交汇的关键转折", parentIds = listOf("branch_a", "branch_b")),
            AdventureNodeDef("ending_a", AdventureNodeKind.ENDING, "结局 A · 顺势破局", "默契配合迎来圆满收束", parentIds = listOf("core_event")),
            AdventureNodeDef("ending_b", AdventureNodeKind.ENDING, "结局 B · 意外余韵", "留下带着笑意或余温的新开始", parentIds = listOf("core_event")),
            AdventureNodeDef("ending_hidden", AdventureNodeKind.ENDING, "隐藏结局 · 意料之外", "因细微善意或反常识洞察触发的隐藏收尾", parentIds = listOf("core_event"), isHidden = true),
        )
    }
}

/** 未解锁结局就离开的书可以回顾，但不盖通关章。 */
enum class AdventureBookStatus {
    UNPLAYED,
    IN_PROGRESS,
    ARCHIVED,
    COMPLETED,
}

/**
 * 进度树中的单次节点记录：只记节点 ID 与会话消息锚点，不存储用户或模型正文。
 */
@Serializable
data class AdventureNodeVisit(
    val nodeId: String,
    val title: String,
    val kind: AdventureNodeKind,
    val anchorMessageId: String,
    val reachedAt: Long = 0L,
    val isHidden: Boolean = false,
)

/** 单本奇遇书的跨分支游玩进度与结局解锁统计。 */
@Serializable
data class AdventureBookProgress(
    val storyId: String,
    /** 最近一次进行中的会话 ID（未玩完时书签快捷回到此处；也可指向最新分支）。 */
    val activeConversationId: String? = null,
    /** 最新一次游玩（含已结束）的会话 ID。 */
    val latestConversationId: String? = null,
    val conversationIds: List<String> = emptyList(),
    val visitsByConversation: Map<String, List<AdventureNodeVisit>> = emptyMap(),
    val unlockedEndingIds: Set<String> = emptySet(),
    val latestEndingId: String? = null,
    val updatedAt: Long = 0L,
    /** 清理会话后只保留已获得的支线进度，不保留失效的消息锚点。 */
    val archivedBranchIds: Set<String> = emptySet(),
) {
    fun allVisitedNodeIds(): Set<String> =
        visitsByConversation.values.flatten().mapTo(linkedSetOf()) { it.nodeId }

    fun visitsFor(conversationId: String): List<AdventureNodeVisit> =
        visitsByConversation[conversationId].orEmpty()

    /** 查找某个节点在所有分支里最近一次到达的记录（含会话 ID 与锚点消息 ID）。 */
    fun latestVisitForNode(nodeId: String): Pair<String, AdventureNodeVisit>? {
        var bestConv: String? = null
        var bestVisit: AdventureNodeVisit? = null
        for ((convId, visits) in visitsByConversation) {
            val match = visits.lastOrNull { it.nodeId == nodeId } ?: continue
            if (bestVisit == null || match.reachedAt >= bestVisit.reachedAt) {
                bestConv = convId
                bestVisit = match
            }
        }
        return if (bestConv != null && bestVisit != null) bestConv to bestVisit else null
    }

    fun status(hasActiveUnfinishedRun: Boolean): AdventureBookStatus = when {
        hasActiveUnfinishedRun -> AdventureBookStatus.IN_PROGRESS
        unlockedEndingIds.isNotEmpty() -> AdventureBookStatus.COMPLETED
        activeConversationId != null -> AdventureBookStatus.IN_PROGRESS
        latestConversationId != null -> AdventureBookStatus.ARCHIVED
        else -> AdventureBookStatus.UNPLAYED
    }

    fun allEndingsUnlocked(blueprint: AdventureBlueprint): Boolean {
        val endings = blueprint.endingNodes()
        return endings.isNotEmpty() && endings.all { it.id in unlockedEndingIds }
    }

    internal fun withoutVisits(ids: Set<String>): AdventureBookProgress {
        val removed = visitsByConversation.filterKeys { it in ids }
        if (removed.isEmpty()) return this
        val earned = if (storyId == YiHuiStory.ID) removed.values.flatten()
            .filter { it.kind == AdventureNodeKind.BRANCH }.map { it.nodeId } else emptyList()
        return copy(visitsByConversation = visitsByConversation - ids, archivedBranchIds = archivedBranchIds + earned)
    }

    internal fun collectedBranchCount(book: AdventureBlueprint): Int {
        val visited = allVisitedNodeIds()
        return book.branchNodes().count { it.id in archivedBranchIds || it.id in visited }
    }

    /** 《回忆》按剧情树上的不同支线和结局计数，不要求重复排列开场选项。 */
    internal fun collectionPercent(book: AdventureBlueprint): Int {
        val endings = book.endingNodes()
        if (book.id != storyId || endings.isEmpty()) return 0
        val total = endings.size + if (book.isYiHui) book.branchNodes().size else 0
        val earned = endings.count { it.id in unlockedEndingIds } + if (book.isYiHui) collectedBranchCount(book) else 0
        return earned * 100 / total
    }

    internal fun isFullyCollected(book: AdventureBlueprint): Boolean =
        if (book.isYiHui) collectionPercent(book) == 100 else allEndingsUnlocked(book)
}

/** 奇遇本地仓库完整快照。 */
@Serializable
data class AdventureStoreState(
    val customStories: List<AdventureBlueprint> = emptyList(),
    // 已从书架移除，但尚有会话依赖的剧本，最后一个关联会话删除时一并清理。
    val archivedStories: Map<String, AdventureBlueprint> = emptyMap(),
    val progressByStory: Map<String, AdventureBookProgress> = emptyMap(),
    val storyIdByConversation: Map<String, String> = emptyMap(),
    val endingIdByConversation: Map<String, String> = emptyMap(),
    val pendingBranchHintByConversation: Map<String, String> = emptyMap(),
)
