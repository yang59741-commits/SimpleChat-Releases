package com.simplechat.app.balance

import com.simplechat.app.db.TokenUsageRow
import kotlinx.serialization.Serializable

/** Token 账本的时间窗口。 */
enum class TokenLedgerWindow(val days: Int?) {
    DAYS_7(7),
    DAYS_30(30),
    ALL(null),
    ;

    fun sinceEpochMs(nowMs: Long): Long =
        days?.let { nowMs - it.toLong() * 24L * 60L * 60L * 1000L } ?: 0L
}

/** 单次回复的精确服务端用量与缓存命中记录。 */
@Serializable
data class TokenLedgerEntry(
    val messageId: String,
    val conversationId: String,
    val model: String,
    val promptTokens: Int,
    val completionTokens: Int,
    val cacheReadTokens: Int = 0,
    val cacheWriteTokens: Int = 0,
    val createdAt: Long,
    /** Input from requests which reported cache counters, including explicit zero hits. */
    val cacheMeasuredInputTokens: Int? = null,
)

data class ModelTokenSummary(
    val model: String,
    val inputTokens: Long,
    val outputTokens: Long,
    val cacheReadTokens: Long,
    val turns: Int,
    val share: Float,
) {
    val totalTokens: Long get() = inputTokens + outputTokens
}

data class ConversationTokenSummary(
    val conversationId: String,
    val title: String,
    val totalTokens: Long,
    val turns: Int,
)

data class TokenLedgerReport(
    val totalInputTokens: Long,
    val totalOutputTokens: Long,
    val totalCacheReadTokens: Long,
    val totalCacheWriteTokens: Long,
    /** 仅基于上报了缓存计数的轮次计算出的真实命中率（0f..1f）；无缓存数据时为 null。 */
    val cacheHitRate: Float?,
    /** 估算缓存节省的等效输入 token（按业界 90% 缓存读取折扣计算）。 */
    val estimatedSavedTokens: Long,
    val turnCount: Int,
    val exactTurnCount: Int,
    val byModel: List<ModelTokenSummary>,
    val topConversations: List<ConversationTokenSummary>,
) {
    val totalTokens: Long get() = totalInputTokens + totalOutputTokens
    val isEmpty: Boolean get() = turnCount == 0
}

/** 单次生图任务的本地消耗流水记录。 */
@Serializable
data class ImageUsageEntry(
    val id: String,
    val model: String,
    /** "chat" | "panel" | "reward" | "zine" | "sticker" */
    val source: String = "panel",
    val referenceCount: Int = 0,
    val transparent: Boolean = false,
    val estimatedCostFen: Int = 13,
    val createdAt: Long,
)

data class ImageLedgerSummary(
    val imageCount: Int,
    val referenceCount: Int,
    val estimatedCostFen: Int,
    val byModel: Map<String, Int>,
    val unknownPriceCount: Int = 0,
) {
    val isEmpty: Boolean get() = imageCount == 0
    val estimatedYuan: Double get() = estimatedCostFen / 100.0
}

/**
 * 本地 Token 消费账本聚合器（纯函数，有单测）。
 *
 * 合并两类本地数据：
 * 1. [entries]：来自 [TokenLedgerStore] 的精确服务端用量（含 `cacheReadTokens` / `cacheWriteTokens`）；
 * 2. [dbRows]：来自 Room `messages` 表的历史统计行（覆盖更新前留下的旧会话；缺失精确值时按正文长度兜底估算）。
 */
internal object TokenLedger {

    private data class MutableModelBucket(
        var input: Long = 0L,
        var output: Long = 0L,
        var cacheRead: Long = 0L,
        var turns: Int = 0,
    )

    private data class MutableConvBucket(
        var total: Long = 0L,
        var turns: Int = 0,
    )

