package com.simplechat.app.memory

import kotlin.math.exp
import kotlin.math.ln

/**
 * 分层长期记忆（活跃区常规 160、奇遇 120，另有记忆仓库和可撤回的遗忘）的纯计算规则。
 *
 * 包含：
 * - 三类真实使用信号收集（显式引用、过滤检索/更新、本地高置信匹配），严格排除被动提示词注入；
 * - 无记忆指数衰减评分（未命中条目无需逐轮落盘改写）；
 * - 主动冷迁资格判定（20 轮 + 7 天，保留置顶、待提醒以及新增和恢复后的保护期）；
 * - 同类满容淘汰排序与防抖动（Promotion Cooldown）规则。
 */
internal object MemoryTiering {
    const val STALE_TURN_THRESHOLD_N = 20L
    const val MIN_STALE_AGE_MS = 7L * 24L * 60L * 60L * 1000L
    const val DECAY_HALF_LIFE_TURNS = 15.0
    const val INITIAL_DECAY_SCORE = 1.5
    const val PROMOTED_MIN_DECAY_SCORE = 3.0
    const val PROMOTED_SCORE_BOOST = 2.0
    const val PROMOTION_COOLDOWN_TURNS = 10L
    const val MAX_STALE_MIGRATIONS_PER_TURN = 8

    const val WAREHOUSE_COMPRESS_THRESHOLD_CHARS = 100_000
    const val WAREHOUSE_COMPRESS_TARGET_CHARS = 80_000
    const val MIN_CLUSTER_SIZE = 2
    const val MAX_CLUSTER_SIZE = 10
    const val MAX_ENTRIES_PER_COMPRESSION_BATCH = 36
    const val COMPRESS_FAILURE_BACKOFF_MS = 6L * 60L * 60L * 1000L

    fun canAutoCompress(warehouse: MemoryWarehouseState, nowMs: Long): Boolean {
        val lastAttempt = maxOf(warehouse.lastCompressionFailedAt, warehouse.lastEmptyCompressionAt)
        if (lastAttempt > 0L && nowMs - lastAttempt < COMPRESS_FAILURE_BACKOFF_MS) return false
        val limit = if (warehouse.compressionPending) {
            WAREHOUSE_COMPRESS_TARGET_CHARS
        } else {
            WAREHOUSE_COMPRESS_THRESHOLD_CHARS
        }
        return warehouse.compressibleLength > limit
    }

    const val WEIGHT_VERIFIED_CITATION = 2.0
    const val WEIGHT_TOOL_RECALL_OR_UPDATE = 1.5
    const val WEIGHT_LOCAL_MATCH = 1.0
    const val LOCAL_LEXICAL_THRESHOLD = 3
    const val LOCAL_SEMANTIC_THRESHOLD = 0.45f

    private val LN2 = ln(2.0)

    /** 读时有效活跃分：指数衰减无记忆，未命中条目零额外写盘。 */
    fun effectiveScore(entry: MemoryEntry, currentTurn: Long): Double {
        val delta = (currentTurn - entry.lastReferencedTurn).coerceAtLeast(0L)
        return entry.decayScore * exp(-LN2 * delta / DECAY_HALF_LIFE_TURNS)
    }

    /** 刚从仓库恢复回活跃层的条目在冷却期（10 轮）内免于自动淘汰/冷迁，避免来回抖动。 */
    fun isInPromotionCooldown(entry: MemoryEntry, currentTurn: Long): Boolean =
        (entry.promotedAtTurn > 0L || entry.promotedAt > 0L) &&
            (currentTurn - entry.promotedAtTurn) < PROMOTION_COOLDOWN_TURNS

    // 老条目或模型提取的人设有时没有分类，或被分在「约定」下。
    private val personaLabel = Regex("""人设(?!置)|兽设|角色设定|个人档案|\b(?:fursona|persona)\b""", RegexOption.IGNORE_CASE)

    fun isProfile(category: String, topic: String, content: String): Boolean =
        category == "profile" || personaLabel.containsMatchIn(topic) || personaLabel.containsMatchIn(content)

    /** 自动归档与容量淘汰都遵守此规则，手动移入仓库仍由用户决定。 */
    fun isHardProtected(entry: MemoryEntry): Boolean =
        entry.pinned || MemoryReminderTime.isPendingReminder(entry)

    private fun canAutoArchive(entry: MemoryEntry, currentTurn: Long): Boolean =
        !isHardProtected(entry) && !isInPromotionCooldown(entry, currentTurn) &&
            (entry.createdAtTurn == null || currentTurn - entry.createdAtTurn >= PROMOTION_COOLDOWN_TURNS)

    /** 淘汰/冷迁比较器：靠前者优先移出活跃层。 */
    fun evictionComparator(currentTurn: Long): Comparator<MemoryEntry> =
        compareBy<MemoryEntry> { effectiveScore(it, currentTurn) }
            .thenByDescending { (currentTurn - it.lastReferencedTurn).coerceAtLeast(0L) }
            .thenBy { it.updatedAt }
            .thenBy { it.id }

