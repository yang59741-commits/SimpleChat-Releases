package com.simplechat.app.ui.chat

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.simplechat.app.media.ImageGeneration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MessagePaperBookmarkLayoutTest {

    @Test
    fun `media only messages cannot rely on tapping a text bubble to reveal actions`() {
        val sticker = AlieStickers.byId.getValue("alie_hug").token
        for (role in MessageRole.entries) {
            val message = UiMessage("m", role, sticker)
            assertFalse(message.hasActionBubble())
            assertFalse(message.copy(content = "").hasActionBubble())
            assertTrue(message.copy(content = "Hello $sticker").hasActionBubble())
        }
        val image = ImageGeneration(prompt = "landscape", managedReply = true)
        val reply = UiMessage("image", MessageRole.ASSISTANT, "landscape", imageGeneration = image)
        assertFalse(reply.hasActionBubble())
        assertTrue(reply.copy(imageGeneration = image.copy(managedReply = false)).hasActionBubble())
    }

    @Test
    fun `long press uses the true root position even if the bubble top is clipped`() {
        val anchor = AnchorBoundsHolder()
        val visible = Rect(48f, 200f, 900f, 1600f)
        anchor.recordPress(visible, Offset(50f, 2450f)) { it + Offset(48f, -2000f) }
        val placement = computeBookmarkPlacement(
            hostWidth = 1080, hostHeight = 1800, topSafeY = 200, bottomSafeY = 1600,
            bubbleRect = anchor.rectInRoot, pressY = requireNotNull(anchor.pressRootY), isUser = false,
            bookmarkWidth = 432, bookmarkHeight = 400, edgeMargin = 24,
        )
        assertEquals(250, placement.y)
    }

    @Test
    fun `short assistant bubble tucks stacked ribbon tabs outside on the right`() {
        // 3 stacked ribbon tabs @ 3x density: ~106dp width = 318px, 136dp height = 408px
        val placement = computeBookmarkPlacement(
            hostWidth = 1080,
            hostHeight = 2400,
            topSafeY = 200,
            bottomSafeY = 2050,
            bubbleRect = Rect(left = 48f, top = 360f, right = 600f, bottom = 540f),
            pressY = 450f,
            isUser = false,
            bookmarkWidth = 318,
            bookmarkHeight = 408,
            edgeMargin = 24,
        )

        assertEquals(BookmarkSide.RIGHT, placement.side)
        assertEquals(BookmarkAttachMode.TUCKED_OUTSIDE, placement.mode)
        assertEquals(600, placement.x)
        assertEquals(600, placement.clipLeft)
        assertEquals(1080, placement.clipRight)
        assertEquals(-318f, placement.tuckedTranslationX, 0.01f)
        assertEquals(246, placement.y)
        assertEquals(1850, placement.maxHeight)
    }

    @Test
    fun `wide 360dp assistant bubble or table falls back to right inner edge overlay`() {
        // 360dp phone @ 3x density -> hostWidth = 1080px, 88% AI bubble right ~= 940px (116px margin < 318px)
        val placement = computeBookmarkPlacement(
            hostWidth = 1080,
            hostHeight = 2400,
            topSafeY = 200,
            bottomSafeY = 2050,
            bubbleRect = Rect(left = 48f, top = 400f, right = 940f, bottom = 1200f),
            pressY = 800f,
            isUser = false,
            bookmarkWidth = 318,
            bookmarkHeight = 408,
            edgeMargin = 24,
        )

        assertEquals(BookmarkSide.RIGHT, placement.side)
        assertEquals(BookmarkAttachMode.INNER_EDGE_OVERLAY, placement.mode)
        assertEquals(1080 - 318 - 24, placement.x)
        assertEquals(placement.x, placement.clipLeft)
        assertEquals(1080, placement.clipRight)
        assertEquals((1080 - placement.x).toFloat(), placement.tuckedTranslationX, 0.01f)
        assertEquals(596, placement.y)
    }

    @Test
    fun `short user bubble mirrors tucked ribbon tabs outside on the left`() {
        val placement = computeBookmarkPlacement(
            hostWidth = 1080,
            hostHeight = 2400,
            topSafeY = 200,
            bottomSafeY = 2050,
            bubbleRect = Rect(left = 540f, top = 700f, right = 1032f, bottom = 860f),
            pressY = 780f,
            isUser = true,
            bookmarkWidth = 318,
            bookmarkHeight = 408,
            edgeMargin = 24,
        )

        assertEquals(BookmarkSide.LEFT, placement.side)
        assertEquals(BookmarkAttachMode.TUCKED_OUTSIDE, placement.mode)
        assertEquals(540 - 318, placement.x)
        assertEquals(0, placement.clipLeft)
        assertEquals(540, placement.clipRight)
        assertEquals(318f, placement.tuckedTranslationX, 0.01f)
        assertEquals(576, placement.y)
    }

    @Test
    fun `wide user bubble mirrors left inner edge overlay fallback`() {
        // 82% user bubble on 360dp phone @ 3x density -> left ~= 200px (176px available < 318px)
        val placement = computeBookmarkPlacement(
            hostWidth = 1080,
            hostHeight = 2400,
            topSafeY = 200,
            bottomSafeY = 2050,
            bubbleRect = Rect(left = 200f, top = 700f, right = 1032f, bottom = 1100f),
            pressY = 900f,
            isUser = true,
            bookmarkWidth = 318,
            bookmarkHeight = 408,
            edgeMargin = 24,
        )

        assertEquals(BookmarkSide.LEFT, placement.side)
        assertEquals(BookmarkAttachMode.INNER_EDGE_OVERLAY, placement.mode)
        assertEquals(24, placement.x)
        assertEquals(0, placement.clipLeft)
        assertEquals(24 + 318, placement.clipRight)
        assertEquals(-(24 + 318).toFloat(), placement.tuckedTranslationX, 0.01f)
        assertEquals(696, placement.y)
    }

    @Test
    fun `vertical position clamps cleanly to topSafeY and bottomSafeY`() {
        val nearTop = computeBookmarkPlacement(
            hostWidth = 1080,
            hostHeight = 2400,
            topSafeY = 220,
            bottomSafeY = 2000,
            bubbleRect = Rect(left = 48f, top = 80f, right = 500f, bottom = 400f),
            pressY = 100f,
            isUser = false,
            bookmarkWidth = 318,
            bookmarkHeight = 408,
            edgeMargin = 24,
        )
        assertEquals(220, nearTop.y)

        val nearBottom = computeBookmarkPlacement(
            hostWidth = 1080,
            hostHeight = 2400,
            topSafeY = 220,
            bottomSafeY = 2000,
            bubbleRect = Rect(left = 48f, top = 1600f, right = 500f, bottom = 2100f),
            pressY = 1980f,
            isUser = false,
            bookmarkWidth = 318,
            bookmarkHeight = 408,
            edgeMargin = 24,
        )
        assertEquals(2000 - 408, nearBottom.y)

        // Stack taller than ultra-tight viewport pins to topSafeY and reports safe maxHeight
        val landscapeTight = computeBookmarkPlacement(
            hostWidth = 2200,
            hostHeight = 1000,
            topSafeY = 180,
            bottomSafeY = 500,
            bubbleRect = Rect(left = 48f, top = 260f, right = 800f, bottom = 480f),
            pressY = 380f,
            isUser = false,
            bookmarkWidth = 318,
            bookmarkHeight = 540,
            edgeMargin = 24,
        )
        assertEquals(180, landscapeTight.y)
        assertEquals(320, landscapeTight.maxHeight)
    }

    @Test
    fun `fab collision shifts right ribbon stack upward above fab plus padding`() {
        val fab = Rect(left = 900f, top = 1850f, right = 1032f, bottom = 1982f)
        val placement = computeBookmarkPlacement(
            hostWidth = 1080,
            hostHeight = 2400,
            topSafeY = 200,
            bottomSafeY = 2050,
            bubbleRect = Rect(left = 48f, top = 1400f, right = 940f, bottom = 2020f),
            pressY = 1920f,
            isUser = false,
            bookmarkWidth = 318,
            bookmarkHeight = 408,
            edgeMargin = 24,
            fabAvoidanceRect = fab,
            fabPaddingPx = 24,
        )

        val expectedY = (1850 - 24) - 408
        assertEquals(expectedY, placement.y)
        assertTrue(placement.y + 408 <= fab.top - 24f)
    }

    @Test
    fun `fab collision shift never crosses above topSafeY`() {
        val fab = Rect(left = 900f, top = 520f, right = 1032f, bottom = 652f)
        val placement = computeBookmarkPlacement(
            hostWidth = 1080,
            hostHeight = 900,
            topSafeY = 200,
            bottomSafeY = 720,
            bubbleRect = Rect(left = 48f, top = 240f, right = 940f, bottom = 700f),
            pressY = 600f,
            isUser = false,
            bookmarkWidth = 318,
            bookmarkHeight = 408,
            edgeMargin = 24,
            fabAvoidanceRect = fab,
            fabPaddingPx = 24,
        )

        assertEquals(200, placement.y)
        assertEquals(296, placement.maxHeight)
        assertTrue(placement.y + placement.maxHeight <= fab.top - 24f)
    }

    @Test
    fun `fab near the top leaves the full bookmark stack reachable below it`() {
        val fab = Rect(900f, 220f, 1032f, 352f)
        val placement = computeBookmarkPlacement(
            hostWidth = 1080, hostHeight = 900, topSafeY = 200, bottomSafeY = 820,
            bubbleRect = Rect(48f, 240f, 940f, 700f), pressY = 300f, isUser = false,
            bookmarkWidth = 318, bookmarkHeight = 408, edgeMargin = 24,
            fabAvoidanceRect = fab,
        )
        assertTrue(placement.y >= fab.bottom + 24f)
        assertTrue(placement.y + 408 <= 820)
    }

    @Test
    fun `left user bookmark does not shift unnecessarily for right-aligned fab`() {
        val fab = Rect(left = 900f, top = 1850f, right = 1032f, bottom = 1982f)
        val placement = computeBookmarkPlacement(
            hostWidth = 1080,
            hostHeight = 2400,
            topSafeY = 200,
            bottomSafeY = 2050,
            bubbleRect = Rect(left = 200f, top = 1500f, right = 1032f, bottom = 2000f),
            pressY = 1920f,
            isUser = true,
            bookmarkWidth = 318,
            bookmarkHeight = 408,
            edgeMargin = 24,
            fabAvoidanceRect = fab,
            fabPaddingPx = 24,
        )

        assertEquals(BookmarkSide.LEFT, placement.side)
        assertEquals(24, placement.x)
        assertEquals(2050 - 408, placement.y)
    }

    @Test
    fun `empty bubble rect gracefully falls back to inner edge overlay`() {
        val assistant = computeBookmarkPlacement(
            hostWidth = 1080,
            hostHeight = 2400,
            topSafeY = 200,
            bottomSafeY = 2050,
            bubbleRect = Rect.Zero,
            pressY = 800f,
            isUser = false,
            bookmarkWidth = 318,
            bookmarkHeight = 408,
            edgeMargin = 24,
        )
        assertEquals(BookmarkAttachMode.INNER_EDGE_OVERLAY, assistant.mode)
        assertEquals(1080 - 318 - 24, assistant.x)

        val user = computeBookmarkPlacement(
            hostWidth = 1080,
            hostHeight = 2400,
            topSafeY = 200,
            bottomSafeY = 2050,
            bubbleRect = Rect.Zero,
            pressY = 800f,
            isUser = true,
            bookmarkWidth = 318,
            bookmarkHeight = 408,
            edgeMargin = 24,
        )
        assertEquals(BookmarkAttachMode.INNER_EDGE_OVERLAY, user.mode)
        assertEquals(24, user.x)
    }

    @Test
    fun `stacked horizontal ribbon dimensions tails and stack height match sketch spec`() {
        // Widths honor zh vs en/large-font and cap cleanly on ultra-narrow split-screen
        val zhMax = computeBookmarkWidthDp(hostWidthDp = 360f, wideLabels = false)
        val enMax = computeBookmarkWidthDp(hostWidthDp = 360f, wideLabels = true)
        assertEquals(106f, zhMax, 0.01f)
        assertEquals(112f, enMax, 0.01f)
        assertEquals(96.8f, computeBookmarkWidthDp(hostWidthDp = 220f, wideLabels = true), 0.01f)

        // Organic staggered tab lengths stay within [96dp, 112dp] on standard phones and never exceed envelope width
        for (i in 0 until 4) {
            val zhTab = computeBookmarkTabWidthDp(i, zhMax)
            val enTab = computeBookmarkTabWidthDp(i, enMax)
            assertTrue(zhTab in 96f..zhMax)
            assertTrue(enTab in 96f..enMax)
        }

        // 44dp touch height + 2dp slot gap (6dp visual gap between 40dp ribbons)
        assertEquals(0f, computeBookmarkStackHeightDp(0), 0.01f)
        assertEquals(44f, computeBookmarkStackHeightDp(1), 0.01f)
        assertEquals(136f, computeBookmarkStackHeightDp(3), 0.01f)
        assertEquals(182f, computeBookmarkStackHeightDp(4), 0.01f)

        // Distinct hand-drawn tail silhouettes cycle cleanly
        assertEquals(BookmarkRibbonTail.SWALLOWTAIL, bookmarkRibbonTail(0))
        assertEquals(BookmarkRibbonTail.PENNANT, bookmarkRibbonTail(1))
        assertEquals(BookmarkRibbonTail.ANGLED_CUT, bookmarkRibbonTail(2))
        assertEquals(BookmarkRibbonTail.SWALLOWTAIL, bookmarkRibbonTail(3))
    }
}
