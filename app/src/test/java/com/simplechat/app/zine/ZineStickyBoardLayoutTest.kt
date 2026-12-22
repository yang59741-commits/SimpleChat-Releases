package com.simplechat.app.zine

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class ZineStickyBoardLayoutTest {
    private fun completed(count: Int) = (1..count).map { idx ->
        ZineStickyNoteItem(
            id = "note-$idx",
            content = "Plan #$idx",
            done = true,
            locked = idx == 1,
            colorIndex = (idx - 1) % 4,
            dueLabel = if (idx == 1) "12/01" else "",
            tiltSeed = idx * 131,
        )
    }

    @Test
    fun legacyMixedSnapshotDropsUnfinishedTasksAndTheirCommentWithoutEditingTheIssue() {
        val done = completed(2)
        val pending = ZineStickyNoteItem("pending", "周日取书")
        val original = ZineStickyBoard(listOf(done.first(), pending, done.last()), "记得取书", 1, 2)
        val reading = original.completedForReading()
        assertEquals(done, reading.notes)
        assertEquals(0, reading.activeCount)
        assertEquals(2, reading.doneCount)
        assertEquals("", reading.assistantComment)
        assertEquals(3, original.notes.size)
        assertEquals(pending, original.notes[1])
        assertEquals(1, original.activeCount)
        assertEquals("记得取书", original.assistantComment)
        // 旧刊可能仅有未完成数量，也可能只存有正文、缺少计数。
        assertEquals("", original.copy(notes = done).completedForReading().assistantComment)
        assertEquals("", original.copy(activeCount = 0).completedForReading().assistantComment)
    }

    @Test
    fun preservedTotalsDoNotInventCardsForUnsavedLegacyBodies() {
        val saved = completed(6)
        val old = ZineStickyBoard(saved, "进度不错！", doneCount = 11).completedForReading()
        assertEquals(11, old.doneCount)
        assertEquals(saved, old.notes)
        assertEquals("进度不错！", old.assistantComment)
        assertEquals(6, ZineStickyBoard(saved).completedForReading().doneCount)
        assertEquals(5..5, visibleClipboards(5, old.notes.size))
    }

    @Test
    fun noCompletedPlansMeansNoPlaceholderCard() {
        val pending = ZineStickyNoteItem("pending", "周日取书")
        for (board in listOf(ZineStickyBoard(), ZineStickyBoard(listOf(pending), activeCount = 1))) {
            val reading = board.completedForReading()
            assertTrue(reading.notes.isEmpty())
            assertEquals(0, reading.doneCount)
            assertEquals(0, reading.activeCount)
            assertTrue(visibleClipboards(0, reading.notes.size).isEmpty())
        }
    }

    @Test
    fun fourLayersAreVisibleButEveryCompletedPlanCanReachTheTopInOrder() {
        for (count in listOf(1, 3, 4, 5, 11, 60)) {
            val notes = completed(count)
            val layout = ZineClipboardLayout(ZineStickyBoard(notes, doneCount = count), 320.dp, 1f)
            assertEquals(notes, layout.notes)
            var top = 0
            for (expected in notes.indices) {
                val layers = visibleClipboards(top, count)
                assertEquals(expected, layers.first)
                assertEquals(minOf(4, count - expected), layers.count())
                assertTrue(layers.all { it in notes.indices })
                assertEquals(notes[expected], layout.notes[layers.first])
                top = releasedClipboard(top, count, .4f, 0f)
            }
            assertEquals(notes.lastIndex, top)
            for (expected in notes.indices.reversed()) {
                assertEquals(expected, top)
                top = releasedClipboard(top, count, -.4f, 0f)
            }
            assertEquals(0, top)
        }
    }

    @Test
    fun smallDragsCancelButAFlickOnlyTurnsOneLayer() {
        assertEquals(3, releasedClipboard(3, 11, .05f, 0f))
        assertEquals(3, releasedClipboard(3, 11, -.05f, 0f))
        assertEquals(4, releasedClipboard(3, 11, .05f, 2f))
        assertEquals(2, releasedClipboard(3, 11, -.05f, -2f))
        assertEquals(0, releasedClipboard(0, 11, -.4f, -2f))
        assertEquals(10, releasedClipboard(10, 11, .4f, 2f))
    }

    @Test
    fun stackedBoardsOverlapAtDifferentAnglesWithoutRepositioningTheNextBoard() {
        val layout = ZineClipboardLayout(ZineStickyBoard(completed(11)), 320.dp, 1f)
        assertTrue(layout.marginWidth > 0.dp)
        assertTrue(layout.deckWidth + layout.marginWidth <= 320.dp)
        val first = visibleClipboards(0, 11).associateWith(layout::poseAt)
        val next = visibleClipboards(1, 11).associateWith(layout::poseAt)
        assertTrue(first.values.any { it.tilt > 0f } && first.values.any { it.tilt < 0f })
        assertTrue(first.values.zipWithNext().all { (a, b) -> a.tilt != b.tilt })
        assertTrue(first.values.map { it.shiftX }.distinct().size > 1)
        assertTrue(first.values.map { it.shiftY }.distinct().size > 1)
        for ((index, pose) in first) {
            if (index > 0) assertEquals(pose, next.getValue(index))
            // 每块夹板都覆盖堆叠中心，避免退回错开的多行排布。
            val distance = Math.hypot(pose.shiftX.value.toDouble(), pose.shiftY.value.toDouble())
            assertTrue(distance < minOf(layout.cardWidth.value, layout.cardHeight.value) / 2)
        }
    }

    @Test
    fun clipGripsPaperWithoutCoveringFirstRowAndRotatedCornersStayOnDesk() {
        val notes = completed(11).map { it.copy(content = "长".repeat(300)) }
        for (width in listOf(156.dp, 230.dp, 319.dp, 488.dp, 610.dp)) {
            for (scale in listOf(1f, 1.5f, 2f)) {
                val layout = ZineClipboardLayout(ZineStickyBoard(notes), width, scale)
                assertEquals(notes, layout.notes)
                val paperTop = layout.boardTop + layout.paperInsetTop
                assertTrue(layout.boardTop > 0.dp)
                assertTrue(paperTop < layout.clipHeight)
                assertTrue(layout.clipHeight < paperTop + layout.paperHeadroom)
                assertTrue(layout.clipWidth <= layout.cardWidth - layout.frame * 2)
                assertTrue(layout.gutter > 14.dp)
                for (index in notes.indices) {
                    val pose = layout.poseAt(index)
                    val angle = Math.toRadians(abs(pose.tilt.toDouble()))
                    val w = layout.cardWidth.value
                    val h = layout.cardHeight.value
                    val halfWidth = (w * cos(angle) + h * sin(angle)) / 2
                    val halfHeight = (h * cos(angle) + w * sin(angle)) / 2
                    val context = "width=$width, scale=$scale, index=$index, pose=$pose"
                    assertTrue(context, halfWidth + abs(pose.shiftX.value) <= layout.deckWidth.value / 2 + .01)
                    assertTrue(context, halfHeight + abs(pose.shiftY.value) <= layout.stageHeight.value / 2 + .01)
                }
            }
        }
    }

    @Test
    fun highlightsPreferLockedNotesThenKeepSnapshotOrderWithoutDuplicates() {
        val notes = completed(7).map { it.copy(locked = false) }.toMutableList()
        notes[0] = notes[0].copy(done = false, locked = true)
        notes[2] = notes[2].copy(content = "  ")
        notes[4] = notes[4].copy(content = "  Plan   #4 ", locked = true)
        notes[6] = notes[6].copy(locked = true)
        val board = ZineStickyBoard(notes)
        assertEquals(listOf("note-5", "note-7", "note-2"), board.highlights().map { it.id })
        assertEquals("  Plan   #4 ", board.notes[4].content)
        assertEquals(listOf("Plan #4", "Plan #2"), ZineStickyBoard(notes.take(5)).highlights().map { it.content })
        assertTrue(ZineStickyBoard(listOf(notes[0], notes[2])).highlights().isEmpty())
    }

    @Test
    fun shortCommentPreservesWholeSentences() {
        val fallback = "慢慢来。"
        assertEquals("做得真棒！", deskRemark("做得真棒！", fallback))
        assertEquals("进度不错！", deskRemark("进度不错！下一件改天再慢慢做。", fallback))
        assertEquals(fallback, deskRemark("这是一句不适合被从中间截断的旧刊长评价", fallback))
        assertEquals(fallback, deskRemark("  ", fallback))
        assertEquals("Nicely done!", deskRemark("Nicely done!", fallback))
    }
}
