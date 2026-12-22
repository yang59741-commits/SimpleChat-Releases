package com.simplechat.app.zine

import androidx.compose.runtime.Immutable
import com.simplechat.app.balance.BalanceAccounts
import com.simplechat.app.balance.BalanceSample
import com.simplechat.app.balance.BalanceSnapshots
import com.simplechat.app.balance.ImageUsageEntry
import com.simplechat.app.balance.QuotaThresholds
import com.simplechat.app.balance.TokenLedger
import com.simplechat.app.balance.TokenLedgerEntry
import com.simplechat.app.balance.TokenLedgerStore
import com.simplechat.app.balance.dailySpend
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.db.TokenUsageRow
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Immutable
@Serializable
data class ZineCostDay(
    val monetwlYuan: Double = 0.0,
    val deepSeekCny: Double = 0.0,
    val deepSeekUsd: Double = 0.0,
    val arkImageCostFen: Int = 0,
    val turnCount: Int = 0,
    val imageCount: Int = 0,
) {
    val totalCny: Double get() = monetwlYuan + deepSeekCny + arkImageCostFen / 100.0
}

/**
 * Weekly spend and local usage snapshot for a single zine issue week.
 *
 * Combines balance-drop spend (Monetwl / DeepSeek, CNY & USD strictly separated),
 * Ark image generation estimated cost (fen; Monetwl cover draws store `-1` so there is
 * no double counting with `monetwlYuan`), and chat token usage.
 */
@Immutable
@Serializable
data class ZineWeeklyCost(
    val monetwlYuan: Double? = null,
    val deepSeekCny: Double? = null,
    val deepSeekUsd: Double? = null,
    val imageCount: Int = 0,
    val arkImageCostFen: Int = 0,
    val unknownPriceImageCount: Int = 0,
    val inputTokens: Long = 0L,
    val outputTokens: Long = 0L,
    val cacheHitRate: Float? = null,
    val turnCount: Int = 0,
    val topModel: String = "",
    /** Monday through Sunday. Older issues may only have weekly totals. */
    val daily: List<ZineCostDay> = emptyList(),
) {
    val totalTokens: Long get() = inputTokens + outputTokens
    val arkImageYuan: Double get() = arkImageCostFen / 100.0
    val hasBalanceSpend: Boolean get() = monetwlYuan != null || deepSeekCny != null || deepSeekUsd != null
    val totalCny: Double?
        get() = if (monetwlYuan != null || deepSeekCny != null || arkImageCostFen > 0) {
            (monetwlYuan ?: 0.0) + (deepSeekCny ?: 0.0) + arkImageYuan
        } else {
            null
        }
    val hasAnyData: Boolean
        get() = hasBalanceSpend || imageCount > 0 || totalTokens > 0L || turnCount > 0

    fun mergeWithSnapshot(snapshot: ZineWeeklyCost?): ZineWeeklyCost {
        if (snapshot == null || !snapshot.hasAnyData) return this
        if (!hasAnyData) return snapshot

        // Token counts, turns, cache rate and top model must all describe the same report.
        val chat = if (turnCount < snapshot.turnCount || (turnCount == snapshot.turnCount && totalTokens < snapshot.totalTokens)) {
            snapshot
        } else this
        val days = if (daily.size == 7 && snapshot.daily.size == 7) {
            // The rolling history can lose Monday while gaining new spending on Sunday.
            List(7) { index ->
                val current = daily[index]
                val old = snapshot.daily[index]
                ZineCostDay(
                    monetwlYuan = maxOf(current.monetwlYuan, old.monetwlYuan),
                    deepSeekCny = maxOf(current.deepSeekCny, old.deepSeekCny),
                    deepSeekUsd = maxOf(current.deepSeekUsd, old.deepSeekUsd),
                    arkImageCostFen = maxOf(current.arkImageCostFen, old.arkImageCostFen),
                    turnCount = chat.daily[index].turnCount,
                    imageCount = maxOf(current.imageCount, old.imageCount),
                )
            }
        } else daily.ifEmpty { snapshot.daily }

        fun balance(live: Double?, old: Double?, amount: (ZineCostDay) -> Double): Double? {
            if (live == null && old == null) return null
            return maxOf(live ?: 0.0, old ?: 0.0, days.sumOf(amount))
        }
        val merged = chat.copy(
            monetwlYuan = balance(monetwlYuan, snapshot.monetwlYuan, ZineCostDay::monetwlYuan),
            deepSeekCny = balance(deepSeekCny, snapshot.deepSeekCny, ZineCostDay::deepSeekCny),
            deepSeekUsd = balance(deepSeekUsd, snapshot.deepSeekUsd, ZineCostDay::deepSeekUsd),
            imageCount = maxOf(imageCount, snapshot.imageCount, days.sumOf { it.imageCount }),
            arkImageCostFen = maxOf(arkImageCostFen, snapshot.arkImageCostFen, days.sumOf { it.arkImageCostFen }),
            unknownPriceImageCount = maxOf(unknownPriceImageCount, snapshot.unknownPriceImageCount),
            daily = days,
        )
        // Do not invent a day for an amount only present in a legacy weekly total.
        return if (days.isEmpty() || merged.hasCompleteDays()) merged else merged.copy(daily = emptyList())
    }

    private fun hasCompleteDays() = daily.size == 7 &&
        abs(daily.sumOf { it.monetwlYuan } - (monetwlYuan ?: 0.0)) < 1e-8 &&
        abs(daily.sumOf { it.deepSeekCny } - (deepSeekCny ?: 0.0)) < 1e-8 &&
        abs(daily.sumOf { it.deepSeekUsd } - (deepSeekUsd ?: 0.0)) < 1e-8 &&
        daily.sumOf { it.imageCount } == imageCount &&
        daily.sumOf { it.arkImageCostFen } == arkImageCostFen &&
        daily.sumOf { it.turnCount } == turnCount
}

