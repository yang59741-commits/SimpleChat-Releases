package com.simplechat.app.ui.chat

import androidx.compose.ui.geometry.Rect
import com.simplechat.app.ui.common.MessageBodyLines
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortMessageBookmarksTest {
    @Test
    fun `only one or two displayed lines across all parts count as short`() {
        val lines = MessageBodyLines()
        val first = lines.Part()
        val second = lines.Part()
        assertFalse(lines.isShort)
        first.update(1)
        assertTrue(lines.isShort)
        second.update(1)
        assertEquals(2, lines.total)
        assertTrue(lines.isShort)
        first.update(2)
        assertEquals(3, lines.total)
        assertFalse(lines.isShort)
        second.update(0)
        assertEquals(2, lines.total)
        assertTrue(lines.isShort)
        first.update(3)
        assertFalse(lines.isShort)
        first.update(0)
        assertEquals(0, lines.total)
        assertFalse(lines.isShort)
    }

    private fun place(bubble: Rect, user: Boolean = false, fab: Rect? = null) =
        computeShortBookmarkPlacement(
            hostWidth = 400, hostHeight = 800, topSafeY = 80, bottomSafeY = 700,
            bubbleRect = bubble, isUser = user, rowWidth = 160, rowHeight = 48,
            edgeMargin = 8, fabAvoidanceRect = fab,
        )

    @Test
    fun `row meets the upper edge and mirrors alignment for user messages`() {
        val assistant = place(Rect(24f, 300f, 250f, 360f))
        val user = place(Rect(150f, 300f, 376f, 360f), user = true)
        assertEquals(32, assistant.x)
        assertEquals(368, user.x + user.width)
        for (row in listOf(assistant, user)) {
            assertTrue(row.above)
            assertFalse(row.overhang)
            assertEquals(300, row.y + row.height)
            assertEquals(48, row.height)
            assertEquals(160, row.width)
        }
    }

    @Test
    fun `single character bubble keeps full size icon targets on a shared edge`() {
        val row = place(Rect(326f, 360f, 376f, 405f), user = true)
        assertTrue(row.overhang)
        assertEquals(160, row.width)
        assertEquals(368, row.x + row.width)
        assertEquals(360, row.y + row.height)
    }

    @Test
    fun `top inset forces the row below the bubble`() {
        val row = place(Rect(24f, 100f, 150f, 160f))
        assertFalse(row.above)
        assertEquals(160, row.y)
    }

    @Test
    fun `row stays inside both side margins and above the bottom inset`() {
        val left = place(Rect(12f, 720f, 100f, 780f), user = true)
        val right = place(Rect(300f, 720f, 388f, 780f))
        for (row in listOf(left, right)) {
            assertTrue(row.x >= 8 && row.x + row.width <= 392)
            assertTrue(row.y >= 80 && row.y + row.height <= 700)
        }
    }

    @Test
    fun `row slides horizontally past the floating button when space permits`() {
        val fab = Rect(24f, 240f, 88f, 304f)
        val row = place(Rect(24f, 300f, 320f, 360f), fab = fab)
        assertTrue(row.x >= fab.right && row.x + row.width <= 392)
        assertEquals(300, row.y + row.height)
    }
}
