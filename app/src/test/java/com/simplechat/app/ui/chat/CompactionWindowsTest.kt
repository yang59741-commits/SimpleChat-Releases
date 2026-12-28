package com.simplechat.app.ui.chat

import com.simplechat.app.data.Attachment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompactionWindowsTest {
    private fun windows(cap: Int, vararg messages: UiMessage) =
        CompactionWindows(messages.toList(), "old:", "new:", "U:", "A:", "[image]", cap, { it })

    @Test fun leaveAnEntireTurnForTheNextRequestWhenOnlyItsQuestionWouldFit() {
        val first = UiMessage("u1", MessageRole.USER, "first")
        val answer = UiMessage("a1", MessageRole.ASSISTANT, "yes")
        val second = UiMessage("u2", MessageRole.USER, "second")
        val response = UiMessage("a2", MessageRole.ASSISTANT, "word".repeat(4))
        val windows = windows(40, first, answer, second, response)
        val one = requireNotNull(windows.next(null))
        assertTrue(one.canCommit)
        assertEquals(2, one.throughExclusive)
        assertEquals("U:first\n\nA:yes\n\n", one.batch.transcript)
        val two = requireNotNull(windows.next("s"))
        assertTrue(two.canCommit)
        assertEquals(4, two.throughExclusive)
        assertEquals("old:snew:U:second\n\nA:${response.content}\n\n", two.batch.transcript)
        assertFalse(windows.hasNext)
        assertNull(windows.next(null))
    }

    @Test fun firstQuestionAloneIsNeverACommitPointEvenIfTheNextRequestFails() {
        val windows = windows(20, UiMessage("u", MessageRole.USER, "x".repeat(16)),
            UiMessage("a", MessageRole.ASSISTANT, "hello"))
        val one = requireNotNull(windows.next(null))
        assertFalse(one.canCommit)
        assertEquals(1, one.throughExclusive)
        assertNull(windows.next("12345678"))
        assertTrue(windows.hasNext)
        val two = requireNotNull(windows.next("ok"))
        assertEquals("old:oknew:A:hello\n\n", two.batch.transcript)
        assertEquals(2, two.throughExclusive)
        assertTrue(two.canCommit)
    }

    @Test fun longSingleMessageRetainsItsMiddleWithChangingHeaderAndNoSplitSurrogates() {
        val body = "😀" + ("段落\n" + "abcd😀".repeat(50)).repeat(10) + "终"
        val windows = windows(70, UiMessage("u", MessageRole.USER, body))
        assertNull(windows.next("s".repeat(57))) // Only one UTF-16 code unit left.
        val seen = StringBuilder()
        while (windows.hasNext) {
            val previous = "s".repeat(1 + seen.length % 15)
            val window = requireNotNull(windows.next(previous))
            assertEquals(1, window.batch.messageCount)
            assertEquals(if (windows.hasNext) 0 else 1, window.throughExclusive)
            assertEquals(!windows.hasNext, window.canCommit)
            val text = window.batch.transcript
            assertTrue(text.length <= 70)
            assertTrue(text.startsWith("old:${previous}new:U:"))
            val piece = text.substringAfter("new:U:").removeSuffix("\n\n")
            assertTrue(piece.isNotEmpty())
            assertFalse(piece.first().isLowSurrogate() || piece.last().isHighSurrogate())
            seen.append(piece)
        }
        assertEquals(body, seen.toString())
    }

    @Test fun longFilesStayDelimitedAndDoNotAdvanceTheMessageBeforeItsFinalFile() {
        val raw = "START" + "正文".repeat(5_000) + "MIDDLE" + "😀".repeat(5_000) + "END"
        val file = Attachment(Attachment.Kind.TEXT, "long.txt", data = raw)
        val other = file.copy(name = "next.txt", data = "final")
        val windows = windows(500, UiMessage("u", MessageRole.USER, "prompt", listOf(file, other)))
        val seen = StringBuilder()
        while (windows.hasNext) {
            val window = requireNotNull(windows.next("facts"))
            val text = window.batch.transcript
            assertTrue(text.startsWith("old:factsnew:U:"))
            assertTrue(text.length <= 500)
            assertEquals(!windows.hasNext, window.canCommit)
            assertEquals(if (windows.hasNext) 0 else 1, window.throughExclusive)
            if ("long.txt" in text) {
                assertTrue("<<<附件结束：long.txt>>>" in text)
                seen.append(text.substringAfter("<<<附件开始：long.txt>>>\n").substringBefore("\n<<<附件结束"))
            }
            assertEquals(!windows.hasNext, other.toPromptBlock() in text)
        }
        assertEquals(raw, seen.toString())
    }
}
