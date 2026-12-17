package com.simplechat.app.media

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Android 全双工实时通话音频引擎：
 * - 上行：16 kHz / 16-bit / 单声道 PCM，固定 640 字节（20ms）分片；
 *   使用 `VOICE_COMMUNICATION` 并挂载硬件 AEC / NS / AGC，防止外放回声误触发打断；
 * - 下行：24 kHz / 16-bit LE / 单声道 PCM，独立写线程低延迟流式播放，
 *   支持按 epoch 立即清空队列并 flush 硬件缓冲区实现毫秒级打断；
 * - 路由：外接耳机/蓝牙优先走耳机，否则默认扬声器，通话中可随时切换听筒/扬声器。
 */
internal class RealtimeAudioEngine(
    private val context: Context,
    private val onPlaybackActiveChanged: (Boolean) -> Unit,
    private val onCaptureError: () -> Unit,
    private val onAudioFocusLost: () -> Unit = {},
    private val onSpeakerphoneChanged: (Boolean, String?) -> Unit = { _, _ -> },
    initialSpeakerPreference: Boolean = true,
) {
    private data class PlaybackChunk(val pcm: ByteArray, val epoch: Int)

    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val active = AtomicBoolean(false)
    private val capturing = AtomicBoolean(false)
    private val captureLock = Any()
    private val playbackEpoch = AtomicInteger(0)
    private val playbackQueue = LinkedBlockingQueue<PlaybackChunk>()
    private val playbackLock = Any()

    @Volatile private var audioRecord: AudioRecord? = null
    @Volatile private var aec: AcousticEchoCanceler? = null
    @Volatile private var ns: NoiseSuppressor? = null
    @Volatile private var agc: AutomaticGainControl? = null
    @Volatile private var captureThread: Thread? = null

    @Volatile private var audioTrack: AudioTrack? = null
    @Volatile private var playbackThread: Thread? = null

    private var savedAudioMode: Int = AudioManager.MODE_NORMAL
    private var savedSpeakerphone: Boolean = false
    private var audioFocusRequest: AudioFocusRequest? = null
    private var audioModeApplied: Boolean = false
    private var audioDeviceCallback: AudioDeviceCallback? = null

    @Volatile var speakerphoneOn: Boolean = true
        private set
    @Volatile var preferredSpeakerphone: Boolean = initialSpeakerPreference
        private set

    fun start(
        startMuted: Boolean = false,
        canStartCapture: () -> Boolean,
        onMicPacket: (ByteArray) -> Unit,
    ): Boolean {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return false
        }
        if (!canStartCapture()) return false
        release()
        return try {
            active.set(true)
            playbackEpoch.set(0)
            configureAudioRouting(preferSpeaker = preferredSpeakerphone && !hasExternalAudioRoute())
            startPlaybackEngine()
            val started = startMuted || startMicrophone(canStartCapture, onMicPacket)
            if (!started) release()
            started
        } catch (_: Throwable) {
            release()
            false
        }
    }

    fun resumeMicrophone(canStartCapture: () -> Boolean, onMicPacket: (ByteArray) -> Unit): Boolean {
        if (!active.get()) return false
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return false
        }
        pauseMicrophone()
        return try {
            val started = startMicrophone(canStartCapture, onMicPacket)
            if (!started) pauseMicrophone()
            started
        } catch (_: Throwable) {
            pauseMicrophone()
            false
        }
    }

    /** 挂断或静音时，与 startRecording 前最后一次授权检查互斥。 */
    fun stopCapture() {
        synchronized(captureLock) {
            if (capturing.getAndSet(false)) {
                runCatching { audioRecord?.stop() }
            }
        }
    }

    fun pauseMicrophone() {
        stopCapture()
        val thread = captureThread
        captureThread = null
        if (thread != null && thread !== Thread.currentThread()) {
            runCatching { thread.join(800) }
        }
        releaseCaptureResources()
    }

    fun enqueuePlayback(pcm24k: ByteArray, epoch: Int) {
        if (pcm24k.isEmpty()) return
        synchronized(playbackLock) {
            if (!active.get() || epoch < playbackEpoch.get()) return
            if (epoch > playbackEpoch.get()) clearPlayback(epoch)
            playbackQueue.offer(PlaybackChunk(pcm24k, epoch))
        }
    }

    fun clearPlayback(epoch: Int) {
        synchronized(playbackLock) {
            if (epoch <= playbackEpoch.get()) return
            playbackEpoch.set(epoch)
            playbackQueue.clear()
            val track = audioTrack ?: return
            runCatching {
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    track.pause()
                }
                track.flush()
            }
        }
        onPlaybackActiveChanged(false)
    }

    fun setSpeakerphone(enabled: Boolean): Boolean {
        preferredSpeakerphone = enabled
        speakerphoneOn = applySpeakerRoute(enabled)
        publishRoute()
        return speakerphoneOn
    }

    fun release() {
        active.set(false)
        pauseMicrophone()
        playbackEpoch.incrementAndGet()
        playbackQueue.clear()
        playbackQueue.offer(PlaybackChunk(ByteArray(0), SHUTDOWN_EPOCH))
        synchronized(playbackLock) {
            audioTrack?.let { track ->
                runCatching {
                    if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                        track.pause()
                    }
                    track.flush()
                }
            }
        }
        val outThread = playbackThread
        playbackThread = null
        if (outThread != null && outThread !== Thread.currentThread()) {
            runCatching { outThread.join(1_000) }
        }
        synchronized(playbackLock) {
            audioTrack?.let { track ->
                runCatching { track.stop() }
                runCatching { track.release() }
            }
            audioTrack = null
        }
        playbackQueue.clear()
        onPlaybackActiveChanged(false)
        restoreAudioRouting()
    }

    @SuppressLint("MissingPermission")
    private fun startMicrophone(canStartCapture: () -> Boolean, onMicPacket: (ByteArray) -> Unit): Boolean {
        if (!canStartCapture()) return false
        val minBuffer = AudioRecord.getMinBufferSize(
            DoubaoRealtimeProtocol.INPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        check(minBuffer > 0) { "Invalid AudioRecord buffer size" }
        val record = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            DoubaoRealtimeProtocol.INPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBuffer * 2, DoubaoRealtimeProtocol.INPUT_PACKET_BYTES * 10),
        )
        audioRecord = record
        check(record.state == AudioRecord.STATE_INITIALIZED) { "AudioRecord failed to initialize" }
        attachEffects(record.audioSessionId)
        synchronized(captureLock) {
            if (!canStartCapture()) return false
            record.startRecording()
            check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "AudioRecord failed to start" }
            capturing.set(true)
        }
        val thread = Thread({
            val packetSize = DoubaoRealtimeProtocol.INPUT_PACKET_BYTES
            val frame = ByteArray(packetSize)
            var filled = 0
            fun isCurrentCapture() = capturing.get() && active.get() && audioRecord === record
            try {
                while (isCurrentCapture()) {
                    val read = record.read(frame, filled, packetSize - filled, AudioRecord.READ_BLOCKING)
                    if (!isCurrentCapture()) break
                    if (read < 0) {
                        onCaptureError()
                        break
                    }
                    if (read == 0) continue
                    filled += read
                    if (filled == packetSize) {
                        onMicPacket(frame.copyOf())
                        filled = 0
                    }
                }
            } catch (_: Throwable) {
                if (isCurrentCapture()) onCaptureError()
            }
        }, "RealtimeAudioIn").apply {
            isDaemon = true
            priority = Thread.MAX_PRIORITY - 1
            start()
        }
        captureThread = thread
        return true
    }

    private fun startPlaybackEngine() {
        val minBuffer = AudioTrack.getMinBufferSize(
            DoubaoRealtimeProtocol.OUTPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        check(minBuffer > 0) { "Invalid AudioTrack buffer size" }
        val bufferBytes = maxOf(minBuffer * 2, DoubaoRealtimeProtocol.OUTPUT_SAMPLE_RATE * 2 / 5)
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val format = AudioFormat.Builder()
            .setSampleRate(DoubaoRealtimeProtocol.OUTPUT_SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .build()
        val track = AudioTrack.Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(format)
            .setBufferSizeInBytes(bufferBytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        synchronized(playbackLock) { audioTrack = track }
        check(track.state == AudioTrack.STATE_INITIALIZED) { "AudioTrack failed to initialize" }

        val thread = Thread({
            var reportingActive = false
            try {
                while (active.get()) {
                    val chunk = playbackQueue.poll(IDLE_DRAIN_MS, TimeUnit.MILLISECONDS)
                    if (!active.get()) break
                    if (chunk == null) {
                        if (reportingActive) {
                            reportingActive = false
                            onPlaybackActiveChanged(false)
                        }
                        continue
                    }
                    if (chunk.epoch == SHUTDOWN_EPOCH) break
                    if (chunk.epoch != playbackEpoch.get()) continue
                    if (!reportingActive) {
                        reportingActive = true
                        onPlaybackActiveChanged(true)
                    }
                    synchronized(playbackLock) {
                        if (active.get() && chunk.epoch == playbackEpoch.get() &&
                            track.playState != AudioTrack.PLAYSTATE_PLAYING
                        ) {
                            runCatching { track.play() }
                        }
                    }
                    var offset = 0
                    while (offset < chunk.pcm.size && active.get() && chunk.epoch == playbackEpoch.get()) {
                        val slice = minOf(WRITE_SLICE_BYTES, chunk.pcm.size - offset)
                        val written = track.write(chunk.pcm, offset, slice, AudioTrack.WRITE_BLOCKING)
                        if (written <= 0) break
                        offset += written
                    }
                }
            } finally {
                if (reportingActive) onPlaybackActiveChanged(false)
            }
        }, "RealtimeAudioOut").apply {
            isDaemon = true
            start()
        }
        playbackThread = thread
    }

    private fun attachEffects(sessionId: Int) {
        aec = runCatching {
            if (AcousticEchoCanceler.isAvailable()) {
                AcousticEchoCanceler.create(sessionId)?.apply { enabled = true }
            } else null
        }.getOrNull()
        ns = runCatching {
            if (NoiseSuppressor.isAvailable()) {
                NoiseSuppressor.create(sessionId)?.apply { enabled = true }
            } else null
        }.getOrNull()
        agc = runCatching {
            if (AutomaticGainControl.isAvailable()) {
                AutomaticGainControl.create(sessionId)?.apply { enabled = true }
            } else null
        }.getOrNull()
    }

    private fun releaseCaptureResources() {
        runCatching { aec?.release() }; aec = null
        runCatching { ns?.release() }; ns = null
        runCatching { agc?.release() }; agc = null
        runCatching { audioRecord?.release() }; audioRecord = null
    }

    private fun configureAudioRouting(preferSpeaker: Boolean) {
        val manager = audioManager ?: return
        savedAudioMode = manager.mode
        @Suppress("DEPRECATION")
        savedSpeakerphone = manager.isSpeakerphoneOn
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener { change ->
                if (active.get() && (change == AudioManager.AUDIOFOCUS_LOSS ||
                        change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
                ) {
                    onAudioFocusLost()
                }
            }
            .build()
        audioFocusRequest = request
        runCatching { manager.requestAudioFocus(request) }
        runCatching { manager.mode = AudioManager.MODE_IN_COMMUNICATION }
        audioModeApplied = true
        speakerphoneOn = applySpeakerRoute(preferSpeaker)
        publishRoute()
        registerDeviceCallback(manager)
    }

    private fun registerDeviceCallback(manager: AudioManager) {
        unregisterDeviceCallback(manager)
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                if (!active.get()) return
                if (addedDevices.any(::isExternalAudioDevice)) {
                    speakerphoneOn = applySpeakerRoute(false)
                    publishRoute()
                }
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
                if (!active.get()) return
                if (removedDevices.any(::isExternalAudioDevice)) {
                    speakerphoneOn = applySpeakerRoute(preferredSpeakerphone && !hasExternalAudioRoute())
                    publishRoute()
                }
            }
        }
        audioDeviceCallback = callback
        runCatching { manager.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper())) }
    }

    private fun unregisterDeviceCallback(manager: AudioManager) {
        val callback = audioDeviceCallback ?: return
        audioDeviceCallback = null
        runCatching { manager.unregisterAudioDeviceCallback(callback) }
    }

    private fun applySpeakerRoute(enabled: Boolean): Boolean {
        val manager = audioManager ?: return enabled
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val devices = manager.availableCommunicationDevices
            if (enabled) {
                val speaker = devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                if (speaker != null && runCatching { manager.setCommunicationDevice(speaker) }.getOrDefault(false)) {
                    return true
                }
            } else {
                val preferred = devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLE_HEADSET }
                    ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
                    ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_USB_HEADSET }
                    ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET }
                    ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
                if (preferred != null) {
                    runCatching { manager.setCommunicationDevice(preferred) }
                    return false
                }
                runCatching { manager.clearCommunicationDevice() }
                return false
            }
        }
        @Suppress("DEPRECATION")
        runCatching { manager.isSpeakerphoneOn = enabled }
        return enabled
    }

    private fun restoreAudioRouting() {
        val manager = audioManager ?: return
        unregisterDeviceCallback(manager)
        if (audioModeApplied) {
            audioModeApplied = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching { manager.clearCommunicationDevice() }
            } else {
                @Suppress("DEPRECATION")
                runCatching { manager.isSpeakerphoneOn = savedSpeakerphone }
            }
            runCatching { manager.mode = savedAudioMode }
        }
        audioFocusRequest?.let { request ->
            runCatching { manager.abandonAudioFocusRequest(request) }
            audioFocusRequest = null
        }
    }

    private fun hasExternalAudioRoute(): Boolean {
        val manager = audioManager ?: return false
        val outputs = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        return outputs.any(::isExternalAudioDevice)
    }

    private fun publishRoute() {
        val manager = audioManager ?: return
        val routed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) manager.communicationDevice else audioTrack?.routedDevice
        val external = when {
            speakerphoneOn -> null
            routed != null -> routed.takeIf(::isExternalAudioDevice)
            else -> manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull(::isExternalAudioDevice)
        }
        onSpeakerphoneChanged(speakerphoneOn, external?.productName?.toString())
    }

    private fun isExternalAudioDevice(device: AudioDeviceInfo): Boolean = when (device.type) {
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        -> true
        else -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            device.type == AudioDeviceInfo.TYPE_BLE_HEADSET
    }

    companion object {
        private const val SHUTDOWN_EPOCH = -1
        private const val WRITE_SLICE_BYTES = 1_920 // 40ms @ 24kHz 16-bit mono
        private const val IDLE_DRAIN_MS = 180L
    }
}
