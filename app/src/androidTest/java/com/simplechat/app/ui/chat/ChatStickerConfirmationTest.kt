package com.simplechat.app.ui.chat

import android.content.Context
import android.content.ContextWrapper
import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.App
import com.simplechat.app.data.AttachmentFiles
import com.simplechat.app.data.BranchLabelStore
import com.simplechat.app.data.ChatRepository
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.media.ImageGenerationController
import com.simplechat.app.media.ImageGenerationStatus
import com.simplechat.app.media.ImageHistoryStore
import com.simplechat.app.media.MediaConfig
import com.simplechat.app.media.MediaConfigStore
import com.simplechat.app.media.loadChatStickerReference
import com.simplechat.app.medication.MedicationStore
import com.simplechat.app.memory.MemoryEngine
import com.simplechat.app.memory.MemoryStore
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.NetworkRouting
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.SseClient
import com.simplechat.app.net.anthropic.AnthropicApi
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatStickerConfirmationTest {
    @Test fun cancellationNeverDrawsAndConfirmationDrawsOnceInTheSameReply() = withStickerChat { vm, conversation, draws, library, repo ->
        suspend fun waitForOffer(): String {
            await {
                assertNull(vm.banner)
                assertNull(vm.messages.lastOrNull()?.errorMessage)
                !vm.isStreaming && vm.pendingSticker != null
            }
            val offer = requireNotNull(vm.pendingSticker)
            assertEquals(vm.messages.last().id, offer.replyMessageId)
            assertEquals("挥手", offer.stickerLabel)
            assertEquals(0, draws.get())
            assertTrue(library.read().isEmpty())
            return offer.replyMessageId
        }
        vm.send("要是有张笑着挥挥手的就好了")
        val ignored = waitForOffer()
        vm.send("帮我画一个挥手打招呼的表情包")
        val cancelled = waitForOffer()
        assertTrue(ignored != cancelled)
        vm.confirmPendingImageProposal(ignored)
        vm.dismissPendingImageProposal(cancelled)
        assertNull(vm.pendingSticker)
        vm.confirmPendingImageProposal(cancelled)
        vm.send("帮我画一张挥手的表情包")
        val accepted = waitForOffer()
        vm.confirmPendingImageProposal(accepted)
        vm.confirmPendingImageProposal(accepted)
        await {
            val msg = vm.messages.last()
            msg.imageGeneration?.status == ImageGenerationStatus.SUCCEEDED && msg.attachments.size == 1
        }
        assertNull(vm.pendingSticker)
        assertTrue(vm.messages.last().imageGeneration!!.isChatSticker)
        assertEquals("挥手", library.read().single().label)
        assertEquals(1, draws.get())
        val path = repo.loadActivePath(conversation)
        assertTrue(path.single { it.id == ignored }.attachments.isEmpty())
        assertTrue(path.single { it.id == cancelled }.attachments.isEmpty())
        val last = path.last()
        assertEquals(accepted, last.id)
        assertEquals("等你决定。", last.content)
        assertEquals(1, last.attachments.size)
    }

    @Test fun barKeepsKeyboardAndDraftWhileOfferingBothChoices() = withStickerChat { vm, conversation, draws, library, _ ->
        withContext(Dispatchers.IO) { StickerConfirmationBarUiTest().exercise(vm, conversation) }
        await { vm.messages.last().imageGeneration?.status == ImageGenerationStatus.SUCCEEDED }
        assertEquals("挥手", library.read().single().label)
        assertEquals(1, draws.get())
    }

    @Test fun tuningDoesNotOpenAPreviouslyHiddenChatKeyboard() = withStickerChat { vm, _, draws, _, _ ->
        withContext(Dispatchers.IO) { StickerConfirmationBarUiTest().exerciseWithKeyboardHidden(vm) }
        assertEquals(0, draws.get())
    }

    private fun withStickerChat(
        exercise: suspend (ChatViewModel, String, AtomicInteger, CustomStickerStore, ChatRepository) -> Unit,
    ) = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as App
        val name = "sticker-confirm-${UUID.randomUUID()}"
        val files = File(app.cacheDir, name).apply { mkdirs() }
        val prefs = mutableSetOf<String>()
        val sandbox = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir() = files
            override fun getSharedPreferences(key: String, mode: Int) =
                app.getSharedPreferences("$name-$key".also { prefs.add(it) }, mode)
        }
        val db = AppDatabase.build(app, name)
        val repo = ChatRepository(db, sandbox)
        val memory = MemoryStore(sandbox)
        val settings = app.container.settingsStore
        val previous = settings.flow.first()
        val routing = NetworkRouting.flow.first()
        val profile = settings.addProfile("Sticker confirmation fixture", ProviderKind.CUSTOM)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val originalStickers = AlieStickers.customFlow.value
        val library = CustomStickerStore(sandbox)
        val draws = AtomicInteger()
        val images = ImageGenerationController(
            ImageHistoryStore(files), scope, { MediaConfig() },
            { AttachmentFiles.materialize(sandbox, it) },
            generateWithOptions = { _, _, references, _ ->
                draws.incrementAndGet()
                assertEquals(
                    listOf("alie_confused.webp", "alie_happy.webp", "alie_cheer.webp", "alie_ok.webp", "alie_hug.webp"),
                    references.map { it.name },
                )
                loadChatStickerReference(app.assets, "alie_happy", asPng = true)
            },
            onChanged = repo::applyImageGeneration,
            saveChatSticker = { image, label -> library.saveChatSticker(sandbox, image, label) },
        )
        var active: ChatViewModel? = null
        try {
            NetworkRouting.save(routing.copy(chat = "SYSTEM"))
            val model = "deepseek-v4-pro"
            settings.saveProfileConnection(profile, "https://fixture.invalid/v1", "fixture", model)
            settings.setApiStyle("OPENAI")
            settings.setWebSearch(false)
            settings.setAssistantStickersEnabled(true)
            settings.setConversationSummaries(false)
            val conversation = repo.createConversation(ConversationMode.CREATIVE, "CUSTOM", model, title = "Fixture")

            fun stream(delta: JSONObject, reason: String): String {
                val choice = JSONObject().put("delta", delta).put("finish_reason", reason)
                return "data: " + JSONObject().put("choices", JSONArray().put(choice)) + "\n\ndata: [DONE]\n\n"
            }
            fun call(tool: String, arguments: String): String {
                val function = JSONObject().put("name", tool).put("arguments", arguments)
                val toolCall = JSONObject().put("index", 0).put("id", tool).put("type", "function").put("function", function)
                return stream(JSONObject().put("tool_calls", JSONArray().put(toolCall)), "tool_calls")
            }
            val round = AtomicInteger()
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val req = chain.request()
                check(req.url.host == "fixture.invalid")
                val wire = JSONObject(Buffer().also { req.body!!.writeTo(it) }.readUtf8())
                val messages = wire.getJSONArray("messages")
                val frames = when (val step = round.incrementAndGet()) {
                    1, 3, 5 -> {
                        val implicit = step == 1
                        val tool = if (implicit) "propose_chat_sticker" else "generate_image"
                        check(wire.getJSONArray("tools").toString().contains(tool))
                        val args = JSONObject().put("prompt", "笑着挥手")
                            .put(if (implicit) "label" else "sticker_label", "挥手")
                        call(tool, args.toString())
                    }
                    2, 4, 6 -> {
                        check(messages.getJSONObject(messages.length() - 1).getString("content").contains("pending_confirmation"))
                        stream(JSONObject().put("content", "等你决定。"), "stop")
                    }
                    else -> error("Unexpected request $step")
                }
                Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                    .body(frames.toResponseBody("text/event-stream".toMediaType())).build()
            }.build()
            val json = ChatApi.defaultJson()
            val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json)
            withContext(Dispatchers.Main) {
                val vm = ChatViewModel(
                    api, settings, repo, "fixture", MediaConfigStore(sandbox), MemoryEngine(memory),
                    images, MedicationStore(sandbox),
                    stickerLoader = { id, png -> loadChatStickerReference(app.assets, id, png) },
                    branchLabelStore = BranchLabelStore(sandbox), memoryStore = memory,
                ).also { active = it }
                await { vm.activeProfileId == profile && vm.settings.model.id == model }
                vm.openConversation(conversation)
                await { !vm.switching && vm.currentConversationId == conversation }
                exercise(vm, conversation, draws, library, repo)
            }
        } finally {
            scope.coroutineContext.job.cancelAndJoin()
            AlieStickers.setCustomStickers(originalStickers)
            settings.setAssistantStickersEnabled(previous.assistantStickersEnabled)
            withContext(Dispatchers.Main) { active?.viewModelScope?.coroutineContext?.job?.cancelAndJoin() }
            settings.selectProfile(previous.activeProfileId)
            settings.removeProfile(profile)
            settings.setWebSearch(previous.webSearch)
            settings.setConversationSummaries(previous.conversationSummaries)
            NetworkRouting.save(routing)
            repo.searchIndexer.awaitPendingRequests()
            db.close()
            app.deleteDatabase(name)
            prefs.forEach { app.deleteSharedPreferences(it) }
            files.deleteRecursively()
        }
    }

    private suspend fun await(condition: suspend () -> Boolean) = withTimeout(12_000) {
        while (!condition()) delay(16)
    }
}
