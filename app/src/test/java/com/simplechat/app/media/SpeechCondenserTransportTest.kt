package com.simplechat.app.media

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.ModelCatalog
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.SseClient
import com.simplechat.app.net.StreamEvent
import com.simplechat.app.net.anthropic.AnthropicApi
import com.simplechat.app.net.streamPlainText
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

class SpeechCondenserTransportTest : SpeechCondenserFixture() {

    // ── 超时与失败处理：绝不回退原文、绝不缓存残缺内容 ───────

    @Test
    fun `timeout throws tts_condense_timeout and never caches partial segments`() = runBlocking {
        val scope = testScope()
        try {
            val now = 1_800_000_000_000L
            val seg1Collected = CompletableDeferred<Unit>()
            val cache = SpeechCondenseCache(temporaryFolder.newFolder(), clock = { now })
            val condenser = SilentSpeechCondenser(
                cache = cache,
                isSilentCondenseEnabled = { true },
                streamCondense = { _, _, _, _ ->
                    flow {
                        emit(StreamEvent.Content("只产出了一半的第一段。\n\n"))
                        seg1Collected.await()
                        awaitCancellation()
                    }
                },
                timeoutMillis = 250L,
                clock = { now },
                scope = scope,
            )

            val received = mutableListOf<String>()
            try {
                condenser.streamForPlayback("msg-timeout", longReply, now, defaultStored, defaultModel)
                    .collect {
                        received += it
                        seg1Collected.complete(Unit)
                    }
                fail("Expected timeout AppTextException")
            } catch (e: AppTextException) {
                assertEquals(R.string.tts_condense_timeout, e.text.resId)
            }
            assertEquals(listOf("只产出了一半的第一段。"), received)
            // 残缺结果绝不可写入缓存
            assertNull(condenser.cachedSegments("msg-timeout", longReply))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `stream error or abnormal stop throws tts_condense_failed and never caches partial output`() = runBlocking {
        val scope = testScope()
        try {
            val now = 1_800_000_000_000L
            val cache = SpeechCondenseCache(temporaryFolder.newFolder(), clock = { now })

            // 1. StreamEvent.Error 中断
            val errorCondenser = SilentSpeechCondenser(
                cache = cache,
                isSilentCondenseEnabled = { true },
                streamCondense = { _, _, _, _ ->
                    flow {
                        emit(StreamEvent.Content("半截第一段。\n\n"))
                        emit(StreamEvent.Error("upstream 500", code = 500))
                    }
                },
                clock = { now },
                scope = scope,
            )
            try {
                errorCondenser.streamForPlayback("msg-err", longReply, now, defaultStored, defaultModel).toList()
                fail("Expected tts_condense_failed")
            } catch (e: AppTextException) {
                assertEquals(R.string.tts_condense_failed, e.text.resId)
            }
            assertNull(errorCondenser.cachedSegments("msg-err", longReply))

            // 2. Anthropic 流缺少 end_turn 裸 EOF
            val bareEofCondenser = SilentSpeechCondenser(
                cache = cache,
                isSilentCondenseEnabled = { true },
                streamCondense = { _, _, _, _ ->
                    flow {
                        emit(StreamEvent.BlockStart(0, ReplyBlock.Text("第一段")))
                        emit(StreamEvent.TextDelta(0, "补全。"))
                        emit(StreamEvent.Done)
                    }
                },
                clock = { now },
                scope = scope,
            )
            try {
                bareEofCondenser.streamForPlayback("msg-eof", longReply, now, defaultStored, defaultModel).toList()
                fail("Expected tts_condense_failed on bare Anthropic EOF")
            } catch (e: AppTextException) {
                assertEquals(R.string.tts_condense_failed, e.text.resId)
            }
            assertNull(bareEofCondenser.cachedSegments("msg-eof", longReply))

            // 3. Anthropic 正常结束 + 过滤思考增量
            val validAnthropic = SilentSpeechCondenser(
                cache = cache,
                isSilentCondenseEnabled = { true },
                streamCondense = { _, _, _, _ ->
                    flow {
                        emit(StreamEvent.BlockStart(0, ReplyBlock.Thinking("隐藏思考")))
                        emit(StreamEvent.ThinkingDelta(0, "不要念出来"))
                        emit(StreamEvent.BlockStop(0))
                        emit(StreamEvent.BlockStart(1, ReplyBlock.Text("这是")))
                        emit(StreamEvent.TextDelta(1, "正常的口语总结。"))
                        emit(StreamEvent.BlockStop(1))
                        emit(StreamEvent.Stopped("end_turn"))
                        emit(StreamEvent.Done)
                    }
                },
                clock = { now },
                scope = scope,
            )
            val result = validAnthropic.streamForPlayback("msg-anth", longReply, now, defaultStored, defaultModel).toList()
            assertEquals(listOf("这是正常的口语总结。"), result)
            assertEquals(result, validAnthropic.cachedSegments("msg-anth", longReply))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `bare OpenAI EOF is not cached and retry with DONE is reused`() = runBlocking {
        val scope = testScope()
        try {
            val calls = AtomicInteger()
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val first = calls.incrementAndGet() == 1
                val content = if (first) "只说了半" else "完整结果。"
                val delta = """data: {"choices":[{"delta":{"content":"$content"}}]}"""
                val body = delta + "\n\n" + if (first) "" else "data: [DONE]\n\n"
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK")
                    .body(body.toResponseBody("text/event-stream".toMediaType())).build()
            }.build()
            val json = ChatApi.defaultJson()
            val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json)
            val condenser = SilentSpeechCondenser(
                cache = SpeechCondenseCache(temporaryFolder.newFolder()),
                isSilentCondenseEnabled = { true },
                streamCondense = { stored, model, system, user ->
                    api.streamPlainText(
                        stored, model, "session", system, user, maxTokens = null, temperature = 0.3,
                        requireTerminalEvent = true,
                    )
                },
                scope = scope,
            )
            val now = System.currentTimeMillis()
            suspend fun play() = withTimeout(5_000L) {
                condenser.streamForPlayback("eof", longReply, now, defaultStored, defaultModel).toList()
            }
            try {
                play()
                fail("Expected a failed condensation on bare EOF")
            } catch (failure: AppTextException) {
                assertEquals(R.string.tts_condense_failed, failure.text.resId)
            }
            scope.awaitIdle()
            assertNull(condenser.cachedSegments("eof", longReply))
            assertEquals(listOf("完整结果。"), play())
            scope.awaitIdle()
            assertEquals(listOf("完整结果。"), play())
            assertEquals(2, calls.get())
        } finally {
            scope.cancel()
        }
    }

    // ── PlainTextRequest medium 档思考参数编码（OpenAI & Anthropic） ──

    @Test
    fun `streamPlainText passes medium reasoning effort on OpenAI and thinking on Anthropic`() = runBlocking {
        val json = ChatApi.defaultJson()
        val payloads = mutableListOf<JsonObject>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val buf = Buffer()
            req.body!!.writeTo(buf)
            payloads += json.parseToJsonElement(buf.readUtf8()).jsonObject
            val body = if (req.url.encodedPath.endsWith("/messages")) {
                "data: {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"end_turn\"}}\n\ndata: {\"type\":\"message_stop\"}\n\n"
            } else {
                "data: {\"choices\":[{\"delta\":{\"content\":\"ok\"}}]}\n\ndata: [DONE]\n\n"
            }
            Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(body.toResponseBody("text/event-stream".toMediaType()))
                .build()
        }.build()
        val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json)

        // 1. OpenAI o3 开启 medium 思考
        val o3 = ModelCatalog.find(ProviderKind.CUSTOM, "o3")
        api.streamPlainText(
            stored = StoredSettings(providerId = "CUSTOM", baseUrl = "https://api.openai.com/v1", apiKey = "k", apiStyleId = "OPENAI"),
            model = o3,
            openCodeSessionId = "s",
            systemPrompt = "sys",
            userPrompt = "user",
            maxTokens = null,
            temperature = 0.3,
            thinkingEnabled = true,
            reasoningEffort = "medium",
        ).toList()
        val o3Body = payloads.last()
        assertEquals("medium", o3Body["reasoning_effort"]?.jsonPrimitive?.content)
        assertFalse("thinking" in o3Body)
        assertFalse("temperature" in o3Body)

        // 2. DeepSeek OpenAI 兼容通道开启 medium 思考
        val dsFlash = ModelCatalog.find(ProviderKind.DEEPSEEK, "deepseek-flash")
        api.streamPlainText(
            stored = StoredSettings(providerId = "DEEPSEEK", baseUrl = "https://api.deepseek.com", apiKey = "k", apiStyleId = "OPENAI"),
            model = dsFlash,
            openCodeSessionId = "s",
            systemPrompt = "sys",
            userPrompt = "user",
            maxTokens = null,
            temperature = 0.3,
            thinkingEnabled = true,
            reasoningEffort = "medium",
        ).toList()
        val dsOpenAiBody = payloads.last()
        assertEquals("enabled", dsOpenAiBody["thinking"]?.jsonObject?.get("type")?.jsonPrimitive?.content)
        assertEquals("medium", dsOpenAiBody["reasoning_effort"]?.jsonPrimitive?.content)

        // 3. 不支持思考的模型（gpt-4o）即使传入 thinkingEnabled=true 也不发送思考字段
        val gpt4o = ModelCatalog.find(ProviderKind.CUSTOM, "gpt-4o")
        api.streamPlainText(
            stored = StoredSettings(providerId = "CUSTOM", baseUrl = "https://api.openai.com/v1", apiKey = "k", apiStyleId = "OPENAI"),
            model = gpt4o,
            openCodeSessionId = "s",
            systemPrompt = "sys",
            userPrompt = "user",
            maxTokens = null,
            temperature = 0.3,
            thinkingEnabled = true,
            reasoningEffort = "medium",
        ).toList()
        val gpt4oBody = payloads.last()
        assertFalse("reasoning_effort" in gpt4oBody)
        assertFalse("thinking" in gpt4oBody)

        // 4. Native Claude（Anthropic 协议）开启思考，自动分配思考输出上限
        val claudeSonnet = ModelCatalog.find(ProviderKind.CUSTOM, "claude-sonnet-4-6")
        api.streamPlainText(
            stored = StoredSettings(providerId = "CUSTOM", baseUrl = "https://api.anthropic.com", apiKey = "k", apiStyleId = "ANTHROPIC"),
            model = claudeSonnet,
            openCodeSessionId = "s",
            systemPrompt = "sys",
            userPrompt = "user",
            maxTokens = null,
            temperature = 0.3,
            thinkingEnabled = true,
            reasoningEffort = "medium",
        ).toList()
        val claudeBody = payloads.last()
        assertEquals("adaptive", claudeBody["thinking"]?.jsonObject?.get("type")?.jsonPrimitive?.content)
        assertEquals("16384", claudeBody["max_tokens"]?.jsonPrimitive?.content)

        // 5. DeepSeek Anthropic 协议开启思考，省略 max_tokens
        api.streamPlainText(
            stored = StoredSettings(providerId = "DEEPSEEK", baseUrl = "https://api.deepseek.com", apiKey = "k", apiStyleId = "ANTHROPIC"),
            model = dsFlash,
            openCodeSessionId = "s",
            systemPrompt = "sys",
            userPrompt = "user",
            maxTokens = null,
            temperature = 0.3,
            thinkingEnabled = true,
            reasoningEffort = "medium",
        ).toList()
        val dsAnthropicBody = payloads.last()
        assertEquals("enabled", dsAnthropicBody["thinking"]?.jsonObject?.get("type")?.jsonPrimitive?.content)
        assertFalse("max_tokens" in dsAnthropicBody)

        // 6. 默认参数保持兼容（不开启思考）
        api.streamPlainText(
            stored = StoredSettings(providerId = "CUSTOM", baseUrl = "https://api.anthropic.com", apiKey = "k", apiStyleId = "ANTHROPIC"),
            model = claudeSonnet,
            openCodeSessionId = "s",
            systemPrompt = "sys",
            userPrompt = "user",
            maxTokens = null,
            temperature = 0.3,
        ).toList()
        val defaultBody = payloads.last()
        assertFalse("thinking" in defaultBody)
        assertEquals("8192", defaultBody["max_tokens"]?.jsonPrimitive?.content)
        assertNotNull(defaultBody["messages"])
    }
}