internal object ZineWeeklyCostCollector {

    private data class BalanceDays(val monetwl: DoubleArray?, val cny: DoubleArray?, val usd: DoubleArray?)

    private fun balanceDays(
        samples: Map<String, List<BalanceSample>>,
        window: ZineCompiler.WeekWindow,
        zone: ZoneId,
    ): BalanceDays {
        var monetwl: DoubleArray? = null
        var cny: DoubleArray? = null
        var usd: DoubleArray? = null

        for ((account, rawSamples) in samples) {
            if (rawSamples.isEmpty()) continue
            val sorted = rawSamples.sortedBy { it.at }
            val inWeek = sorted.filter { it.at.toEpochMilli() in window.startEpochMs..window.endEpochMs }
            if (inWeek.isEmpty()) continue
            val anchor = sorted.lastOrNull { it.at.toEpochMilli() < window.startEpochMs }
            val slice = if (anchor != null) listOf(anchor) + inWeek else inWeek
            if (slice.size < 2) continue

            val amounts = when {
                account == BalanceAccounts.MONETWL -> monetwl ?: DoubleArray(7).also { monetwl = it }
                account.startsWith("deepseek:") && account.endsWith(":CNY", ignoreCase = true) ->
                    cny ?: DoubleArray(7).also { cny = it }
                account.startsWith("deepseek:") && account.endsWith(":USD", ignoreCase = true) ->
                    usd ?: DoubleArray(7).also { usd = it }
                else -> continue
            }
            for ((day, spend) in dailySpend(slice, zone)) {
                amounts[day.dayOfWeek.value - 1] += spend
            }
        }

        return BalanceDays(monetwl, cny, usd)
    }

    // 两个连接可能在不同日才观察到同一次扣款，先拼接余额时间线，再选周初锚点和计算差额。
    private fun sharedHistory(
        samples: Map<String, List<BalanceSample>>,
        aliases: Map<String, String>,
    ): Map<String, List<BalanceSample>> {
        if (aliases.isEmpty()) return samples
        val history = samples.toMutableMap()
        for ((source, owner) in aliases) {
            for (currency in listOf("CNY", "USD")) {
                val readings = history.remove(BalanceAccounts.deepSeek(source, currency)) ?: continue
                val key = BalanceAccounts.deepSeek(owner, currency)
                history[key] = history[key].orEmpty() + readings
            }
        }
        return history
    }

    // 普通快照合并会保留历史较大值。只有原始记录仍能覆盖旧刊的金额时，才允许用重算值纠正它。
    private fun ZineWeeklyCost.reconcileDeepSeek(original: BalanceDays, live: ZineWeeklyCost): ZineWeeklyCost {
        fun covered(amount: Double?, days: DoubleArray?, value: (ZineCostDay) -> Double): Boolean =
            amount != null && days != null && days.sum() + QuotaThresholds.EPSILON >= amount &&
                (daily.isEmpty() || (daily.size == 7 && daily.indices.all { days[it] + QuotaThresholds.EPSILON >= value(daily[it]) }))
        val cny = live.deepSeekCny != null && covered(deepSeekCny, original.cny, ZineCostDay::deepSeekCny)
        val usd = live.deepSeekUsd != null && covered(deepSeekUsd, original.usd, ZineCostDay::deepSeekUsd)
        if (!cny && !usd) return this
        return copy(
            deepSeekCny = if (cny) live.deepSeekCny else deepSeekCny,
            deepSeekUsd = if (usd) live.deepSeekUsd else deepSeekUsd,
            daily = daily.mapIndexed { index, day ->
                day.copy(
                    deepSeekCny = if (cny) live.daily[index].deepSeekCny else day.deepSeekCny,
                    deepSeekUsd = if (usd) live.daily[index].deepSeekUsd else day.deepSeekUsd,
                )
            },
        )
    }

