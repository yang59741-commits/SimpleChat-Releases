package com.simplechat.app.ui.chat

import com.simplechat.app.notes.NoteBoardRevealEvent
import com.simplechat.app.notes.StickyNote
import com.simplechat.app.notes.StickyNoteStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StickyNoteSidebarTest {
    private val board = StickyNoteSidebar()
    private fun plan(at: Long, turn: String = "first") =
        NoteBoardRevealEvent(eventId = at, turnId = turn, elapsedMs = at)

    @Test
    fun tenMinutesOfInactivityCloseTheBoardEvenAfterSleep() {
        assertTrue(board.accept(plan(100), 100))
        assertTrue(board.visible)
        board.expire(600_099)
        assertTrue(board.visible)
        board.expire(600_100)
        assertFalse(board.visible)
        assertNull(board.deadline)
        assertFalse(board.accept(plan(100), 650_000))
        // 自动到时后同一轮真正出现的新计划内容仍可展示，手动关闭则由下面的用例单独覆盖。
        assertTrue(board.accept(plan(650_001), 650_001))
        board.expire(2_000_000)
        assertFalse(board.visible)
    }

    @Test
    fun relatedActivityMovesDeadlineWithoutChangingTheSelectionOrDroppingCrossings() {
        val done = StickyNote(content = "修车", status = StickyNoteStatus.DONE)
        val first = plan(0).copy(filter = "all", crossed = listOf(done))
        assertTrue(board.accept(first, 0))
        assertTrue(board.accept(plan(599_000, "next").copy(refreshOnly = true), 599_000))
        // 上一次计时恰好醒来时也不能关闭刚刷新的侧栏。
        board.expire(600_000)
        assertTrue(board.visible)
        assertEquals("all", board.filter)
        assertEquals(listOf(done), board.crossed)
        assertEquals(1_199_000L, board.deadline)
        assertTrue(board.accept(plan(650_000, "next"), 650_000))
        board.expire(1_199_000)
        assertTrue(board.visible)
        board.expire(1_250_000)
        assertFalse(board.visible)
    }

    @Test
    fun dismissalSuppressesLateSignalsFromThatReplyButNotTheNextPlan() {
        assertTrue(board.accept(plan(0).copy(filter = "upcoming"), 0))
        board.dismiss()
        assertFalse(board.accept(plan(60).copy(filter = "all"), 60))
        assertFalse(board.visible)
        assertNull(board.deadline)
        assertTrue(board.accept(plan(120, "other"), 120))
        assertEquals("active", board.filter)
    }

    @Test
    fun actualCrossingRevealsOutsideQuietPeriodAndTheLatestStatusWins() {
        val done = StickyNote(content = "归还图书", status = StickyNoteStatus.DONE)
        val deleted = done.copy(status = StickyNoteStatus.DELETED)
        board.accept(plan(0), 0)
        board.dismiss()
        assertTrue(board.accept(plan(100).copy(crossed = listOf(done)), 100))
        assertTrue(board.accept(plan(200).copy(crossed = listOf(deleted)), 200))
        assertEquals(listOf(deleted), board.crossed)
        board.expire(600_200)
        assertTrue(board.accept(plan(600_400, "new"), 600_400))
        assertTrue(board.crossed.isEmpty())
    }

    @Test
    fun shortFollowUpNeedsAVisibleBoardAndNeverRevivesAnExpiredOne() {
        val refresh = plan(100, "other").copy(refreshOnly = true)
        assertFalse(board.accept(refresh, 100))
        board.accept(plan(200), 200)
        assertFalse(board.accept(refresh.copy(elapsedMs = 600_202), 600_202))
        assertFalse(board.visible)
    }

    @Test
    fun thirdSwipeMutesAllRevealsAcrossChatsWithoutReplayingQueuedEvents() {
        val quietPeriod = NoteBoardQuietPeriod()
        repeat(3) { index ->
            val chat = StickyNoteSidebar(quietPeriod)
            val at = index * 100L
            assertTrue(chat.accept(plan(at), at))
            chat.swipeAway(at + 10)
            assertFalse(chat.visible)
            chat.swipeAway(at + 11) // 残留的手势回调不能重复计数
            chat.dismiss()
        }
        val chat = StickyNoteSidebar(quietPeriod)
        val until = 210L + 15 * 60_000
        val done = StickyNote(content = "修车", status = StickyNoteStatus.DONE)
        assertFalse(chat.accept(plan(220).copy(crossed = listOf(done)), 220))
        assertFalse(chat.accept(plan(230).copy(filter = "all"), 230))
        chat.interact() // 手动打开管理页不提前结束静默
        assertFalse(chat.accept(plan(until - 1), until - 1))
        assertFalse(chat.accept(plan(until - 1), until + 1))
        assertNull(chat.deadline)
        assertTrue(chat.accept(plan(until), until + 1))
        chat.swipeAway(until + 2)
        assertTrue(chat.accept(plan(until + 3, "new"), until + 3))
    }

    @Test
    fun timeoutDismissalAndUsingTheBoardInterruptConsecutiveSwipes() {
        fun swipe(at: Long) {
            assertTrue(board.accept(plan(at, at.toString()), at))
            board.swipeAway(at + 1)
        }
        swipe(0)
        swipe(10)
        assertTrue(board.accept(plan(20), 20))
        board.dismiss()
        swipe(30)
        swipe(40)
        assertTrue(board.accept(plan(50, "timeout"), 50))
        board.expire(600_050)
        swipe(600_060)
        swipe(600_070)
        assertTrue(board.accept(plan(600_080), 600_080))
        board.interact()
        board.swipeAway(600_090)
        swipe(600_100)
        swipe(600_110)
        assertTrue(board.accept(plan(600_120, "new"), 600_120))
    }
}
