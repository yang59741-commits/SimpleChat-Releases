package com.simplechat.app.ui.chat

import com.simplechat.app.data.Attachment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextCompactionPolicyTest {

    private fun msg(
        id: String,
        role: MessageRole,
        content: String = "msg-$id",
        attachments: List<Attachment> = emptyList(),
    ) = UiMessage(
        id = id,
        role = role,
        content = content,
        attachments = attachments,
        model = if (role == MessageRole.ASSISTANT) "claude-sonnet-4-6" else null,
    )

    // ── CompactionPromptMode & resolveCompactionMode ──────

    @Test
    fun `fromId parses mode case-insensitively and defaults to AUTO`() {
        assertEquals(CompactionPromptMode.AUTO, CompactionPromptMode.fromId(null))
        assertEquals(CompactionPromptMode.AUTO, CompactionPromptMode.fromId(""))
        assertEquals(CompactionPromptMode.AUTO, CompactionPromptMode.fromId("unknown"))
        assertEquals(CompactionPromptMode.GENERAL, CompactionPromptMode.fromId("general"))
        assertEquals(CompactionPromptMode.LITERARY, CompactionPromptMode.fromId(" LITERARY "))
    }

    @Test
    fun `resolveCompactionMode respects explicit override and auto-detects literary contexts`() {
        assertEquals(
            CompactionPromptMode.GENERAL,
            ContextCompactionPolicy.resolveCompactionMode(
                configured = CompactionPromptMode.GENERAL,
                conversationMode = ConversationMode.ROLEPLAY,
                enabledPresetIds = listOf("novel"),
                enabledPresetNames = listOf("长篇小说"),
            ),
        )
        assertEquals(
            CompactionPromptMode.LITERARY,
            ContextCompactionPolicy.resolveCompactionMode(
                configured = CompactionPromptMode.LITERARY,
                conversationMode = ConversationMode.CREATIVE,
                enabledPresetIds = emptyList(),
                enabledPresetNames = emptyList(),
            ),
        )
        assertEquals(
            CompactionPromptMode.LITERARY,
            ContextCompactionPolicy.resolveCompactionMode(
                configured = CompactionPromptMode.AUTO,
                conversationMode = ConversationMode.ROLEPLAY,
                enabledPresetIds = emptyList(),
                enabledPresetNames = emptyList(),
            ),
        )
        for (presetId in listOf("novel", "essay", "poem")) {
            assertEquals(
                CompactionPromptMode.LITERARY,
                ContextCompactionPolicy.resolveCompactionMode(
                    configured = CompactionPromptMode.AUTO,
                    conversationMode = ConversationMode.CREATIVE,
                    enabledPresetIds = listOf(presetId),
                    enabledPresetNames = emptyList(),
                ),
            )
        }
        assertEquals(
            CompactionPromptMode.LITERARY,
            ContextCompactionPolicy.resolveCompactionMode(
                configured = CompactionPromptMode.AUTO,
                conversationMode = ConversationMode.CREATIVE,
                enabledPresetIds = listOf("custom-1"),
                enabledPresetNames = listOf("古风剧本润色"),
            ),
        )
        assertEquals(
            CompactionPromptMode.LITERARY,
            ContextCompactionPolicy.resolveCompactionMode(
                configured = CompactionPromptMode.AUTO,
                conversationMode = ConversationMode.CREATIVE,
                enabledPresetIds = listOf("custom-2"),
                enabledPresetNames = listOf("Sci-Fi Fiction Coach"),
            ),
        )
        assertEquals(
            CompactionPromptMode.GENERAL,
            ContextCompactionPolicy.resolveCompactionMode(
                configured = CompactionPromptMode.AUTO,
                conversationMode = ConversationMode.CREATIVE,
                enabledPresetIds = listOf("coding"),
                enabledPresetNames = listOf("Kotlin 架构助手"),
            ),
        )
        assertEquals(
            CompactionPromptMode.LITERARY,
            ContextCompactionPolicy.resolveCompactionMode(
                configured = CompactionPromptMode.AUTO,
                conversationMode = ConversationMode.CREATIVE,
                enabledPresetIds = listOf("coding"),
                enabledPresetNames = listOf("Kotlin 架构助手"),
                immersiveRoleplay = true,
            ),
        )
        assertEquals(
            CompactionPromptMode.GENERAL,
            ContextCompactionPolicy.resolveCompactionMode(
                configured = CompactionPromptMode.GENERAL,
                conversationMode = ConversationMode.CREATIVE,
                enabledPresetIds = emptyList(),
                enabledPresetNames = emptyList(),
                immersiveRoleplay = true,
            ),
        )
    }

    // ── Tier-1 Reversible Old Bulk Attachment Masking ─────

    @Test
    fun `maskStaleBulkAttachments masks old oversized text attachments while protecting recent messages and images`() {
        val hugeText = "H".repeat(1200) + "M".repeat(5000) + "T".repeat(1200)
        val smallText = "small attachment"
        val image = Attachment(Attachment.Kind.IMAGE, "pic.png", "image/png", "A".repeat(10_000))
        val oldHugeFile = Attachment(Attachment.Kind.TEXT, "spec.md", data = hugeText)
        val oldSmallFile = Attachment(Attachment.Kind.TEXT, "note.txt", data = smallText)
        val recentHugeFile = Attachment(Attachment.Kind.TEXT, "recent.md", data = hugeText)

        val outgoing = listOf(
            msg("u1", MessageRole.USER, "old 1", listOf(oldHugeFile, oldSmallFile, image)),
            msg("a1", MessageRole.ASSISTANT, "ans 1"),
            msg("u2", MessageRole.USER, "recent 1", listOf(recentHugeFile)),
            msg("a2", MessageRole.ASSISTANT, "recent 2"),
            msg("u3", MessageRole.USER, "recent 3"),
            msg("a3", MessageRole.ASSISTANT, "recent 4"),
        )

        val result = ContextCompactionPolicy.maskStaleBulkAttachments(
            outgoing = outgoing,
            protectRecentMessages = 4,
            charThreshold = 4_000,
            headTailChars = 1_000,
        )

        assertEquals(1, result.maskedCount)
        assertTrue(result.savedChars > 4_000)

        // Old oversized TEXT attachment is masked with head + notice + tail
        val masked = result.messages[0].attachments[0]
        assertTrue(masked.data.startsWith("H".repeat(1000)))
        assertTrue(masked.data.endsWith("T".repeat(1000)))
        assertTrue(masked.data.contains("此前附件《spec.md》共 ${hugeText.length} 字"))
        assertFalse(masked.data.contains("M".repeat(100)))

        // Small text attachment & image on the same old message are untouched
        assertEquals(oldSmallFile, result.messages[0].attachments[1])
        assertEquals(image, result.messages[0].attachments[2])

        // Protected recent 4 messages keep huge text attachments intact
        assertEquals(recentHugeFile, result.messages[2].attachments.single())

        // Original outgoing list is not mutated (reversible!)
        assertEquals(hugeText, outgoing[0].attachments[0].data)
    }

    @Test
    fun `shouldMaskStaleAttachments applies 70 percent enter and 62 percent release hysteresis safely`() {
        val ceiling = 100_000
        val enter = 70_000
        val release = ContextCompactionPolicy.attachmentPruneReleaseThreshold(ceiling)
        assertEquals(0.62f, ContextCompactionPolicy.ATTACHMENT_PRUNE_RELEASE_RATIO, 0.0001f)
        assertEquals(62_000, release)
        assertEquals(0, ContextCompactionPolicy.attachmentPruneReleaseThreshold(0))
        assertEquals(0, ContextCompactionPolicy.attachmentPruneReleaseThreshold(-5_000))

        // 未开启时：低于 70% 不开启，达到 70% 才开启
        assertFalse(ContextCompactionPolicy.shouldMaskStaleAttachments(69_999, enter, release, wasMasked = false))
        assertTrue(ContextCompactionPolicy.shouldMaskStaleAttachments(70_000, enter, release, wasMasked = false))

        // 已开启时：回落到 65%（滞回带内）与 62%（边界）仍保持开启
        assertTrue(ContextCompactionPolicy.shouldMaskStaleAttachments(65_000, enter, release, wasMasked = true))
        assertTrue(ContextCompactionPolicy.shouldMaskStaleAttachments(62_000, enter, release, wasMasked = true))

        // 降到 61%（低于 62% 退出线）才解除；解除后再回到 65% 不会立即重新开启
        assertFalse(ContextCompactionPolicy.shouldMaskStaleAttachments(61_000, enter, release, wasMasked = true))
        assertFalse(ContextCompactionPolicy.shouldMaskStaleAttachments(65_000, enter, release, wasMasked = false))

        // 边界阈值安全：enterThreshold <= 0 时永不开启；releaseThreshold 越界时自动夹紧到 0..enterThreshold
        assertFalse(ContextCompactionPolicy.shouldMaskStaleAttachments(50_000, enterThreshold = 0, releaseThreshold = 0, wasMasked = false))
        assertFalse(ContextCompactionPolicy.shouldMaskStaleAttachments(50_000, enterThreshold = 0, releaseThreshold = 0, wasMasked = true))
        assertFalse(ContextCompactionPolicy.shouldMaskStaleAttachments(50_000, enterThreshold = -100, releaseThreshold = -200, wasMasked = true))
        // releaseThreshold > enterThreshold 被夹紧到 enterThreshold
        assertFalse(ContextCompactionPolicy.shouldMaskStaleAttachments(69_999, enter, releaseThreshold = 80_000, wasMasked = true))
        assertTrue(ContextCompactionPolicy.shouldMaskStaleAttachments(70_000, enter, releaseThreshold = 80_000, wasMasked = true))
        // releaseThreshold < 0 被夹紧到 0
        assertTrue(ContextCompactionPolicy.shouldMaskStaleAttachments(0, enter, releaseThreshold = -100, wasMasked = true))
    }

    // ── Tier-2 Dynamic Token-Ratio Cut & Anti-Thrash ──────

    @Test
    fun `planCompactionCut returns TOO_FEW_MESSAGES when candidates are too short`() {
        val two = listOf(msg("u1", MessageRole.USER), msg("a1", MessageRole.ASSISTANT))
        val plan = ContextCompactionPolicy.planCompactionCut(
            candidates = two,
            inputCeiling = 60_000,
            isAuto = true,
            hardGuardThreshold = 54_000,
        ) { 10_000 }
        assertEquals(CompactionSkipReason.TOO_FEW_MESSAGES, plan.skipReason)
        assertTrue(plan.toSummarize.isEmpty())
        assertEquals(two, plan.kept)
    }

    @Test
    fun `planCompactionCut dynamically cuts by tailBudget and anchors kept tail on USER`() {
        // 10 messages (5 turns), each 4000 tokens. inputCeiling = 80_000 -> tailBudget = 20_000 -> fits 5 msgs,
        // cutIndex starts at 5 (ASSISTANT), shifts back to 4 (USER), keeping 6 msgs (3 turns) and summarizing 4 msgs (2 turns, 16_000 tok).
        val candidates = (1..5).flatMap { turn ->
            listOf(msg("u$turn", MessageRole.USER), msg("a$turn", MessageRole.ASSISTANT))
        }
        val tokens = candidates.associate { it.id to 4_000 }
        val plan = ContextCompactionPolicy.planCompactionCut(
            candidates = candidates,
            inputCeiling = 80_000,
            isAuto = false,
            hardGuardThreshold = 72_000,
        ) { tokens.getValue(it.id) }

        assertNull(plan.skipReason)
        assertEquals(MessageRole.USER, plan.kept.first().role)
        assertEquals(listOf("u1", "a1", "u2", "a2"), plan.toSummarize.map { it.id })
        assertEquals(listOf("u3", "a3", "u4", "a4", "u5", "a5"), plan.kept.map { it.id })
        assertEquals(16_000, plan.estimatedReclaimedTokens)
    }

    @Test
    fun `planCompactionCut triggers anti-thrash hysteresis on small auto reclaim but allows manual or large batches`() {
        // 6 messages: oldest turn is tiny (500 + 500 = 1000 tokens), recent 4 messages are bulky (4 * 8000 = 32_000).
        // inputCeiling = 60_000 -> minReclaim = 15_000, total = 33_000 < hardGuard(54_000).
        val candidates = listOf(
            msg("u1", MessageRole.USER),
            msg("a1", MessageRole.ASSISTANT),
            msg("u2", MessageRole.USER),
            msg("a2", MessageRole.ASSISTANT),
            msg("u3", MessageRole.USER),
            msg("a3", MessageRole.ASSISTANT),
        )
        val tokens = mapOf("u1" to 500, "a1" to 500, "u2" to 8_000, "a2" to 8_000, "u3" to 8_000, "a3" to 8_000)

        val autoPlan = ContextCompactionPolicy.planCompactionCut(
            candidates = candidates,
            inputCeiling = 60_000,
            isAuto = true,
            hardGuardThreshold = 54_000,
        ) { tokens.getValue(it.id) }
        assertEquals(CompactionSkipReason.INSUFFICIENT_SAVING, autoPlan.skipReason)
        assertEquals(1_000, autoPlan.estimatedReclaimedTokens)

        // Manual compaction bypasses anti-thrash
        val manualPlan = ContextCompactionPolicy.planCompactionCut(
            candidates = candidates,
            inputCeiling = 60_000,
            isAuto = false,
            hardGuardThreshold = 54_000,
        ) { tokens.getValue(it.id) }
        assertNull(manualPlan.skipReason)
        assertEquals(listOf("u1", "a1"), manualPlan.toSummarize.map { it.id })
    }

    @Test
    fun `planCompactionCut avoids deadlock on 3 to 5 huge messages hitting hardGuard`() {
        // Only 3 messages [U1, A1, U2] totaling 90_000 >= hardGuard(85_000)
        val threeHuge = listOf(
            msg("u1", MessageRole.USER),
            msg("a1", MessageRole.ASSISTANT),
            msg("u2", MessageRole.USER),
        )
        val tokens3 = mapOf("u1" to 45_000, "a1" to 40_000, "u2" to 5_000)
        val plan3 = ContextCompactionPolicy.planCompactionCut(
            candidates = threeHuge,
            inputCeiling = 100_000,
            isAuto = true,
            hardGuardThreshold = 85_000,
        ) { tokens3.getValue(it.id) }
        assertNull(plan3.skipReason)
        assertEquals(listOf("u1", "a1"), plan3.toSummarize.map { it.id })
        assertEquals(listOf("u2"), plan3.kept.map { it.id })
        assertEquals(MessageRole.USER, plan3.kept.first().role)

        // 4 huge messages [U1, A1, U2, A2] hitting hardGuard -> minKeep relaxes to 2 -> compacts [U1, A1]
        val fourHuge = listOf(
            msg("u1", MessageRole.USER),
            msg("a1", MessageRole.ASSISTANT),
            msg("u2", MessageRole.USER),
            msg("a2", MessageRole.ASSISTANT),
        )
        val tokens4 = mapOf("u1" to 30_000, "a1" to 30_000, "u2" to 15_000, "a2" to 15_000)
        val plan4 = ContextCompactionPolicy.planCompactionCut(
            candidates = fourHuge,
            inputCeiling = 100_000,
            isAuto = true,
            hardGuardThreshold = 85_000,
        ) { tokens4.getValue(it.id) }
        assertNull(plan4.skipReason)
        assertEquals(listOf("u1", "a1"), plan4.toSummarize.map { it.id })
        assertEquals(listOf("u2", "a2"), plan4.kept.map { it.id })
    }

    // ── Tier-2 Safe Compaction Transcript Builder ─────────

    @Test
    fun `next batch preserves the summary, roles, image marker and head and tail of a large attachment`() {
        val hugeDoc = "START_" + "A".repeat(12_000) + "_END"
        val messages = listOf(
            msg("u1", MessageRole.USER, "oldest turn " + "X".repeat(800)),
            msg("a1", MessageRole.ASSISTANT, "middle turn", listOf(Attachment(Attachment.Kind.TEXT, "big.txt", data = hugeDoc))),
            msg("u2", MessageRole.USER, "newest turn", listOf(
                Attachment(Attachment.Kind.IMAGE, "img.jpg", "image/jpeg", "AAAA"),
                Attachment(Attachment.Kind.ORIGINAL, "slides.pdf", "application/pdf", "JVBERi0xLjc="),
            )),
        )

        // First verify per-file attachment head+tail clipping without total cap
        val batch = requireNotNull(ContextCompactionPolicy.nextCompactionBatch(
            previousSummary = "前序核心设定",
            remaining = messages,
            existingHeader = "【已有摘要】\n",
            newHeader = "\n【新增对话】\n",
            userPrefix = "用户：",
            aiPrefix = "助手：",
            hasImageMarker = "[含图]",
            maxAttachmentCharsPerFile = 200,
            maxTotalChars = 120_000,
            normalizeContent = { it.uppercase() },
        ))
        assertEquals(messages.size, batch.messageCount)
        val unCapped = batch.transcript
        assertTrue(unCapped.startsWith("【已有摘要】\n前序核心设定\n【新增对话】\n"))
        assertTrue(unCapped.contains("START_"))
        assertTrue(unCapped.contains("_END"))
        assertTrue(unCapped.contains("附件《big.txt》过长"))
        assertFalse(unCapped.contains("A".repeat(500)))
        assertTrue(unCapped.contains("NEWEST TURN[含图]"))
        assertTrue(unCapped.contains("slides.pdf"))
        assertFalse(unCapped.contains("JVBERi0xLjc="))

    }

    // ── Tier-3 Anchor-Safe Hard Truncation ────────────────

    @Test
    fun `trimOutgoingToBudget drops oldest turns until within budget and anchored on USER`() {
        val outgoing = listOf(
            msg("u1", MessageRole.USER),
            msg("a1", MessageRole.ASSISTANT),
            msg("u2", MessageRole.USER),
            msg("a2", MessageRole.ASSISTANT),
            msg("u3", MessageRole.USER),
        )
        val tokens = mapOf("u1" to 1000, "a1" to 1000, "u2" to 1000, "a2" to 1000, "u3" to 1000)

        // Fits cleanly after dropping u1 + a1 -> keeps [u2, a2, u3]
        val trimmed = ContextCompactionPolicy.trimOutgoingToBudget(outgoing, historyBudgetTokens = 3_200) {
            tokens.getValue(it.id)
        }
        assertEquals(2, trimmed.droppedCount)
        assertEquals(listOf("u2", "a2", "u3"), trimmed.messages.map { it.id })
        assertEquals(MessageRole.USER, trimmed.messages.first().role)

        // Even when budget is smaller than final message, always preserves final USER message
        val extreme = ContextCompactionPolicy.trimOutgoingToBudget(outgoing, historyBudgetTokens = 100) {
            tokens.getValue(it.id)
        }
        assertEquals(4, extreme.droppedCount)
        assertEquals(listOf("u3"), extreme.messages.map { it.id })
    }

    @Test
    fun `trimOutgoingToBudget preserves final USER+ASSISTANT pair and strips orphan leading ASSISTANT`() {
        val endingInAssistant = listOf(
            msg("u1", MessageRole.USER),
            msg("a1", MessageRole.ASSISTANT),
            msg("u2", MessageRole.USER),
            msg("a2", MessageRole.ASSISTANT),
        )
        val tight = ContextCompactionPolicy.trimOutgoingToBudget(endingInAssistant, historyBudgetTokens = 50) { 1000 }
        assertEquals(2, tight.droppedCount)
        assertEquals(listOf("u2", "a2"), tight.messages.map { it.id })
        assertEquals(MessageRole.USER, tight.messages.first().role)

        val orphanFront = listOf(
            msg("a0", MessageRole.ASSISTANT),
            msg("u1", MessageRole.USER),
            msg("a1", MessageRole.ASSISTANT),
        )
        val cleaned = ContextCompactionPolicy.trimOutgoingToBudget(orphanFront, historyBudgetTokens = 10_000) { 100 }
        assertEquals(1, cleaned.droppedCount)
        assertEquals(listOf("u1", "a1"), cleaned.messages.map { it.id })
        assertEquals(200, cleaned.remainingTokens)
        assertFalse(cleaned.exceedsBudget)
    }

    // ── P2-4: Strict minimum reclaim on auto-compaction ───

    @Test
    fun `planCompactionCut enforces strict minReclaim even when 6 or more short messages are summarized`() {
        // 14 short messages (7 turns), each 6 tokens. inputCeiling = 50_000 -> minReclaim = 12_500, tailBudget = 12_500.
        // maxKeep = 8 keeps the last 8 messages; toSummarize has 6 messages totaling 36 tokens (< 12_500).
        val candidates = (1..7).flatMap { turn ->
            listOf(msg("u$turn", MessageRole.USER), msg("a$turn", MessageRole.ASSISTANT))
        }
        val autoPlan = ContextCompactionPolicy.planCompactionCut(
            candidates = candidates,
            inputCeiling = 50_000,
            isAuto = true,
            hardGuardThreshold = 45_000,
        ) { 6 }

        assertEquals(6, autoPlan.toSummarize.size)
        assertEquals(36, autoPlan.estimatedReclaimedTokens)
        assertEquals(CompactionSkipReason.INSUFFICIENT_SAVING, autoPlan.skipReason)

        // Small window (4_096 inputCeiling) scales tailBudget (1_024) and minReclaim (1_024) cleanly without 3_000 floor lockup
        val smallWindowCandidates = (1..6).flatMap { turn ->
            listOf(msg("su$turn", MessageRole.USER), msg("sa$turn", MessageRole.ASSISTANT))
        }
        val smallWindowPlan = ContextCompactionPolicy.planCompactionCut(
            candidates = smallWindowCandidates,
            inputCeiling = 4_096,
            isAuto = true,
            hardGuardThreshold = 3_800,
        ) { 250 } // kept tail = 4 msgs (1_000 <= 1_024), toSummarize = 8 msgs (2_000 >= 1_024)
        assertNull(smallWindowPlan.skipReason)
        assertEquals(2_000, smallWindowPlan.estimatedReclaimedTokens)
    }

    // ── P1-1: Chronological batched compaction ────────────

    @Test
    fun `planCompactionBatches splits 12-message cut into chronological batches covering every message with zero skips`() {
        // 12 messages (m0..m11), each ~225 formatted chars.
        val allMessages = (0..11).map { i ->
            msg(
                id = "m$i",
                role = if (i % 2 == 0) MessageRole.USER else MessageRole.ASSISTANT,
                content = "M${i}_" + "x".repeat(216),
            )
        }
        val cutPlan = ContextCompactionPolicy.planCompactionCut(
            candidates = allMessages,
            inputCeiling = 80_000,
            isAuto = false,
            hardGuardThreshold = 72_000,
        ) { 1_000 }
        assertNull(cutPlan.skipReason)
        assertEquals(listOf("m0", "m1", "m2", "m3"), cutPlan.toSummarize.map { it.id })

        // With no summary two entries fit. The model's actual first summary leaves room for only one.
        var remaining = cutPlan.toSummarize
        val seen = mutableListOf<String>()
        for ((index, previous) in listOf(null, "S".repeat(160), "shorter").withIndex()) {
            val batch = requireNotNull(ContextCompactionPolicy.nextCompactionBatch(
                previousSummary = previous,
                remaining = remaining,
                existingHeader = "[summary]",
                newHeader = "[messages]",
                userPrefix = "U:",
                aiPrefix = "A:",
                hasImageMarker = "[image]",
                maxTotalChars = 500,
            ))
            assertEquals(if (index == 0) 2 else 1, batch.messageCount)
            assertTrue(batch.transcript.length <= 500)
            if (previous != null) assertTrue(batch.transcript.startsWith("[summary]${previous}[messages]"))
            val consumed = remaining.take(batch.messageCount)
            for (message in consumed) assertTrue(batch.transcript.contains(message.content))
            seen += consumed.map { it.id }
            remaining = remaining.drop(batch.messageCount)
            for (message in remaining) assertFalse(batch.transcript.contains(message.content))
        }
        assertTrue(remaining.isEmpty())
        assertEquals(cutPlan.toSummarize.map { it.id }, seen)
    }

    @Test
    fun `oversized next message or summary never advances past unread history`() {
        val huge = msg("huge", MessageRole.USER, "head" + "Z".repeat(2_000) + "tail")
        val later = msg("later", MessageRole.ASSISTANT, "fits alone")
        fun batch(summary: String?, messages: List<UiMessage>, cap: Int) =
            ContextCompactionPolicy.nextCompactionBatch(summary, messages, "old:", "new:", "U:", "A:", "", maxTotalChars = cap)
        val folded = requireNotNull(batch("summary", listOf(huge, later), 400))
        assertEquals(1, folded.messageCount)
        assertTrue(folded.transcript.contains("head") && folded.transcript.contains("tail"))
        assertTrue(folded.transcript.length <= 400)
        assertFalse(folded.transcript.contains(later.content))
        assertNull(batch("S".repeat(400), listOf(later), 400))
        val exact = requireNotNull(batch(null, listOf(huge), huge.content.length + 4))
        assertEquals(1, exact.messageCount)
        assertEquals("U:" + huge.content + "\n\n", exact.transcript)
        assertEquals(1, requireNotNull(batch(null, listOf(huge), exact.transcript.length - 1)).messageCount)
    }

    // ── P1-4: Hard-trim final budget check ────────────────

    @Test
    fun `trimOutgoingToBudget reports exceedsBudget and remainingTokens even for a single oversized message`() {
        val singleHuge = listOf(msg("u1", MessageRole.USER, "giant payload"))
        val over = ContextCompactionPolicy.trimOutgoingToBudget(
            outgoing = singleHuge,
            historyBudgetTokens = 12_000,
        ) { 30_005 }
        assertEquals(0, over.droppedCount)
        assertEquals(30_005, over.remainingTokens)
        assertTrue(over.exceedsBudget)
        assertEquals(listOf("u1"), over.messages.map { it.id })

        val under = ContextCompactionPolicy.trimOutgoingToBudget(
            outgoing = singleHuge,
            historyBudgetTokens = 12_000,
        ) { 5_000 }
        assertEquals(0, under.droppedCount)
        assertEquals(5_000, under.remainingTokens)
        assertFalse(under.exceedsBudget)
    }

    // ── P2-3: Truncated summary completion detector ───────

    @Test
    fun `isCompactionStopIncomplete detects length and max_tokens case-insensitively`() {
        assertTrue(ContextCompactionPolicy.isCompactionStopIncomplete("length"))
        assertTrue(ContextCompactionPolicy.isCompactionStopIncomplete(" LENGTH "))
        assertTrue(ContextCompactionPolicy.isCompactionStopIncomplete("max_tokens"))
        assertTrue(ContextCompactionPolicy.isCompactionStopIncomplete("MAX_TOKENS"))
        for (reason in listOf("model_context_window_exceeded", "refusal", "content_filter", "tool_use", "pause_turn")) {
            assertTrue(reason, ContextCompactionPolicy.isCompactionStopIncomplete(reason))
        }
        assertFalse(ContextCompactionPolicy.isCompactionStopIncomplete("stop_sequence"))
        assertFalse(ContextCompactionPolicy.isCompactionStopIncomplete("end_turn"))
        assertFalse(ContextCompactionPolicy.isCompactionStopIncomplete("stop"))
        assertFalse(ContextCompactionPolicy.isCompactionStopIncomplete(""))
        assertFalse(ContextCompactionPolicy.isCompactionStopIncomplete(null))
    }
}
