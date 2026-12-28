package com.simplechat.app.ui.chat

import com.simplechat.app.chat.localReferences
import com.simplechat.app.net.Citation
import com.simplechat.app.net.LocalReference
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.WebSource
import org.junit.Assert.*
import org.junit.Test

class StreamPresentationTest {
    private val empty = UiMessage("turn", MessageRole.ASSISTANT, "", status = MessageStatus.STREAMING)

    @Test
    fun receiptMetadataDoesNotRevealAnEntireStreamingPacket() {
        val receipt = ReplyBlock.Text("", localReferences = listOf(LocalReference("memory", "id", "标题", "内容", alias = "M1")))
        val body = "正文段落".repeat(24)
        for (structured in listOf(false, true)) {
            val blocks = if (structured) listOf(ReplyBlock.Text(body), receipt) else listOf(receipt)
            val frame = requireNotNull(nextStreamMessage(empty, empty.copy(content = body, timeline = blocks)))
            val visible = if (structured) (frame.timeline.first() as ReplyBlock.Text).text else frame.content
            assertTrue(visible.length in 1 until body.length)
            assertSame(receipt, frame.timeline.last())
        }
    }

    @Test
    fun messageActionsCleanAssistantReceiptsAndKeepLiteralUserText() {
        val receipt = ReplyBlock.Text("", localReferences = listOf(LocalReference("memory", "id", "标题", "内容", alias = "M1")))
        val answer = empty.copy(content = "答案[M1]。例：`[M1]`", status = MessageStatus.DONE, timeline = listOf(receipt))
        assertEquals("答案。例：`[M1]`", answer.copyableText())
        val question = answer.copy(role = MessageRole.USER, content = "请解释[记忆：举例]和[M1]")
        assertEquals(question.content, question.copyableText())
    }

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

    @Test
    fun urgentTimelineTransitionWakesOnToolSearchFetchAndStreamingFlipOnly() {
        val thinking = ReplyBlock.Thinking("先分析一下", startedAt = 1_000L)
        val tool = ReplyBlock.ToolUse("t1", "deepseek_web_search", "search", "search", listOf("天气"))
        val result = ReplyBlock.SearchResult("t1", "search", listOf(WebSource("https://example.test/1", "天气")))
        val fetch = ReplyBlock.FetchResult("f1", "deep_search", "https://example.test/1", "页面")
        val receipt = ReplyBlock.Text("", localReferences = listOf(LocalReference("memory", "id", "标题", "内容", alias = "M1")))

        assertFalse(hasUrgentTimelineTransition(null, null))
        assertTrue(hasUrgentTimelineTransition(null, empty))
        assertTrue(hasUrgentTimelineTransition(empty, null))
        assertTrue(hasUrgentTimelineTransition(empty, empty.copy(id = "other")))
        assertTrue(hasUrgentTimelineTransition(empty, empty.copy(status = MessageStatus.DONE)))

        // Pure text / thinking deltas and receipt blocks are not urgent.
        val withThinking = empty.copy(reasoning = "先分析一下", timeline = listOf(thinking))
        val moreThinking = empty.copy(reasoning = "先分析一下，继续思考", timeline = listOf(thinking.copy(thinking = "先分析一下，继续思考")))
        assertFalse(hasUrgentTimelineTransition(withThinking, moreThinking))

        val withText = empty.copy(content = "你好", timeline = listOf(thinking, ReplyBlock.Text("你好")))
        val moreText = empty.copy(content = "你好，世界", timeline = listOf(thinking, ReplyBlock.Text("你好，世界"), receipt))
        assertFalse(hasUrgentTimelineTransition(withText, moreText))

        // ToolUse / SearchResult / FetchResult additions and updates are urgent.
        val withTool = empty.copy(timeline = listOf(thinking, tool))
        assertTrue(hasUrgentTimelineTransition(withThinking, withTool))
        assertTrue(hasUrgentTimelineTransition(withTool, empty.copy(timeline = listOf(thinking, tool.copy(queries = listOf("天气", "气温"))))))

        val withResult = empty.copy(timeline = listOf(thinking, tool, result))
        assertTrue(hasUrgentTimelineTransition(withTool, withResult))

        val withFetch = empty.copy(timeline = listOf(thinking, tool, result, fetch))
        assertTrue(hasUrgentTimelineTransition(withResult, withFetch))

        // Growing thinking or answer text after search blocks settle stays non-urgent.
        val afterSearchAnswer1 = empty.copy(content = "结论", timeline = listOf(thinking, tool, result, ReplyBlock.Text("结论")))
        val afterSearchAnswer2 = empty.copy(content = "结论如下", timeline = listOf(thinking.copy(endedAt = 2_000L), tool, result, ReplyBlock.Text("结论如下")))
        assertFalse(hasUrgentTimelineTransition(afterSearchAnswer1, afterSearchAnswer2))
    }
}
