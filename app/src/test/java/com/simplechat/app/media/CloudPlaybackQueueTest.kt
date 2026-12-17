package com.simplechat.app.media

import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CloudPlaybackQueueTest {
    @get:Rule val folder = TemporaryFolder()

    private class Player(val ready: Boolean = true, val throwOnPrepare: Boolean = false) : SpeechPlayer {
        override var isPlaying = false
        var linked: SpeechPlayer? = null
        var starts = 0
        var released = false
        val preparing = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        lateinit var bytes: ByteArray
        lateinit var nativeStart: () -> Unit
        lateinit var complete: () -> Unit
        lateinit var error: (Boolean) -> Unit

        override fun prepare(
            file: File,
            onPrepared: () -> Unit,
            onStartedAsNext: () -> Unit,
            onCompletion: () -> Unit,
            onError: (corruptAudio: Boolean) -> Unit,
        ) {
            bytes = file.readBytes()
            nativeStart = { isPlaying = true; onStartedAsNext() }
            complete = { isPlaying = false; onCompletion() }
            error = onError
            preparing.complete(Unit)
            if (throwOnPrepare) throw IOException("local player unavailable")
            if (ready) onPrepared()
        }

        override fun setNextMediaPlayer(next: SpeechPlayer?) { linked = next }
        override fun start() {
            starts++
            isPlaying = true
            started.complete(Unit)
        }
        override fun pause() { isPlaying = false }
        override fun release() { released = true; isPlaying = false }
    }

    @Test fun missedNativeHandoffStartsNextSegment() = handoff()
    @Test fun nativeHandoffDoesNotRestartNextSegment() = handoff(native = true)
    @Test fun completionWhilePausedWaitsForResume() = handoff(pause = true)

    private fun handoff(native: Boolean = false, pause: Boolean = false) = runBlocking {
        withTimeout(5_000) {
            val first = Player()
            val second = Player()
            val players = listOf(first, second).iterator()
            val playback = CloudPlayback(folder.root, null) { players.next() }
            val bytes = byteArrayOf(2)
            val a = async { playback.playSegment(byteArrayOf(1)) }
            first.started.await()
            assertTrue(playback.prepareNext(bytes))
            assertSame(second, first.linked)
            if (native) second.nativeStart()
            if (pause) playback.setPaused(true)
            first.complete()
            assertTrue(a.await())
            val b = async(start = CoroutineStart.UNDISPATCHED) { playback.playSegment(bytes) }
            if (pause) {
                assertFalse(second.isPlaying)
                playback.setPaused(false)
            }
            if (!native) second.started.await()
            assertTrue(second.isPlaying)
            assertEquals(if (native) 0 else 1, second.starts)
            second.complete()
            assertTrue(b.await())
            assertTrue(first.released && second.released)
            assertTrue(folder.root.listFiles()!!.isEmpty())
        }
    }

    @Test fun resumeStartsEvenIfPauseStateIsDelayed() = runBlocking {
        withTimeout(5_000) {
            val player = Player()
            val playback = CloudPlayback(folder.root, null) { player }
            val result = async { playback.playSegment(byteArrayOf(1)) }
            player.started.await()
            playback.setPaused(true)
            player.isPlaying = true // 模拟 isPlaying 仍返回暂停前的状态。
            playback.setPaused(false)
            assertEquals(2, player.starts)
            player.complete()
            assertTrue(result.await())
        }
    }

    @Test fun onlyMalformedAudioTriggersCacheRepair() = runBlocking {
        withTimeout(5_000) {
            for (corrupt in listOf(false, true)) {
                val player = Player()
                val playback = CloudPlayback(folder.root, null) { player }
                val result = async { runCatching { playback.playSegment(byteArrayOf(1)) } }
                player.started.await()
                player.error(corrupt)
                val outcome = result.await()
                if (corrupt) assertFalse(outcome.getOrThrow())
                else assertTrue(outcome.exceptionOrNull() is IllegalStateException)
                assertTrue(player.released)
                assertTrue(folder.root.listFiles()!!.isEmpty())
            }
        }
    }

    @Test fun localSetupFailureReusesCachedAudio() = retryPreload(throwOnPrepare = true)
    @Test fun asyncPreloadFailureReusesCachedAudio() = retryPreload(throwOnPrepare = false)

    private fun retryPreload(throwOnPrepare: Boolean) = runBlocking {
        withTimeout(5_000) {
            val first = Player()
            val failed = Player(ready = false, throwOnPrepare = throwOnPrepare)
            val retry = Player()
            val players = listOf(first, failed, retry).iterator()
            val playback = CloudPlayback(folder.root, null) { players.next() }
            val preloaded = CompletableDeferred<Boolean>()
            val loads = mutableListOf<String>()
            val result = async {
                playStreamingSpeechSegments(
                    segments = flowOf("one", "two"),
                    forceRefresh = false,
                    invalidateAudioCache = { error("Unexpected invalidation") },
                    loadSegment = { text, skipCache ->
                        assertFalse(skipCache)
                        loads += text
                        PreparedSpeechSegment(text.toByteArray(), true, MediaConfig())
                    },
                    invalidateCorruptSegment = { _, _ -> error("Valid cache discarded") },
                    onLoadingChanged = {},
                    onBeforeFirstPlay = {},
                    playAudio = playback::playSegment,
                    prepareNextAudio = {
                        first.started.await()
                        playback.prepareNext(it).also { ok -> preloaded.complete(ok) }
                    },
                )
            }
            failed.preparing.await()
            if (!throwOnPrepare) failed.error(false)
            assertFalse(preloaded.await())
            assertTrue(failed.released)
            first.complete()
            retry.started.await()
            assertArrayEquals(failed.bytes, retry.bytes)
            retry.complete()
            assertTrue(result.await())
            assertEquals(listOf("one", "two"), loads)
            assertTrue(folder.root.listFiles()!!.isEmpty())
        }
    }
}
