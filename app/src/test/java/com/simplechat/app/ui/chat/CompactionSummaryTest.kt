package com.simplechat.app.ui.chat

import com.simplechat.app.data.Attachment
import com.simplechat.app.data.TokenEstimate
import com.simplechat.app.net.TokenizerFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompactionSummaryTest {
    private val family = TokenizerFamily.DEEPSEEK

    private fun batch(previous: String?, text: String?, limit: Int = 120_000): CompactionBatch? =
        ContextCompactionPolicy.nextCompactionBatch(
            previousSummary = previous,
            remaining = if (text == null) emptyList() else listOf(UiMessage("id", MessageRole.USER, text)),
            existingHeader = "old:", newHeader = "new:", userPrefix = "U:", aiPrefix = "A:",
            hasImageMarker = "[image]", maxTotalChars = limit,
        )

    @Test
    fun ordinaryAndLiteraryBudgetsScaleWithFreshMaterialAndRespectSmallModels() {
        val source = requireNotNull(batch(null, "文".repeat(4_000)))
        val tokens = TokenEstimate.of(source.transcript, family)
        fun budget(mode: CompactionPromptMode, limit: Int = 4_096) =
            compactionSummaryBudget(mode, source, null, family, limit)

        val general = budget(CompactionPromptMode.GENERAL)
        val literary = budget(CompactionPromptMode.LITERARY)
        assertTrue(general.targetTokens.toDouble() / tokens in 0.10..0.15)
        assertTrue(literary.targetTokens.toDouble() / tokens in 0.15..0.25)
        assertTrue(general.maxTokens in (general.targetTokens + 1) until literary.maxTokens)
        assertTrue(literary.targetCjkChars > general.targetCjkChars)
        val small = budget(CompactionPromptMode.LITERARY, limit = 128)
        assertTrue(small.targetTokens in 1 until small.maxTokens)
        assertTrue(small.maxTokens <= 128)
    }

    @Test
    fun incrementalMergeLeavesRoomForPriorFactsWithoutCompoundingTheReduction() {
        val previous = "事".repeat(880)
        val merged = requireNotNull(batch(previous, "新".repeat(1_000)))
        val budget = compactionSummaryBudget(CompactionPromptMode.GENERAL, merged, previous, family, 4_096)
        assertTrue(budget.targetTokens > TokenEstimate.of(previous, family))
        assertTrue(budget.targetTokens < TokenEstimate.of(merged.transcript, family))
    }

    @Test
    fun manualRewriteOfLongSummaryIncludesItInFullWithoutConsumingHistory() {
        val previous = "文".repeat(6_035) + "a".repeat(1_467)
        val rewrite = requireNotNull(batch(previous, null))
        assertEquals("old:" + previous, rewrite.transcript)
        assertEquals(0, rewrite.messageCount)
        val budget = compactionSummaryBudget(CompactionPromptMode.GENERAL, rewrite, previous, family, 4_096)
        assertTrue(budget.targetCjkChars < previous.length / 3)
        assertTrue(budget.maxTokens < TokenEstimate.of(previous, family))
        assertNull(batch(previous, null, limit = previous.length))
        assertNull(batch(null, null))
    }

    @Test
    fun summaryCrowdingOutANormalMessageDoesNotAdvancePastItsMissingMiddle() {
        val text = "a".repeat(260)
        assertTrue(text in requireNotNull(batch(null, text, limit = 400)).transcript)
        assertNull(batch("s".repeat(250), text, limit = 400))
    }

    @Test
    fun compareSavedSpaceIncludingIntroPriorSummaryAndTextAttachments() {
        fun saves(previous: String?, messages: List<UiMessage>, result: String) =
            compactionSavesTokens(previous, messages, result, "前情提要", family)
        val text = UiMessage("u", MessageRole.USER, "文".repeat(80))
        assertFalse(saves(null, listOf(text), "短".repeat(78)))
        assertTrue(saves(null, listOf(text), "短".repeat(40)))
        val previous = "旧".repeat(120)
        assertTrue(saves(previous, listOf(text), "合".repeat(160)))
        assertFalse(saves(previous, listOf(text), "合".repeat(200)))
        assertFalse(saves(previous, emptyList(), previous))
        assertFalse(saves(previous, emptyList(), previous + "长".repeat(8)))
        assertTrue(saves(previous, emptyList(), "精简"))
        val file = Attachment(Attachment.Kind.TEXT, "note.txt", data = "资料".repeat(500))
        assertTrue(saves(null, listOf(text.copy(content = "", attachments = listOf(file))), "要点"))
    }
}
