package com.simplechat.app.media.offline

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * SenseVoiceSmall ONNX（k2-fsa / sherpa-onnx 导出格式）纯 Kotlin 声学前端与 CTC 解码器。
 *
 * 与 `sherpa-onnx` C++ 实现逐项对齐（`offline-recognizer-sense-voice-impl.h` + `lfr.cc`）：
 * - 输入音频：16 kHz 单声道，幅值保留原始 int16 范围 `[-32768, 32767]`（`normalize_samples = 0`）；
 * - 特征提取：25ms 窗长（400 点）、10ms 帧移（160 点）、512 点 FFT、Hamming 窗、
 *   去直流偏置、0.97 预加重、80 维 HTK Mel 滤波器组（20 Hz ~ 8000 Hz）、自然对数能量；
 * - LFR 拼帧：`lfr_m = 7`、`lfr_n = 6`（左补 3 帧首帧，输出 560 维特征）；
 * - CMVN：按 ONNX metadata 中的 `neg_mean` / `inv_stddev` 逐维 `(x + neg_mean) * inv_stddev`；
 * - CTC 贪心解码：每帧 argmax、合并连续重复、剔除 blank(0)，从前 4 个标签解析语种/情绪/事件，
 *   其余词片按 SentencePiece `▁` 拼接出带标点正文。
 */
enum class SenseVoiceEmotion(val tag: String) {
    HAPPY("<|HAPPY|>"),
    SAD("<|SAD|>"),
    ANGRY("<|ANGRY|>"),
    NEUTRAL("<|NEUTRAL|>"),
    FEARFUL("<|FEARFUL|>"),
    DISGUSTED("<|DISGUSTED|>"),
    SURPRISED("<|SURPRISED|>"),
    UNKNOWN(""),
    ;

    val isExpressive: Boolean
        get() = this != NEUTRAL && this != UNKNOWN

    companion object {
        fun fromTag(raw: String?): SenseVoiceEmotion {
            val clean = raw?.trim().orEmpty()
            return entries.firstOrNull { it.tag.isNotEmpty() && it.tag.equals(clean, ignoreCase = true) }
                ?: UNKNOWN
        }
    }
}

data class SenseVoiceTranscript(
    val text: String,
    val language: String = "",
    val emotion: SenseVoiceEmotion = SenseVoiceEmotion.UNKNOWN,
    val event: String = "",
)

internal object SenseVoiceFrontend {

    const val SAMPLE_RATE = 16_000
    const val FRAME_LENGTH = 400 // 25 ms @ 16 kHz
    const val FRAME_SHIFT = 160 // 10 ms @ 16 kHz
    const val FFT_SIZE = 512
    const val NUM_MEL_BINS = 80
    private const val PREEMPH_COEFF = 0.97f
    private const val LOW_FREQ = 20.0f
    private const val HIGH_FREQ = 8_000.0f
    private const val EPSILON = 1.1920929e-7f

    private val hammingWindow: FloatArray by lazy {
        FloatArray(FRAME_LENGTH) { n ->
            val a = 2.0 * PI / (FRAME_LENGTH - 1)
            (0.54 - 0.46 * cos(a * n)).toFloat()
        }
    }

    private val melFilters: Array<FloatArray> by lazy { buildMelFilterbank() }

    /** 将 16kHz int16 PCM 采样直接转为 80 维 Kaldi Fbank 帧序列（扁平 `[numFrames * 80]`）。 */
    fun computeFbank(pcm16: ShortArray): FloatArray {
        if (pcm16.size < FRAME_LENGTH) return FloatArray(0)
        val numFrames = 1 + (pcm16.size - FRAME_LENGTH) / FRAME_SHIFT
        val out = FloatArray(numFrames * NUM_MEL_BINS)
        val re = FloatArray(FFT_SIZE)
        val im = FloatArray(FFT_SIZE)
        val power = FloatArray(FFT_SIZE / 2 + 1)
        val window = hammingWindow
        val filters = melFilters

        for (frame in 0 until numFrames) {
            val offset = frame * FRAME_SHIFT
            var sum = 0.0
            for (i in 0 until FRAME_LENGTH) {
                sum += pcm16[offset + i].toDouble()
            }
            val mean = (sum / FRAME_LENGTH).toFloat()

            // 去直流 + 预加重（Kaldi 规范：x[0] *= (1 - preemph)，x[i] -= preemph * x[i-1]）+ Hamming 窗
            var prev = pcm16[offset].toFloat() - mean
            re[0] = prev * (1.0f - PREEMPH_COEFF) * window[0]
            im[0] = 0f
            for (i in 1 until FRAME_LENGTH) {
                val cur = pcm16[offset + i].toFloat() - mean
                re[i] = (cur - PREEMPH_COEFF * prev) * window[i]
                im[i] = 0f
                prev = cur
            }
            for (i in FRAME_LENGTH until FFT_SIZE) {
                re[i] = 0f
                im[i] = 0f
            }

            fftRadix2(re, im)

            val halfBins = FFT_SIZE / 2
            for (k in 0..halfBins) {
                power[k] = re[k] * re[k] + im[k] * im[k]
            }

            val base = frame * NUM_MEL_BINS
            for (m in 0 until NUM_MEL_BINS) {
                val weights = filters[m]
                var energy = 0f
                for (k in 0..halfBins) {
                    val w = weights[k]
                    if (w != 0f) energy += w * power[k]
                }
                out[base + m] = ln(max(energy, EPSILON))
            }
        }
        return out
    }

