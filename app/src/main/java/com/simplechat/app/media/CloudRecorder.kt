package com.simplechat.app.media

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import java.io.File
import java.io.FileInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Android 音频回调和分段队列之间的边界，所有回调与队列操作都在主线程。 */
internal interface SpeechPlayer {
    val isPlaying: Boolean
    val currentPositionMs: Int
    fun seekTo(positionMs: Int, onComplete: () -> Unit)
    fun prepare(
        file: File,
        onPrepared: () -> Unit,
        onStartedAsNext: () -> Unit,
        onCompletion: () -> Unit,
        onError: (corruptAudio: Boolean) -> Unit,
    )
    fun setNextMediaPlayer(next: SpeechPlayer?)
    fun start()
    fun pause()
    fun release()
}

private val SpeechAudioAttributes by lazy {
    AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
}

private class AndroidSpeechPlayer : SpeechPlayer {
    private val media = MediaPlayer()
    override val isPlaying: Boolean get() = media.isPlaying
    override val currentPositionMs: Int get() = media.currentPosition

    override fun seekTo(positionMs: Int, onComplete: () -> Unit) {
        media.setOnSeekCompleteListener {
            it.setOnSeekCompleteListener(null)
            onComplete()
        }
        media.seekTo(positionMs.toLong(), MediaPlayer.SEEK_CLOSEST)
    }

    override fun prepare(
        file: File,
        onPrepared: () -> Unit,
        onStartedAsNext: () -> Unit,
        onCompletion: () -> Unit,
        onError: (Boolean) -> Unit,
    ) {
        media.setAudioAttributes(SpeechAudioAttributes)
        FileInputStream(file).use { media.setDataSource(it.fd) }
        media.setOnPreparedListener { onPrepared() }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            media.setOnInfoListener { _, what, _ ->
                if (what == MediaPlayer.MEDIA_INFO_STARTED_AS_NEXT) onStartedAsNext()
                what == MediaPlayer.MEDIA_INFO_STARTED_AS_NEXT
            }
        }
        media.setOnCompletionListener { onCompletion() }
        media.setOnErrorListener { _, what, extra ->
            onError(what == MediaPlayer.MEDIA_ERROR_MALFORMED || extra == MediaPlayer.MEDIA_ERROR_MALFORMED)
            true
        }
        media.prepareAsync()
    }

    override fun setNextMediaPlayer(next: SpeechPlayer?) =
        media.setNextMediaPlayer((next as AndroidSpeechPlayer?)?.media)
    override fun start() = media.start()
    override fun pause() = media.pause()
    override fun release() = media.release()
}

