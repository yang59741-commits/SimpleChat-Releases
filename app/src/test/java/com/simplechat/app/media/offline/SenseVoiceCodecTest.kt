package com.simplechat.app.media.offline

import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SenseVoiceCodecTest {
    @Test fun consecutiveCjkSpacesAreRemovedWithoutJoiningEnglishWords() {
        val result = SenseVoiceDecoder.parseTaggedTranscript("今 天 心 情 很 好 Hello world")
        assertEquals("今天心情很好 Hello world", result.text)
    }


    @Test
    fun `computes kaldi 80-dim fbank and lfr(7,6) with expected dimensions and finite values`() {
        // 0.5 秒 440Hz 正弦测试音频（8000 采样）
        val samples = ShortArray(8000) { i ->
            (sin(2.0 * PI * 440.0 * i / 16000.0) * 12000.0).toInt().toShort()
        }
        val fbank = SenseVoiceFrontend.computeFbank(samples)
        val expectedFrames = 1 + (8000 - SenseVoiceFrontend.FRAME_LENGTH) / SenseVoiceFrontend.FRAME_SHIFT
        assertEquals(expectedFrames * 80, fbank.size)
        assertTrue(fbank.all { it.isFinite() })

        val lfr = SenseVoiceFrontend.applyLfr(fbank, inputDim = 80, windowSize = 7, windowShift = 6)
        val expectedLfrFrames = 1 + (expectedFrames - 1) / 6
        assertEquals(expectedLfrFrames * 560, lfr.size)
        assertTrue(lfr.all { it.isFinite() })

        // 验证 CMVN (x + neg_mean) * inv_stddev
        val copy = floatArrayOf(2f, 4f)
        SenseVoiceFrontend.applyCmvnInPlace(copy, floatArrayOf(-1f, -2f), floatArrayOf(0.5f, 2f))
        assertEquals(0.5f, copy[0], 1e-5f)
        assertEquals(4.0f, copy[1], 1e-5f)
    }

    @Test
    fun `decodes ctc greedy path and parses multilingual emotion and sentencepiece text`() {
        val tokensTxt = """
            <blk> 0
            <|zh|> 1
            <|HAPPY|> 2
            <|Speech|> 3
            <|withitn|> 4
            ▁今天 5
            ▁好开心 6
            ！ 7
        """.trimIndent()
        val vocab = SenseVoiceDecoder.parseTokensTxt(tokensTxt)
        assertEquals(8, vocab.size)

        // 构造 9 帧 CTC logits（含重复帧与 blank 0）
        val seq = intArrayOf(1, 1, 0, 2, 3, 4, 5, 5, 6, 0, 7)
        val logits = FloatArray(seq.size * vocab.size) { -10f }
        seq.forEachIndexed { t, id -> logits[t * vocab.size + id] = 10f }

        val ids = SenseVoiceDecoder.greedyCtcDecode(logits, seq.size, vocab.size, blankId = 0)
        val result = SenseVoiceDecoder.decodeTokens(ids, vocab)
        assertEquals("zh", result.language)
        assertEquals(SenseVoiceEmotion.HAPPY, result.emotion)
        assertTrue(result.emotion.isExpressive)
        assertEquals("Speech", result.event)
        assertEquals("今天好开心！", result.text)

        val neutral = SenseVoiceDecoder.parseTaggedTranscript("<|en|><|NEUTRAL|><|Speech|><|withitn|>▁Hello▁world!")
        assertEquals("en", neutral.language)
        assertEquals(SenseVoiceEmotion.NEUTRAL, neutral.emotion)
        assertFalse(neutral.emotion.isExpressive)
        assertEquals("Hello world!", neutral.text)
    }
}