    /**
     * 收集本轮三类真实使用信号（同一条目多信号命中时取最大权重，且本轮 `referenceCount` 最多 +1）。
     * 被动注入上下文绝不计入。
     */
    fun collectTurnHits(
        activeEntries: List<MemoryEntry>,
        citedMemoryIds: Set<String> = emptySet(),
        recalledOrUpdatedIds: Set<String> = emptySet(),
        userText: String = "",
        semanticScores: Map<String, Float> = emptyMap(),
    ): Map<String, Double> {
        if (activeEntries.isEmpty()) return emptyMap()
        val activeIds = activeEntries.mapTo(HashSet(activeEntries.size)) { it.id }
        val hits = linkedMapOf<String, Double>()
        fun record(id: String, weight: Double) {
            if (id !in activeIds) return
            val prev = hits[id]
            if (prev == null || weight > prev) hits[id] = weight
        }
        citedMemoryIds.forEach { record(it, WEIGHT_VERIFIED_CITATION) }
        recalledOrUpdatedIds.forEach { record(it, WEIGHT_TOOL_RECALL_OR_UPDATE) }
        val queryTerms = if (userText.isNotBlank()) MemorySelection.terms(userText) else emptySet()
        val browseStories = userText.trim() == "奇遇"
        for (entry in activeEntries) {
            if (browseStories && entry.isAdventureMemory) continue
            val lexicalMatch = queryTerms.isNotEmpty() &&
                MemorySelection.relevance(entry, queryTerms) >= LOCAL_LEXICAL_THRESHOLD
            val semanticMatch = (semanticScores[entry.id] ?: 0f) >= LOCAL_SEMANTIC_THRESHOLD
            if (lexicalMatch || semanticMatch) {
                record(entry.id, WEIGHT_LOCAL_MATCH)
            }
        }
        return hits
    }

    /** 仅对本轮命中条目累加引用次数与衰减后活跃分。 */
    fun applyTurnHits(
        entries: List<MemoryEntry>,
        hits: Map<String, Double>,
        turnCounter: Long,
        nowMs: Long,
    ): List<MemoryEntry> {
        if (hits.isEmpty()) return entries
        return entries.map { entry ->
            val weight = hits[entry.id] ?: return@map entry
            val nextScore = effectiveScore(entry, turnCounter) + weight
            entry.copy(
                referenceCount = entry.referenceCount + 1,
                lastReferencedTurn = turnCounter,
                lastReferencedAt = nowMs,
                decayScore = nextScore,
            )
        }
    }

    /** 筛选满足主动冷迁条件（N=20 轮 + 7 天突发护栏 + 多重保护）的冷记忆，单轮最多迁移 8 条。 */
    fun selectStaleMigrations(
        activeEntries: List<MemoryEntry>,
        currentTurn: Long,
        nowMs: Long,
    ): List<MemoryEntry> {
        if (activeEntries.isEmpty()) return emptyList()
        return activeEntries.asSequence()
            .filter { entry ->
                canAutoArchive(entry, currentTurn) &&
                    (currentTurn - entry.lastReferencedTurn) >= STALE_TURN_THRESHOLD_N &&
                    (nowMs - maxOf(entry.lastReferencedAt, entry.updatedAt, entry.createdAt)) >= MIN_STALE_AGE_MS
            }
            .sortedWith(evictionComparator(currentTurn))
            .take(MAX_STALE_MIGRATIONS_PER_TURN)
            .toList()
    }

    /** 满容时只从允许自动归档的条目里选择活跃度最低的一条。没有候选时留给用户手动迁移。 */
    fun selectEvictionVictim(
        activeEntries: List<MemoryEntry>,
        currentTurn: Long,
        excludeIds: Set<String> = emptySet(),
        adventure: Boolean = false,
    ): MemoryEntry? =
        activeEntries.asSequence()
            .filter { it.isAdventureMemory == adventure && it.id !in excludeIds && canAutoArchive(it, currentTurn) }
            .minWithOrNull(evictionComparator(currentTurn))

    /** 新增条目初始化温热活跃分，避免刚记住的新条目被立刻淘汰。 */
    fun initializeNewEntry(entry: MemoryEntry, currentTurn: Long, nowMs: Long): MemoryEntry = entry.copy(
        lastReferencedTurn = currentTurn,
        lastReferencedAt = nowMs,
        decayScore = INITIAL_DECAY_SCORE,
        createdAtTurn = currentTurn,
    )

    /** 仓库条目晋升回活跃层：赋予温热初始分并激活 10 轮防抖动冷却。 */
    fun promoteEntry(entry: MemoryEntry, currentTurn: Long, nowMs: Long): MemoryEntry = entry.copy(
        lastReferencedTurn = currentTurn,
        lastReferencedAt = nowMs,
        decayScore = maxOf(entry.decayScore + PROMOTED_SCORE_BOOST, PROMOTED_MIN_DECAY_SCORE),
        promotedAtTurn = currentTurn,
        promotedAt = nowMs,
    )
}