/** 普通聊天的云端朗读（单向 TTS MP3）播放器。实时语音通话改由 [RealtimeAudioEngine] 负责。 */
internal class CloudPlayback(
    private val cacheDir: File,
    private val audioManager: AudioManager?,
    private val createPlayer: () -> SpeechPlayer,
) {
    constructor(context: Context) : this(
        context.cacheDir, context.getSystemService(AudioManager::class.java), ::AndroidSpeechPlayer,
    )

    private class Track(
        val file: File,
        val sourceBytes: ByteArray,
        var player: SpeechPlayer? = null,
        var prepared: Boolean = false,
        var started: Boolean = false,
        var chainedFromPrevious: Boolean = false,
        var autoPromoted: Boolean = false,
        val preparedSignal: CompletableDeferred<Boolean> = CompletableDeferred(),
        val completedSignal: CompletableDeferred<Boolean> = CompletableDeferred(),
        val onFinishedCallback: ((Boolean) -> Unit)? = null,
    )

    private var current: Track? = null
    private var next: Track? = null
    private var startingCurrent = false
    private var paused = false
    private var generation = 0L
    private var completedAhead: ByteArray? = null
    private var focusRequest: AudioFocusRequest? = null

    fun currentPositionMs(): Int {
        val player = current?.takeIf { it.started }?.player ?: return 0
        return try {
            player.currentPositionMs.coerceAtLeast(0)
        } catch (_: IllegalStateException) {
            0
        }
    }

    fun setPaused(value: Boolean) {
        if (paused == value) return
        paused = value
        val active = current
        val queued = next
        if (value) {
            // Detach queued next player so native completion cannot auto-start it while paused.
            if (active != null && queued != null && queued.chainedFromPrevious) {
                runCatching { active.player?.setNextMediaPlayer(null) }
                queued.chainedFromPrevious = false
            }
            if (active != null && active.prepared) {
                runCatching {
                    val media = active.player
                    if (media != null && media.isPlaying) media.pause()
                }
            }
        } else {
            if (active != null && active.prepared) {
                startIfReady(active, resume = true)
                tryChainNext()
            }
        }
    }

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
        startFreshTrack(bytes, onFinished = onFinished)
    }

    suspend fun playSegmentFrom(bytes: ByteArray, positionMs: Int): Boolean {
        val track = startFreshTrack(bytes, onFinished = null, positionMs = positionMs)
        try {
            return track.completedSignal.await()
        } catch (cancelled: CancellationException) {
            if (current === track) stopSegment()
            throw cancelled
        }
    }

    /**
     * 仅音频损坏返回 false 以触发缓存修复，本地文件或播放器错误直接抛出。
     * 若此前通过 [prepareNext] 预备好的下一段音频与 [bytes] 一致（含已被前一段完成回调无缝接管为当前段的情况），
     * 直接复用并等待其播完，消除段间停顿。
     */
    suspend fun playSegment(bytes: ByteArray): Boolean {
        if (completedAhead === bytes) {
            completedAhead = null
            return true
        }
        current?.takeIf { it.sourceBytes === bytes }?.let { active ->
            active.autoPromoted = false
            return active.completedSignal.await()
        }
        next?.takeIf { it.sourceBytes === bytes }?.let { queued ->
            val previous = current
            if (previous != null) {
                if (queued.chainedFromPrevious) {
                    runCatching { previous.player?.setNextMediaPlayer(null) }
                }
                releaseTrack(previous)
                if (!previous.completedSignal.isCompleted) previous.completedSignal.cancel()
            }
            next = null
            queued.chainedFromPrevious = false
            queued.autoPromoted = false
            current = queued
            startIfReady(queued)
            return queued.completedSignal.await()
        }
        return startFreshTrack(bytes, onFinished = null).completedSignal.await()
    }

    /**
     * 在当前分段播放期间后台预写临时文件并异步准备下一段 [MediaPlayer]，
     * 准备就绪后立即调用 [MediaPlayer.setNextMediaPlayer] 实现段间零停顿衔接。
     */
    suspend fun prepareNext(bytes: ByteArray): Boolean {
        val startGen = generation
        if (current == null && !startingCurrent) return false
        clearNext()
        val cache = try {
            File.createTempFile("cloud-speech-next-", ".mp3", cacheDir)
        } catch (_: Exception) {
            return false
        }
        return try {
            withContext(Dispatchers.IO) { cache.writeBytes(bytes) }
            currentCoroutineContext().ensureActive()
            if (generation != startGen) {
                cache.delete()
                return false
            }
            val media = createPlayer()
            val track = Track(file = cache, sourceBytes = bytes, player = media)
            next = track
            configureMediaPlayer(media, track)
            track.preparedSignal.await()
        } catch (failure: Exception) {
            if (next?.file === cache) {
                clearNext()
            } else if (current?.file !== cache) {
                cache.delete()
            }
            if (failure is CancellationException) throw failure
            // 预加载失败时，正式播放仍可使用相同字节重新创建播放器。
            false
        }
    }

    private suspend fun startFreshTrack(
        bytes: ByteArray,
        onFinished: ((Boolean) -> Unit)?,
        positionMs: Int = 0,
    ): Track {
        stopSegment()
        val startGen = generation
        startingCurrent = true
        var cache: File? = null
        try {
            cache = File.createTempFile("cloud-speech-", ".mp3", cacheDir)
            val target = cache
            withContext(Dispatchers.IO) { target.writeBytes(bytes) }
            currentCoroutineContext().ensureActive()
            if (generation != startGen) {
                target.delete()
                throw CancellationException("Playback stopped during audio write")
            }
            val media = createPlayer()
            val track = Track(
                file = target,
                sourceBytes = bytes,
                player = media,
                onFinishedCallback = onFinished,
            )
            current = track
            startingCurrent = false
            configureMediaPlayer(media, track, positionMs)
            return track
        } catch (error: Throwable) {
            startingCurrent = false
            if (cache != null && current?.file === cache) {
                stopSegment()
            } else {
                cache?.delete()
            }
            throw error
        }
    }

    private fun configureMediaPlayer(media: SpeechPlayer, track: Track, positionMs: Int = 0) {
        fun ready() {
            if (current !== track && next !== track) return
            track.prepared = true
            track.preparedSignal.complete(true)
            if (current === track) startIfReady(track)
            tryChainNext()
        }

        media.prepare(
            file = track.file,
            onPrepared = {
                if (positionMs <= 0) {
                    ready()
                } else if (current === track) {
                    // 跳转是异步的，完成前不能让恢复播放或分段衔接启动片头。
                    try {
                        media.seekTo(positionMs, ::ready)
                    } catch (_: IllegalStateException) {
                        onTrackError(track)
                    }
                }
            },
            onStartedAsNext = {
                if (current === track || next === track) {
                    track.started = true
                    if (paused) runCatching { media.pause() }
                }
            },
            onCompletion = { onTrackCompleted(track) },
            onError = { corruptAudio -> onTrackError(track, corruptAudio) },
        )
    }

    private fun startIfReady(track: Track, resume: Boolean = false) {
        val player = track.player ?: return
        if (paused || !track.prepared || (track.started && !resume)) return
        // 注册下一段时原生播放可能已经结束，主线程尚未收到完成回调。
        // 只有实际启动的通知或播放状态才能证明播放器已自动衔接。
        try {
            // 主动恢复时暂停状态可能尚未同步到 isPlaying。
            if (resume || !player.isPlaying) player.start()
            track.started = true
        } catch (_: IllegalStateException) {
            onTrackError(track)
        }
    }

    private fun tryChainNext() {
        val active = current ?: return
        val queued = next ?: return
        if (paused || !active.prepared || !queued.prepared || queued.chainedFromPrevious || queued.started) return
        val activePlayer = active.player ?: return
        val queuedPlayer = queued.player ?: return
        val chained = runCatching {
            activePlayer.setNextMediaPlayer(queuedPlayer)
            true
        }.getOrDefault(false)
        queued.chainedFromPrevious = chained
    }

    private fun onTrackCompleted(track: Track) {
        if (current !== track) return
        val promoted = next
        next = null
        releaseTrack(track)
        current = promoted
        if (promoted != null) {
            promoted.chainedFromPrevious = false
            promoted.autoPromoted = true
            if (paused) {
                if (promoted.prepared) {
                    runCatching {
                        val media = promoted.player
                        if (media != null && media.isPlaying) media.pause()
                    }
                }
            } else {
                startIfReady(promoted)
            }
        }
        if (track.autoPromoted) {
            completedAhead = track.sourceBytes
        }
        track.completedSignal.complete(true)
        track.onFinishedCallback?.invoke(true)
    }

    private fun onTrackError(track: Track, corruptAudio: Boolean = false) {
        when {
            current === track -> {
                clearNext()
                current = null
                releaseTrack(track)
                track.preparedSignal.complete(false)
                if (corruptAudio) {
                    track.completedSignal.complete(false)
                } else {
                    track.completedSignal.completeExceptionally(IllegalStateException("Audio playback failed"))
                }
                track.onFinishedCallback?.invoke(false)
            }
            next === track -> clearNext()
        }
    }

    private fun clearNext() {
        val queued = next ?: return
        next = null
        if (queued.chainedFromPrevious) {
            runCatching { current?.player?.setNextMediaPlayer(null) }
        }
        releaseTrack(queued)
        queued.preparedSignal.complete(false)
        if (!queued.completedSignal.isCompleted) queued.completedSignal.cancel()
    }

    private fun releaseTrack(track: Track) {
        val media = track.player
        track.player = null
        track.prepared = false
        track.chainedFromPrevious = false
        runCatching { media?.release() }
        track.file.delete()
    }

    fun stopSegment() {
        generation++
        startingCurrent = false
        val active = current
        val queued = next
        current = null
        next = null
        completedAhead = null
        if (active != null && queued != null && queued.chainedFromPrevious) {
            runCatching { active.player?.setNextMediaPlayer(null) }
        }
        if (active != null) {
            releaseTrack(active)
            active.preparedSignal.complete(false)
            if (!active.completedSignal.isCompleted) active.completedSignal.cancel()
        }
        if (queued != null) {
            releaseTrack(queued)
            queued.preparedSignal.complete(false)
            if (!queued.completedSignal.isCompleted) queued.completedSignal.cancel()
        }
    }

    fun stop() {
        paused = false
        stopSegment()
        endSession()
    }
}
