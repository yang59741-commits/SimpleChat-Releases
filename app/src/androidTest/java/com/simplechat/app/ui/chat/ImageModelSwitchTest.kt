package com.simplechat.app.ui.chat

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import android.util.Base64
import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.App
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.ChatRepository
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.media.MediaApi
import com.simplechat.app.media.MediaConfig
import com.simplechat.app.media.MediaConfigStore
import com.simplechat.app.medication.MedicationStore
import com.simplechat.app.memory.MemoryEngine
import com.simplechat.app.memory.MemoryStore
import com.simplechat.app.net.ApiStyle
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.ModelCatalog
import com.simplechat.app.net.NetworkRouting
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.SseClient
import com.simplechat.app.net.anthropic.AnthropicApi
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class ImageModelSwitchTest {
    @Test fun openAiModelSwitches() = exerciseSwitches(ApiStyle.OPENAI, ProviderKind.CUSTOM)
    @Test fun anthropicModelSwitches() = exerciseSwitches(ApiStyle.ANTHROPIC, ProviderKind.CUSTOM)
    @Test fun openAiBuiltInModelSwitches() = exerciseSwitches(ApiStyle.OPENAI, ProviderKind.OPENCODE_GO)
    @Test fun anthropicBuiltInModelSwitches() = exerciseSwitches(ApiStyle.ANTHROPIC, ProviderKind.OPENCODE_GO)

    private fun exerciseSwitches(style: ApiStyle, provider: ProviderKind) = runBlocking {
        val gateway = provider == ProviderKind.CUSTOM
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as App
        val name = "image-switch-" + UUID.randomUUID()
        val files = File(app.cacheDir, name).apply { mkdirs() }
        val prefs = mutableSetOf<String>()
        val context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir() = files
            override fun getSharedPreferences(key: String, mode: Int) =
                app.getSharedPreferences("$name-$key".also { prefs.add(it) }, mode)
        }
        val db = AppDatabase.build(app, "$name.db")
        val repo = ChatRepository(db, context)
        val settings = app.container.settingsStore
        val original = settings.flow.first()
        val route = NetworkRouting.flow.first()
        val profile = settings.addProfile("Image switch fixture", provider)
        val media = MediaConfigStore(context)
        val chatRequests = CopyOnWriteArrayList<JsonObject>()
        val visionRequests = CopyOnWriteArrayList<String>()
        val clientBuilder = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val payload = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
            val (type, response) = when (request.url.host) {
                "relay.invalid" -> {
                    visionRequests.add(payload)
                    val description = "fixture-relay-description-${visionRequests.size}"
                    "application/json" to """{"choices":[{"message":{"content":"$description"}}]}"""
                }
                "chat.invalid" -> {
                    chatRequests.add(Json.parseToJsonElement(payload).jsonObject)
                    val reply = "fixture-reply-${chatRequests.size}"
                    if (style == ApiStyle.OPENAI) {
                        check(request.url.encodedPath.endsWith("/chat/completions"))
                        val frame = """{"choices":[{"delta":{"content":"$reply"},"finish_reason":"stop"}]}"""
                        "text/event-stream" to "data: $frame\n\ndata: [DONE]\n\n"
                    } else {
                        check(request.url.encodedPath.endsWith("/messages"))
                        val frames = listOf(
                            """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
                            """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"$reply"}}""",
                            """{"type":"content_block_stop","index":0}""",
                            """{"type":"message_delta","delta":{"stop_reason":"end_turn"}}""",
                            """{"type":"message_stop"}""",
                        )
                        "text/event-stream" to frames.joinToString("") { "data: $it\n\n" }
                    }
                }
                "offline.invalid" -> {
                    visionRequests.add(payload)
                    throw java.io.IOException("fixture relay unavailable")
                }
                else -> error("Unexpected request to ${request.url.host}")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(response.toResponseBody(type.toMediaType())).build()
        }
        val client = clientBuilder.build()
        val json = ChatApi.defaultJson()
        val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json)
        var active: ChatViewModel? = null
        try {
            NetworkRouting.save(route.copy(chat = "SYSTEM", vision = "SYSTEM"))
            val native = ModelCatalog.find(provider, "kimi-k3")
            val text = ModelCatalog.find(provider, "deepseek-v4-pro")
            assertTrue(native.supportsVision)
            assertFalse(text.supportsVision)
            settings.saveProfileConnection(profile, "https://chat.invalid/v1", "fixture", native.id)
            settings.setProfileModels(profile, listOf(native.id, text.id))
            settings.setApiStyle(style.name)
            settings.setWebSearch(false)
            settings.setConversationSummaries(false)
            val conversation = repo.createConversation(ConversationMode.CREATIVE, provider.name, native.id, title = "Fixture")
            val first = image(Color.RED)
            val second = image(Color.BLUE)
            withContext(Dispatchers.Main) {
                val vm = ChatViewModel(api, settings, repo, "fixture", media, MemoryEngine(MemoryStore(context)),
                    app.container.imageGenerationController, MedicationStore(context), mediaApi = MediaApi(clientBuilder))
                active = vm
                await { vm.activeProfileId == profile && vm.settings.model.id == native.id && vm.apiStyle == style }
                vm.openConversation(conversation)
                await { !vm.switching && vm.currentConversationId == conversation }

                suspend fun awaitReply(turn: Int): String {
                    await {
                        val reply = vm.messages.lastOrNull()
                        assertNull(reply?.errorMessage)
                        vm.canSelectModel && reply?.content == "fixture-reply-$turn"
                    }
                    assertEquals(turn, chatRequests.size)
                    if (gateway) assertTrue("Unexpected vision request on turn $turn", visionRequests.isEmpty())
                    return chatRequests.last().getValue("messages").toString()
                }
                suspend fun send(turn: Int, attachments: List<Attachment> = emptyList()): String {
                    vm.send("fixture-question-$turn", attachments)
                    return awaitReply(turn)
                }
                assertTrue(send(1, listOf(first)).contains(first.data))
                val originalReply = vm.messages.last()
                vm.selectModel(profile, text)
                await { vm.canSelectModel && vm.settings.model.id == text.id }
                val followUp = send(2)
                assertTrue(followUp.contains("fixture-reply-1"))
                assertFalse(followUp.contains(first.data))
                assertTrue(visionRequests.isEmpty())

                media.save(MediaConfig(visionBaseUrl = "https://relay.invalid/v1", visionApiKey = "fixture"))
                val current = send(3, listOf(second))
                assertEquals(text.id, chatRequests.last().getValue("model").jsonPrimitive.content)
                assertFalse(current.contains(first.data))
                assertEquals(gateway, current.contains(second.data))
                assertEquals(!gateway, current.contains("fixture-relay-description-1"))
                if (!gateway) assertTrue(visionRequests.single().contains(second.data))
                vm.selectModel(profile, native)
                await { vm.canSelectModel && vm.settings.model.id == native.id }
                val resumed = send(4)
                assertEquals(!gateway, resumed.contains("fixture-relay-description-1"))
                assertFalse(resumed.contains(first.data))
                assertFalse(resumed.contains(second.data))
                if (!gateway) assertEquals(1, visionRequests.size)

                if (gateway) {
                    vm.regenerateWithModel(originalReply, profile, text)
                } else {
                    vm.selectModel(profile, text)
                    await { vm.canSelectModel && vm.settings.model.id == text.id }
                    vm.regenerate(originalReply)
                }
                val regenerated = awaitReply(5)
                assertTrue(regenerated.contains("fixture-question-1"))
                assertEquals(!gateway, regenerated.contains(originalReply.content))
                assertEquals(gateway, regenerated.contains(first.data))
                assertFalse(regenerated.contains(second.data))
                assertFalse(regenerated.contains("fixture-relay-description-1"))
                for (downstream in 2..4) {
                    assertFalse(regenerated.contains("fixture-question-$downstream"))
                    assertFalse(regenerated.contains("fixture-reply-$downstream"))
                }
                if (!gateway) assertEquals(1, visionRequests.size)
                assertEquals(text.id, chatRequests.last().getValue("model").jsonPrimitive.content)
                val newVersion = repo.loadActivePath(conversation).last()
                assertNotEquals(originalReply.id, newVersion.id)
                assertEquals(originalReply.parentId, newVersion.parentId)
                assertEquals(text.id, newVersion.model)

                if (gateway) {
                    assertEquals(native.id, vm.settings.model.id)
                    vm.selectModel(profile, text)
                    await { vm.canSelectModel && vm.settings.model.id == text.id }
                }
                val reattached = send(6, listOf(first))
                if (!gateway) {
                    assertEquals(2, visionRequests.size)
                    assertTrue(visionRequests.last().contains(first.data))
                    assertTrue(visionRequests.last().contains("fixture-question-6"))
                }
                assertTrue(reattached.contains("fixture-reply-5"))
                assertTrue(reattached.contains("fixture-question-6"))
                assertEquals(!gateway, reattached.contains("fixture-relay-description-2"))
                assertEquals(gateway, reattached.contains(first.data))
                if (gateway) assertEquals(reattached.indexOf(first.data), reattached.lastIndexOf(first.data))

                // A previous assistant illustration is optional context for a text-only follow-up.
                val artChat = repo.createConversation(ConversationMode.CREATIVE, provider.name, text.id, title = "Art fixture")
                val artUser = repo.appendUserMessage(artChat, "Fixture picture")
                val artReply = repo.beginAssistantMessage(artChat, artUser.id)
                repo.applyImageGeneration(com.simplechat.app.media.ImageGeneration(
                    prompt = "Sketch of a lighthouse", sourceConversationId = artChat, sourceMessageId = artUser.id,
                    resultMessageId = artReply, image = first, status = com.simplechat.app.media.ImageGenerationStatus.SUCCEEDED,
                ))
                media.save(MediaConfig())
                vm.openConversation(artChat)
                await { !vm.switching && vm.messages.lastOrNull()?.id == artReply }
                val withoutRelay = send(7)
                assertTrue(withoutRelay.contains("Sketch of a lighthouse"))
                assertEquals(gateway, withoutRelay.contains(first.data))
                if (!gateway) assertEquals(2, visionRequests.size)

                media.save(MediaConfig(visionBaseUrl = "https://offline.invalid/v1", visionApiKey = "fixture"))
                val offline = send(8)
                assertTrue(offline.contains("fixture-question-8"))
                assertEquals(gateway, offline.contains(first.data))
                if (!gateway) assertTrue(visionRequests.size > 2)
                vm.selectModel(profile, native)
                await { vm.canSelectModel && vm.settings.model.id == native.id }
                assertTrue(send(9).contains(first.data))
            }
        } finally {
            withContext(Dispatchers.Main) { active?.viewModelScope?.coroutineContext?.job?.cancelAndJoin() }
            settings.selectProfile(original.activeProfileId)
            settings.removeProfile(profile)
            settings.setWebSearch(original.webSearch)
            settings.setConversationSummaries(original.conversationSummaries)
            NetworkRouting.save(route)
            repo.searchIndexer.awaitPendingRequests()
            db.close()
            app.deleteDatabase("$name.db")
            prefs.forEach { app.deleteSharedPreferences(it) }
            files.deleteRecursively()
        }
    }

    private suspend fun await(condition: () -> Boolean) = withTimeout(12_000) {
        while (!condition()) delay(16)
    }

    private fun image(color: Int): Attachment {
        val bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        val data = ByteArrayOutputStream().use { output ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
            Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
        }
        bitmap.recycle()
        return Attachment(Attachment.Kind.IMAGE, "fixture.png", "image/png", data, 2, 2)
    }
}
