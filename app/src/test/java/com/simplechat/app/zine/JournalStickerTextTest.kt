package com.simplechat.app.zine

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import com.simplechat.app.ui.chat.AlieSticker
import com.simplechat.app.ui.chat.AlieStickers
import com.simplechat.app.ui.chat.MessageRole
import com.simplechat.app.ui.chat.UiMessage
import com.simplechat.app.ui.chat.copyableText
import com.simplechat.app.ui.chat.journalExcerptText
import com.simplechat.app.ui.chat.selectedExcerpt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JournalStickerTextTest {
    @Test fun messageAndExcerptRenderInlineAndTrailingStickersInOrder() {
        val message = UiMessage("m", MessageRole.USER, "早[[sticker:alie_hug]]呀！\n[[sticker:alie_happy]]")
        val clip = message.journalExcerptText()
        assertEquals("早[表情：抱抱]呀！\n[表情：开心]", clip.text)
        assertEquals("早呀！", message.copyableText())
        for (text in listOf(message.content, clip.text, clip.selectedExcerpt(TextRange.Zero))) {
            val line = journalLine(text, "missing", chinese = true)
            assertEquals("早抱抱呀！\n开心", line.text.text)
            assertEquals("早呀！", line.body)
            assertEquals(listOf("alie_hug", "alie_happy"), line.art.map { it.id })
        }
    }

    @Test fun assistantExcerptKeepsOnlyTheStickerShownInChat() {
        val clip = UiMessage("a", MessageRole.ASSISTANT, "[[alie_shy]] 晚安 [[alie_sleepy]]").journalExcerptText()
        val line = journalLine(clip.selectedExcerpt(TextRange.Zero), "missing", chinese = false)
        assertEquals("晚安\nGood night", line.text.text)
        assertEquals("晚安", line.body)
        assertEquals("alie_sleepy", line.art.single().id)
    }

    @Test fun legacyStickerSequenceDoesNotConsumeReferenceLinks() {
        val line = journalLine("[表情：抱抱][表情：开心] [表情：说明][参考]", "missing", chinese = true)
        assertEquals("抱抱开心 [表情：说明][参考]", line.text.text)
        assertEquals("[表情：说明][参考]", line.body)
        assertEquals(listOf("alie_hug", "alie_happy"), line.art.map { it.id })
    }

    @Test fun adjacentStickersKeepTheirIdsAndPartialSelectionsDoNotExpand() {
        val previous = AlieStickers.customFlow.value
        val sticker = AlieSticker("custom_journal_test", "抱抱", "Hug", customFile = "journal_test.png")
        try {
            AlieStickers.setCustomStickers(previous + sticker)
            val pair = "[[sticker:alie_hug]]${sticker.token}"
            val clip = UiMessage("m", MessageRole.USER, "a${pair}b").journalExcerptText()
            assertEquals("a[表情：抱抱][表情：抱抱]b", clip.text)
            val selected = clip.selectedExcerpt(TextRange(clip.length - 1, 1))
            assertEquals(pair, selected)
            assertEquals(listOf("alie_hug", sticker.id), journalLine(selected, "missing", true).art.map { it.id })
            assertEquals("抱抱", clip.selectedExcerpt(TextRange(5, 7)))
            AlieStickers.setCustomStickers(previous)
            val line = journalLine("a${sticker.token}b", "missing", true)
            assertEquals("amissingb", line.text.text)
            assertTrue(line.art.isEmpty())
        } finally {
            AlieStickers.setCustomStickers(previous)
        }
    }

    @Test fun truncationHidesUnfinishedTagsButPreservesCodeAndOrdinaryBrackets() {
        val prefix = "示例 `[[sticker:alie_hug]]` 和 [[普通链接]] "
        val line = journalLine(prefix + "[[sticker:alie_hap", "missing", true)
        assertEquals(prefix, line.text.text)
        assertTrue(line.art.isEmpty())
    }

    @Test fun repeatedStickersStayInReadingOrderWithoutLeavingAnEmptyTextLine() {
        val line = journalLine("[[alie_hug]]\n[[alie_hug]][[alie_happy]]", "missing", true)
        assertEquals("", line.body)
        assertEquals("抱抱\n抱抱开心", line.text.text)
        assertEquals(listOf("alie_hug", "alie_hug", "alie_happy"), line.art.map { it.id })
    }

    @Test fun narrowNotesKeepMostOfTheirWidthForTextAndWideOnesFitPairs() {
        for (width in listOf(95.dp, 144.dp, 225.dp, 340.dp)) {
            val lane = journalStickerLane(width, 2, hasBody = true)
            assertTrue(lane.width < width / 2)
            assertTrue(lane.cell > 0.dp && lane.cell <= lane.width)
            if (width >= 225.dp) assertTrue(lane.cell * 2 <= lane.width)
        }
        val pure = journalStickerLane(225.dp, 3, hasBody = false)
        assertTrue(pure.cell * 3 <= pure.width)
    }

    @Test fun onlyBuiltInStickersGetStableVaryingPoses() {
        val hug = AlieStickers.builtIn.first()
        val poses = (0..3).map { journalStickerPose(hug, 1234L, it, overrideActive = false) }
        assertEquals(poses, (0..3).map { journalStickerPose(hug, 1234L, it, overrideActive = false) })
        assertTrue(poses.distinct().size >= 3)
        assertTrue(poses.all { it.tilt in -8f..8f })
        assertEquals(StickerPose(0, 0, 0f), journalStickerPose(hug, 1234L, 0, overrideActive = true))
        val custom = hug.copy(id = "custom_wave", customFile = "wave.png")
        assertEquals(StickerPose(0, 0, 0f), journalStickerPose(custom, 42L, 2, overrideActive = false))
    }
}
