package com.simplechat.app.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SSE 解析的边界覆盖。
 *
 * 这些用例对应真实流里会遇到的形态：思考/正文分流、心跳注释、
 * 结束标记、脏数据、流中错误对象。没有 API Key 也能验证协议层正确性。
 */
class SseLineParserTest {

    private val parser = SseLineParser(ChatApi.defaultJson())

    private fun events(line: String): List<StreamEvent> {
        val result = parser.parse(line)
        assertTrue("期望解析出事件，实际是 $result", result is SseLineParser.Result.Events)
        return (result as SseLineParser.Result.Events).events
    }

    // ── 正文增量 ──────────────────────────────────────────

    @Test
    fun `解析正文增量`() {
        val result = events("""data: {"choices":[{"index":0,"delta":{"content":"雨是从傍晚开始下的"}}]}""")
        assertEquals(listOf(StreamEvent.Content("雨是从傍晚开始下的")), result)
    }

    @Test
    fun `content 为空串时不产生事件`() {
        val result = events("""data: {"choices":[{"index":0,"delta":{"content":""}}]}""")
        assertTrue(result.isEmpty())
    }

    // ── 思考增量 ──────────────────────────────────────────

    @Test
    fun `解析 reasoning_content 增量`() {
        val result = events(
            """data: {"choices":[{"index":0,"delta":{"reasoning_content":"用户要的是第三人称"}}]}""",
        )
        assertEquals(listOf(StreamEvent.Reasoning("用户要的是第三人称")), result)
    }

    @Test
    fun `同一条 chunk 同时含 reasoning 与 content 时按顺序派发`() {
        val result = events(
            """data: {"choices":[{"index":0,"delta":{"reasoning_content":"想","content":"写"}}]}""",
        )
        assertEquals(
            listOf(StreamEvent.Reasoning("想"), StreamEvent.Content("写")),
            result,
        )
    }

    @Test
    fun `首条 chunk 只有 role 时不产生事件`() {
        val result = events("""data: {"choices":[{"index":0,"delta":{"role":"assistant"}}]}""")
        assertTrue(result.isEmpty())
    }

    // ── 用量 ─────────────────────────────────────────────

    @Test
    fun `解析 usage`() {
        val result = events(
            """data: {"choices":[],"usage":{"prompt_tokens":120,"completion_tokens":340,"prompt_cache_hit_tokens":80}}""",
        )
        assertEquals(listOf(StreamEvent.Usage(120, 340, 80)), result)
    }

    @Test
    fun `usage 缺失缓存字段时为 null`() {
        val result = events(
            """data: {"choices":[],"usage":{"prompt_tokens":1,"completion_tokens":2}}""",
        )
        assertEquals(listOf(StreamEvent.Usage(1, 2, null)), result)
    }

    @Test
    fun `OpenAI 的 cached_tokens 保留实际命中数`() {
        val result = events(
            """data: {"usage":{"prompt_tokens":320,"prompt_tokens_details":{"cached_tokens":128}}}""",
        )
        assertEquals(listOf(StreamEvent.Usage(320, 0, 128)), result)
        assertEquals(StreamEvent.RequestCacheUsage(320, 128), parser.requestCacheUsage)
    }

    // ── 结束与忽略 ────────────────────────────────────────

    @Test
    fun `DONE 标记返回 Done`() {
        assertEquals(SseLineParser.Result.Done, parser.parse("data: [DONE]"))
    }

    @Test
    fun `DONE 前有空格也能识别`() {
        assertEquals(SseLineParser.Result.Done, parser.parse("data:[DONE]"))
    }

    @Test
    fun `空行被忽略`() {
        assertEquals(SseLineParser.Result.Ignore, parser.parse(""))
    }

    @Test
    fun `心跳注释被忽略`() {
        assertEquals(SseLineParser.Result.Ignore, parser.parse(": keep-alive"))
    }

    @Test
    fun `event 字段被忽略`() {
        assertEquals(SseLineParser.Result.Ignore, parser.parse("event: message"))
    }

    @Test
    fun `data 前缀但无内容被忽略`() {
        assertEquals(SseLineParser.Result.Ignore, parser.parse("data: "))
    }

    @Test
    fun `finish_reason 单独出现不产生事件`() {
        val result = events("""data: {"choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}""")
        assertTrue(result.isEmpty())
    }

    // ── 健壮性 ───────────────────────────────────────────

    @Test
    fun `脏数据不抛异常且返回空事件`() {
        val result = events("data: {这不是合法 JSON")
        assertTrue(result.isEmpty())
    }

    @Test
    fun `未知字段被忽略`() {
        val result = events(
            """data: {"choices":[{"index":0,"delta":{"content":"好"},"logprobs":null}],"莫名字段":123}""",
        )
        assertEquals(listOf(StreamEvent.Content("好")), result)
    }

