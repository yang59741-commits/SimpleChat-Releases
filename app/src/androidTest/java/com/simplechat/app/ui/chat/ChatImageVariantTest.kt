package com.simplechat.app.ui.chat

import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.App
import com.simplechat.app.balance.ImageUsageEntry
import com.simplechat.app.balance.TokenLedgerStore
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.AttachmentFiles
import com.simplechat.app.data.ChatDraft
import com.simplechat.app.data.ChatRepository
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.db.DraftEntity
import com.simplechat.app.media.ImageGeneration
import com.simplechat.app.media.ImageGenerationController
import com.simplechat.app.media.ImageGenerationStatus
import com.simplechat.app.media.ImageHistoryStore
import com.simplechat.app.media.MediaApi
import com.simplechat.app.media.MediaConfig
import com.simplechat.app.media.MediaConfigStore
import com.simplechat.app.medication.MedicationStore
import com.simplechat.app.memory.MemoryEngine
import com.simplechat.app.memory.MemoryStore
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.SseClient
import com.simplechat.app.net.anthropic.AnthropicApi
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArraySet
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test

class ChatImageVariantTest {
    @Test fun editingAndRetryingChatArtworkFinishSiblingRepliesAndRetainChatBilling() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as App
        val name = "variant-${UUID.randomUUID()}"
        val files = File(app.cacheDir, name).apply { check(mkdirs()) }
        val prefs = CopyOnWriteArraySet<String>()
        val context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir() = files
            override fun getSharedPreferences(key: String, mode: Int) =
                app.getSharedPreferences("$name-$key".also { prefs.add(it) }, mode)
        }
        val db = AppDatabase.build(app, "$name.db")
        val repo = ChatRepository(db, context)
        val ledger = TokenLedgerStore(context)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val fixture = Attachment(Attachment.Kind.IMAGE, "fixture.png", "image/png",
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGNQcGgAAAFkAOHHE8n2AAAAAElFTkSuQmCC",
            width = 1, height = 1)
        val controller = ImageGenerationController(
            historyStore = ImageHistoryStore(files), scope = scope, config = { MediaConfig() },
            materialize = { AttachmentFiles.materialize(context, it) },
            generateWithOptions = { _, _, _, _ -> fixture },
            onChanged = { repo.applyImageGeneration(it) },
            onSucceeded = { record ->
                ledger.appendImage(ImageUsageEntry(id = record.id, model = record.imageModel,
                    source = record.usageSource, createdAt = record.createdAt))
            },
        )
        val http = OkHttpClient.Builder().addInterceptor { error("Unexpected HTTP request") }
        val client = http.build()
        val json = ChatApi.defaultJson()
        val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json)
        var active: ChatViewModel? = null
        try {
            val conversation = repo.createConversation(ConversationMode.CREATIVE, "DEEPSEEK", "deepseek-flash", title = "Fixture")
            val user = repo.appendUserMessage(conversation, "Draw a dot")
            val originalReply = repo.beginAssistantMessage(conversation, user.id)
            controller.awaitReady()
            val original = controller.await(controller.submit("original", sourceConversationId = conversation,
                sourceMessageId = user.id, resultMessageId = originalReply, managedReply = false, usageSource = "chat"))
            assertEquals(ImageGenerationStatus.SUCCEEDED, original.status)
            val body = "The original chat explanation."
            repo.finishMessage(originalReply, body, null, MessageStatus.DONE, conversationId = conversation, unseen = false)
            withContext(Dispatchers.Main) {
                val vm = ChatViewModel(api, app.container.settingsStore, repo, "fixture", MediaConfigStore(context),
                    MemoryEngine(MemoryStore(context)), controller, MedicationStore(context), mediaApi = MediaApi(http))
                active = vm
                vm.openConversation(conversation)
                withTimeout(10_000) {
                    while (vm.switching || vm.messages.lastOrNull()?.id != originalReply) delay(16)
                }
                val seen = mutableSetOf(originalReply)
                suspend fun awaitSibling(prompt: String): ImageGeneration = withTimeout(10_000) {
                    var reply = vm.messages.last()
                    while (reply.id in seen || reply.role != MessageRole.ASSISTANT ||
                        reply.status != MessageStatus.DONE || reply.attachments.isEmpty() ||
                        reply.imageGeneration?.status != ImageGenerationStatus.SUCCEEDED || !vm.canGenerateImage) {
                        delay(16)
                        reply = vm.messages.last()
                    }
                    assertEquals(user.id, reply.parentId)
                    val record = requireNotNull(reply.imageGeneration)
                    controller.await(record.id)
                    assertEquals(prompt, record.prompt)
                    val persisted = repo.loadActivePath(conversation).last()
                    assertEquals(reply.id, persisted.id)
                    assertEquals(MessageStatus.DONE, persisted.status)
                    assertEquals(user.id, persisted.parentId)
                    assertEquals("generated-${record.id}", persisted.attachments.single().name)
                    assertEquals(fixture.data, repo.materialize(persisted.attachments).single().data)
                    assertEquals(persisted.attachments, reply.attachments)
                    assertTrue(record.managedReply)
                    assertEquals("chat", ledger.readImagesSince(0).single { it.id == record.id }.source)
                    seen += reply.id
                    record
                }
                assertTrue(vm.submitInlineImageEdit(original, requireNotNull(original.image), "edit the dot"))
                awaitSibling("edit the dot")
                vm.retryImageGeneration(original)
                val activeVersion = awaitSibling("original")
                assertEquals(3, seen.size)
                assertEquals(body, db.messageDao().findById(originalReply)?.content)
                assertEquals(fixture.data, repo.materialize(repo.messageAttachments(originalReply)).single().data)

                suspend fun awaitDrawing(matches: (ImageGeneration) -> Boolean): ImageGeneration {
                    val request = controller.state.first { it.records.any(matches) }.records.single(matches)
                    val result = controller.await(request.id)
                    assertEquals(ImageGenerationStatus.SUCCEEDED, result.status)
                    while (!vm.canGenerateImage) delay(16)
                    return result
                }
                suspend fun assertPath(ids: List<String>) {
                    assertEquals(ids, repo.loadActivePath(conversation).map { it.id })
                    assertEquals(ids, vm.messages.map { it.id })
                }
                suspend fun continueFrom(record: ImageGeneration) {
                    val result = CompletableDeferred<String?>()
                    vm.continueFromStudioImage(record) { result.complete(it) }
                    assertNull(result.await())
                }

                withTimeout(15_000) {
                    assertTrue(vm.generateImage("a second drawing"))
                    val second = awaitDrawing { it.sourceMessageId != user.id }
                    assertFalse(vm.currentConversationIsImageChat)
                    assertEquals(false, repo.findConversation(conversation)?.imageChat)
                    val originalPath = listOf(
                        user.id, activeVersion.resultMessageId, second.sourceMessageId, second.resultMessageId,
                    )
                    assertPath(originalPath)

                    // Redrawing the first prompt in Painting must not hide the later turn in chat.
                    val submitted = CompletableDeferred<String?>()
                    assertTrue(vm.retryImageGenerationInPlace(
                        original,
                        onSubmitted = { submitted.complete(null) },
                        onSubmissionError = { submitted.complete(it) },
                    ))
                    assertNull(submitted.await())
                    val preview = awaitDrawing { it.sourceMessageId == user.id && it.resultMessageId !in seen }
                    assertPath(originalPath)

                    continueFrom(preview)
                    assertPath(listOf(user.id, preview.resultMessageId))
                    // Reopening the second drawing must select its ancestor too.
                    continueFrom(second)
                    assertPath(originalPath)
                }

                withTimeout(15_000) {
                    vm.newConversation()
                    val key = DraftEntity.NewConversation
                    val note = Attachment(Attachment.Kind.TEXT, "draft.txt", "text/plain", "unsent")
                    val draft = ChatDraft("Keep this in chat", listOf(note))
                    suspend fun awaitDraft(expected: ChatDraft) {
                        while (repo.draftStore.load(key) != expected) {
                            Snapshot.sendApplyNotifications()
                            delay(16)
                        }
                        val composer = vm.composerFor(key)
                        assertEquals(expected.text, composer.input.value)
                        assertEquals(expected.attachments, composer.pending.value)
                    }
                    val title = "Unsent chat"
                    vm.renameCurrentConversation(title)
                    vm.insertSharedContent(vm.composerFor(key), draft.text, draft.attachments)
                    awaitDraft(draft)
                    assertEquals(title, repo.findDraftTitle(key))

                    val prompt = "First drawing in a fresh studio conversation"
                    assertTrue(vm.generateImage(prompt))
                    val drawing = awaitDrawing { it.prompt == prompt }
                    val studioId = drawing.sourceConversationId
                    assertEquals(studioId, vm.currentConversationId)
                    assertTrue(vm.currentConversationIsImageChat)
                    assertEquals(true, repo.findConversation(studioId)?.imageChat)
                    assertEquals(ChatDraft(), repo.draftStore.load(studioId))
                    assertEquals(draft, repo.draftStore.load(key))

                    vm.insertSharedContentIntoNewChat("", listOf(fixture))
                    val withArtwork = draft.copy(attachments = listOf(note, fixture))
                    awaitDraft(withArtwork)
                    assertNull(vm.currentConversationId)
                    assertFalse(vm.currentConversationIsImageChat)
                    assertEquals(title, vm.currentConversationTitle)
                    assertEquals(title, repo.findDraftTitle(key))

                    // The next submission waits for this lookup. A stale selection would change its source.
                    vm.openStudioConversation(studioId)
                    assertTrue(vm.hasPendingConversationNavigation)
                    vm.cancelPendingStudioOpen()
                    assertFalse(vm.hasPendingConversationNavigation)

                    // Force a non-chat notification exit before Room has classified the first turn.
                    val interruptedPrompt = "Leave while the first request is being stored"
                    assertTrue(vm.generateImage(interruptedPrompt, onConversationCreated = {
                        assertTrue(vm.startingStudioConversation)
                        vm.newConversation()
                    }))
                    val background = awaitDrawing { it.prompt == interruptedPrompt }
                    while (vm.hasPendingConversationNavigation) delay(16)
                    assertEquals(true, repo.findConversation(background.sourceConversationId)?.imageChat)
                    assertNull(vm.currentConversationId)
                    awaitDraft(withArtwork)
                }
            }
        } finally {
            withContext(Dispatchers.Main) { active?.viewModelScope?.coroutineContext?.job?.cancelAndJoin() }
            scope.coroutineContext.job.cancelAndJoin()
            repo.searchIndexer.awaitPendingRequests()
            db.close()
            app.deleteDatabase("$name.db")
            prefs.forEach { app.deleteSharedPreferences(it) }
            files.deleteRecursively()
        }
    }
}
