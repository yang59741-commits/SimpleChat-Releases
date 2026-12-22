package com.simplechat.app.zine

import com.simplechat.app.balance.BalanceAccounts
import com.simplechat.app.balance.BalanceSample
import com.simplechat.app.balance.ImageUsageEntry
import com.simplechat.app.balance.TokenLedger
import com.simplechat.app.balance.TokenLedgerEntry
import com.simplechat.app.data.PersonalArchive
import com.simplechat.app.db.TokenUsageRow
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZineWeeklyCostTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val weekStartIso = "2026-12-14" // Monday 2026-12-14 .. Sunday 2026-12-20

    private fun at(isoLocal: String) = LocalDateTime.parse(isoLocal).atZone(zone).toInstant()

    private fun ms(isoLocal: String) = at(isoLocal).toEpochMilli()

    private fun sampleIssue(id: String, weeklyCost: ZineWeeklyCost? = null) = ZineIssue(
        id = id,
        vol = 1,
        monthGroup = "2026-12",
        weekStartIso = weekStartIso,
        weekEndIso = "2026-12-20",
        dateRange = "12.14 - 12.20",
        postmarkPlace = "Shanghai",
        postmarkDate = "2026.12.20",
        title = "Weekly Issue",
        epigraph = "Epigraph",
        weeklyCost = weeklyCost,
    )

    @Test
    fun `monday anchor captures monday spend and excludes samples outside the week`() {
        val samples = mapOf(
            BalanceAccounts.MONETWL to listOf(
                BalanceSample(at("2026-12-12T10:00:00"), 120.0), // prior week: excluded
                BalanceSample(at("2026-12-13T22:00:00"), 100.0), // anchor before Monday 00:00
                BalanceSample(at("2026-12-14T09:00:00"), 94.5),  // Monday drop: 5.5
                BalanceSample(at("2026-12-17T18:00:00"), 88.0),  // Thursday drop: 6.5
                BalanceSample(at("2026-12-21T08:00:00"), 70.0),  // next week: excluded
            ),
        )

        val cost = ZineWeeklyCostCollector.aggregate(
            weekStartIso = weekStartIso,
            balanceSamplesByAccount = samples,
            tokenEntries = emptyList(),
            dbMessageRows = emptyList(),
            imageEntries = emptyList(),
            zone = zone,
        )

        assertEquals(12.0, cost.monetwlYuan!!, 1e-6)
        assertEquals(listOf(5.5, 0.0, 0.0, 6.5, 0.0, 0.0, 0.0), cost.daily.map { it.monetwlYuan })
        assertNull(cost.deepSeekCny)
        assertNull(cost.deepSeekUsd)
        assertEquals(12.0, cost.totalCny!!, 1e-6)
        assertTrue(cost.hasBalanceSpend)
        assertTrue(cost.hasAnyData)
    }

    @Test
    fun `mid-week top-up is ignored and subsequent drops still accumulate`() {
        val samples = mapOf(
            BalanceAccounts.MONETWL to listOf(
                BalanceSample(at("2026-12-13T23:00:00"), 20.0),
                BalanceSample(at("2026-12-14T12:00:00"), 15.0),   // -5.0
                BalanceSample(at("2026-12-16T09:00:00"), 115.0),  // +100.0 top-up
                BalanceSample(at("2026-12-18T20:00:00"), 111.25), // -3.75
            ),
        )

        val cost = ZineWeeklyCostCollector.aggregate(
            weekStartIso = weekStartIso,
            balanceSamplesByAccount = samples,
            tokenEntries = emptyList(),
            dbMessageRows = emptyList(),
            imageEntries = emptyList(),
            zone = zone,
        )

        assertEquals(8.75, cost.monetwlYuan!!, 1e-6)
        assertEquals(8.75, cost.totalCny!!, 1e-6)
        assertEquals(listOf(5.0, 0.0, 0.0, 0.0, 3.75, 0.0, 0.0), cost.daily.map { it.totalCny })
    }

    @Test
    fun `cny and usd balances stay strictly separated across accounts`() {
        val samples = mapOf(
            BalanceAccounts.MONETWL to listOf(
                BalanceSample(at("2026-12-14T08:00:00"), 50.0),
                BalanceSample(at("2026-12-19T20:00:00"), 46.5), // 3.5 CNY
            ),
            BalanceAccounts.deepSeek("conn-a", "CNY") to listOf(
                BalanceSample(at("2026-12-14T08:00:00"), 30.0),
                BalanceSample(at("2026-12-19T20:00:00"), 27.2), // 2.8 CNY
            ),
            BalanceAccounts.deepSeek("conn-b", "CNY") to listOf(
                BalanceSample(at("2026-12-15T08:00:00"), 10.0),
                BalanceSample(at("2026-12-18T20:00:00"), 9.0),  // 1.0 CNY
            ),
            BalanceAccounts.deepSeek("conn-a", "USD") to listOf(
                BalanceSample(at("2026-12-14T08:00:00"), 20.0),
                BalanceSample(at("2026-12-19T20:00:00"), 18.75), // 1.25 USD
            ),
        )

        val cost = ZineWeeklyCostCollector.aggregate(
            weekStartIso = weekStartIso,
            balanceSamplesByAccount = samples,
            tokenEntries = emptyList(),
            dbMessageRows = emptyList(),
            imageEntries = emptyList(),
            zone = zone,
        )

        assertEquals(3.5, cost.monetwlYuan!!, 1e-6)
        assertEquals(3.8, cost.deepSeekCny!!, 1e-6)
        assertEquals(1.25, cost.deepSeekUsd!!, 1e-6)
        // USD must never be mixed into totalCny.
        assertEquals(7.3, cost.totalCny!!, 1e-6)
        assertEquals(1.0, cost.daily[4].deepSeekCny, 1e-6)
        assertEquals(1.25, cost.daily[5].deepSeekUsd, 1e-6)
        assertEquals(6.3, cost.daily[5].totalCny, 1e-6)
    }

    @Test
    fun `shared DeepSeek balance drops once even when the second connection notices a day later`() {
        val samples = mapOf(
            BalanceAccounts.deepSeek("b", "CNY") to listOf(
                BalanceSample(at("2026-12-13T23:00:00"), 30.0),
                BalanceSample(at("2026-12-15T00:01:00"), 25.0),
            ),
            BalanceAccounts.deepSeek("a", "CNY") to listOf(
                BalanceSample(at("2026-12-13T22:00:00"), 30.0),
                BalanceSample(at("2026-12-14T23:59:00"), 25.0),
            ),
        )
        val separate = ZineWeeklyCostCollector.aggregate(weekStartIso, samples, emptyList(), emptyList(), emptyList(), zone)
        assertEquals(10.0, separate.deepSeekCny!!, 1e-6)
        val aliases = mapOf("b" to "a")
        val corrected = ZineWeeklyCostCollector.aggregate(
            weekStartIso, samples, emptyList(), emptyList(), emptyList(), zone,
            deepSeekAliases = aliases, snapshot = separate,
        )
        assertEquals(5.0, corrected.deepSeekCny!!, 1e-6)
        assertEquals(listOf(5.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0), corrected.daily.map { it.deepSeekCny })

        val expired = ZineWeeklyCostCollector.aggregate(
            weekStartIso, emptyMap(), emptyList(), emptyList(), emptyList(), zone,
            deepSeekAliases = aliases, snapshot = corrected,
        )
        assertEquals(corrected.deepSeekCny, expired.deepSeekCny)
        assertEquals(corrected.daily, expired.daily)
    }

    @Test
    fun `shared connections combine sparse samples before charging and keep currencies and other accounts separate`() {
        val samples = mapOf(
            BalanceAccounts.deepSeek("a", "CNY") to listOf(
                BalanceSample(at("2026-12-13T23:50:00"), 20.0),
                BalanceSample(at("2026-12-16T12:00:00"), 50.0), // top-up
            ),
            BalanceAccounts.deepSeek("b", "CNY") to listOf(
                BalanceSample(at("2026-12-14T00:01:00"), 17.0),
                BalanceSample(at("2026-12-17T11:00:00"), 48.0),
            ),
            BalanceAccounts.deepSeek("c", "CNY") to listOf(
                BalanceSample(at("2026-12-14T08:00:00"), 8.0),
                BalanceSample(at("2026-12-15T09:00:00"), 7.0),
            ),
            BalanceAccounts.deepSeek("a", "USD") to listOf(BalanceSample(at("2026-12-14T12:00:00"), 6.0)),
            BalanceAccounts.deepSeek("b", "USD") to listOf(BalanceSample(at("2026-12-20T18:00:00"), 5.5)),
        )
        val cost = ZineWeeklyCostCollector.aggregate(
            weekStartIso, samples, emptyList(), emptyList(), emptyList(), zone, deepSeekAliases = mapOf("b" to "a"),
        )
        assertEquals(6.0, cost.totalCny!!, 1e-6)
        assertEquals(listOf(3.0, 1.0, 0.0, 2.0, 0.0, 0.0, 0.0), cost.daily.map { it.deepSeekCny })
        assertEquals(0.5, cost.deepSeekUsd!!, 1e-6)
        assertEquals(0.5, cost.daily.last().deepSeekUsd, 1e-6)
    }

    @Test
    fun `ark image fen adds to totalCny while unknown-price monetwl covers do not double count`() {
        val samples = mapOf(
            BalanceAccounts.MONETWL to listOf(
                BalanceSample(at("2026-12-14T10:00:00"), 100.0),
                BalanceSample(at("2026-12-16T10:00:00"), 95.0),
            ),
        )
        val images = listOf(
            ImageUsageEntry(
                id = "img-ark-1",
                model = "doubao-seedream-3-0",
                source = "reward",
                estimatedCostFen = 20,
                createdAt = ms("2026-12-15T10:00:00"),
            ),
            ImageUsageEntry(
                id = "img-ark-2",
                model = "doubao-seedream-3-0",
                source = "zine",
                estimatedCostFen = 25,
                createdAt = ms("2026-12-18T14:00:00"),
            ),
            ImageUsageEntry(
                id = "img-monetwl-cover",
                model = "gemini-2.5-flash-image",
                source = "zine",
                estimatedCostFen = -1,
                createdAt = ms("2026-12-19T18:00:00"),
            ),
        )

        val cost = ZineWeeklyCostCollector.aggregate(
            weekStartIso = weekStartIso,
            balanceSamplesByAccount = samples,
            tokenEntries = emptyList(),
            dbMessageRows = emptyList(),
            imageEntries = images,
            zone = zone,
        )

        assertEquals(3, cost.imageCount)
        assertEquals(45, cost.arkImageCostFen)
        assertEquals(0.45, cost.arkImageYuan, 1e-6)
        assertEquals(1, cost.unknownPriceImageCount)
        assertEquals(5.45, cost.totalCny!!, 1e-6)
        assertEquals(listOf(0, 1, 0, 0, 1, 1, 0), cost.daily.map { it.imageCount })
        assertEquals(listOf(0, 20, 0, 0, 25, 0, 0), cost.daily.map { it.arkImageCostFen })
        assertEquals(5.45, cost.daily.sumOf { it.totalCny }, 1e-6)
    }

    @Test
    fun `single sample or missing balance returns null balance spend while tokens still aggregate`() {
        val samples = mapOf(
            // Single sample with no prior anchor: cannot compute delta, never fabricate 0.0
            BalanceAccounts.MONETWL to listOf(
                BalanceSample(at("2026-12-15T12:00:00"), 42.0),
            ),
        )
        val tokens = listOf(
            TokenLedgerEntry(
                messageId = "m1",
                conversationId = "c1",
                model = "", // maps to "unknown", should be skipped for topModel
                promptTokens = 5_000,
                completionTokens = 1_000,
                cacheReadTokens = 0,
                createdAt = ms("2026-12-14T10:00:00"),
                cacheMeasuredInputTokens = 0,
            ),
            TokenLedgerEntry(
                messageId = "m2",
                conversationId = "c1",
                model = "claude-sonnet-4-5",
                promptTokens = 2_000,
                completionTokens = 500,
                cacheReadTokens = 1_000,
                createdAt = ms("2026-12-16T15:00:00"),
                cacheMeasuredInputTokens = 2_000,
            ),
        )
        val dbRows = listOf(
            // Duplicate of m2 -> deduped
            TokenUsageRow(
                id = "m2",
                conversationId = "c1",
                role = "assistant",
                model = "claude-sonnet-4-5",
                tokensIn = 2_000,
                tokensOut = 500,
                contentLen = 300,
                createdAt = ms("2026-12-16T15:00:00"),
            ),
            // Extra DB-only historical assistant row
            TokenUsageRow(
                id = "m3",
                conversationId = "c2",
                role = "assistant",
                model = "deepseek-chat",
                tokensIn = 600,
                tokensOut = 200,
                contentLen = 100,
                createdAt = ms("2026-12-19T21:00:00"),
            ),
        )

        val cost = ZineWeeklyCostCollector.aggregate(
            weekStartIso = weekStartIso,
            balanceSamplesByAccount = samples,
            tokenEntries = tokens,
            dbMessageRows = dbRows,
            imageEntries = emptyList(),
            zone = zone,
        )

        assertNull(cost.monetwlYuan)
        assertNull(cost.deepSeekCny)
        assertNull(cost.deepSeekUsd)
        assertFalse(cost.hasBalanceSpend)
        assertNull(cost.totalCny)
        assertTrue(cost.hasAnyData)
        assertEquals(7_600L, cost.inputTokens)
        assertEquals(1_700L, cost.outputTokens)
        assertEquals(9_300L, cost.totalTokens)
        assertEquals(3, cost.turnCount)
        assertEquals(listOf(1, 0, 1, 0, 0, 1, 0), cost.daily.map { it.turnCount })
        assertEquals(0.5f, cost.cacheHitRate!!, 1e-4f)
        assertEquals("claude-sonnet-4-5", cost.topModel)
    }

    @Test
    fun `cross-week reply counts only on the Shanghai day it finished`() {
        val started = TokenUsageRow("m", "c", "assistant", "gpt-4o", 200, 80, 120, ms("2026-12-20T23:59:59"))
        val finished = TokenLedgerEntry("m", "c", "gpt-4o", 200, 80, createdAt = ms("2026-12-21T00:00:01"))
        fun week(start: String) = ZineWeeklyCostCollector.aggregate(
            start, emptyMap(), listOf(finished), listOf(started), emptyList(), zone,
        )

        val previous = week(weekStartIso)
        assertEquals(0, previous.turnCount)
        assertEquals(0L, previous.totalTokens)
        assertEquals(0, previous.daily.sumOf { it.turnCount })
        val next = week("2026-12-21")
        assertEquals(1, next.turnCount)
        assertEquals(280L, next.totalTokens)
        assertEquals(listOf(1, 0, 0, 0, 0, 0, 0), next.daily.map { it.turnCount })
    }

    @Test
    fun `mergeWithSnapshot preserves historical balance spend when live snapshots have expired`() {
        val snapshot = ZineWeeklyCost(
            monetwlYuan = 12.4,
            deepSeekCny = 3.1,
            deepSeekUsd = 0.8,
            imageCount = 2,
            arkImageCostFen = 40,
            unknownPriceImageCount = 0,
            inputTokens = 1_000L,
            outputTokens = 500L,
            cacheHitRate = 0.4f,
            turnCount = 4,
            topModel = "deepseek-chat",
            daily = List(7) { day ->
                when (day) {
                    0 -> ZineCostDay(monetwlYuan = 12.4, deepSeekUsd = 0.8)
                    4 -> ZineCostDay(deepSeekCny = 3.1, arkImageCostFen = 40, imageCount = 2, turnCount = 4)
                    else -> ZineCostDay()
                }
            },
        )
        val recomputed = ZineWeeklyCost(
            monetwlYuan = null,
            deepSeekCny = null,
            deepSeekUsd = null,
            imageCount = 3,
            arkImageCostFen = 60,
            unknownPriceImageCount = 1,
            inputTokens = 2_000L,
            outputTokens = 800L,
            cacheHitRate = 0.75f,
            turnCount = 6,
            topModel = "claude-opus-4",
            daily = List(7) { day ->
                if (day == 4) ZineCostDay(arkImageCostFen = 60, imageCount = 3, turnCount = 6) else ZineCostDay()
            },
        )

        val merged = recomputed.mergeWithSnapshot(snapshot)

        assertEquals(12.4, merged.monetwlYuan!!, 1e-6)
        assertEquals(3.1, merged.deepSeekCny!!, 1e-6)
        assertEquals(0.8, merged.deepSeekUsd!!, 1e-6)
        assertEquals(3, merged.imageCount)
        assertEquals(60, merged.arkImageCostFen)
        assertEquals(1, merged.unknownPriceImageCount)
        assertEquals(2_000L, merged.inputTokens)
        assertEquals(800L, merged.outputTokens)
        assertEquals(0.75f, merged.cacheHitRate!!, 1e-4f)
        assertEquals(6, merged.turnCount)
        assertEquals("claude-opus-4", merged.topModel)
        assertEquals(snapshot.daily[0], merged.daily[0])
        assertEquals(recomputed.daily[4].copy(deepSeekCny = 3.1), merged.daily[4])

        // When live recompute has zero tokens, snapshot token metrics are preserved too.
        val emptyLive = ZineWeeklyCost()
        val fallback = emptyLive.mergeWithSnapshot(snapshot)
        assertEquals(snapshot, fallback)
    }

    @Test
    fun `zero activity week and invalid weekStartIso return empty cost`() {
        val empty = ZineWeeklyCostCollector.aggregate(
            weekStartIso = weekStartIso,
            balanceSamplesByAccount = emptyMap(),
            tokenEntries = emptyList(),
            dbMessageRows = emptyList(),
            imageEntries = emptyList(),
            zone = zone,
        )
        assertFalse(empty.hasAnyData)
        assertFalse(empty.hasBalanceSpend)
        assertNull(empty.totalCny)
        assertEquals(0L, empty.totalTokens)

        val invalid = ZineWeeklyCostCollector.aggregate(
            weekStartIso = "not-a-date",
            balanceSamplesByAccount = mapOf(
                BalanceAccounts.MONETWL to listOf(
                    BalanceSample(at("2026-12-14T08:00:00"), 10.0),
                    BalanceSample(at("2026-12-15T08:00:00"), 5.0),
                ),
            ),
            tokenEntries = emptyList(),
            dbMessageRows = emptyList(),
            imageEntries = emptyList(),
            zone = zone,
        )
        assertEquals(ZineWeeklyCost(), invalid)
    }

    @Test
    fun `token ledger aggregate and aggregateImages respect untilEpochMs upper bound`() {
        val since = ms("2026-12-14T00:00:00")
        val until = ms("2026-12-20T23:59:59")

        val entries = listOf(
            TokenLedgerEntry("before", "c1", "gpt-4o", 100, 50, createdAt = ms("2026-12-13T23:59:59")),
            TokenLedgerEntry("in-week", "c1", "gpt-4o", 300, 120, createdAt = ms("2026-12-16T12:00:00")),
            TokenLedgerEntry("after", "c1", "gpt-4o", 900, 400, createdAt = ms("2026-12-21T00:00:01")),
        )
        val dbRows = listOf(
            TokenUsageRow("db-in", "c1", "assistant", "deepseek-chat", 200, 80, 120, ms("2026-12-20T23:59:59")),
            TokenUsageRow("db-after", "c1", "assistant", "deepseek-chat", 500, 200, 240, ms("2026-12-21T00:00:00")),
        )
        val report = TokenLedger.aggregate(
            entries = entries,
            dbRows = dbRows,
            conversationTitles = emptyMap(),
            sinceEpochMs = since,
            untilEpochMs = until,
        )
        assertEquals(500L, report.totalInputTokens)
        assertEquals(200L, report.totalOutputTokens)
        assertEquals(2, report.turnCount)

        val images = listOf(
            ImageUsageEntry("img-before", "seedream", estimatedCostFen = 13, createdAt = ms("2026-12-13T23:59:59")),
            ImageUsageEntry("img-in", "seedream", estimatedCostFen = 20, createdAt = ms("2026-12-14T00:00:00")),
            ImageUsageEntry("img-after", "seedream", estimatedCostFen = 30, createdAt = ms("2026-12-21T00:00:00")),
        )
        val imgSummary = TokenLedger.aggregateImages(images, sinceEpochMs = since, untilEpochMs = until)
        assertEquals(1, imgSummary.imageCount)
        assertEquals(20, imgSummary.estimatedCostFen)
    }

    @Test
    fun `personal archive zineOf strips weeklyCost unless includeUsage is true`() {
        val cost = ZineWeeklyCost(
            monetwlYuan = 9.9, inputTokens = 1_200L, outputTokens = 400L, turnCount = 2,
            daily = List(7) { if (it == 6) ZineCostDay(monetwlYuan = 9.9, turnCount = 2) else ZineCostDay() },
        )
        val state = ZineState(
            issues = listOf(
                sampleIssue(id = "2026-W51", weeklyCost = cost),
                sampleIssue(id = "2026-W50", weeklyCost = null),
            ),
        )

        val redactedDefault = PersonalArchive.zineOf(state)
        assertNull(redactedDefault.issues[0].weeklyCost)
        assertNull(redactedDefault.issues[1].weeklyCost)

        val redactedExplicit = PersonalArchive.zineOf(state, includeUsage = false)
        assertNull(redactedExplicit.issues[0].weeklyCost)

        val withUsage = PersonalArchive.zineOf(state, includeUsage = true)
        assertEquals(cost, withUsage.issues[0].weeklyCost)
        assertNull(withUsage.issues[1].weeklyCost)
    }

    @Test
    fun `legacy weekly summary without daily values keeps totals without inventing days`() {
        val cost = Json.decodeFromString(ZineWeeklyCost.serializer(), """{"monetwlYuan":9.9,"turnCount":2}""")
        assertEquals(9.9, cost.totalCny!!, 1e-6)
        assertEquals(2, cost.turnCount)
        assertTrue(cost.daily.isEmpty())
    }

    @Test
    fun `legacy zine issue json without weeklyCost deserializes to null`() {
        val json = Json { ignoreUnknownKeys = true }
        val encoded = json.encodeToString(ZineIssue.serializer(), sampleIssue(id = "2026-W51", weeklyCost = null))
        assertFalse(encoded.contains("weeklyCost"))
        val decoded = json.decodeFromString(ZineIssue.serializer(), encoded)
        assertNull(decoded.weeklyCost)
    }
}
