package com.simplechat.app.media

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.MediaRecorder
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.MainActivity
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DoubaoVoiceCallLifecycleTest {
    private val instrument = InstrumentationRegistry.getInstrumentation()
    private val sockets = LinkedBlockingQueue<LocalSocket>()
    private val commits = CopyOnWriteArrayList<Pair<String, String?>>()
    private lateinit var activity: MainActivity
    private lateinit var context: GatedContext
    private lateinit var controller: DoubaoVoiceCallController

    @Before fun setUp() {
        val app = instrument.targetContext.applicationContext
        if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            instrument.uiAutomation.grantRuntimePermission(app.packageName, Manifest.permission.RECORD_AUDIO)
        }
        activity = instrument.startActivitySync(
            Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        context = GatedContext(app)
        val factory = object : WebSocket.Factory {
            override fun newWebSocket(request: Request, listener: WebSocketListener): WebSocket =
                LocalSocket(request, listener).also { sockets.add(it) }
        }
        onMain {
            controller = DoubaoVoiceCallController(
                context = context,
                loadConfig = { MediaConfig(speechApiKey = "test-key", speakerId = "test-speaker") },
                buildInstructions = { "Respond briefly." },
                buildHistory = { emptyList() },
                onTurnCommitted = { role, providerId, text, _, _, turnIds ->
                    commits.add(providerId to turnIds.put(role to providerId, text))
                },
                transport = DoubaoRealtimeTransport(clientFactory = { factory }),
            )
        }
    }

    @After fun tearDown() {
        onMain {
            if (::controller.isInitialized) controller.release()
            if (::activity.isInitialized) activity.finish()
        }
    }

    @Test fun hangupWhileInitializingReleasesAudio() = cancelConnecting { controller.hangUp() }

    @Test fun backgroundWhileInitializingReleasesAudio() {
        cancelConnecting { controller.onBackgrounded() }
        onMain { controller.start() }
        assertEquals(RealtimeCallStatus.IDLE, controller.status)
    }

    private fun cancelConnecting(cancel: () -> Unit) {
        whilePermissionCheckIsBlocked({ controller.start() }, cancel)
        await("released audio threads") { !audioThreadAlive("RealtimeAudioIn") && !audioThreadAlive("RealtimeAudioOut") }
        assertEquals(RealtimeCallStatus.IDLE, controller.status)
        assertTrue("A cancelled call opened a socket", sockets.isEmpty())
        assertMicrophoneReleased()
    }

    @Test fun backgroundWhileResumingStaysMutedUntilExplicitResume() {
        val socket = connect()
        onMain { controller.toggleMute() }
        await("muted microphone") { !audioThreadAlive("RealtimeAudioIn") }
        assertEquals(RealtimeCallStatus.MUTED, controller.status)
        whilePermissionCheckIsBlocked({ controller.resume() }, { controller.onBackgrounded() })
        await("cancelled microphone resume") { !audioThreadAlive("RealtimeAudioIn") }
        assertEquals(0, socket.resumes.get())
        assertEquals(RealtimeCallStatus.MUTED, controller.status)
        assertMicrophoneReleased()

        onMain {
            controller.resume()
            controller.onForegrounded()
        }
        assertEquals(RealtimeCallStatus.MUTED, controller.status)
        onMain { controller.resume() }
        await("explicit foreground resume") {
            controller.status == RealtimeCallStatus.ACTIVE && socket.resumes.get() == 1 && audioThreadAlive("RealtimeAudioIn")
        }
        onMain { controller.hangUp() }
        await("hangup cleanup") { !audioThreadAlive("RealtimeAudioIn") && !audioThreadAlive("RealtimeAudioOut") }
        assertMicrophoneReleased()
    }

    private fun assertMicrophoneReleased() {
        val manager = requireNotNull(context.getSystemService(AudioManager::class.java))
        await("Android to release the call recording") {
            manager.activeRecordingConfigurations.none { it.clientAudioSource == MediaRecorder.AudioSource.VOICE_COMMUNICATION }
        }
    }

    @Test fun clearingTheSameTurnTwiceKeepsNewPlayback() {
        val playing = CountDownLatch(1)
        val stopped = AtomicInteger()
        val engine = RealtimeAudioEngine(context, { active ->
            if (active) playing.countDown() else stopped.incrementAndGet()
        }, {})
        try {
            assertTrue(engine.start(canStartCapture = { true }) {})
            engine.clearPlayback(1)
            engine.enqueuePlayback(ByteArray(DoubaoRealtimeProtocol.OUTPUT_SAMPLE_RATE * 4), 1)
            assertTrue("Playback did not start", playing.await(3, TimeUnit.SECONDS))
            val before = stopped.get()
            engine.clearPlayback(1)
            assertEquals(before, stopped.get())
        } finally {
            engine.release()
        }
    }

    @Test fun reconnectingDoesNotReusePreviousAnonymousUserTurn() {
        val first = connect()
        first.event("""{"type":"conversation.item.input_audio_transcription.completed","text":"first"}""")
        await("first synthetic turn") { commits.size == 1 }
        onMain { controller.hangUp() }
        first.event("""{"type":"session.closed"}""")
        val second = connect()
        second.event("""{"type":"conversation.item.input_audio_transcription.completed","text":"second"}""")
        await("second synthetic turn") { commits.size == 2 }
        assertEquals(listOf("user-1" to null, "user-1" to null), commits.toList())
    }

    @Test fun staleMuteActionAfterHangupCannotStartAnotherCall() {
        connect()
        onMain {
            controller.hangUp()
            controller.toggleMute()
            assertEquals(RealtimeCallStatus.IDLE, controller.status)
        }
        assertTrue(sockets.isEmpty())
    }

    @Test fun rejectedPhotoInjectionReconnectsWithoutOpeningAMutedMicrophone() {
        val first = connect()
        onMain {
            controller.toggleMute()
            controller.onBackgrounded()
            assertTrue(controller.injectVisualObservation("a test drawing", "photo-1", "Delivered"))
        }
        val rejected = requireNotNull(first.photoEventId.get())
        first.event("""{"type":"error","error":{"event_id":"$rejected","message":"unsupported"}}""")
        val second = requireNotNull(sockets.poll(8, TimeUnit.SECONDS)) { "No fallback connection" }
        second.open()
        second.event("""{"type":"session.created"}""")
        await("muted replacement session") { controller.status == RealtimeCallStatus.MUTED }
        assertTrue(!audioThreadAlive("RealtimeAudioIn"))
        assertMicrophoneReleased()
        onMain { controller.onForegrounded() }
        assertEquals(RealtimeCallStatus.MUTED, controller.status)
        onMain { controller.resume() }
        await("explicit unmute") { controller.status == RealtimeCallStatus.ACTIVE && audioThreadAlive("RealtimeAudioIn") }
    }

    @Test fun dialingAgainClearsPreviousTranscriptsAndDuration() {
        val first = connect()
        first.event("""{"type":"conversation.item.input_audio_transcription.completed","item_id":"q1","text":"prior question"}""")
        first.event("""{"type":"response.output_text.done","question_id":"q1","response_id":"r1","text":"prior answer"}""")
        await("transcripts and elapsed time") {
            controller.lastUserText == "prior question" && controller.lastAssistantText == "prior answer" &&
                controller.elapsedSeconds > 0
        }
        onMain {
            controller.hangUp()
            controller.start()
            assertEquals("", controller.lastUserText)
            assertEquals("", controller.lastAssistantText)
            assertEquals(0, controller.elapsedSeconds)
            assertEquals(0L, controller.connectedAtEpochMs)
        }
    }

    @Test fun hangingUpCommitsQueuedFinalTurnsOnceAndInOrder() {
        val socket = connect()
        val hangup = FutureTask<Unit> {
            val deliver = FutureTask<Unit> {
                socket.event("""{"type":"conversation.item.input_audio_transcription.completed","item_id":"q1","text":"Hello"}""")
                socket.event("""{"type":"response.output_text.done","question_id":"q1","response_id":"r1","text":"Hi"}""")
            }
            Thread(deliver, "TestWebSocket").start()
            // Both socket callbacks return before the main looper can deliver their UI work.
            deliver.get(3, TimeUnit.SECONDS)
            controller.hangUp()
        }
        activity.runOnUiThread(hangup)
        hangup.get(5, TimeUnit.SECONDS)
        instrument.waitForIdleSync()
        assertEquals(listOf("q1" to null, "r1" to null), commits.toList())
    }

    private fun connect(): LocalSocket {
        onMain { controller.start() }
        val socket = requireNotNull(sockets.poll(8, TimeUnit.SECONDS)) { "Call did not connect: ${controller.errorMessage}" }
        socket.open()
        socket.event("""{"type":"session.created"}""")
        await("connected call") { controller.status == RealtimeCallStatus.ACTIVE && audioThreadAlive("RealtimeAudioIn") }
        return socket
    }

    private fun whilePermissionCheckIsBlocked(start: () -> Unit, cancel: () -> Unit) {
        val gate = PermissionGate()
        context.next.set(gate)
        try {
            onMain(start)
            assertTrue("Audio initialization did not reach the permission check", gate.entered.await(5, TimeUnit.SECONDS))
            val action = FutureTask<Unit> { cancel() }
            activity.runOnUiThread(action)
            action.get(3, TimeUnit.SECONDS)
        } finally {
            gate.open.countDown()
        }
        // The absence of an audio thread means nothing until the blocked startup has returned.
        await("audio initialization returned") {
            gate.worker.get()!!.stackTrace.none { it.className == RealtimeAudioEngine::class.java.name }
        }
        instrument.waitForIdleSync()
    }

    private fun onMain(action: () -> Unit) {
        instrument.runOnMainSync { action() }
    }

    private fun await(description: String, done: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 8_000
        while (!done()) {
            assertTrue("Timed out waiting for $description", SystemClock.elapsedRealtime() < deadline)
            SystemClock.sleep(20)
        }
    }

    private fun audioThreadAlive(name: String) = Thread.getAllStackTraces().keys.any { it.name == name && it.isAlive }

    private class PermissionGate {
        val entered = CountDownLatch(1)
        val open = CountDownLatch(1)
        val worker = AtomicReference<Thread>()
    }

    private class GatedContext(base: Context) : ContextWrapper(base) {
        val next = AtomicReference<PermissionGate?>()
        override fun getApplicationContext(): Context = this
        override fun checkSelfPermission(permission: String): Int {
            if (permission == Manifest.permission.RECORD_AUDIO) {
                next.getAndSet(null)?.let { gate ->
                    gate.worker.set(Thread.currentThread())
                    gate.entered.countDown()
                    check(gate.open.await(12, TimeUnit.SECONDS)) { "Permission gate was never released" }
                }
            }
            return super.checkSelfPermission(permission)
        }
    }

    private class LocalSocket(private val handshake: Request, private val listener: WebSocketListener) : WebSocket {
        val resumes = AtomicInteger()
        val photoEventId = AtomicReference<String?>()
        fun open() {
            listener.onOpen(this, Response.Builder().request(handshake).protocol(Protocol.HTTP_1_1)
                .code(101).message("Switching Protocols").build())
        }
        fun event(text: String) = listener.onMessage(this, text)
        override fun request() = handshake
        override fun queueSize() = 0L
        override fun send(text: String): Boolean {
            val frame = Json.parseToJsonElement(text).jsonObject
            when (frame.getValue("type").jsonPrimitive.content) {
                RealtimeControl.RESUME.eventType -> resumes.incrementAndGet()
                "conversation.item.create" -> photoEventId.set(frame.getValue("event_id").jsonPrimitive.content)
            }
            return true
        }
        override fun send(bytes: ByteString): Boolean = error("Unexpected binary frame")
        override fun close(code: Int, reason: String?) = true
        override fun cancel() = Unit
    }
}
