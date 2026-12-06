package com.simplechat.app.ui.chat

import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.App
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.ChatRepository
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.SseClient
import com.simplechat.app.net.anthropic.AnthropicApi
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RealtimeConversationBindingTest {
    @Test
    fun endingACallCancelsItsPhotoBeforeAnotherCallCanReceiveTheResult() = withFixture { vm, repo, db ->
        val a = repo.createConversation(ConversationMode.CREATIVE, "DEEPSEEK", "test", title = "A")
        val b = repo.createConversation(ConversationMode.CREATIVE, "DEEPSEEK", "test", title = "B")
        open(vm, a)
        val first = vm.prepareRealtimeSession("Test assistant")
        val started = CompletableDeferred<Unit>()
        val description = CompletableDeferred<String>()
        val stopped = CompletableDeferred<Unit>()
        val attachment = Attachment(Attachment.Kind.IMAGE, "fixture.jpg", "image/jpeg", data = "AA==")
        first.launchPhoto {
            try {
                started.complete(Unit)
                first.recordImageTurn(attachment, "photo", description.await())
            } finally {
                stopped.complete(Unit)
            }
        }
        started.await()
        first.finish()
        open(vm, b)
        val second = vm.prepareRealtimeSession("Test assistant")
        assertTrue(first.callId != second.callId)
        description.complete("late observation")
        await("previous call cancelled its in-flight image") { stopped.isCompleted }
        assertNull(first.recordImageTurn(attachment, "photo", "late observation"))
        assertEquals(0, db.messageDao().countFor(a))
        assertEquals(0, db.messageDao().countFor(b))
        second.finish()
    }

    @Test
    fun photoReplyUsesTheLabeledVisualDescriptionInsteadOfTheEarlierUnansweredQuestion() = withFixture { vm, repo, _ ->
        val id = repo.createConversation(ConversationMode.CREATIVE, "DEEPSEEK", "test", title = "Voice photo")
        open(vm, id)
        val call = vm.prepareRealtimeSession("Test assistant")
        try {
            val turnIds = mutableMapOf<Pair<MessageRole, String>, String>()
            call.recordTurn(MessageRole.USER, "earlier", "What time is it?", false, null, turnIds)
            await("earlier speech saved before the photo") { repo.loadActivePath(id).size == 1 }

            val image = Attachment(
                Attachment.Kind.IMAGE, "fixture.png", "image/png",
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGP4H2oMAAPeAYg+TNG3AAAAAElFTkSuQmCC",
                1, 1,
            )
            val caption = "拍给助手看的照片"
            val observation = "桌上有一只蓝色杯子"
            val photo = requireNotNull(call.recordImageTurn(image, caption, observation))
            val answer = "蓝色杯子在桌上。"
            call.recordTurn(MessageRole.ASSISTANT, "visual-reply", answer, false, photo.id, turnIds)
            await("photo reply available for reconnect") { call.currentHistory().lastOrNull()?.text == answer }

            val pair = call.currentHistory().takeLast(2)
            assertEquals(listOf("user", "assistant"), pair.map { it.role })
            assertEquals(listOf("$caption\n（画面描述：$observation）", answer), pair.map { it.text })
            val saved = repo.loadActivePath(id)
            assertEquals(listOf("What time is it?", pair.first().text, answer), saved.map { it.content })
            assertEquals(photo.id, saved.last().parentId)
        } finally {
            call.finish()
        }
    }

    @Test
    fun correctionsAndRepliesStayInTheConversationThatStartedTheCall() = withFixture { vm, repo, db ->
        val a = repo.createConversation(ConversationMode.CREATIVE, "DEEPSEEK", "test", title = "A")
        val b = repo.createConversation(ConversationMode.CREATIVE, "DEEPSEEK", "test", title = "B")
        open(vm, a)
        val call = vm.prepareRealtimeSession("Test assistant")
        open(vm, b)

        val ids = mutableMapOf<Pair<MessageRole, String>, String>()
        call.recordTurn(MessageRole.USER, "q", "first", false, null, ids)
        call.recordTurn(MessageRole.ASSISTANT, "r", "partial", true, "q", ids)
        await("initial turn and interrupted reply persisted in A") {
            repo.loadActivePath(a).lastOrNull()?.status == MessageStatus.STOPPED
        }
        val original = repo.loadActivePath(a)
        call.recordTurn(MessageRole.USER, "q", "corrected", false, null, ids)
        call.recordTurn(MessageRole.ASSISTANT, "r", "final", false, "q", ids)
        call.finish()
        await("both corrections persisted") {
            repo.loadActivePath(a).map { it.content } == listOf("corrected", "final")
        }

        val saved = repo.loadActivePath(a)
        assertEquals(original.map { it.id }, saved.map { it.id })
        assertEquals(listOf(MessageRole.USER, MessageRole.ASSISTANT), saved.map { it.role })
        assertEquals(saved.first().id, saved.last().parentId)
        assertEquals(MessageStatus.DONE, saved.last().status)
        assertEquals(2, db.messageDao().countFor(a))
        assertEquals(0, db.messageDao().countFor(b))
        assertEquals(b, vm.currentConversationId)
        assertTrue(vm.messages.isEmpty())
    }

    @Test
    fun callFromAnUnsavedChatKeepsItsOwnConversationAfterSwitchingAway() = withFixture { vm, repo, db ->
        val b = repo.createConversation(ConversationMode.CREATIVE, "DEEPSEEK", "test", title = "B")
        open(vm, b)
        vm.newConversation()
        assertNull(vm.currentConversationId)
        assertEquals(1, repo.conversationCount())
        val call = vm.prepareRealtimeSession("Test assistant")
        open(vm, b)

        val ids = mutableMapOf<Pair<MessageRole, String>, String>()
        call.recordTurn(MessageRole.USER, "q", "hello", false, null, ids)
        call.recordTurn(MessageRole.ASSISTANT, "r", "hi", false, "q", ids)
        call.finish()
        await("both turns persisted to the call's new conversation") {
            val own = db.conversationDao().getAllRaw().singleOrNull { it.id != b }
            own != null && db.messageDao().countFor(own.id) == 2
        }

        val own = db.conversationDao().getAllRaw().single { it.id != b }
        val saved = repo.loadActivePath(own.id)
        assertEquals(listOf("hello", "hi"), saved.map { it.content })
        assertEquals(saved.first().id, saved.last().parentId)
        assertEquals(0, db.messageDao().countFor(b))
        assertEquals(b, vm.currentConversationId)
        assertTrue(vm.messages.isEmpty())
    }

    private fun withFixture(test: suspend (ChatViewModel, ChatRepository, AppDatabase) -> Unit) = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as App
        val container = app.container
        val name = "test-realtime-binding-${UUID.randomUUID()}.db"
        val db = AppDatabase.build(app, name)
        val repo = ChatRepository(db, app)
        val client = OkHttpClient.Builder().addInterceptor { throw IOException("Offline test") }.build()
        val json = ChatApi.defaultJson()
        val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json)
        try {
            withContext(Dispatchers.Main) {
                val vm = ChatViewModel(api, container.settingsStore, repo, "test", container.mediaConfigStore,
                    container.memoryEngine, container.imageGenerationController, container.medicationStore)
                try {
                    test(vm, repo, db)
                } finally {
                    vm.viewModelScope.coroutineContext.job.cancelAndJoin()
                }
            }
        } finally {
            repo.searchIndexer.awaitPendingRequests()
            db.close()
            app.deleteDatabase(name)
        }
    }

    private suspend fun open(vm: ChatViewModel, id: String) {
        vm.openConversation(id)
        await("opened $id") { !vm.switching && vm.currentConversationId == id }
    }

    private suspend fun await(label: String, condition: suspend () -> Boolean) {
        val done = withTimeoutOrNull(12_000) {
            while (!condition()) delay(16)
            true
        }
        assertEquals(label, true, done)
    }
}
