package com.simplechat.app.media

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import java.io.File
import java.io.FileInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** 普通聊天的云端朗读（单向 TTS MP3）播放器。实时语音通话改由 [RealtimeAudioEngine] 负责。 */
internal class CloudPlayback(private val context: Context) {
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private var player: MediaPlayer? = null
    private var file: File? = null
    private var focusRequest: AudioFocusRequest? = null

    fun startSession(onFocusLost: () -> Unit) {
        if (focusRequest != null) return
        val manager = audioManager ?: return
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(SpeechAudioAttributes)
            .setOnAudioFocusChangeListener { change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                    onFocusLost()
                }
            }
            .build()
        focusRequest = request
        runCatching { manager.requestAudioFocus(request) }
    }

    fun endSession() {
        val request = focusRequest ?: return
        focusRequest = null
        runCatching { audioManager?.abandonAudioFocusRequest(request) }
    }

    suspend fun play(bytes: ByteArray, onFinished: (Boolean) -> Unit) {
        stopSegment()
        val cache = File.createTempFile("cloud-speech-", ".mp3", context.cacheDir)
        file = cache
        try {
            withContext(Dispatchers.IO) { cache.writeBytes(bytes) }
            currentCoroutineContext().ensureActive()
            val media = MediaPlayer()
            player = media
            media.setAudioAttributes(SpeechAudioAttributes)
            FileInputStream(cache).use { media.setDataSource(it.fd) }
            media.setOnPreparedListener { it.start() }
            media.setOnCompletionListener { stopSegment(); onFinished(true) }
            media.setOnErrorListener { _, _, _ -> stopSegment(); onFinished(false); true }
            media.prepareAsync()
        } catch (error: Throwable) {
            if (file === cache) stopSegment()
            cache.delete()
            throw error
        }
    }

    fun stopSegment() {
        runCatching { player?.release() }
        player = null
        file?.delete()
        file = null
    }

    fun stop() {
        stopSegment()
        endSession()
    }

    private companion object {
        val SpeechAudioAttributes: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    }
}
