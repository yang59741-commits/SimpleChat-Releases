package com.simplechat.app.ui.chat

import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.App
import com.simplechat.app.data.ChatRepository
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.NetworkRouting
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.SseClient
import com.simplechat.app.net.anthropic.AnthropicApi
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.*
import org.junit.Test

class BackgroundReplyTest {
    @Test
    fun switchingStoppingAndReopeningKeepRepliesAndDraftsWithTheirConversation() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as App
        val container = app.container
        val settings = container.settingsStore
        val previousRoute = NetworkRouting.flow.first()
        val previousProfile = settings.flow.first().activeProfileId
        val profile = settings.addProfile("Synthetic streaming test", ProviderKind.DEEPSEEK)
        val name = "test-replies-${UUID.randomUUID()}.db"
        var db = AppDatabase.build(app, name)
        var repo = ChatRepository(db, app)
        val streams = SyntheticReplies()
        val json = ChatApi.defaultJson()
        val client = OkHttpClient.Builder().addInterceptor(streams).build()
        val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json)
        fun model() = ChatViewModel(api, settings, repo, "test", container.mediaConfigStore,
            container.memoryEngine, container.imageGenerationController, container.medicationStore)

        var active: ChatViewModel? = null
        try {
            // No physical network is necessary for an intercepted response (including offline CI).
            NetworkRouting.save(previousRoute.copy(chat = "SYSTEM"))
            settings.saveProfileConnection(profile, "https://synthetic.invalid", "fixture", "deepseek-flash")
            settings.setApiStyle("ANTHROPIC")
            val a = repo.createConversation(ConversationMode.CREATIVE, "DEEPSEEK", "deepseek-flash", title = "Fixture A")
            val b = repo.createConversation(ConversationMode.CREATIVE, "DEEPSEEK", "deepseek-flash", title = "Fixture B")
            withContext(Dispatchers.Main) {
                val vm = model().also { active = it }
                await("test profile") { vm.activeProfileId == profile }
                vm.setChatVisible(true)
                suspend fun open(id: String) {
                    vm.openConversation(id)
                    await("opened $id") { !vm.switching && vm.currentConversationId == id }
                }
                open(a)
                assertEquals(ConversationActivity.IDLE, vm.conversationActivity(a))
                vm.send("fixture-turn-A")
                streams.a.text("A1")
                awaitPartial(vm, "A1")
                val composer = vm.composerFor(a)
                await("loaded A draft") { composer.loaded }
                composer.input.value = "A draft"
                vm.flushComposer(composer)
                await("stored A draft") { repo.findDraft(a) == "A draft" }
                assertEquals(ConversationActivity.STREAMING, vm.conversationActivity(a))

                open(b)
                vm.send("fixture-turn-B")
                streams.b.text("B1")
                awaitPartial(vm, "B1")
                assertEquals(ConversationActivity.STREAMING, vm.conversationActivity(a))
                assertEquals(ConversationActivity.STREAMING, vm.conversationActivity(b))
                streams.a.text("A2")
                open(a)
                await("background partial A") { vm.messages.lastOrNull()?.content == "A1A2" }
                open(b)
                assertEquals("B1", vm.messages.last().content)
                vm.stop()
                val stopped = vm.messages.last()
                assertFalse("B activity=${vm.conversationActivity(b)}, cancellation seen=${streams.b.cancelObserved}", vm.isStreaming)
                assertEquals(MessageStatus.STOPPED, stopped.status)
                assertEquals("B1", stopped.content)
                assertTrue("model selection unlocked after stop", vm.canSelectModel)
                await("Room saved the stopped B reply and its visible text") {
                    val saved = repo.loadActivePath(b).last()
                    saved.id == stopped.id && saved.status == MessageStatus.STOPPED && saved.content == "B1"
                }
                assertEquals(ConversationActivity.STREAMING, vm.conversationActivity(a))
                streams.a.text("A3")
                streams.a.finish()
                await("A finished offscreen") { vm.conversationActivity(a) == ConversationActivity.FINISHED_UNSEEN }
                await("A persisted unseen") { repo.findConversation(a)?.unseenReply == true }
                assertEquals("A1A2A3", repo.loadActivePath(a).last().content)
                assertEquals(MessageStatus.DONE, repo.loadActivePath(a).last().status)
                assertEquals("B1", vm.messages.last().content)
                assertEquals(ConversationActivity.IDLE, vm.conversationActivity(b))

                vm.viewModelScope.coroutineContext.job.cancelAndJoin()
                repo.searchIndexer.awaitPendingRequests()
                db.close()
                db = AppDatabase.build(app, name)
                repo = ChatRepository(db, app)
                val reopened = model().also { active = it }
                await("restored unseen") { reopened.conversationActivity(a) == ConversationActivity.FINISHED_UNSEEN }
                reopened.setChatVisible(true)
                reopened.openConversation(a)
                await("open clears only unread") {
                    !reopened.switching && reopened.conversationActivity(a) == ConversationActivity.HAS_DRAFT
                }
                assertEquals("A1A2A3", reopened.messages.last().content)
                await("seen persisted") { repo.findConversation(a)?.unseenReply == false }
                val restoredDraft = reopened.composerFor(a)
                await("restored draft text") { restoredDraft.loaded }
                assertEquals("A draft", restoredDraft.input.value)
                restoredDraft.input.value = ""
                reopened.flushComposer(restoredDraft)
                await("cleared draft") { repo.findDraft(a).isNullOrEmpty() }
                assertEquals(ConversationActivity.IDLE, reopened.conversationActivity(a))

                stopAndImmediatelyContinue(reopened, repo, streams)
            }
        } finally {
            withContext(Dispatchers.Main) { active?.viewModelScope?.coroutineContext?.job?.cancelAndJoin() }
            repo.searchIndexer.awaitPendingRequests()
            db.close()
            app.deleteDatabase(name)
            settings.selectProfile(previousProfile)
            settings.removeProfile(profile)
            NetworkRouting.save(previousRoute)
        }
    }

    private suspend fun stopAndImmediatelyContinue(vm: ChatViewModel, repo: ChatRepository, streams: SyntheticReplies) {
        val id = repo.createConversation(ConversationMode.CREATIVE, "DEEPSEEK", "deepseek-flash", title = "Fixture C")
        vm.openConversation(id)
        await("opened C") { !vm.switching && vm.currentConversationId == id }
        vm.send("fixture-turn-C")
        streams.c.text("C1")
        awaitPartial(vm, "C1")
        val replyId = vm.messages.last().id

        vm.stop()
        val stopped = vm.messages.last()
        assertEquals(MessageStatus.STOPPED, stopped.status)
        assertEquals("C1", stopped.content)
        assertTrue(vm.canContinue(stopped))
        vm.continueMessage(stopped)
        await("second request for C") { vm.isStreaming && streams.cRequests.get() == 2 }
        streams.cContinuation.text("C2")
        streams.cContinuation.finish()
        await("continued C finished") { !vm.isStreaming && vm.messages.last().status == MessageStatus.DONE }
        assertEquals(replyId, vm.messages.last().id)
        assertEquals("C1C2", vm.messages.last().content)
        await("continued C persisted on its original message") {
            val saved = repo.loadActivePath(id).last()
            saved.id == replyId && saved.status == MessageStatus.DONE && saved.content == "C1C2"
        }
        assertEquals(2, streams.cRequests.get())
    }

    private suspend fun awaitPartial(vm: ChatViewModel, text: String) {
        await("partial text $text") {
            assertNull("submit error", vm.banner)
            val message = vm.messages.lastOrNull()
            assertNull("stream error", message?.errorMessage)
            message?.content == text
        }
    }

    private suspend fun await(label: String, condition: suspend () -> Boolean) {
        val done = withTimeoutOrNull(12_000) {
            while (!condition()) delay(16)
            true
        }
        assertEquals(label, true, done)
    }

    /** Each OkHttp call reads its own controllable SSE body, including cancellation while awaiting a frame. */
    private class SyntheticReplies : Interceptor {
        val a = Turn()
        val b = Turn()
        val c = Turn()
        val cContinuation = Turn()
        val cRequests = AtomicInteger()

        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val body = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
            check(request.url.host == "synthetic.invalid")
            val turn = when {
                "fixture-turn-A" in body -> a
                "fixture-turn-B" in body -> b
                "fixture-turn-C" in body -> when (cRequests.incrementAndGet()) {
                    1 -> c
                    2 -> cContinuation
                    else -> error("Unexpected extra request for C")
                }
                else -> error("Unexpected synthetic turn")
            }
            val source = object : Source {
                private val pending = Buffer()
                override fun read(sink: Buffer, byteCount: Long): Long {
                    while (pending.exhausted()) {
                        if (chain.call().isCanceled()) {
                            turn.cancelObserved = true
                            return -1L
                        }
                        val frame = turn.frames.poll(30, TimeUnit.MILLISECONDS) ?: continue
                        pending.writeUtf8("data: $frame\n\n")
                    }
                    return pending.read(sink, byteCount)
                }
                override fun timeout() = Timeout.NONE
                override fun close() = Unit
            }
            return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(source.buffer().asResponseBody("text/event-stream".toMediaType())).build()
        }

        class Turn {
            @Volatile var cancelObserved = false
            val frames = LinkedBlockingQueue<String>().apply {
                add("""{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""")
            }
            fun text(value: String) {
                frames.add("""{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"$value"}}""")
            }
            fun finish() {
                frames.add("""{"type":"content_block_stop","index":0}""")
                frames.add("""{"type":"message_delta","delta":{"stop_reason":"end_turn"}}""")
                frames.add("""{"type":"message_stop"}""")
            }
        }
    }
}
