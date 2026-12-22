package com.simplechat.app.memory

import android.content.SharedPreferences
import com.simplechat.app.notes.StickyNoteToolSession
import java.io.File
import java.lang.reflect.Proxy
import java.nio.file.Files
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryTieringTest {

    private val baseNowMs = 1_800_000_000_000L
    private val oldEnoughMs = baseNowMs - MemoryTiering.MIN_STALE_AGE_MS - 60_000L

    @Test
    fun `exponential decay halves every 15 turns and hit update adds weight on top of decayed score`() {
        val entry = MemoryEntry(
            id = "e1",
            content = "喜欢用 Kotlin 写 Android",
            decayScore = 4.0,
            lastReferencedTurn = 10L,
            referenceCount = 2,
        )
        assertEquals(4.0, MemoryTiering.effectiveScore(entry, 10L), 1e-9)
        assertEquals(2.0, MemoryTiering.effectiveScore(entry, 25L), 1e-6)
        assertEquals(1.0, MemoryTiering.effectiveScore(entry, 40L), 1e-6)

        val updated = MemoryTiering.applyTurnHits(
            entries = listOf(entry),
            hits = mapOf("e1" to MemoryTiering.WEIGHT_VERIFIED_CITATION),
            turnCounter = 25L,
            nowMs = baseNowMs,
        ).single()
        assertEquals(3, updated.referenceCount)
        assertEquals(25L, updated.lastReferencedTurn)
        assertEquals(baseNowMs, updated.lastReferencedAt)
        assertEquals(4.0, updated.decayScore, 1e-6) // decayed 2.0 + 2.0 citation weight
    }

    @Test
    fun `three real engagement signals take max weight once per turn while passive context injection is ignored`() {
        val cited = MemoryEntry(id = "m-cited", topic = "编程语言", content = "主力使用 Kotlin", category = "profile")
        val recalled = MemoryEntry(id = "m-recalled", topic = "咖啡", content = "每天喝冰美式", category = "preference")
        val lexical = MemoryEntry(id = "m-lex", topic = "猫咪品种", content = "养了一只布偶猫", category = "profile")
        val semantic = MemoryEntry(id = "m-sem", topic = "作息", content = "晚上十一点睡觉", category = "preference")
        val passive = MemoryEntry(id = "m-passive", topic = "运动", content = "周末喜欢爬山", category = "preference")
        val all = listOf(cited, recalled, lexical, semantic, passive)

        // Passive injection never mutates entries.
        val ctx = MemorySelection.contextWithSources(all, "你好")
        assertEquals(5, ctx.entries.size)
        assertTrue(ctx.entries.all { it.referenceCount == 0 && it.decayScore == 0.0 })

        // Multiple signals on m-cited collapse to max weight (2.0) and increment referenceCount by +1 only.
        val hits = MemoryTiering.collectTurnHits(
            activeEntries = all,
            citedMemoryIds = setOf("m-cited"),
            recalledOrUpdatedIds = setOf("m-cited", "m-recalled"),
            userText = "最近在聊猫咪品种和编程语言",
            semanticScores = mapOf("m-sem" to 0.45f, "m-passive" to 0.44f),
        )
        assertEquals(2.0, hits["m-cited"]!!, 1e-9)
        assertEquals(1.5, hits["m-recalled"]!!, 1e-9)
        assertEquals(1.0, hits["m-lex"]!!, 1e-9)
        assertEquals(1.0, hits["m-sem"]!!, 1e-9)
        assertFalse("m-passive" in hits)

        val touched = MemoryTiering.applyTurnHits(all, hits, turnCounter = 5L, nowMs = baseNowMs)
        assertEquals(1, touched.first { it.id == "m-cited" }.referenceCount)
        assertEquals(0, touched.first { it.id == "m-passive" }.referenceCount)
    }

    @Test
    fun `C2 burst session guard blocks proactive migration until both 20 turns and 7 days have elapsed`() {
        val recentBurst = MemoryEntry(
            id = "burst",
            topic = "烹饪",
            content = "周末想学做红烧肉",
            category = "goal",
            createdAt = baseNowMs - 2L * 24 * 60 * 60 * 1000L,
            updatedAt = baseNowMs - 1L * 24 * 60 * 60 * 1000L,
            lastReferencedTurn = 1L,
            lastReferencedAt = baseNowMs - 1L * 24 * 60 * 60 * 1000L,
        )
        val oldGoal = MemoryEntry(
            id = "old",
            topic = "旧项目",
            content = "去年做过小程序调研",
            category = "goal",
            createdAt = oldEnoughMs,
            updatedAt = oldEnoughMs,
            lastReferencedTurn = 1L,
            lastReferencedAt = oldEnoughMs,
        )

        // Turn 20 (delta = 19 < 20): neither eligible.
        assertTrue(MemoryTiering.selectStaleMigrations(listOf(recentBurst, oldGoal), currentTurn = 20L, nowMs = baseNowMs).isEmpty())

        // Turn 26 (delta = 25 >= 20): recentBurst is still blocked by 7-day burst guard; oldGoal migrates.
        val migrated = MemoryTiering.selectStaleMigrations(listOf(recentBurst, oldGoal), currentTurn = 26L, nowMs = baseNowMs)
        assertEquals(listOf("old"), migrated.map { it.id })
    }

    @Test
    fun `profiles and preferences migrate in activity order without a protected reserve`() {
        val traits = (1..20).map { i ->
            MemoryEntry(
                id = "trait-${i.toString().padStart(2, '0')}",
                topic = "画像$i",
                content = "静默核心背景 $i",
                category = if (i % 2 == 0) "profile" else "preference",
                createdAt = oldEnoughMs - i * 1000L,
                updatedAt = oldEnoughMs + i * 1000L,
                lastReferencedTurn = 0L,
                lastReferencedAt = oldEnoughMs,
                decayScore = 0.0,
            )
        }

        val migrated = MemoryTiering.selectStaleMigrations(traits.reversed(), currentTurn = 50L, nowMs = baseNowMs)
        assertEquals(traits.take(8), migrated)
        for (candidate in traits) {
            assertEquals(candidate, MemoryTiering.selectEvictionVictim(listOf(candidate), currentTurn = 50L))
        }
        assertEquals(traits[1], MemoryTiering.selectEvictionVictim(traits, 50L, setOf(traits.first().id)))
    }

    @Test
    fun `explicit persona labels only protect against stale goal cleanup`() {
        val old = MemoryEntry(content = "灰狼，左眉有疤", updatedAt = 1L)
        val identities = listOf(
            old.copy(id = "a", topic = "用户人设", category = "agreement"),
            old.copy(id = "b", content = "我的兽设是一只灰狼"),
            old.copy(id = "c", topic = "My Persona", category = "goal"),
        )
        assertEquals(identities, MemoryTiering.selectStaleMigrations(identities.reversed(), 80, baseNowMs))
        assertEquals(identities.first(), MemoryTiering.selectEvictionVictim(identities.reversed(), 80))
        assertTrue(MemoryStaleness.staleGoals(identities, baseNowMs).isEmpty())
        assertEquals(old, MemoryTiering.selectEvictionVictim(identities + old, 80, identities.map { it.id }.toSet()))
    }

    @Test
    fun `automatic compression starts above 100000 characters and continues only above 80000 with backoff`() {
        fun warehouse(chars: Int, pending: Boolean = false) = MemoryWarehouseState(
            entries = "字".repeat(chars).chunked(250).mapIndexed { i, text ->
                WarehouseEntry(MemoryEntry(id = "e$i", content = text), archivedAt = oldEnoughMs)
            },
            compressionPending = pending,
        )
        assertFalse(MemoryTiering.canAutoCompress(warehouse(100_000), baseNowMs))
        assertTrue(MemoryTiering.canAutoCompress(warehouse(100_001), baseNowMs))
        assertFalse(MemoryTiering.canAutoCompress(warehouse(80_001), baseNowMs))
        assertFalse(MemoryTiering.canAutoCompress(warehouse(80_000, pending = true), baseNowMs))
        val running = warehouse(80_001, pending = true)
        assertTrue(MemoryTiering.canAutoCompress(running, baseNowMs))
        val retryAt = baseNowMs + MemoryTiering.COMPRESS_FAILURE_BACKOFF_MS
        for (blocked in listOf(
            running.copy(lastCompressionFailedAt = baseNowMs),
            running.copy(lastEmptyCompressionAt = baseNowMs),
        )) {
            assertFalse(MemoryTiering.canAutoCompress(blocked, retryAt - 1))
            assertTrue(MemoryTiering.canAutoCompress(blocked, retryAt))
        }
    }

    @Test
    fun `new and restored memories cannot be evicted for ten turns even when they are the only candidates`() {
        val goal = MemoryEntry(id = "goal", content = "Practice piano", category = "goal")
        val older = MemoryEntry(id = "older", content = "Learn guitar", category = "goal", updatedAt = oldEnoughMs, decayScore = 4.0)
        for (turn in listOf(0L, 30L)) {
            val fresh = MemoryTiering.initializeNewEntry(goal, turn, baseNowMs)
            val restored = MemoryTiering.promoteEntry(goal, turn, baseNowMs)
            for (entry in listOf(fresh, restored)) {
                val lowScore = entry.copy(decayScore = 0.0)
                assertNull(MemoryTiering.selectEvictionVictim(listOf(lowScore), currentTurn = turn))
                assertNull(MemoryTiering.selectEvictionVictim(listOf(lowScore), currentTurn = turn + 9))
                assertEquals(older, MemoryTiering.selectEvictionVictim(listOf(lowScore, older), currentTurn = turn + 9))
                assertEquals(lowScore, MemoryTiering.selectEvictionVictim(listOf(lowScore, older), currentTurn = turn + 10))
            }
        }
    }

    @Test
    fun `proactive migration respects pinned, pending reminder, promotion cooldown, and per-turn cap of 8`() {
        val pinned = MemoryEntry(
            id = "pinned",
            content = "置顶目标",
            category = "goal",
            pinned = true,
            updatedAt = oldEnoughMs,
            lastReferencedAt = oldEnoughMs,
        )
        val pendingReminder = MemoryEntry(
            id = "pending-rem",
            content = "待提醒目标",
            category = "goal",
            remindAt = baseNowMs + 3_600_000L,
            updatedAt = oldEnoughMs,
            lastReferencedAt = oldEnoughMs,
        )
        val completedReminder = MemoryEntry(
            id = "done-rem",
            content = "已触达提醒目标",
            category = "goal",
            remindAt = oldEnoughMs,
            remindedAt = oldEnoughMs + 1000L,
            updatedAt = oldEnoughMs,
            lastReferencedAt = oldEnoughMs,
        )
        val inCooldown = MemoryEntry(
            id = "cooldown",
            content = "刚恢复的冷目标",
            category = "goal",
            updatedAt = oldEnoughMs,
            lastReferencedTurn = 0L,
            lastReferencedAt = oldEnoughMs,
            promotedAtTurn = 45L,
            promotedAt = baseNowMs,
        )
        val staleGoals = (1..12).map { i ->
            MemoryEntry(
                id = "g-${i.toString().padStart(2, '0')}",
                content = "旧目标 $i",
                category = "goal",
                updatedAt = oldEnoughMs - (100 - i) * 1000L,
                lastReferencedTurn = 0L,
                lastReferencedAt = oldEnoughMs,
            )
        }

        val all = listOf(pinned, pendingReminder, completedReminder, inCooldown) + staleGoals
        val migrated = MemoryTiering.selectStaleMigrations(all, currentTurn = 50L, nowMs = baseNowMs)
        assertEquals(MemoryTiering.MAX_STALE_MIGRATIONS_PER_TURN, migrated.size)
        assertFalse(migrated.any { it.id in setOf("pinned", "pending-rem", "cooldown") })
    }

    @Test
    fun `C3 and C4 capacity eviction protects pinned and pending reminders, applies cooldown hysteresis, and follows tie-breakers`() {
        // C4: all 160 pinned or pending reminder -> no victim.
        val allProtected = (1..80).map {
            MemoryEntry(id = "pin-$it", content = "p$it", pinned = true)
        } + (1..80).map {
            MemoryEntry(id = "rem-$it", content = "r$it", remindAt = baseNowMs + 60_000L)
        }
        assertNull(MemoryTiering.selectEvictionVictim(allProtected, currentTurn = 30L))

        // C3: promoted entry A is in 10-turn cooldown; coldest non-cooldown entry C is evicted instead.
        val promotedA = MemoryTiering.promoteEntry(
            MemoryEntry(id = "A", content = "刚恢复的条目A", category = "goal", updatedAt = 1L, decayScore = 0.0),
            currentTurn = 30L,
            nowMs = baseNowMs,
        )
        assertEquals(30L, promotedA.promotedAtTurn)
        assertTrue(abs(promotedA.decayScore - 3.0) < 1e-9)

        val coldC = MemoryEntry(id = "C", content = "非冷却最冷条目C", category = "goal", updatedAt = 10L, decayScore = 0.5, lastReferencedTurn = 10L)
        val warmerD = MemoryEntry(id = "D", content = "较热条目D", category = "goal", updatedAt = 20L, decayScore = 5.0, lastReferencedTurn = 29L)
        val victimAt35 = MemoryTiering.selectEvictionVictim(listOf(promotedA, coldC, warmerD), currentTurn = 35L)
        assertEquals("C", victimAt35?.id)

        // Even if A somehow had lower score than coldC during cooldown, non-cooldown coldC is still chosen first.
        val lowScoreCooldownA = promotedA.copy(decayScore = 0.0)
        assertEquals("C", MemoryTiering.selectEvictionVictim(listOf(lowScoreCooldownA, coldC), currentTurn = 39L)?.id)
        // At turn 40 (30 + 10), cooldown ends and A becomes eligible.
        assertEquals("A", MemoryTiering.selectEvictionVictim(listOf(lowScoreCooldownA, coldC), currentTurn = 40L)?.id)

        // Equal score and reference turn fall back to update time and ID regardless of category.
        val goal = MemoryEntry(id = "t-goal", content = "g", category = "goal", updatedAt = 500L)
        val uncat = MemoryEntry(id = "t-empty", content = "e", category = "", updatedAt = 100L)
        val agreement = MemoryEntry(id = "t-agree", content = "a", category = "agreement", updatedAt = 100L)
        assertEquals(agreement, MemoryTiering.selectEvictionVictim(listOf(uncat, goal, agreement), currentTurn = 10L))
        assertEquals(uncat, MemoryTiering.selectEvictionVictim(listOf(goal, uncat), currentTurn = 10L))
        val unknown = uncat.copy(category = "legacy")
        assertEquals(unknown, MemoryTiering.selectEvictionVictim(listOf(goal, unknown), currentTurn = 10L))
    }

    @Test
    fun `C5 contentIdentity prevents background telemetry ticks from causing false conflicts or wiping undo banners`() {
        val original = MemoryEntry(
            id = "m1",
            topic = "回答语言",
            content = "默认中文回答",
            category = "preference",
            updatedAt = 1_000L,
            remindAt = 2_000_000L,
        )
        val ticked = original.copy(
            remindedAt = 2_000_500L,
            referenceCount = 7,
            lastReferencedTurn = 18L,
            lastReferencedAt = baseNowMs,
            decayScore = 4.25,
            promotedAtTurn = 12L,
            promotedAt = baseNowMs - 5000L,
        )
        assertEquals(original.contentIdentity(), ticked.contentIdentity())

        // 1. saveFromTool against snapshot before usage tick does NOT conflict and preserves live telemetry.
        val snapshot = listOf(original)
        val liveState = MemoryState(entries = listOf(ticked))
        val updateReq = MemoryWrite(
            content = "默认中文回答，代码注释用英文",
            topic = "回答语言",
            category = "preference",
            evidence = "代码注释用英文",
            conversationId = "c1",
            messageId = "u1",
            memoryId = "m1",
        )
        val (afterSave, saveRes) = MemoryRules.saveFromTool(liveState, updateReq, snapshot, nowMs = baseNowMs)
        assertEquals("updated", saveRes.status)
        assertEquals(7, afterSave.entries.single().referenceCount)
        assertEquals(4.25, afterSave.entries.single().decayScore, 1e-9)

        // 2. deleteFromTool against snapshot before usage tick does NOT conflict.
        val (_, delRes) = MemoryRules.deleteFromTool(liveState, "m1", snapshot)
        assertEquals("deleted", delRes.status)

        // 3. confirmSuggestion against candidate captured before usage tick does NOT conflict.
        val candidate = VoiceMemoryExtractor.Candidate(
            topic = "回答语言",
            category = "preference",
            content = "默认中文，专业术语保留英文",
            sourceConversationId = "c1",
            sourceMessageId = "u2",
            existingId = "m1",
            evidence = "专业术语保留英文",
            previousContent = original.content,
            previousEntry = original,
        )
        assertEquals("updated", MemoryRules.confirmSuggestion(liveState, candidate, MemoryOrigin.MODEL_SUGGEST).second.status)

        // 4. invalidateChangedReceipts and invalidateConsolidationUndo ignore telemetry-only changes.
        val withReceipts = MemoryState(
            entries = listOf(original),
            undoOperations = mapOf("m1" to "op-1"),
            consolidationUndoEntries = listOf(original),
        )
        val afterTick = withReceipts.copy(entries = listOf(ticked), globalTurnCounter = 18L)
        assertEquals(mapOf("m1" to "op-1"), MemoryRules.invalidateChangedReceipts(withReceipts, afterTick).undoOperations)
        assertNotNull(MemoryRules.invalidateConsolidationUndo(withReceipts, afterTick).consolidationUndoEntries)

        // 5. MemoryConsolidation.Plan.applyTo succeeds after usage tick and preserves live telemetry.
        val e2 = MemoryEntry(id = "m2", topic = "旧目标", content = "看一本书", category = "goal", updatedAt = 1_000L)
        val plan = MemoryConsolidation.parseAndPlan("""{"ops":[{"op":"drop","id":"m2"}]}""", listOf(original, e2))!!
        val applied = plan.applyTo(MemoryState(entries = listOf(ticked, e2)))
        assertNotNull(applied)
        assertEquals(1, applied!!.entries.size)
        assertEquals(7, applied.entries.single().referenceCount)
        assertEquals(4.25, applied.entries.single().decayScore, 1e-9)

        // 6. MemoryStaleness.keepReviewed / removeReviewed tolerate usage ticks.
        val staleGoal = MemoryEntry(id = "g1", topic = "目标", content = "学 Rust", category = "goal", updatedAt = baseNowMs - 100L * MemoryStaleness.DAY_MS)
        val tickedGoal = staleGoal.copy(referenceCount = 2, decayScore = 1.5, lastReferencedTurn = 4L)
        val (keptState, kept) = MemoryStaleness.keepReviewed(MemoryState(entries = listOf(tickedGoal)), staleGoal, baseNowMs)
        assertTrue(kept)
        assertEquals(2, keptState.entries.single().referenceCount)
        val (removedState, removedCount) = MemoryStaleness.removeReviewed(MemoryState(entries = listOf(tickedGoal)), listOf(staleGoal), baseNowMs)
        assertEquals(1, removedCount)
        assertTrue(removedState.entries.isEmpty())
    }

    @Test
    fun `sticky-note half-year boundaries and 90-day stale review are present in policies and extractors`() {
        val session = MemoryToolSession(
            conversationId = "c",
            messageId = "m",
            userText = "你好",
            read = { MemoryState() },
            save = { _, _ -> MemorySaveResult("existing") },
            reportError = {},
        )
        assertTrue(session.cacheablePolicy.contains("便签板"))
        assertTrue(session.cacheablePolicy.contains("大约半年以内"))
        assertTrue(session.cacheablePolicy.contains("超过半年左右"))
        assertTrue(session.cacheablePolicy.contains("并非硬性截止线"))
        assertTrue(session.cacheablePolicy.contains("超过 90 天未更新"))
        assertFalse(session.cacheablePolicy.contains("超过 30 天未更新"))
        assertTrue(session.cacheablePolicy.contains("include_archive=true"))
        assertTrue(session.cacheablePolicy.contains("restore_memory"))

        val saveCategoryDesc = session.definitions
            .first { it.function["name"]!!.jsonPrimitive.content == "save_memory" }
            .function["parameters"]!!.jsonObject["properties"]!!.jsonObject["category"]!!.jsonObject["description"]!!.jsonPrimitive.content
        assertTrue(saveCategoryDesc.contains("超过半年左右"))
        assertTrue(saveCategoryDesc.contains("half a year"))
        assertTrue(saveCategoryDesc.contains("便签板"))

        assertTrue(StickyNoteToolSession.POLICY.contains("大约半年以内"))
        assertTrue(StickyNoteToolSession.POLICY.contains("超过半年左右"))
        assertTrue(StickyNoteToolSession.POLICY.contains("非硬性日期限制"))
        assertTrue(StickyNoteToolSession.POLICY.contains("长期记忆（goal）"))
        assertFalse(StickyNoteToolSession.POLICY.contains("几天到数周"))

        assertTrue(PostTurnMemoryExtractor.SYSTEM_PROMPT.contains("大约半年以内"))
        assertTrue(PostTurnMemoryExtractor.SYSTEM_PROMPT.contains("超过半年左右"))
        assertTrue(PostTurnMemoryExtractor.SYSTEM_PROMPT.contains("并非硬性截止线"))
        assertTrue(PostTurnMemoryExtractor.SYSTEM_PROMPT.contains("便签板"))

        assertTrue(VoiceMemoryExtractor.SYSTEM_PROMPT.contains("大约半年以内"))
        assertTrue(VoiceMemoryExtractor.SYSTEM_PROMPT.contains("超过半年左右"))
        assertTrue(VoiceMemoryExtractor.SYSTEM_PROMPT.contains("并非硬性界限"))
        assertTrue(VoiceMemoryExtractor.SYSTEM_PROMPT.contains("便签板"))
    }

    @Test
    fun `3-step undo history caps FIFO at 3, survives normal edits, and supports sequential rollback`() = runBlocking {
        val dir = Files.createTempDirectory("undo-history-fifo").toFile()
        try {
            var clock = baseNowMs
            val fixture = UndoFixture(dir, nowMs = { clock })
            val initial = (1..5).map { i ->
                MemoryEntry(id = "e$i", topic = "话题$i", content = "内容 $i", category = "preference", updatedAt = baseNowMs)
            }
            fixture.store.restore { MemoryState(entries = initial) to Unit }

            // Op 1: delete e1
            clock += 1_000L
            fixture.store.delete("e1")
            // No-op delete of unknown ID must not pollute history
            fixture.store.delete("nonexistent")
            assertEquals(1, fixture.store.read().effectiveUndoHistory.size)

            // Op 2: demote e2 to warehouse
            clock += 1_000L
            assertTrue(fixture.store.demoteToWarehouse("e2"))
            assertFalse(fixture.store.demoteToWarehouse("nonexistent"))
            val pending = fixture.warehouseStore.read().pending
            assertEquals(listOf("e2"), pending.map { it.entry.id })

            // Op 3: consolidation dropping e3
            clock += 1_000L
            val curBeforeConsolidate = fixture.store.read().entries
            val plan = MemoryConsolidation.parseAndPlan("""{"ops":[{"op":"drop","id":"e3"}]}""", curBeforeConsolidate)!!
            assertTrue(fixture.store.applyConsolidation(plan))

            // Op 4: batch deleteSelected e4 -> pushes out Op 1 (FIFO cap = 3)
            clock += 1_000L
            fixture.store.deleteSelected(setOf("e4"))

            // Ordinary manual edit must NOT wipe consolidationUndoHistory
            fixture.store.upsert(fixture.store.read().entries.single().copy(content = "内容 5 修改版"))

            val history = fixture.store.read().effectiveUndoHistory
            assertEquals(MemoryRules.MAX_UNDO_HISTORY, history.size)
            assertEquals(
                listOf(
                    MemoryUndoSnapshot.KIND_DELETE,
                    MemoryUndoSnapshot.KIND_CONSOLIDATION,
                    MemoryUndoSnapshot.KIND_ARCHIVE,
                ),
                history.map { it.kind },
            )
            assertEquals(2, history[0].activeCountBefore)
            assertEquals(1, history[0].activeCountAfter)
            assertEquals(3, history[1].activeCountBefore)
            assertEquals(2, history[1].activeCountAfter)
            assertEquals(4, history[2].activeCountBefore)
            assertEquals(3, history[2].activeCountAfter)

            // Sequential rollback across all 3 snapshots
            assertTrue(fixture.store.undoHistorySnapshot(history[0].id))
            assertEquals(listOf("e4", "e5"), fixture.store.read().entries.map { it.id })
            assertEquals(2, fixture.store.read().effectiveUndoHistory.size)

            assertTrue(fixture.store.undoHistorySnapshot(history[1].id))
            assertEquals(listOf("e3", "e4", "e5"), fixture.store.read().entries.map { it.id })
            assertEquals(1, fixture.store.read().effectiveUndoHistory.size)

            assertTrue(fixture.store.undoHistorySnapshot(history[2].id))
            assertEquals(listOf("e2", "e3", "e4", "e5"), fixture.store.read().entries.map { it.id })
            assertTrue(fixture.warehouseStore.read().pending.isEmpty())
            assertFalse(fixture.warehouseStore.commitBriefs(pending, pending))
            assertTrue(fixture.warehouseStore.read().entries.isEmpty())
            assertEquals("内容 5 修改版", fixture.store.read().entries.last().content)
            assertTrue(fixture.store.read().effectiveUndoHistory.isEmpty())
            assertFalse(fixture.store.undoHistorySnapshot(history[2].id))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `jumping straight to snapshot #2 preserves older snapshot #3, preserves delivered remindedAt, and deduplicates warehouse`() = runBlocking {
        val dir = Files.createTempDirectory("undo-history-jump").toFile()
        try {
            var clock = baseNowMs
            val fixture = UndoFixture(dir, nowMs = { clock })
            val reminded = MemoryEntry(
                id = "rem",
                topic = "体检",
                content = "明天去体检",
                category = "goal",
                remindAt = baseNowMs + 60_000L,
                remindedAt = null,
            )
            val archived = MemoryEntry(id = "arch", topic = "摄影", content = "喜欢胶片摄影", category = "preference")
            val deleted = MemoryEntry(id = "del", topic = "临时", content = "待删条目", category = "goal")
            fixture.store.restore { MemoryState(entries = listOf(reminded, archived, deleted)) to Unit }

            // Op 1 (oldest, index 2 after 3 ops): delete del
            clock += 1_000L
            fixture.store.delete("del")
            // Op 2 (index 1): archive arch -> warehouse
            clock += 1_000L
            assertTrue(fixture.store.demoteToWarehouse("arch"))
            val pending = fixture.warehouseStore.read().pending
            assertEquals(listOf("arch"), pending.map { it.entry.id })
            assertTrue(fixture.warehouseStore.commitBriefs(pending, pending))
            assertEquals(listOf("arch"), fixture.warehouseStore.read().entries.map { it.entry.id })
            // Op 3 (newest, index 0): delete rem? No, keep rem in Active and deliver its reminder, then delete a new entry.
            val extra = MemoryEntry(id = "extra", topic = "附加", content = "附加内容", category = "goal")
            fixture.store.upsert(extra)
            // Deliver reminder on live `rem` entry after Op 2 snapshot was captured
            val deliveredAt = baseNowMs + 120_000L
            fixture.store.restore { state ->
                state.copy(
                    entries = state.entries.map { if (it.id == "rem") it.copy(remindedAt = deliveredAt) else it },
                ) to Unit
            }
            clock += 1_000L
            fixture.store.delete("extra")

            val history = fixture.store.read().effectiveUndoHistory
            assertEquals(3, history.size)
            assertEquals(MemoryUndoSnapshot.KIND_DELETE, history[0].kind)
            assertEquals(MemoryUndoSnapshot.KIND_ARCHIVE, history[1].kind)
            assertEquals(MemoryUndoSnapshot.KIND_DELETE, history[2].kind)

            // A tap made before the last delete must not silently undo the new operation.
            assertFalse(fixture.store.undoHistorySnapshot(history[1].id, expectedStepIds = listOf(history[1].id)))
            assertEquals(history, fixture.store.read().effectiveUndoHistory)
            assertEquals(listOf("arch"), fixture.warehouseStore.read().entries.map { it.entry.id })

            // Jump directly back to snapshot #2 (index 1, KIND_ARCHIVE)
            assertTrue(fixture.store.undoHistorySnapshot(history[1].id, expectedStepIds = history.take(2).map { it.id }))

            val afterJump = fixture.store.read()
            assertEquals(listOf("rem", "arch"), afterJump.entries.map { it.id })
            // Delivered remindedAt is preserved so already-delivered reminder never fires twice
            assertEquals(deliveredAt, afterJump.entries.first { it.id == "rem" }.remindedAt)
            // Older snapshot #3 (index 2) is preserved so user can still roll back further
            assertEquals(listOf(history[2].id), afterJump.effectiveUndoHistory.map { it.id })
            // Warehouse duplicate for restored `arch` was pruned automatically
            assertTrue(fixture.warehouseStore.read().entries.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `legacy consolidationUndoEntries falls back via effectiveUndoHistory and rolls back cleanly`() = runBlocking {
        val dir = Files.createTempDirectory("undo-history-legacy").toFile()
        try {
            val fixture = UndoFixture(dir, nowMs = { baseNowMs })
            val beforeA = MemoryEntry(id = "a", topic = "语言", content = "中文", category = "preference")
            val beforeB = MemoryEntry(id = "b", topic = "风格", content = "简洁", category = "preference")
            val afterMerged = MemoryEntry(id = "a", topic = "语言", content = "中文且简洁", category = "preference")

            fixture.store.restore {
                MemoryState(
                    entries = listOf(afterMerged),
                    consolidationUndoEntries = listOf(beforeA, beforeB),
                    consolidationUndoHistory = emptyList(),
                ) to Unit
            }

            val history = fixture.store.read().effectiveUndoHistory
            assertEquals(1, history.size)
            val legacy = history.single()
            assertEquals("legacy", legacy.id)
            assertEquals(0L, legacy.createdAt)
            assertEquals(MemoryUndoSnapshot.KIND_CONSOLIDATION, legacy.kind)
            assertEquals(2, legacy.activeCountBefore)
            assertEquals(1, legacy.activeCountAfter)

            assertTrue(fixture.store.undoHistorySnapshot("legacy"))
            val restored = fixture.store.read()
            assertEquals(listOf("a", "b"), restored.entries.map { it.id })
            assertNull(restored.consolidationUndoEntries)
            assertTrue(restored.effectiveUndoHistory.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `undo keeps later additions and edits and refuses to overflow or duplicate an entry`() = runBlocking {
        val dir = Files.createTempDirectory("memory-undo-edits").toFile()
        try {
            val fixture = UndoFixture(dir, nowMs = { baseNowMs })
            val a = MemoryEntry(id = "a", content = "旧计划")
            val b = MemoryEntry(id = "b", content = "旧习惯")
            fixture.store.restore { MemoryState(entries = listOf(a, b)) to Unit }
            fixture.store.delete("a")
            val deletion = fixture.store.read().effectiveUndoHistory.single()
            fixture.store.upsert(b.copy(content = "新习惯", pinned = true))
            fixture.store.upsert(MemoryEntry(id = "c", content = "新计划"))
            val current = fixture.store.read()
            assertEquals(listOf(deletion), current.effectiveUndoHistory)
            val undo = current.effectiveUndoHistory.single().id
            val full = current.copy(entries = current.entries + List(MemoryRules.MAX_ENTRIES - 2) { MemoryEntry(content = "条目 $it") })
            assertNull(full.planHistoryUndo(undo, MemoryWarehouseState()))
            val duplicate = current.copy(entries = current.entries + a.copy(id = "duplicate"))
            assertNull(duplicate.planHistoryUndo(undo, MemoryWarehouseState()))
            // 重新创建存储实例，验证删除标记和撤回历史确实已写入，而非只在缓存中有效。
            val reopened = fixture.openStore()
            assertTrue(reopened.undoHistorySnapshot(undo))
            assertEquals(listOf(a) + current.entries, fixture.openStore().read().entries)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `undo cannot overwrite a newer warehouse edit or revive a permanently deleted row`() = runBlocking {
        val dir = Files.createTempDirectory("memory-undo-archive").toFile()
        try {
            val fixture = UndoFixture(dir, nowMs = { baseNowMs })
            val entry = MemoryEntry(id = "a", content = "旧计划")
            fixture.store.restore { MemoryState(entries = listOf(entry)) to Unit }
            assertTrue(fixture.store.demoteToWarehouse(entry.id))
            val undo = fixture.store.read().effectiveUndoHistory.single().id
            val pending = fixture.warehouseStore.read().pending
            assertEquals(listOf(entry), pending.map { it.entry })
            assertFalse(fixture.warehouseStore.updateEntry(entry.copy(content = "新版计划")))
            assertTrue(fixture.warehouseStore.commitBriefs(pending, pending))
            val active = fixture.store.read()
            val warehouse = fixture.warehouseStore.read()
            val expiry = baseNowMs + 7 * MemoryStaleness.DAY_MS
            assertEquals(undo, active.availableUndoHistory(warehouse, expiry - 1).single().id)
            assertTrue(active.availableUndoHistory(warehouse, expiry).isEmpty())
            assertNull(active.planHistoryUndo(undo, warehouse, expiry))
            assertTrue(fixture.warehouseStore.updateEntry(entry.copy(content = "新版计划")))
            assertFalse(fixture.store.undoHistorySnapshot(undo))
            assertEquals("新版计划", fixture.warehouseStore.read().entries.single().entry.content)
            assertTrue(fixture.warehouseStore.deleteEntry(entry.id))
            assertFalse(fixture.store.undoHistorySnapshot(undo))
            assertTrue(fixture.store.read().entries.isEmpty())
            fixture.store.clear()
            assertTrue(fixture.store.read().effectiveUndoHistory.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    private class UndoFixture(
        dir: File,
        private val nowMs: () -> Long,
    ) {
        private var rawPrefs: String? = null

        private val prefs = Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java),
        ) { _, method, args ->
            when (method.name) {
                "getString" -> rawPrefs ?: args!![1]
                "edit" -> editor()
                "registerOnSharedPreferenceChangeListener", "unregisterOnSharedPreferenceChangeListener" -> null
                else -> error("Unexpected preferences op ${method.name}")
            }
        } as SharedPreferences

        val warehouseStore = MemoryWarehouseStore(
            file = File(dir, "memory/warehouse.enc"),
            encrypt = { plain -> byteArrayOf(1, 2, 3, 4) + plain },
            decrypt = { cipher -> if (cipher.size <= 4) null else cipher.copyOfRange(4, cipher.size) },
            nowMs = nowMs,
        )

        val store = openStore()

        fun openStore() = MemoryStore(
            prefs = prefs,
            encrypt = { plain -> "enc:$plain" },
            decrypt = { raw -> raw.removePrefix("enc:").takeIf { raw.startsWith("enc:") }.orEmpty() },
            warehouseStore = warehouseStore,
            nowMs = nowMs,
        )

        private fun editor(): SharedPreferences.Editor {
            var pending: String? = null
            return Proxy.newProxyInstance(
                SharedPreferences.Editor::class.java.classLoader,
                arrayOf(SharedPreferences.Editor::class.java),
            ) { editor, method, args ->
                when (method.name) {
                    "putString" -> {
                        pending = args!![1] as String?
                        editor
                    }
                    "commit" -> {
                        rawPrefs = pending
                        true
                    }
                    else -> error("Unexpected editor op ${method.name}")
                }
            } as SharedPreferences.Editor
        }
    }
}
