package com.simplechat.app.media

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.ui.chat.SpeechBlock
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudSpeechOutputStreamTest {

    private val readyConfig = MediaConfig(
        speechApiKey = "sk-test",
        speakerId = "voice-1",
        ttsModel = TtsModelStandard,
        ttsSilentCondense = true,
    )

    @Test
    fun `single text up to 300 chars is not split and invokes TTS once`() = runBlocking {
        // 280 字：小于 300 字不触发静默精简，且不按旧的 120 字首段拆分，仅发起 1 次 TTS 请求
        val sentence = "这是一句二十字左右的测试文本内容用来验证朗读分段。"
        val under300 = sentence.repeat(10) // 250 chars
        assertTrue(under300.length in 201..299)

        val condenseCalls = AtomicInteger(0)
        val ttsInputs = CopyOnWriteArrayList<String>()
        val played = CopyOnWriteArrayList<String>()

        executeSpeechPlayback(
            raw = under300,
            createdAt = 10_000L,
            now = 20_000L,
            initialConfig = readyConfig,
            forceRefresh = false,
            streamCondensed = {
                condenseCalls.incrementAndGet()
                flow { emit("不应走精简") }
            },
            loadSegment = { part, _ ->
                ttsInputs += part
                PreparedSpeechSegment(part.encodeToByteArray(), fromCache = false, usedConfig = readyConfig)
            },
            playAudio = { bytes ->
                played += bytes.decodeToString()
                true
            },
        )

        assertEquals(0, condenseCalls.get())
        assertEquals(listOf(under300), ttsInputs.toList())
        assertEquals(listOf(under300), played.toList())

        // 恰好 300 字（关闭静默精简直读）同样保持单段，仅 1 次 TTS 请求
        val exact300 = sentence.repeat(12)
        assertEquals(300, exact300.length)
        val directInputs = CopyOnWriteArrayList<String>()
        executeSpeechPlayback(
            raw = exact300,
            createdAt = 10_000L,
            now = 20_000L,
            initialConfig = readyConfig.copy(ttsSilentCondense = false),
            forceRefresh = false,
            streamCondensed = {
                condenseCalls.incrementAndGet()
                flow { emit("不应走精简") }
            },
            loadSegment = { part, _ ->
                directInputs += part
                PreparedSpeechSegment(part.encodeToByteArray(), fromCache = false, usedConfig = readyConfig)
            },
            playAudio = { true },
        )
        assertEquals(0, condenseCalls.get())
        assertEquals(listOf(exact300), directInputs.toList())
    }

    @Test
    fun `streaming condensation starts TTS and playback on segment 1 before segment 2 arrives`() = runBlocking {
        val longRaw = "这是一段超过三百字的详细说明，用来触发后台静默口语精简并验证首段流式开播能力。".repeat(12)
        val releaseSeg2 = CompletableDeferred<Unit>()
        val seg1TtsDone = CompletableDeferred<Unit>()
        val seg1PlayStarted = CompletableDeferred<Unit>()
        val allowSeg1Finish = CompletableDeferred<Unit>()
        val positions = CopyOnWriteArrayList<Pair<Int, Int>>()
        val spoken = CopyOnWriteArrayList<String>()

        val runner = launch {
            executeSpeechPlayback(
                raw = longRaw,
                createdAt = 100_000L,
                now = 105_000L,
                initialConfig = readyConfig,
                forceRefresh = false,
                streamCondensed = {
                    flow {
                        emit("第一段精简后的自然口语。")
                        releaseSeg2.await()
                        emit("第二段紧随其后完成精简。")
                    }
                },
                loadSegment = { part, _ ->
                    if (part.startsWith("第一段")) seg1TtsDone.complete(Unit)
                    PreparedSpeechSegment(part.encodeToByteArray(), fromCache = false, usedConfig = readyConfig)
                },
                beforeSegment = { block, part -> positions += block to part },
                playAudio = { bytes ->
                    val text = bytes.decodeToString()
                    spoken += text
                    if (text.startsWith("第一段")) {
                        seg1PlayStarted.complete(Unit)
                        allowSeg1Finish.await()
                    }
                    true
                },
            )
        }

        // 在第二段尚未被精简流吐出前，第一段必须已经完成 TTS 合成并开始播放
        seg1TtsDone.await()
        seg1PlayStarted.await()
        assertFalse(releaseSeg2.isCompleted)
        assertEquals(listOf("第一段精简后的自然口语。"), spoken.toList())

        releaseSeg2.complete(Unit)
        allowSeg1Finish.complete(Unit)
        runner.join()

        assertEquals(listOf("第一段精简后的自然口语。", "第二段紧随其后完成精简。"), spoken.toList())
        assertEquals(listOf(0 to 0, 0 to 1), positions.toList())
    }

    @Test
    fun `prefetch and pre-prepare run for segment 2 while segment 1 is still playing`() = runBlocking {
        val events = CopyOnWriteArrayList<String>()
        val seg2Prepared = CompletableDeferred<Unit>()
        val allowSeg1Finish = CompletableDeferred<Unit>()

        val runner = launch {
            playStreamingSpeechSegments(
                segments = flow {
                    emit("第一段口语")
                    emit("第二段口语")
                },
                forceRefresh = false,
                invalidateAudioCache = {},
                loadSegment = { part, _ ->
                    events += "tts:$part"
                    PreparedSpeechSegment(part.encodeToByteArray(), fromCache = false, usedConfig = readyConfig)
                },
                invalidateCorruptSegment = { _, _ -> },
                onLoadingChanged = {},
                onBeforeFirstPlay = {},
                playAudio = { bytes ->
                    val text = bytes.decodeToString()
                    events += "play-start:$text"
                    if (text == "第一段口语") {
                        allowSeg1Finish.await()
                    }
                    events += "play-end:$text"
                    true
                },
                prepareNextAudio = { bytes ->
                    val text = bytes.decodeToString()
                    events += "prepare-next:$text"
                    if (text == "第二段口语") seg2Prepared.complete(Unit)
                    true
                },
            )
        }

        // 断言：第一段仍在播放期间，第二段已完成 TTS 预取并触发 prepareNextAudio
        seg2Prepared.await()
        allowSeg1Finish.complete(Unit)
        runner.join()

        assertEquals(
            listOf(
                "tts:第一段口语",
                "play-start:第一段口语",
                "tts:第二段口语",
                "prepare-next:第二段口语",
                "play-end:第一段口语",
                "play-start:第二段口语",
                "play-end:第二段口语",
            ),
            events.toList(),
        )

        // 直读块级流水线（playSpeechBlocks）同样在第一段播放期间预备下一段播放器
        val blockEvents = CopyOnWriteArrayList<String>()
        val blockSeg2Prepared = CompletableDeferred<Unit>()
        val allowBlock1Finish = CompletableDeferred<Unit>()

        val blockRunner = launch {
            playSpeechBlocks(
                blocks = listOf(SpeechBlock.Prose("甲段"), SpeechBlock.Prose("乙段")),
                forceRefresh = false,
                tableSummarizer = LocalFallbackTableSummarizer,
                invalidateAudioCache = {},
                loadSegment = { part, _ ->
                    blockEvents += "tts:$part"
                    PreparedSpeechSegment(part.encodeToByteArray(), fromCache = false, usedConfig = readyConfig)
                },
                invalidateCorruptSegment = { _, _ -> },
                onLoadingChanged = {},
                onBeforeFirstPlay = {},
                playAudio = { bytes ->
                    val text = bytes.decodeToString()
                    blockEvents += "play-start:$text"
                    if (text == "甲段") allowBlock1Finish.await()
                    blockEvents += "play-end:$text"
                    true
                },
                prepareNextAudio = { bytes ->
                    val text = bytes.decodeToString()
                    blockEvents += "prepare-next:$text"
                    if (text == "乙段") blockSeg2Prepared.complete(Unit)
                    true
                },
            )
        }

        blockSeg2Prepared.await()
        allowBlock1Finish.complete(Unit)
        blockRunner.join()

        assertEquals(
            listOf(
                "tts:甲段",
                "play-start:甲段",
                "tts:乙段",
                "prepare-next:乙段",
                "play-end:甲段",
                "play-start:乙段",
                "play-end:乙段",
            ),
            blockEvents.toList(),
        )
    }

    @Test
    fun `condensation timeout and failure abort immediately and never fall back to raw text`() = runBlocking {
        val longRaw = "这是一段必须走静默口语精简的长回复正文内容，精简失败或超时后绝对不能降级朗读原文。".repeat(10)

        // 1. 首段前精简超时：0 次 TTS，0 次播放，精确抛出 tts_condense_timeout
        val timeoutTtsCalls = AtomicInteger(0)
        val timeoutPlayCalls = AtomicInteger(0)
        val timeoutFailure = runCatching {
            executeSpeechPlayback(
                raw = longRaw,
                createdAt = 100_000L,
                now = 105_000L,
                initialConfig = readyConfig,
                forceRefresh = false,
                streamCondensed = {
                    flow { throw AppTextException(R.string.tts_condense_timeout) }
                },
                loadSegment = { part, _ ->
                    timeoutTtsCalls.incrementAndGet()
                    PreparedSpeechSegment(part.encodeToByteArray(), fromCache = false, usedConfig = readyConfig)
                },
                playAudio = {
                    timeoutPlayCalls.incrementAndGet()
                    true
                },
            )
        }.exceptionOrNull()

        assertTrue(timeoutFailure is AppTextException)
        assertEquals(R.string.tts_condense_timeout, (timeoutFailure as AppTextException).text.resId)
        assertEquals(0, timeoutTtsCalls.get())
        assertEquals(0, timeoutPlayCalls.get())

        // 2. 首段开播后中途中止/精简失败：立即中断播放并传播 tts_condense_failed，绝不回退到原文
        val seg1Playing = CompletableDeferred<Unit>()
        val midTtsInputs = CopyOnWriteArrayList<String>()
        val midFailure = runCatching {
            executeSpeechPlayback(
                raw = longRaw,
                createdAt = 100_000L,
                now = 105_000L,
                initialConfig = readyConfig,
                forceRefresh = false,
                streamCondensed = {
                    flow {
                        emit("第一段先播出来")
                        seg1Playing.await()
                        throw AppTextException(R.string.tts_condense_failed)
                    }
                },
                loadSegment = { part, _ ->
                    midTtsInputs += part
                    PreparedSpeechSegment(part.encodeToByteArray(), fromCache = false, usedConfig = readyConfig)
                },
                playAudio = {
                    seg1Playing.complete(Unit)
                    awaitCancellation()
                },
            )
        }.exceptionOrNull()

        assertTrue(midFailure is AppTextException)
        assertEquals(R.string.tts_condense_failed, (midFailure as AppTextException).text.resId)
        assertEquals(listOf("第一段先播出来"), midTtsInputs.toList())
        assertTrue(midTtsInputs.none { it.contains("必须走静默口语精简的长回复") })
    }

    @Test
    fun `expired message over 24 hours is refused with tts_expired without condensing or synthesizing`() = runBlocking {
        val now = 10_000_000_000L
        val expiredAt = now - 24L * 60 * 60 * 1000L - 1_000L
        val condenseCalls = AtomicInteger(0)
        val ttsCalls = AtomicInteger(0)
        val playCalls = AtomicInteger(0)

        for (createdAt in listOf(expiredAt, 0L)) {
            val failure = runCatching {
                executeSpeechPlayback(
                    raw = "这是一条超过二十四小时的历史消息。".repeat(25),
                    createdAt = createdAt,
                    now = now,
                    initialConfig = readyConfig,
                    forceRefresh = false,
                    streamCondensed = {
                        condenseCalls.incrementAndGet()
                        flow { emit("不应精简") }
                    },
                    loadSegment = { part, _ ->
                        ttsCalls.incrementAndGet()
                        PreparedSpeechSegment(part.encodeToByteArray(), fromCache = false, usedConfig = readyConfig)
                    },
                    playAudio = {
                        playCalls.incrementAndGet()
                        true
                    },
                )
            }.exceptionOrNull()

            assertTrue(failure is AppTextException)
            assertEquals(R.string.tts_expired, (failure as AppTextException).text.resId)
        }
        assertEquals(0, condenseCalls.get())
        assertEquals(0, ttsCalls.get())
        assertEquals(0, playCalls.get())
    }

    @Test
    fun `forceRefresh invalidates each condensed segment and corrupt cache repairs cleanly`() = runBlocking {
        val invalidated = CopyOnWriteArrayList<String>()
        val skipCacheFlags = CopyOnWriteArrayList<Boolean>()
        val corruptInvalidated = CopyOnWriteArrayList<String>()
        var failFirstAttempt = true
        val spoken = CopyOnWriteArrayList<String>()

        playStreamingSpeechSegments(
            segments = flow {
                emit("首段精简")
                emit("次段精简")
            },
            forceRefresh = true,
            invalidateAudioCache = { invalidated += it },
            loadSegment = { part, skipCache ->
                skipCacheFlags += skipCache
                val fromCache = part == "首段精简" && failFirstAttempt
                PreparedSpeechSegment(part.encodeToByteArray(), fromCache = fromCache, usedConfig = readyConfig)
            },
            invalidateCorruptSegment = { _, part -> corruptInvalidated += part },
            onLoadingChanged = {},
            onBeforeFirstPlay = {},
            playAudio = { bytes ->
                val text = bytes.decodeToString()
                if (text == "首段精简" && failFirstAttempt) {
                    failFirstAttempt = false
                    false
                } else {
                    spoken += text
                    true
                }
            },
        )

        assertEquals(listOf("首段精简", "次段精简"), invalidated.toList())
        assertTrue(skipCacheFlags.all { it })
        assertEquals(listOf("首段精简"), corruptInvalidated.toList())
        assertEquals(listOf("首段精简", "次段精简"), spoken.toList())
    }
}