    internal fun aggregate(
        weekStartIso: String,
        balanceSamplesByAccount: Map<String, List<BalanceSample>>,
        tokenEntries: List<TokenLedgerEntry>,
        dbMessageRows: List<TokenUsageRow>,
        imageEntries: List<ImageUsageEntry>,
        zone: ZoneId = ZoneId.systemDefault(),
        deepSeekAliases: Map<String, String> = emptyMap(),
        snapshot: ZineWeeklyCost? = null,
    ): ZineWeeklyCost {
        val startDate = runCatching { LocalDate.parse(weekStartIso.trim()) }.getOrNull()
            ?: return snapshot ?: ZineWeeklyCost()
        val window = ZineCompiler.weekWindow(startDate, zone)
        val history = sharedHistory(balanceSamplesByAccount, deepSeekAliases)
        val (monetwl, cny, usd) = balanceDays(history, window, zone)
        fun dayIndex(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).dayOfWeek.value - 1
        val turns = IntArray(7)
        val images = IntArray(7)
        val imageFen = IntArray(7)
        val tokenReport = TokenLedger.aggregate(
            entries = tokenEntries,
            dbRows = dbMessageRows,
            conversationTitles = emptyMap(),
            sinceEpochMs = window.startEpochMs,
            untilEpochMs = window.endEpochMs,
            onTurn = { turns[dayIndex(it)]++ },
        )
        val imageSummary = TokenLedger.aggregateImages(
            entries = imageEntries,
            sinceEpochMs = window.startEpochMs,
            untilEpochMs = window.endEpochMs,
            onImage = { entry ->
                val index = dayIndex(entry.createdAt)
                images[index]++
                imageFen[index] += entry.estimatedCostFen.coerceAtLeast(0)
            },
        )
        val topModel = tokenReport.byModel
            .firstOrNull { it.model != "unknown" }
            ?.model
            .orEmpty()

        val live = ZineWeeklyCost(
            monetwlYuan = monetwl?.sum(),
            deepSeekCny = cny?.sum(),
            deepSeekUsd = usd?.sum(),
            imageCount = imageSummary.imageCount,
            arkImageCostFen = imageSummary.estimatedCostFen,
            unknownPriceImageCount = imageSummary.unknownPriceCount,
            inputTokens = tokenReport.totalInputTokens,
            outputTokens = tokenReport.totalOutputTokens,
            cacheHitRate = tokenReport.cacheHitRate,
            turnCount = tokenReport.turnCount,
            topModel = topModel,
            daily = List(7) { index ->
                ZineCostDay(
                    monetwlYuan = monetwl?.get(index) ?: 0.0,
                    deepSeekCny = cny?.get(index) ?: 0.0,
                    deepSeekUsd = usd?.get(index) ?: 0.0,
                    arkImageCostFen = imageFen[index],
                    turnCount = turns[index],
                    imageCount = images[index],
                )
            },
        )
        val previous = if (deepSeekAliases.isNotEmpty() && snapshot != null &&
            (snapshot.deepSeekCny != null || snapshot.deepSeekUsd != null)
        ) {
            snapshot.reconcileDeepSeek(balanceDays(balanceSamplesByAccount, window, zone), live)
        } else snapshot
        return live.mergeWithSnapshot(previous)
    }

    internal suspend fun loadForWeek(
        weekStartIso: String,
        balanceSnapshots: BalanceSnapshots?,
        tokenLedgerStore: TokenLedgerStore?,
        database: AppDatabase,
        deepSeekAliases: Map<String, String>,
        snapshot: ZineWeeklyCost?,
        zone: ZoneId = ZoneId.systemDefault(),
    ): ZineWeeklyCost = withContext(Dispatchers.IO) {
        val startDate = runCatching { LocalDate.parse(weekStartIso.trim()) }.getOrNull()
            ?: return@withContext snapshot ?: ZineWeeklyCost()
        val window = ZineCompiler.weekWindow(startDate, zone)
        val samples = readSafely(emptyMap()) { balanceSnapshots?.allAccountSamples().orEmpty() }
        val tokenEntries = readSafely(emptyList()) {
            tokenLedgerStore?.readSince(window.startEpochMs).orEmpty()
        }
        val imageEntries = readSafely(emptyList()) {
            tokenLedgerStore?.readImagesBetween(window.startEpochMs, window.endEpochMs).orEmpty()
        }
        val dbRows = readSafely(emptyList()) {
            database.messageDao().tokenUsageRowsBetween(window.startEpochMs, window.endEpochMs)
        }
        aggregate(
            weekStartIso = weekStartIso,
            balanceSamplesByAccount = samples,
            tokenEntries = tokenEntries,
            dbMessageRows = dbRows,
            imageEntries = imageEntries,
            zone = zone,
            deepSeekAliases = deepSeekAliases,
            snapshot = snapshot,
        )
    }

    private inline fun <T> readSafely(fallback: T, block: () -> T): T = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        fallback
    }
}