    /** 严格对齐 `sherpa-onnx/csrc/lfr.cc` 的低帧率拼帧。 */
    fun applyLfr(
        fbank: FloatArray,
        inputDim: Int = NUM_MEL_BINS,
        windowSize: Int = 7,
        windowShift: Int = 6,
    ): FloatArray {
        if (fbank.isEmpty() || inputDim <= 0 || windowSize <= 0 || windowShift <= 0) return FloatArray(0)
        val inputFrames = fbank.size / inputDim
        if (inputFrames <= 0) return FloatArray(0)

        val outputFrames = 1 + (inputFrames - 1) / windowShift
        val outputDim = inputDim * windowSize
        val output = FloatArray(outputFrames * outputDim)
        val leftContext = (windowSize - 1) / 2

        var dst = 0
        for (i in 0 until outputFrames) {
            val center = i * windowShift
            val leftPad = if (center < leftContext) leftContext - center else 0
            val firstInput = if (center < leftContext) 0 else center - leftContext
            val maxOffset = inputFrames - 1 - firstInput

            for (j in 0 until windowSize) {
                val srcFrame = if (j < leftPad) {
                    0
                } else {
                    val offset = j - leftPad
                    if (offset > maxOffset) inputFrames - 1 else firstInput + offset
                }
                System.arraycopy(fbank, srcFrame * inputDim, output, dst, inputDim)
                dst += inputDim
            }
        }
        return output
    }

    /** 原地应用 ONNX metadata 提供的 CMVN 参数 `(x + neg_mean) * inv_stddev`。 */
    fun applyCmvnInPlace(features: FloatArray, negMean: FloatArray, invStddev: FloatArray) {
        val dim = min(negMean.size, invStddev.size)
        if (dim <= 0 || features.isEmpty()) return
        val numFrames = features.size / dim
        for (t in 0 until numFrames) {
            val base = t * dim
            for (c in 0 until dim) {
                features[base + c] = (features[base + c] + negMean[c]) * invStddev[c]
            }
        }
    }

    private fun hzToMel(hz: Float): Float = (1127.0 * ln(1.0 + hz / 700.0)).toFloat()

    private fun buildMelFilterbank(): Array<FloatArray> {
        val numBins = FFT_SIZE / 2 + 1
        val fftBinWidth = SAMPLE_RATE.toFloat() / FFT_SIZE
        val melLow = hzToMel(LOW_FREQ)
        val melHigh = hzToMel(HIGH_FREQ)
        val melDelta = (melHigh - melLow) / (NUM_MEL_BINS + 1)

        return Array(NUM_MEL_BINS) { bin ->
            val leftMel = melLow + bin * melDelta
            val centerMel = melLow + (bin + 1) * melDelta
            val rightMel = melLow + (bin + 2) * melDelta
            FloatArray(numBins) { k ->
                val mel = hzToMel(fftBinWidth * k)
                when {
                    mel <= leftMel || mel >= rightMel -> 0f
                    mel <= centerMel -> (mel - leftMel) / (centerMel - leftMel)
                    else -> (rightMel - mel) / (rightMel - centerMel)
                }
            }
        }
    }

    /** 原地迭代基-2 Cooley-Tukey FFT（长度须为 2 的幂，默认 512）。 */
    internal fun fftRadix2(re: FloatArray, im: FloatArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val half = len shr 1
            val angle = -2.0 * PI / len
            val wLenRe = cos(angle).toFloat()
            val wLenIm = sin(angle).toFloat()
            var start = 0
            while (start < n) {
                var wRe = 1f
                var wIm = 0f
                for (k in 0 until half) {
                    val uRe = re[start + k]
                    val uIm = im[start + k]
                    val vRe = re[start + k + half] * wRe - im[start + k + half] * wIm
                    val vIm = re[start + k + half] * wIm + im[start + k + half] * wRe
                    re[start + k] = uRe + vRe
                    im[start + k] = uIm + vIm
                    re[start + k + half] = uRe - vRe
                    im[start + k + half] = uIm - vIm
                    val nextWRe = wRe * wLenRe - wIm * wLenIm
                    wIm = wRe * wLenIm + wIm * wLenRe
                    wRe = nextWRe
                }
                start += len
            }
            len = len shl 1
        }
    }
}