    @Test
    fun `流中错误对象转成 Error 事件`() {
        val result = events("""data: {"error":{"message":"Rate limit reached","type":"rate_limit"}}""")
        assertEquals(1, result.size)
        val error = result.first()
        assertTrue(error is StreamEvent.Error)
        assertEquals("Rate limit reached", (error as StreamEvent.Error).message)
    }

    // ── 错误信息提取 ──────────────────────────────────────

    @Test
    fun `从 error envelope 提取错误信息`() {
        val raw = """{"error":{"message":"Insufficient Balance","type":"insufficient_quota"}}"""
        assertEquals("Insufficient Balance", parser.parseErrorMessage(raw))
    }

    @Test
    fun `非 JSON 错误体原样截断返回`() {
        val raw = "Bad Gateway"
        assertEquals("Bad Gateway", parser.parseErrorMessage(raw))
    }

    @Test
    fun `空错误体返回 null`() {
        assertEquals(null, parser.parseErrorMessage(null))
        assertEquals(null, parser.parseErrorMessage("   "))
    }

    @Test
    fun `gateway citations retain their assigned order across batches and merge late metadata`() {
        fun sources(data: String): List<WebSource> {
            val result = parser.parseEvent("sources", data) as SseLineParser.Result.Events
            return result.events.filterIsInstance<StreamEvent.BlockStart>()
                .map { it.block }.filterIsInstance<ReplyBlock.SearchResult>().single().results
        }
        val urls = (1..14).map { "https://www.example.com/$it" }
        val first = urls.joinToString(",") { """{"url":"$it"}""" }
        val rows = sources("""{"sources":[{"url":"http://unsafe.test"},{"url":"https://user@unsafe.test"},$first,{"url":"${urls[1]}","title":"second"}]}""")
        assertEquals(urls, rows.map { it.url })
        assertEquals("second", rows[1].title)
        assertEquals(null, rows[1].siteName)
        val last = "https://another.test/15"
        val updated = sources("""{"sources":[{"url":"${urls[1]}","title":"replacement","siteName":"Publisher","snippet":"summary"},{"url":"$last"}]}""")
        assertEquals(urls + last, updated.map { it.url })
        assertEquals("second", updated[1].title)
        assertEquals("Publisher", updated[1].siteName)
        assertEquals("summary", updated[1].snippet)
        assertEquals(null, rows[1].snippet)
    }

    @Test
    fun `missing tool call delta index defaults to 0 and extra_content is preserved`() {
        val result = parser.parse(
            """data: {"choices":[{"index":0,"delta":{"tool_calls":[{"id":"call-0","function":{"name":"read_memories","arguments":""},"extra_content":{"google":{"thought_signature":"sig-xyz"}}}]}}]}""",
        ) as SseLineParser.Result.Events
        val delta = (result.events.single() as StreamEvent.ToolCallDelta).delta
        assertEquals(0, delta.index)
        assertEquals("call-0", delta.id)
        assertEquals("read_memories", delta.function?.name)
        assertEquals("", delta.function?.arguments)
        assertEquals("sig-xyz", delta.extraContent?.get("google")?.let { it as? kotlinx.serialization.json.JsonObject }?.get("thought_signature")?.let { it as? kotlinx.serialization.json.JsonPrimitive }?.content)
    }

    @Test
    fun `indexless parallel calls retain distinct slots and an ambiguous continuation fails`() {
        val first = events("""data: {"choices":[{"delta":{"tool_calls":[{"id":"a","function":{"name":"read_memories"}},{"id":"b","function":{"name":"save_memory"}}]}}]}""")
        assertEquals(listOf(0, 1), first.filterIsInstance<StreamEvent.ToolCallDelta>().map { it.delta.index })
        val second = events("""data: {"choices":[{"delta":{"tool_calls":[{"id":"b","function":{"arguments":"{}"}}]}}]}""")
        assertEquals(1, (second.single() as StreamEvent.ToolCallDelta).delta.index)
        val unknown = events("""data: {"choices":[{"delta":{"tool_calls":[{"function":{"arguments":"{}"}}]}}]}""")
        assertTrue(unknown.single() is StreamEvent.Error)
    }

    @Test
    fun `blank finish_reason is treated as null and does not mask tool_calls`() {
        val blankFinish = parser.parse(
            """data: {"choices":[{"index":0,"delta":{"content":"hi"},"finish_reason":""}]}""",
        ) as SseLineParser.Result.Events
        assertEquals(null, blankFinish.finishReason)

        val toolFinish = parser.parse(
            """data: {"choices":[{"index":0,"delta":{},"finish_reason":"tool_calls"}]}""",
        ) as SseLineParser.Result.Events
        assertEquals("tool_calls", toolFinish.finishReason)
    }
}
