package com.simplechat.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