    fun aggregate(
        entries: List<TokenLedgerEntry>,
        dbRows: List<TokenUsageRow>,
        conversationTitles: Map<String, String>,
        sinceEpochMs: Long = 0L,
        topConversationsLimit: Int = 6,
        untilEpochMs: Long = Long.MAX_VALUE,
        onTurn: ((Long) -> Unit)? = null,
    ): TokenLedgerReport {
        val accountedMessageIds = HashSet<String>()

        var totalInput = 0L
        var totalOutput = 0L
        var totalCacheRead = 0L
        var totalCacheWrite = 0L
        var cacheMeasuredInput = 0L
        var turns = 0
        var exactTurns = 0

        val modelBuckets = LinkedHashMap<String, MutableModelBucket>()
        val convBuckets = LinkedHashMap<String, MutableConvBucket>()

        fun addTurn(
            createdAt: Long,
            conversationId: String,
            modelName: String,
            input: Long,
            output: Long,
            cacheRead: Long,
            cacheWrite: Long,
            hasExact: Boolean,
            measuredInput: Long,
        ) {
            if (input <= 0L && output <= 0L) return
            onTurn?.invoke(createdAt)
            totalInput += input
            totalOutput += output
            totalCacheRead += cacheRead
            totalCacheWrite += cacheWrite
            cacheMeasuredInput += measuredInput
            turns++
            if (hasExact) exactTurns++

            val keyModel = modelName.trim().ifBlank { "unknown" }
            val mb = modelBuckets.getOrPut(keyModel) { MutableModelBucket() }
            mb.input += input
            mb.output += output
            mb.cacheRead += cacheRead
            mb.turns++

            val cb = convBuckets.getOrPut(conversationId) { MutableConvBucket() }
            cb.total += input + output
            cb.turns++
        }

        // 1. 先聚合精确账本记录
        for (e in entries) {
            if (e.createdAt < sinceEpochMs) continue
            // Room records the start time. A reply completed next week must not also count here.
            accountedMessageIds += e.messageId
            if (e.createdAt > untilEpochMs) continue
            val input = e.promptTokens.coerceAtLeast(0).toLong()
            val output = e.completionTokens.coerceAtLeast(0).toLong()
            val cacheRead = e.cacheReadTokens.coerceIn(0, e.promptTokens.coerceAtLeast(0)).toLong()
            val cacheWrite = e.cacheWriteTokens.coerceAtLeast(0).toLong()
            addTurn(
                createdAt = e.createdAt,
                conversationId = e.conversationId,
                modelName = e.model,
                input = input,
                output = output,
                cacheRead = cacheRead,
                cacheWrite = cacheWrite,
                hasExact = true,
                measuredInput = e.cacheMeasuredInputTokens?.toLong()?.coerceIn(0L, input)
                    ?: if (cacheRead > 0 || cacheWrite > 0) input else 0L,
            )
        }

        // 2. 补充 Room 历史中尚未进入精确账本的 AI 回复行
        for (row in dbRows) {
            if (row.createdAt < sinceEpochMs || row.createdAt > untilEpochMs) continue
            if (row.role != "assistant") continue
            if (row.id in accountedMessageIds) continue
            val hasDbExact = row.tokensIn != null || row.tokensOut != null
            val input = (row.tokensIn ?: 0).coerceAtLeast(0).toLong()
            val output = if (row.tokensOut != null) {
                row.tokensOut.coerceAtLeast(0).toLong()
            } else {
                // 旧数据无服务端计数时按中英文混合约 1.6 字符 / token 粗估输出
                ((row.contentLen + 1) * 10L / 16L).coerceAtLeast(0L)
            }
            addTurn(
                createdAt = row.createdAt,
                conversationId = row.conversationId,
                modelName = row.model.orEmpty(),
                input = input,
                output = output,
                cacheRead = 0L,
                cacheWrite = 0L,
                hasExact = hasDbExact,
                measuredInput = 0L,
            )
        }

        val grandTotal = (totalInput + totalOutput).coerceAtLeast(1L)
        val byModel = modelBuckets.entries
            .map { (model, b) ->
                val sum = b.input + b.output
                ModelTokenSummary(
                    model = model,
                    inputTokens = b.input,
                    outputTokens = b.output,
                    cacheReadTokens = b.cacheRead,
                    turns = b.turns,
                    share = (sum.toFloat() / grandTotal.toFloat()).coerceIn(0f, 1f),
                )
            }
            .sortedByDescending { it.totalTokens }

        val topConversations = convBuckets.entries
            .map { (convId, b) ->
                ConversationTokenSummary(
                    conversationId = convId,
                    title = conversationTitles[convId].orEmpty(),
                    totalTokens = b.total,
                    turns = b.turns,
                )
            }
            .sortedByDescending { it.totalTokens }
            .take(topConversationsLimit)

        val hitRate = if (cacheMeasuredInput > 0L) {
            (totalCacheRead.toFloat() / cacheMeasuredInput.toFloat()).coerceIn(0f, 1f)
        } else null
        val savedTokens = byModel.sumOf {
            val model = it.model.lowercase()
            val discount = if (model.contains("gpt-4o") || model.contains("gpt-4.1")) 0.5 else 0.9
            (it.cacheReadTokens * discount).toLong()
        }

        return TokenLedgerReport(
            totalInputTokens = totalInput,
            totalOutputTokens = totalOutput,
            totalCacheReadTokens = totalCacheRead,
            totalCacheWriteTokens = totalCacheWrite,
            cacheHitRate = hitRate,
            estimatedSavedTokens = savedTokens,
            turnCount = turns,
            exactTurnCount = exactTurns,
            byModel = byModel,
            topConversations = topConversations,
        )
    }

    fun aggregateImages(
        entries: List<ImageUsageEntry>,
        sinceEpochMs: Long = 0L,
        untilEpochMs: Long = Long.MAX_VALUE,
        onImage: ((ImageUsageEntry) -> Unit)? = null,
    ): ImageLedgerSummary {
        var count = 0
        var refs = 0
        var unknownPrices = 0
        var costFen = 0
        val byModel = LinkedHashMap<String, Int>()
        for (entry in entries) {
            if (entry.createdAt < sinceEpochMs || entry.createdAt > untilEpochMs) continue
            onImage?.invoke(entry)
            count++
            refs += entry.referenceCount.coerceAtLeast(0)
            if (entry.estimatedCostFen < 0) unknownPrices++ else costFen += entry.estimatedCostFen
            val key = entry.model.trim().ifBlank { "seedream" }
            byModel[key] = (byModel[key] ?: 0) + 1
        }
        return ImageLedgerSummary(
            imageCount = count,
            referenceCount = refs,
            estimatedCostFen = costFen,
            unknownPriceCount = unknownPrices,
            byModel = byModel,
        )
    }

    /** 紧凑数字格式化（如 `1.2M` / `48.5K` / `920`）。 */
    fun formatCount(tokens: Long): String = when {
        tokens >= 1_000_000L -> String.format(java.util.Locale.US, "%.2fM", tokens / 1_000_000.0)
        tokens >= 10_000L -> String.format(java.util.Locale.US, "%.1fK", tokens / 1_000.0)
        tokens >= 1_000L -> String.format(java.util.Locale.US, "%.2fK", tokens / 1_000.0)
        else -> tokens.toString()
    }
}
