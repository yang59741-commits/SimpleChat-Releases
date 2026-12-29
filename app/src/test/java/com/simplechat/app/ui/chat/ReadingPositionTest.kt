package com.simplechat.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingPositionTest {
    @Test fun resumeUsesIdentityAcrossInsertedRowsAndIgnoresMissingBranches() {
        val message = UiMessage("answer", MessageRole.ASSISTANT, "answer")
        val position = ReadingPosition("chat", message.id, 170)
        val other = message.copy(id = "other")
        assertEquals(1, position.indexIn(listOf(other, message)))
        assertEquals(-1, position.indexIn(listOf(other)))
        assertEquals(170, position.offsetFor(240))
        assertEquals(0, position.offsetFor(80))
    }

    @Test fun returningToLatestOnlyClearsTheCurrentConversation() {
        val a = ReadingPosition("a", "m", 70)
        val b = ReadingPosition("b", "m", 40)
        val updated = listOf(a, b).withReadingPosition("a", a.copy(offsetPx = 15))
        assertEquals(listOf(a.copy(offsetPx = 15), b), updated)
        assertEquals(listOf(b), updated.withReadingPosition("a", null))
    }

    @Test fun boundedHistoryEvictsLeastRecentlySavedConversation() {
        val history = (1..MaxReadingPositions).map { ReadingPosition(it.toString(), "answer", 70) }
        val refreshed = history.withReadingPosition(history.last().conversationId, history.last())
        val updated = refreshed.withReadingPosition("new", ReadingPosition("new", "m", 10))
        assertEquals(MaxReadingPositions, updated.size)
        assertEquals(history.last(), updated[1])
        assertFalse(updated.contains(history[history.lastIndex - 1]))
    }

    @Test fun bookmarkModeDegradesCleanlyForUserBubbleSpeechNoteAndFocusReading() {
        // 标准 AI 末条且上方空间充足 → 完整竖排「上次阅读」
        assertEquals(
            ReadingBookmarkMode.FULL,
            resolveReadingBookmarkMode(
                space = ReadingBookmarkMode.FULL,
                focusReading = false,
                hasTailSpeechNote = false,
                lowestUserClearanceDp = 160f,
            ),
        )
        // 无可见用户气泡（长 AI 回复占满一屏）→ 完整竖排
        assertEquals(
            ReadingBookmarkMode.FULL,
            resolveReadingBookmarkMode(
                space = ReadingBookmarkMode.FULL,
                focusReading = false,
                hasTailSpeechNote = false,
                lowestUserClearanceDp = null,
            ),
        )
        // 末条 AI 回复极短、用户气泡落入完整书签高度区间 → 降级为带 ↑ 的短签
        assertEquals(
            ReadingBookmarkMode.COMPACT,
            resolveReadingBookmarkMode(
                space = ReadingBookmarkMode.FULL,
                focusReading = false,
                hasTailSpeechNote = false,
                lowestUserClearanceDp = 72f,
            ),
        )
        // 末条就是用户消息（净空不足短签）→ 使用同排迷你爪，绝不压用户文字或右对齐操作栏
        assertEquals(
            ReadingBookmarkMode.MINI,
            resolveReadingBookmarkMode(
                space = ReadingBookmarkMode.FULL,
                focusReading = false,
                hasTailSpeechNote = false,
                lowestUserClearanceDp = 12f,
            ),
        )
        // 专注阅读或末条右侧存在朗读音符 → 降级短签停在气泡下方留白区
        assertEquals(
            ReadingBookmarkMode.COMPACT,
            resolveReadingBookmarkMode(
                space = ReadingBookmarkMode.FULL,
                focusReading = true,
                hasTailSpeechNote = false,
                lowestUserClearanceDp = 160f,
            ),
        )
        assertEquals(
            ReadingBookmarkMode.COMPACT,
            resolveReadingBookmarkMode(
                space = ReadingBookmarkMode.FULL,
                focusReading = false,
                hasTailSpeechNote = true,
                lowestUserClearanceDp = 160f,
            ),
        )
        // 极窄分屏 → 迷你爪
        assertEquals(
            ReadingBookmarkMode.MINI,
            resolveReadingBookmarkMode(
                space = readingBookmarkSpace(280f, 180f, clearsBubble = true),
                focusReading = false,
                hasTailSpeechNote = false,
                lowestUserClearanceDp = 180f,
            ),
        )
    }

    @Test fun overlayYieldsToHeaderVariantControlsAndFullWidthReadingContent() {
        fun mode(room: Float = 150f, focus: Boolean = false, note: Boolean = false,
                 variants: Boolean = false, streaming: Boolean = false) = resolveReadingBookmarkMode(
            space = readingBookmarkSpace(360f, room, clearsBubble = true), focusReading = focus, hasTailSpeechNote = note,
            lowestUserClearanceDp = null,
            hasVariants = variants, streaming = streaming,
        )
        assertEquals(ReadingBookmarkMode.COMPACT, mode(room = 60f))
        assertEquals(ReadingBookmarkMode.MINI, mode(room = 40f))
        assertEquals(ReadingBookmarkMode.MINI, mode(variants = true))
        assertEquals(ReadingBookmarkMode.MINI, mode(focus = true, note = true))
        assertEquals(ReadingBookmarkMode.MINI, mode(focus = true, streaming = true))
    }

    @Test fun bookmarkStripCenterBiasesRightOfStatsChipWhileClearingAiTextAndScreenEdge() {
        // 360dp 屏：24% 小签在 [274, 342]，中心 308，右偏 8dp → 316；狼爪半宽 18.5dp，最左 297.5 > AI 正文右缘 289.6
        val center = computeReadingBookmarkStripCenterX(
            chipLeftPx = 274f,
            chipRightPx = 342f,
            hostWidthPx = 360f,
            rightBiasPx = 8f,
            minChipEdgeInsetPx = 13f,
            halfPawWidthPx = 18.5f,
            minHostEdgeMarginPx = 4f,
        )
        assertEquals(316f, center, 0.01f)
        assertTrue(center - 18.5f > 289.6f)
        assertTrue(center + 18.5f <= 356f)

        // 贴近屏幕右缘时不得裁出屏幕
        val clamped = computeReadingBookmarkStripCenterX(
            chipLeftPx = 310f,
            chipRightPx = 358f,
            hostWidthPx = 360f,
            rightBiasPx = 8f,
            minChipEdgeInsetPx = 13f,
            halfPawWidthPx = 18.5f,
            minHostEdgeMarginPx = 4f,
        )
        assertEquals(337.5f, clamped, 0.01f)
    }

    @Test fun statsChipObstructionDetectsBannersPanelsAndAttachmentsAboveInputBar() {
        assertTrue(isStatsChipUnobstructed(composerTopInRoot = 1800f, statsChipTopInRoot = 1800f, tolerancePx = 12f))
        assertTrue(isStatsChipUnobstructed(composerTopInRoot = 1800f, statsChipTopInRoot = 1806f, tolerancePx = 12f))
        assertFalse(isStatsChipUnobstructed(composerTopInRoot = 1650f, statsChipTopInRoot = 1800f, tolerancePx = 12f))
        assertFalse(isStatsChipUnobstructed(composerTopInRoot = Float.NaN, statsChipTopInRoot = 1800f, tolerancePx = 12f))
    }

    @Test fun pawGripCurvesTransitionCleanlyBetweenOpenAndClenchedStates() {
        // 张开态（grip=0）：顶部爪甲与趾豆完全可见，蜷爪毛垫与前缘弯爪未出场
        assertEquals(1f, readingPawOpenDetailAlpha(0f), 0.001f)
        assertEquals(0f, readingPawCurledFingerAlpha(0f), 0.001f)
        assertEquals(1f, readingPawToeBeanAlpha(0f), 0.001f)
        assertEquals(0f, readingPawFrontClawProgress(0f), 0.001f)
        // 握紧态（grip=1）：中趾与外趾均完全蜷拢、趾豆收进毛垫下方、内弯小狼爪完全探出
        assertEquals(0f, readingPawOpenDetailAlpha(1f), 0.001f)
        assertEquals(1f, readingPawCurledFingerAlpha(1f), 0.001f)
        assertEquals(0f, readingPawToeBeanAlpha(1f), 0.001f)
        assertEquals(1f, readingPawFrontClawProgress(1f), 0.001f)
        // 错峰跟随规律：中段时中间两趾领先外侧两趾蜷握，且趾豆在毛垫覆盖前保持实心不发虚
        assertTrue(readingPawMiddleToeCurl(0.45f) > readingPawOuterToeCurl(0.45f))
        assertEquals(1f, readingPawToeBeanAlpha(0.50f), 0.001f)
        assertTrue(readingPawOpenDetailAlpha(0.20f) in 0.01f..0.99f)
        assertTrue(readingPawCurledFingerAlpha(0.55f) in 0.01f..0.99f)
        assertTrue(readingPawFrontClawProgress(0.70f) in 0.01f..0.99f)
    }
}