/** SenseVoice CTC 贪心解码与多语种/情绪/事件标签解析（纯函数，有单测）。 */
internal object SenseVoiceDecoder {

    /** 从 `tokens.txt`（每行 `<piece> <id>`）构造词表数组。 */
    fun parseTokensTxt(raw: String): Array<String> {
        val pairs = mutableListOf<Pair<Int, String>>()
        var maxId = -1
        raw.lineSequence().forEach { line ->
            val trimmed = line.trimEnd('\r', '\n')
            if (trimmed.isBlank()) return@forEach
            val splitAt = trimmed.lastIndexOf(' ')
            if (splitAt <= 0) return@forEach
            val token = trimmed.substring(0, splitAt)
            val id = trimmed.substring(splitAt + 1).trim().toIntOrNull() ?: return@forEach
            if (id >= 0) {
                pairs += id to token
                if (id > maxId) maxId = id
            }
        }
        if (maxId < 0) return emptyArray()
        val vocab = Array(maxId + 1) { "" }
        for ((id, token) in pairs) {
            vocab[id] = token
        }
        return vocab
    }

    /** 对 `[frames, vocabSize]` 扁平 logits 做 CTC 贪心解码（合并连续重复并丢弃 blankId=0）。 */
    fun greedyCtcDecode(
        logits: FloatArray,
        numFrames: Int,
        vocabSize: Int,
        blankId: Int = 0,
    ): IntArray {
        if (numFrames <= 0 || vocabSize <= 0 || logits.size < numFrames * vocabSize) return IntArray(0)
        val out = ArrayList<Int>(numFrames)
        var prev = -1
        for (t in 0 until numFrames) {
            val base = t * vocabSize
            var bestId = 0
            var bestVal = logits[base]
            for (v in 1 until vocabSize) {
                val score = logits[base + v]
                if (score > bestVal) {
                    bestVal = score
                    bestId = v
                }
            }
            if (bestId != blankId && bestId != prev) {
                out += bestId
            }
            prev = bestId
        }
        return out.toIntArray()
    }

    /** 将解码后的 token ID 序列解析为语种、情绪、声学事件与干净文本。 */
    fun decodeTokens(tokenIds: IntArray, vocab: Array<String>): SenseVoiceTranscript {
        if (tokenIds.isEmpty() || vocab.isEmpty()) return SenseVoiceTranscript("")
        val sb = StringBuilder()
        for (id in tokenIds) {
            val piece = vocab.getOrNull(id)
            if (!piece.isNullOrEmpty()) sb.append(piece)
        }
        return parseTaggedTranscript(sb.toString())
    }

    /** 解析带 `<|lang|><|EMO|><|EVENT|><|itn|>` 标签的原始输出并还原 SentencePiece 空格。 */
    fun parseTaggedTranscript(raw: String): SenseVoiceTranscript {
        var language = ""
        var emotion = SenseVoiceEmotion.UNKNOWN
        var event = ""

        val cleaned = SPECIAL_TAG_REGEX.replace(raw) { match ->
            val tag = match.value
            val inner = match.groupValues[1].trim()
            val emo = SenseVoiceEmotion.fromTag(tag)
            when {
                emo != SenseVoiceEmotion.UNKNOWN -> emotion = emo
                inner.lowercase() in LANG_CODES -> language = inner.lowercase()
                inner.lowercase() in EVENT_CODES -> event = inner
                // withitn / woitn 等控制标签直接吞掉
            }
            ""
        }

        val text = cleaned
            .replace('\u2581', ' ')
            .replace(MULTI_SPACE_REGEX, " ")
            .replace(CJK_SPACE_REGEX, "")
            .trim()

        return SenseVoiceTranscript(
            text = text,
            language = language,
            emotion = emotion,
            event = event,
        )
    }

    /** 解析逗号分隔的浮点列表（ONNX metadata 中的 `neg_mean` / `inv_stddev`）。 */
    fun parseFloatCsv(raw: String?): FloatArray {
        if (raw.isNullOrBlank()) return FloatArray(0)
        return raw.split(',')
            .mapNotNull { it.trim().toFloatOrNull() }
            .toFloatArray()
    }

    private val SPECIAL_TAG_REGEX = Regex("""<\|([^|<>]+)\|>""")
    private val MULTI_SPACE_REGEX = Regex("""\s+""")
    private val CJK_SPACE_REGEX = Regex("""(?<=[\u4E00-\u9FFF\u3040-\u30FF\uAC00-\uD7AF])\s+(?=[\u4E00-\u9FFF\u3040-\u30FF\uAC00-\uD7AF])""")
    private val LANG_CODES = setOf("zh", "en", "yue", "ja", "ko", "nospeech", "auto")
    private val EVENT_CODES = setOf("speech", "bgm", "laughter", "applause", "cry", "cough", "sneeze", "event_unk")
}
