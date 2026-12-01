package com.simplechat.app.ui.chat

import com.simplechat.app.net.Citation
import com.simplechat.app.net.ReplyBlock
import org.junit.Assert.*
import org.junit.Test

class StreamPresentationTest {
    private val empty = UiMessage("turn", MessageRole.ASSISTANT, "", status = MessageStatus.STREAMING)

    @Test
    fun textAdvancesInWholeCodePointsAndCatchesUpToALaterPacket() {
        // The first reveal lands inside the first surrogate pair unless the cut is adjusted.
        val initial = empty.copy(content = "ab😀cdefgh")
        val target = initial.copy(content = initial.content + "📝正文".repeat(8))
        var shown = requireNotNull(nextStreamMessage(empty, initial))
        assertTrue(shown.content.length in 1 until initial.content.length)
        while (shown !== target) {
            assertFalse(shown.content.last().isHighSurrogate())
            assertTrue(target.content.startsWith(shown.content))
            val next = requireNotNull(nextStreamMessage(shown, target))
            assertTrue(next.content.length > shown.content.length)
            shown = next
        }
        assertEquals(target.content, shown.content)
    }

    @Test
    fun aNewTimelineBlockPublishesCompletedBlocksAndTheirCitationsTogether() {
        val thinking = ReplyBlock.Thinking("analysis", signature = "signature")
        val completed = ReplyBlock.Text("First statement", listOf(Citation("https://example.test/source")))
        val tail = ReplyBlock.Text("Second statement. ".repeat(8))
        val shown = empty.copy(timeline = listOf(thinking, ReplyBlock.Text("First")))
        val target = empty.copy(content = completed.text + tail.text, timeline = listOf(thinking, completed, tail))
        var frame = requireNotNull(nextStreamMessage(shown, target))
        fun visible() = (frame.timeline.last() as ReplyBlock.Text).text
        assertTrue(visible().length in 1 until tail.text.length)
        while (frame !== target) {
            assertEquals(listOf(thinking, completed), frame.timeline.dropLast(1))
            val before = visible()
            frame = requireNotNull(nextStreamMessage(frame, target))
            assertTrue(visible().startsWith(before) && visible().length > before.length)
        }
        assertEquals(target.timeline, frame.timeline)
        val tool = target.copy(timeline = target.timeline + ReplyBlock.Thinking("next phase"))
        assertSame(tool, nextStreamMessage(shown, tool))
    }

    @Test
    fun terminalAndReplacementPacketsPreserveTheWholeMessage() {
        val shown = empty.copy(content = "old prefix", timeline = listOf(ReplyBlock.Text("old prefix")))
        for (status in listOf(MessageStatus.DONE, MessageStatus.STOPPED, MessageStatus.ERROR)) {
            val target = shown.copy(status = status, content = "old prefix plus unseen tail",
                timeline = listOf(ReplyBlock.Text("old prefix plus unseen tail")), stopReason = "stop",
                errorMessage = if (status == MessageStatus.ERROR) "offline" else null)
            assertSame(target, nextStreamMessage(shown, target))
        }
        val replacement = shown.copy(content = "new answer", timeline = listOf(ReplyBlock.Text("new answer")))
        assertSame(replacement, nextStreamMessage(shown, replacement))
        val other = replacement.copy(id = "other turn")
        assertSame(other, nextStreamMessage(shown, other))
        assertSame(other, nextStreamMessage(null, other))
        assertNull(nextStreamMessage(other, null))
    }
}
