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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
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
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SpeechCondenserTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val defaultStored = StoredSettings(
        providerId = ProviderKind.CUSTOM.name,
        baseUrl = "https://gateway.example.test/v1",
        apiKey = "test-key",
        modelId = "deepseek-flash",
        apiStyleId = "OPENAI",
    )
    private val defaultModel = ModelCatalog.find(ProviderKind.DEEPSEEK, "deepseek-flash")
    private val longReply = "这是一段用于测试后台语音口语精简的长回复正文。".repeat(20)

    private fun testScope() = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private suspend fun CoroutineScope.awaitIdle() {
        val owner = coroutineContext.job
        withTimeout(3_000L) {
            // 入队任务可能另起一个同级精简任务，需连同后启动的任务一起等完。
            while (true) {
                val pending = owner.children.firstOrNull() ?: break
                pending.join()
            }
        }
    }

    // ── 24 小时资格判断 ─────────────────────────────────────

    @Test
    fun `isSpeechEligible enforces 24 hour window boundaries`() {
        val now = 1_800_000_000_000L
        assertEquals(24L * 60 * 60 * 1000L, SPEECH_MAX_AGE_MS)
        assertEquals(300, SPEECH_CONDENSE_MAX_CHARS)
        assertEquals(5L * 60 * 1000L, SPEECH_CONDENSE_TIMEOUT_MS)

        assertTrue(isSpeechEligible(createdAt = now - (23L * 60 + 59) * 60 * 1000L, now = now))
        assertTrue(isSpeechEligible(createdAt = now - SPEECH_MAX_AGE_MS, now = now))
        assertFalse(isSpeechEligible(createdAt = now - SPEECH_MAX_AGE_MS - 1L, now = now))
        assertFalse(isSpeechEligible(createdAt = now - (24L * 60 + 1) * 60 * 1000L, now = now))
        assertFalse(isSpeechEligible(createdAt = 0L, now = now))
        assertFalse(isSpeechEligible(createdAt = -500L, now = now))
    }

    // ── 300 字计数（不含圆括号）与阈值判定 ──────────────────

    @Test
    fun `countSpeakableCharsExcludingParentheses excludes Chinese English and nested parens`() {
        val base299 = "字".repeat(299)
        assertEquals(299, countSpeakableCharsExcludingParentheses(base299))
        assertFalse(shouldCondenseForSpeech(base299))

        val base300 = "字".repeat(300)
        assertEquals(300, countSpeakableCharsExcludingParentheses(base300))
        assertTrue(shouldCondenseForSpeech(base300))

        val withHugeParens = base299 +
            "（" + "这里是很长一段括号里的动作和心理描写".repeat(20) + "）" +
            "(" + "long english parenthetical aside ".repeat(15) + ")" +
            "（外层（内层嵌套）外层）"
        assertEquals(299, countSpeakableCharsExcludingParentheses(withHugeParens))
        assertFalse(shouldCondenseForSpeech(withHugeParens))
    }

    @Test
    fun `countSpeakableCharsExcludingParentheses strips code fences and markdown while counting GFM tables`() {
        val codeHeavy = buildString {
            appendLine("简短说明。")
            appendLine("```kotlin")
            appendLine("val x = \"${"code".repeat(200)}\"")
            appendLine("```")
        }
        assertEquals(5, countSpeakableCharsExcludingParentheses(codeHeavy))
        assertFalse(shouldCondenseForSpeech(codeHeavy))

        val largeTable = buildString {
            appendLine("| 方案 | 详细对比说明 | 建议 |")
            appendLine("| --- | --- | --- |")
            repeat(12) { idx ->
                appendLine("| 方案$idx | 这里有足够长的表格对比内容说明关键差异和指标（括号备注不计入字数） | 推荐执行 |")
            }
        }
        assertTrue(countSpeakableCharsExcludingParentheses(largeTable) >= 300)
        assertTrue(shouldCondenseForSpeech(largeTable))

        val tablePaddedOnlyByParens = buildString {
            appendLine("| 项 | 值 |")
            appendLine("| --- | --- |")
            appendLine("| 价格 | 一百元（${"补充括号说明".repeat(80)}） |")
        }
        assertTrue(countSpeakableCharsExcludingParentheses(tablePaddedOnlyByParens) < 300)
        assertFalse(shouldCondenseForSpeech(tablePaddedOnlyByParens))
    }

    // ── 流式分段推送（首段立即到达，无需等待后续段） ────────

    @Test
    fun `streamForPlayback emits segment 1 immediately while segment 2 is still streaming`() = runBlocking {
        val scope = testScope()
        try {
            val now = 1_800_000_000_000L
            val gate = CompletableDeferred<Unit>()
            val cache = SpeechCondenseCache(temporaryFolder.newFolder(), clock = { now })
            val condenser = SilentSpeechCondenser(
                cache = cache,
                isSilentCondenseEnabled = { true },
                streamCondense = { _, _, _, _ ->
                    flow {
                        emit(StreamEvent.Reasoning("内部思考过程不应该被念出来"))
                        emit(StreamEvent.Content("第一段口语总结已完成。\r\n"))
                        emit(StreamEvent.Content("\r\n第二段还在"))
                        gate.await()
                        emit(StreamEvent.Content("继续生成并顺利收尾。"))
                        emit(StreamEvent.Done)
                    }
                },
                clock = { now },
                scope = scope,
            )

            val firstArrived = CompletableDeferred<String>()
            val collected = mutableListOf<String>()
            val collector = launch {
                condenser.streamForPlayback("msg-stream", longReply, now, defaultStored, defaultModel)
                    .collect { seg ->
                        collected += seg
                        if (!firstArrived.isCompleted) firstArrived.complete(seg)
                    }
            }

            // 首段必须在 gate 放行前就立即到达！
            val first = withTimeout(3_000L) { firstArrived.await() }
            assertEquals("第一段口语总结已完成。", first)
            assertFalse(gate.isCompleted)
            // 未全部完成前不得写入磁盘缓存
            assertNull(condenser.cachedSegments("msg-stream", longReply))

            gate.complete(Unit)
            withTimeout(3_000L) { collector.join() }

            assertEquals(listOf("第一段口语总结已完成。", "第二段还在继续生成并顺利收尾。"), collected)
            assertEquals(collected, condenser.cachedSegments("msg-stream", longReply))
        } finally {
            scope.cancel()
        }
    }

    // ── 后台静默入队与朗读点击去重挂接 ─────────────────────

    @Test
    fun `enqueueBackground deduplicates with streamForPlayback and shares the same LLM request`() = runBlocking {
        val scope = testScope()
        try {
            val now = 1_800_000_000_000L
            val calls = AtomicInteger(0)
            val streamStarted = CompletableDeferred<Unit>()
            val releaseSegment1 = CompletableDeferred<Unit>()
            val releaseSegment2 = CompletableDeferred<Unit>()
            val cache = SpeechCondenseCache(temporaryFolder.newFolder(), clock = { now })
            val condenser = SilentSpeechCondenser(
                cache = cache,
                isSilentCondenseEnabled = { true },
                streamCondense = { _, _, _, _ ->
                    flow {
                        calls.incrementAndGet()
                        streamStarted.complete(Unit)
                        releaseSegment1.await()
                        emit(StreamEvent.Content("后台先提炼好的第一段。\n\n"))
                        releaseSegment2.await()
                        emit(StreamEvent.Content("接着完成的第二段。"))
                        emit(StreamEvent.Done)
                    }
                },
                clock = { now },
                scope = scope,
            )

            condenser.enqueueBackground("msg-dedup", longReply, now, defaultStored, defaultModel)
            withTimeout(3_000L) { streamStarted.await() }
            assertEquals(1, calls.get())

            val firstArrived = CompletableDeferred<String>()
            val received = mutableListOf<String>()
            val playbackJob = launch {
                condenser.streamForPlayback("msg-dedup", longReply, now, defaultStored, defaultModel)
                    .collect { seg ->
                        received += seg
                        if (!firstArrived.isCompleted) firstArrived.complete(seg)
                    }
            }

            releaseSegment1.complete(Unit)
            assertEquals("后台先提炼好的第一段。", withTimeout(3_000L) { firstArrived.await() })
            assertEquals(1, calls.get())

            releaseSegment2.complete(Unit)
            withTimeout(3_000L) { playbackJob.join() }

            assertEquals(listOf("后台先提炼好的第一段。", "接着完成的第二段。"), received)
            assertEquals(1, calls.get())

            // 再次播放命中磁盘缓存，LLM 调用次数仍为 1
            val cached = condenser.streamForPlayback("msg-dedup", longReply, now, defaultStored, defaultModel).toList()
            assertEquals(received, cached)
            assertEquals(1, calls.get())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `enqueueBackground skips when disabled short or expired`() = runBlocking {
        val scope = testScope()
        try {
            val now = 1_800_000_000_000L
            val calls = AtomicInteger(0)
            val checkedDisabled = CompletableDeferred<Unit>()
            val cache = SpeechCondenseCache(temporaryFolder.newFolder(), clock = { now })

            val disabledCondenser = SilentSpeechCondenser(
                cache = cache,
                isSilentCondenseEnabled = {
                    checkedDisabled.complete(Unit)
                    false
                },
                streamCondense = { _, _, _, _ ->
                    flow {
                        calls.incrementAndGet()
                        emit(StreamEvent.Content("不应触发"))
                        emit(StreamEvent.Done)
                    }
                },
                clock = { now },
                scope = scope,
            )
            val textReads = AtomicInteger()
            disabledCondenser.enqueueBackground("m1", {
                textReads.incrementAndGet()
                longReply
            }, now, defaultStored, defaultModel)
            withTimeout(3_000L) { checkedDisabled.await() }

            val enabledCondenser = SilentSpeechCondenser(
                cache = cache,
                isSilentCondenseEnabled = { true },
                streamCondense = { _, _, _, _ ->
                    flow {
                        calls.incrementAndGet()
                        emit(StreamEvent.Content("不应触发"))
                        emit(StreamEvent.Done)
                    }
                },
                clock = { now },
                scope = scope,
            )
            // 少于 300 字
            enabledCondenser.enqueueBackground("m2", "短消息不到三百字。", now, defaultStored, defaultModel)
            // 超过 24 小时
            enabledCondenser.enqueueBackground("m3", longReply, now - SPEECH_MAX_AGE_MS - 1_000L, defaultStored, defaultModel)

            scope.awaitIdle()
            assertEquals(0, textReads.get())
            assertEquals(0, calls.get())
        } finally {
            scope.cancel()
        }
    }

    // ── 超过 24 小时拒绝朗读 ────────────────────────────────

    @Test
    fun `streamForPlayback throws tts_expired for messages older than 24 hours`() = runBlocking {
        val scope = testScope()
        try {
            val now = 1_800_000_000_000L
            val calls = AtomicInteger(0)
            val cache = SpeechCondenseCache(temporaryFolder.newFolder(), clock = { now })
            val condenser = SilentSpeechCondenser(
                cache = cache,
                isSilentCondenseEnabled = { true },
                streamCondense = { _, _, _, _ ->
                    flow {
                        calls.incrementAndGet()
                        emit(StreamEvent.Done)
                    }
                },
                clock = { now },
                scope = scope,
            )

            try {
                condenser.streamForPlayback(
                    messageId = "old-msg",
                    raw = longReply,
                    createdAt = now - SPEECH_MAX_AGE_MS - 60_000L,
                    stored = defaultStored,
                    model = defaultModel,
                ).toList()
                fail("Expected AppTextException(tts_expired)")
            } catch (e: AppTextException) {
                assertEquals(R.string.tts_expired, e.text.resId)
            }
            assertEquals(0, calls.get())
        } finally {
            scope.cancel()
        }
    }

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

    // ── forceRefresh 与 invalidate ──────────────────────────

    @Test
    fun `forceRefresh invalidates cache and re-runs condensation while invalidate cancels in-flight job`() = runBlocking {
        val scope = testScope()
        try {
            val now = 1_800_000_000_000L
            val calls = AtomicInteger(0)
            val cache = SpeechCondenseCache(temporaryFolder.newFolder(), clock = { now })
            val condenser = SilentSpeechCondenser(
                cache = cache,
                isSilentCondenseEnabled = { true },
                streamCondense = { _, _, _, _ ->
                    flow {
                        val n = calls.incrementAndGet()
                        emit(StreamEvent.Content("第${n}版精简口语。"))
                        emit(StreamEvent.Done)
                    }
                },
                clock = { now },
                scope = scope,
            )

            assertEquals(
                listOf("第1版精简口语。"),
                condenser.streamForPlayback("msg-refresh", longReply, now, defaultStored, defaultModel).toList(),
            )
            assertEquals(1, calls.get())

            // 普通再播走缓存
            assertEquals(
                listOf("第1版精简口语。"),
                condenser.streamForPlayback("msg-refresh", longReply, now, defaultStored, defaultModel).toList(),
            )
            assertEquals(1, calls.get())

            // forceRefresh 强制刷新
            assertEquals(
                listOf("第2版精简口语。"),
                condenser.streamForPlayback(
                    "msg-refresh", longReply, now, defaultStored, defaultModel, forceRefresh = true,
                ).toList(),
            )
            assertEquals(2, calls.get())
            assertEquals(listOf("第2版精简口语。"), condenser.cachedSegments("msg-refresh", longReply))

            // invalidate 清空缓存
            condenser.invalidate("msg-refresh")
            assertNull(condenser.cachedSegments("msg-refresh", longReply))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `missing or disabled chat connection cannot send text or discard a cached transcript`() = runBlocking {
        val cache = SpeechCondenseCache(temporaryFolder.newFolder())
        val now = System.currentTimeMillis()
        val calls = AtomicInteger()
        val condenser = SilentSpeechCondenser(cache, { true }, { _, _, _, _ ->
            calls.incrementAndGet()
            flow { emit(StreamEvent.Error("Unexpected request")) }
        }, scope = this)
        for ((connection, error) in listOf(
            null to R.string.chat_reply_connection_missing,
            defaultStored.copy(apiKey = "") to R.string.error_no_api_key,
        )) {
            for (refresh in listOf(false, true)) {
                if (refresh) cache.put("msg", cache.contentHash(longReply), listOf("本地口语。"))
                try {
                    condenser.streamForPlayback("msg", longReply, now, connection, null, refresh).toList()
                    fail("Expected missing connection or key")
                } catch (failure: AppTextException) {
                    assertEquals(error, failure.text.resId)
                }
            }
            assertEquals(
                listOf("本地口语。"),
                condenser.streamForPlayback("msg", longReply, now, connection, null).toList(),
            )
            cache.clear()
        }
        assertEquals(0, calls.get())
    }

    @Test
    fun `reply deleted before background enqueue never starts a request`() = runBlocking {
        val calls = AtomicInteger()
        val scope = testScope()
        try {
            val cache = SpeechCondenseCache(temporaryFolder.newFolder(), ownerExists = { false })
            val condenser = SilentSpeechCondenser(cache, { true }, { _, _, _, _ ->
                calls.incrementAndGet()
                flow { emit(StreamEvent.Error("Unexpected request")) }
            }, scope = scope)
            condenser.enqueueBackground("deleted", longReply, System.currentTimeMillis(), defaultStored, defaultModel)
            scope.awaitIdle()
            assertEquals(0, calls.get())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `invalidate during settings lookup prevents stale dispatch and allows the same id again`() = runBlocking {
        val scope = testScope()
        try {
            val now = System.currentTimeMillis()
            val checking = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val calls = AtomicInteger()
            val caller = Thread.currentThread()
            val textThread = CompletableDeferred<Thread>()
            val condenser = SilentSpeechCondenser(
                cache = SpeechCondenseCache(temporaryFolder.newFolder()),
                isSilentCondenseEnabled = {
                    checking.complete(Unit)
                    release.await()
                    true
                },
                streamCondense = { _, _, _, _ ->
                    calls.incrementAndGet()
                    flow {
                        emit(StreamEvent.Content("新版口语。"))
                        emit(StreamEvent.Done)
                    }
                },
                scope = scope,
            )
            condenser.enqueueBackground("edit", longReply, now, defaultStored, defaultModel)
            withTimeout(3_000L) { checking.await() }
            condenser.invalidate("edit")
            release.complete(Unit)
            scope.awaitIdle()
            assertEquals(0, calls.get())
            assertNull(condenser.cachedSegments("edit", longReply))

            val revised = "更新。" + longReply
            condenser.enqueueBackground("edit", {
                textThread.complete(Thread.currentThread())
                revised
            }, now, defaultStored, defaultModel)
            scope.awaitIdle()
            assertEquals(1, calls.get())
            assertFalse(caller === withTimeout(3_000L) { textThread.await() })
            assertEquals(listOf("新版口语。"), condenser.cachedSegments("edit", revised))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `invalidate cancels an active in-flight condensation job and prevents stale cache writes`() = runBlocking {
        val scope = testScope()
        try {
            val now = 1_800_000_000_000L
            val started = CompletableDeferred<Unit>()
            val cancelled = CompletableDeferred<Unit>()
            val cache = SpeechCondenseCache(temporaryFolder.newFolder(), clock = { now })
            val condenser = SilentSpeechCondenser(
                cache = cache,
                isSilentCondenseEnabled = { true },
                streamCondense = { _, _, _, _ ->
                    flow {
                        started.complete(Unit)
                        try {
                            awaitCancellation()
                        } finally {
                            cancelled.complete(Unit)
                        }
                    }
                },
                clock = { now },
                scope = scope,
            )

            condenser.enqueueBackground("msg-cancel", longReply, now, defaultStored, defaultModel)
            withTimeout(3_000L) { started.await() }
            condenser.invalidate("msg-cancel")
            withTimeout(3_000L) { cancelled.await() }
            assertNull(condenser.cachedSegments("msg-cancel", longReply))
        } finally {
            scope.cancel()
        }
    }

    // ── 单段超 300 字安全切分与元前缀/格式清洗 ──────────────

    @Test
    fun `oversized paragraph is sanitized and safely split into chunks of at most 300 chars`() {
        val longSentence = "总结如下：**这是核心结论**（轻轻笑了笑），" +
            "这里是一段连续不换行的长口语陈述，用来验证模型偶发输出超过三百字时仍能被安全切分成不超过三百字的分段。".repeat(12)
        val chunks = sanitizeCondensedParagraph(longSentence, maxChars = SPEECH_CONDENSE_MAX_CHARS)
        assertTrue("Expected multiple chunks, got ${chunks.size}", chunks.size >= 2)
        for (chunk in chunks) {
            assertTrue("Chunk length ${chunk.length} exceeded 300", chunk.length <= SPEECH_CONDENSE_MAX_CHARS)
            assertFalse("Should not contain meta prefix", chunk.startsWith("总结如下"))
            assertFalse("Should not contain markdown bold", "**" in chunk)
            assertFalse("Should not contain stage direction", "轻轻笑了笑" in chunk)
            assertFalse("Should not contain parens", "（" in chunk || "）" in chunk || "(" in chunk || ")" in chunk)
        }
    }

    // ── SpeechCondenseCache 落盘、删除隔离与 ownerExists ────

    @Test
    fun `SpeechCondenseCache round-trips segments isolates removeMessages and enforces ownerExists`() = runBlocking {
        var now = 1_800_000_000_000L
        val owners = mutableSetOf("m1", "m2")
        val cache = SpeechCondenseCache(
            directory = temporaryFolder.newFolder(),
            ttlMillis = 60_000L,
            clock = { now },
            ownerExists = owners::contains,
        )
        val hash = cache.contentHash("同一段原文")
        val segs1 = listOf("第一段「含引号」与逗号，很自然。", "第二段结尾。")
        val segs2 = listOf("另一条消息的口语版。")

        cache.put("m1", hash, segs1)
        cache.put("m2", hash, segs2)
        assertEquals(segs1, cache.get("m1", hash))
        assertEquals(segs2, cache.get("m2", hash))

        // 删除 m1 不影响同内容哈希的 m2，且拒绝晚到回写
        owners.remove("m1")
        cache.removeMessages(setOf("m1"))
        cache.put("m1", hash, listOf("晚到写入"))
        assertNull(cache.get("m1", hash))
        assertEquals(segs2, cache.get("m2", hash))

        // 超过 TTL 后自动失效
        now += 61_000L
        assertNull(cache.get("m2", hash))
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
