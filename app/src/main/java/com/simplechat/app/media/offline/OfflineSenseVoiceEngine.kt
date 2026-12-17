package com.simplechat.app.media.offline

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.ByteArrayOutputStream
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 端侧 100% 离线 SenseVoice INT8 语音识别引擎（AudioRecord + ONNX Runtime）。
 *
 * - 零网络访问：录音与推理全部在本机完成；
 * - 懒加载会话：首次识别才加载 `model.int8.onnx`，退到后台时可通过 [release] 及时归还内存；
 * - 自动读取 ONNX metadata 中的 CMVN / LFR / language / ITN 参数，直接支持中/英/粤/日/韩与标点及情绪识别。
 */
class OfflineSenseVoiceEngine(
    private val modelManager: OfflineAsrModelManager,
) {
    private data class LoadedModel(
        val session: OrtSession,
        val vocab: Array<String>,
        val negMean: FloatArray,
        val invStddev: FloatArray,
        val lfrWindowSize: Int,
        val lfrWindowShift: Int,
        val langAutoId: Int,
        val withItnId: Int,
    )

    private var users = 0
    private var releaseRequested = false
    private val sessionLock = Any()
    private var loaded: LoadedModel? = null

    data class CaptureProgress(val seconds: Int = 0, val peak: Float = 0f, val finished: Boolean = false)
    val loadingModel = kotlinx.coroutines.flow.MutableStateFlow(false)

    class Recording internal constructor(
        private val recorder: AudioRecord,
        private val bufferSize: Int,
        private val releaseFocus: () -> Unit,
    ) {
        private val stopping = AtomicBoolean(false)
        private val discarded = AtomicBoolean(false)
        internal val segments = kotlinx.coroutines.channels.Channel<ByteArray>(capacity = 2)
        val progress = kotlinx.coroutines.flow.MutableStateFlow(CaptureProgress())
        val cancelled: Boolean get() = discarded.get()

        fun cancel() {
            discarded.set(true)
            stop()
        }

        @Synchronized fun stop() {
            if (stopping.compareAndSet(false, true)) runCatching { recorder.stop() }
        }

        internal fun capture() {
            var total = 0L
            var lastUpdate = 0L
            try {
                while (!stopping.get()) {
                    val pcm = readOfflinePcm(bufferSize, MAX_AUDIO_BYTES, stopping::get) { chunk, length ->
                        val n = recorder.read(chunk, 0, length)
                        if (n > 0) {
                            total += n
                            if (total - lastUpdate >= SenseVoiceFrontend.SAMPLE_RATE / 4) {
                                var peak = 0
                                for (i in 0 until n - 1 step 2) {
                                    val sample = (chunk[i + 1].toInt() shl 8) or (chunk[i].toInt() and 255)
                                    peak = maxOf(peak, kotlin.math.abs(sample))
                                }
                                progress.value = CaptureProgress((total / (SenseVoiceFrontend.SAMPLE_RATE * 2)).toInt(), peak / 32768f)
                                lastUpdate = total
                            }
                        }
                        n
                    }
                    if (pcm.isNotEmpty() && !cancelled && !segments.trySend(pcm).isSuccess) {
                        error(com.simplechat.app.data.Res.get(com.simplechat.app.R.string.asr_processing_busy))
                    }
                }
                segments.close()
            } catch (e: Exception) {
                segments.close(e)
            } finally {
                stop()
                recorder.release()
                releaseFocus()
                progress.value = progress.value.copy(finished = true)
            }
        }
    }

    suspend fun transcribeRecording(recording: Recording): SenseVoiceTranscript {
        val text = StringBuilder()
        var result = SenseVoiceTranscript("")
        for (segment in recording.segments) {
            if (recording.cancelled) break
            val next = transcribe(segment)
            if (next.text.isNotBlank()) {
                if (text.lastOrNull()?.isLetterOrDigit() == true && text.last().code < 128 &&
                    next.text.first().isLetterOrDigit() && next.text.first().code < 128) text.append(' ')
                text.append(next.text)
                result = next
            }
        }
        return result.copy(text = if (recording.cancelled) "" else text.toString())
    }

    @SuppressLint("MissingPermission")
    fun startRecording(): Recording? {
        if (!modelManager.isReady) return null
        val size = AudioRecord.getMinBufferSize(
            SenseVoiceFrontend.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        if (size <= 0) return null
        val bufferSize = size.coerceAtLeast(4096)
        val recorder = runCatching {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, SenseVoiceFrontend.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufferSize * 2)
        }.getOrNull() ?: return null
        val audio = modelManager.appContext.getSystemService(android.media.AudioManager::class.java)
        var recording: Recording? = null
        val focus = android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_ASSISTANT)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setOnAudioFocusChangeListener { change ->
                if (change < 0) recording?.stop()
            }.build()
        if (audio.requestAudioFocus(focus) != android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            recorder.release()
            return null
        }
        if (runCatching {
                recorder.startRecording()
                recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING
            }.getOrDefault(false)
        ) {
            val started = Recording(recorder, bufferSize) { audio.abandonAudioFocusRequest(focus) }
            recording = started
            Thread(started::capture, "SimpleChat-OfflineASR").start()
            return started
        }
        recorder.release()
        audio.abandonAudioFocusRequest(focus)
        return null
    }

    suspend fun transcribe(rawBytes: ByteArray): SenseVoiceTranscript = withContext(Dispatchers.Default) {
        if (rawBytes.size / 2 < SenseVoiceFrontend.FRAME_LENGTH * 2) return@withContext SenseVoiceTranscript("")
        val pcm16 = ShortArray(rawBytes.size / 2) { i ->
            val lo = rawBytes[i * 2].toInt() and 0xFF
            val hi = rawBytes[i * 2 + 1].toInt()
            ((hi shl 8) or lo).toShort()
        }
        transcribePcm16(pcm16)
    }

    internal fun transcribePcm16(pcm16: ShortArray): SenseVoiceTranscript {
        val model = synchronized(sessionLock) {
            loadingModel.value = loaded == null
            try {
                ensureLoadedLocked().also { users++ }
            } finally {
                loadingModel.value = false
            }
        }
        try {
            return transcribeWithModel(pcm16, model)
        } finally {
            synchronized(sessionLock) {
                users--
                if (users == 0 && releaseRequested) release()
            }
        }
    }

    private fun transcribeWithModel(pcm16: ShortArray, model: LoadedModel): SenseVoiceTranscript {
        val fbank = SenseVoiceFrontend.computeFbank(pcm16)
        if (fbank.isEmpty()) return SenseVoiceTranscript("")

        val lfr = SenseVoiceFrontend.applyLfr(
            fbank = fbank,
            inputDim = SenseVoiceFrontend.NUM_MEL_BINS,
            windowSize = model.lfrWindowSize,
            windowShift = model.lfrWindowShift,
        )
        if (lfr.isEmpty()) return SenseVoiceTranscript("")

        val featDim = SenseVoiceFrontend.NUM_MEL_BINS * model.lfrWindowSize
        if (model.negMean.size == featDim && model.invStddev.size == featDim) {
            SenseVoiceFrontend.applyCmvnInPlace(lfr, model.negMean, model.invStddev)
        }
        val numFrames = lfr.size / featDim
        if (numFrames <= 0) return SenseVoiceTranscript("")

        val env = OrtEnvironment.getEnvironment()
        val xTensor = OnnxTensor.createTensor(
            env,
            FloatBuffer.wrap(lfr),
            longArrayOf(1L, numFrames.toLong(), featDim.toLong()),
        )
        val xLenTensor = OnnxTensor.createTensor(
            env,
            IntBuffer.wrap(intArrayOf(numFrames)),
            longArrayOf(1L),
        )
        val langTensor = OnnxTensor.createTensor(
            env,
            IntBuffer.wrap(intArrayOf(model.langAutoId)),
            longArrayOf(1L),
        )
        val itnTensor = OnnxTensor.createTensor(
            env,
            IntBuffer.wrap(intArrayOf(model.withItnId)),
            longArrayOf(1L),
        )

        val inputs = mapOf(
            "x" to xTensor,
            "x_length" to xLenTensor,
            "language" to langTensor,
            "text_norm" to itnTensor,
        )

        return try {
            model.session.run(inputs).use { results ->
                val outTensor = results[0] as OnnxTensor
                val shape = outTensor.info.shape
                val outFrames = shape.getOrNull(1)?.toInt() ?: 0
                val vocabSize = shape.getOrNull(2)?.toInt() ?: model.vocab.size
                val floatBuf = outTensor.floatBuffer
                val flat = FloatArray(floatBuf.remaining())
                floatBuf.get(flat)
                val tokenIds = SenseVoiceDecoder.greedyCtcDecode(flat, outFrames, vocabSize, blankId = 0)
                SenseVoiceDecoder.decodeTokens(tokenIds, model.vocab)
            }
        } finally {
            inputs.values.forEach { runCatching { it.close() } }
        }
    }

    private fun ensureLoadedLocked(): LoadedModel {
        loaded?.let { return it }
        require(modelManager.isReady) { "Offline SenseVoice model not downloaded" }
        val env = OrtEnvironment.getEnvironment()
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(2, 4))
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        val session = opts.use { env.createSession(modelManager.modelFile.absolutePath, it) }
        val meta = session.metadata.customMetadata
        val vocab = SenseVoiceDecoder.parseTokensTxt(modelManager.tokensFile.readText(Charsets.UTF_8))
        val model = LoadedModel(
            session = session,
            vocab = vocab,
            negMean = SenseVoiceDecoder.parseFloatCsv(meta["neg_mean"]),
            invStddev = SenseVoiceDecoder.parseFloatCsv(meta["inv_stddev"]),
            lfrWindowSize = meta["lfr_window_size"]?.toIntOrNull() ?: 7,
            lfrWindowShift = meta["lfr_window_shift"]?.toIntOrNull() ?: 6,
            langAutoId = meta["lang_auto"]?.toIntOrNull() ?: 0,
            withItnId = meta["with_itn"]?.toIntOrNull() ?: 14,
        )
        loaded = model
        return model
    }

    /** 释放 ONNX 会话内存（App 退后台或用户删除模型时调用）。 */
    fun release() {
        synchronized(sessionLock) {
            releaseRequested = users != 0
            if (releaseRequested) return
            runCatching { loaded?.session?.close() }
            loaded = null
        }
    }

    private companion object {
        // 最长单段录制 60 秒（16kHz * 2B * 60 = 1.92 MB）
        const val MAX_AUDIO_BYTES = SenseVoiceFrontend.SAMPLE_RATE * 2 * 60
    }
}

internal fun readOfflinePcm(
    bufferSize: Int,
    maxBytes: Int,
    stopped: () -> Boolean,
    read: (ByteArray, Int) -> Int,
): ByteArray {
    val out = ByteArrayOutputStream()
    val chunk = ByteArray(bufferSize)
    while (!stopped() && out.size() < maxBytes) {
        val count = read(chunk, minOf(chunk.size, maxBytes - out.size()))
        if (count <= 0 && stopped()) break
        check(count > 0) { "AudioRecord read failed ($count)" }
        out.write(chunk, 0, count)
    }
    return out.toByteArray()
}
