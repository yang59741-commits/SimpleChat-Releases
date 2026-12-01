package com.simplechat.app.net

import org.junit.Assert.*
import org.junit.Test

class SseEventReaderTest {
    private fun reader() = SseEventReader(SseLineParser(ChatApi.defaultJson()))
    private fun events(result: SseLineParser.Result) = (result as SseLineParser.Result.Events).events

    @Test fun `mixed named events retain their type and reset at frame boundaries`() {
        val reader = reader()
        reader.accept("event: status")
        reader.accept("data: {\"status\":\"searching\",\"query\":\"新闻\"}")
        assertTrue((events(reader.accept("")).single() as StreamEvent.BlockStart).block is ReplyBlock.ToolUse)
        reader.accept("event: sources")
        reader.accept("data: {\"sources\":[{\"url\":\"https://example.com/\",\"title\":\"来源\"}]}")
        val result = (events(reader.accept("")).last() as StreamEvent.BlockStart).block as ReplyBlock.SearchResult
        assertEquals("来源", result.results.single().title)
        reader.accept("event: content")
        reader.accept("data: {\"content\":\"回答 [1]\"}")
        assertEquals(listOf(StreamEvent.Content("回答 [1]")), events(reader.accept("")))
        reader.accept("data: {\"choices\":[{\"delta\":{\"content\":\"继续\"}}]}")
        assertEquals(listOf(StreamEvent.Content("继续")), events(reader.accept("")))
    }

    @Test fun `multiline json comments and final frame without newline are supported`() {
        val reader = reader()
        reader.accept(": heartbeat")
        reader.accept("data: {\"choices\":[")
        reader.accept("data: {\"delta\":{\"content\":\"分行\"}}]}")
        assertEquals(listOf(StreamEvent.Content("分行")), events(reader.accept(null)))
        reader.accept("data: [DONE]")
        assertEquals(SseLineParser.Result.Done, reader.accept(""))
    }

    @Test fun `function deltas retain index id and arguments without dispatching them as content`() {
        val parser = SseLineParser(ChatApi.defaultJson())
        val event = events(parser.parse("data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":2,\"id\":\"call-x\",\"function\":{\"name\":\"web_search\",\"arguments\":\"{\"}}]}}]}")).single()
            as StreamEvent.ToolCallDelta
        assertEquals(2, event.delta.index)
        assertEquals("call-x", event.delta.id)
        assertEquals("{", event.delta.function?.arguments)
    }

    @Test fun `standalone sources synthesize tool and status completion closes pending search`() {
        val parser = SseLineParser(ChatApi.defaultJson())
        val sourceEvents = events(parser.parseEvent("sources", "[{\"url\":\"https://example.com/\"}]"))
            .filterIsInstance<StreamEvent.BlockStart>()
        assertEquals((sourceEvents.first().block as ReplyBlock.ToolUse).id,
            (sourceEvents.last().block as ReplyBlock.SearchResult).toolUseId)
        for (status in listOf("completed", "failed", "empty")) {
            val result = events(parser.parseEvent("status", "{\"status\":\"$status\"}"))
                .filterIsInstance<StreamEvent.BlockStart>().last().block as ReplyBlock.SearchResult
            assertEquals(status == "failed", result.failed)
        }
    }

    @Test fun `finish reason is retained separately from deltas to validate EOF`() {
        val result = SseLineParser(ChatApi.defaultJson()).parse("data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"tool_calls\"}]}")
            as SseLineParser.Result.Events
        assertEquals("tool_calls", result.finishReason)
        assertTrue(result.events.isEmpty())
    }
}
