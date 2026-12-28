package com.simplechat.app.media

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.net.StreamEvent
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SpeechCondenserTest : SpeechCondenserFixture() {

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
}
