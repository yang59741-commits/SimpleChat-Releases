package com.simplechat.app.zine

import com.simplechat.app.notes.StickyNote
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JournalStickyWallTest {
    private val notes = listOf(2, 5, 8, 300).mapIndexed { i, length ->
        StickyNote(id = "note-$i", content = "文".repeat(length), tiltSeed = i * 9 - 11)
    }

    @Test
    fun shortPapersStaggerAndLongPaperSpansBothLanes() {
        fun layout() = layoutJournalStickies(340, 1f, 1f, notes) { i, _ -> if (i == 0) 280 else 120 }
        val slots = layout()
        assertEquals(slots, layout())
        assertTrue(slots[0].x < slots[1].x && slots[0].y < slots[1].y)
        assertTrue(slots[2].x > 170)
        assertTrue(slots.last().width > 170)
        assertTrue(slots.last().y >= slots.dropLast(1).maxOf { it.y + it.height })
    }

    @Test
    fun rotatedPapersAndShadowsFitAtDifferentWidthsAndFontScales() {
        for (dp in listOf(250, 320, 400, 564)) {
            for (density in listOf(1f, 2.75f, 3f)) {
                for (scale in listOf(1f, 1.8f)) {
                    val width = (dp * density).roundToInt()
                    val slots = layoutJournalStickies(width, density, scale, notes) { i, _ ->
                        (listOf(95, 290, 140, 1850)[i] * density * scale).roundToInt()
                    }
                    if (dp == 250 || dp == 400 && scale == 1.8f) {
                        assertTrue(slots.all { it.width > width / 2 })
                    }
                    val bounds = slots.map {
                        val sine = sin(Math.toRadians(abs(it.tilt).toDouble()))
                        val dx = sine * it.height / 2
                        val dy = sine * it.width / 2
                        Bounds(it.x - dx, it.y - dy, it.x + it.width + dx + 2 * density,
                            it.y + it.height + dy + 4 * density)
                    }
                    bounds.forEachIndexed { i, a ->
                        assertTrue(a.left >= 0 && a.right <= width && a.top >= 0)
                        bounds.drop(i + 1).forEach { b ->
                            assertTrue(a.right <= b.left || b.right <= a.left || a.bottom <= b.top)
                        }
                    }
                }
            }
        }
    }

    private data class Bounds(val left: Double, val top: Double, val right: Double, val bottom: Double)
}
