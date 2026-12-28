package com.simplechat.app.ui.chat

import com.simplechat.app.stickers.StickerPart
import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.App
import com.simplechat.app.data.ChatRepository
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.net.ApiStyle
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.NetworkRouting
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.SseClient
import com.simplechat.app.net.anthropic.AnthropicApi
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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class StickerConversationTest {
    @Test
    fun stickersRoundTripAndRespectTheAssistantSwitchAcrossProtocolsAndConversations() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as App
        val container = app.container
        val settings = container.settingsStore
        val previous = settings.flow.first()
        val previousRoute = NetworkRouting.flow.first()
        val dbName = "test-stickers-${UUID.randomUUID()}.db"
        val db = AppDatabase.build(app, dbName)
        val repo = ChatRepository(db, app)
        val profile = settings.addProfile("Offline sticker test", ProviderKind.DEEPSEEK)
        val history = mutableMapOf<String, String>()
        try {
            NetworkRouting.save(previousRoute.copy(chat = "SYSTEM"))
            settings.saveProfileConnection(profile, "https://stickers.invalid", "synthetic-key", "deepseek-flash")
            settings.setConversationSummaries(false)
            settings.setWebSearch(false)
            for (style in listOf(ApiStyle.OPENAI, ApiStyle.ANTHROPIC)) {
                settings.setApiStyle(style.name)
                for (enabled in listOf(true, false)) {
                    settings.setAssistantStickersEnabled(enabled)
                    val stream = SplitStickerStream(style)
                    val client = OkHttpClient.Builder().addInterceptor(stream).build()
                    val json = ChatApi.defaultJson()
                    val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json)
                    val id = repo.createConversation(ConversationMode.CREATIVE, "DEEPSEEK", "deepseek-flash",
                        title = "Sticker test ${style.name} $enabled")
                    withContext(Dispatchers.Main) {
                        val vm = ChatViewModel(api, settings, repo, "test", container.mediaConfigStore,
                            container.memoryEngine, container.imageGenerationController, container.medicationStore)
                        try {
                            await { vm.activeProfileId == profile && vm.apiStyle == style && vm.assistantStickersEnabled == enabled }
                            vm.setChatVisible(true)
                            vm.openConversation(id)
                            await { !vm.switching && vm.currentConversationId == id }
                            vm.send("[[sticker:alie_hug]]")
                            await {
                                assertNull(vm.banner)
                                val reply = vm.messages.lastOrNull()
                                assertNull(reply?.errorMessage)
                                reply?.role == MessageRole.ASSISTANT && reply.content.startsWith("Hi")
                            }
                            val first = vm.messages.last().content
                            assertEquals(listOf(StickerPart.Text("Hi")), AlieStickers.parse(first, streaming = true).parts)
                            if (!enabled) assertEquals("Hi", first)
                            stream.assertRequest(enabled)
                            stream.release()
                            await { !vm.isStreaming && vm.messages.lastOrNull()?.status == MessageStatus.DONE }
                            val path = repo.loadActivePath(id)
                            val user = path.single { it.role == MessageRole.USER }
                            assertEquals("[[sticker:alie_hug]]", user.content)
                            assertTrue(user.attachments.isEmpty())
                            val expected = if (enabled) "Hi[[sticker:alie_ok]]" else "Hi"
                            assertEquals(expected, path.last().content)
                            val trailing = AlieStickers.parse(vm.messages.last().content).trailing.map { it.id }
                            assertEquals(if (enabled) listOf("alie_ok") else emptyList<String>(), trailing)
                            history[id] = expected
                            // Reopen previous turns under the current preference. Old replies retain their original stickers.
                            for ((oldId, oldReply) in history.filterKeys { it != id }) {
                                vm.openConversation(oldId)
                                await { !vm.switching && vm.currentConversationId == oldId }
                                assertEquals(oldReply, vm.messages.last().content)
                            }
                        } finally {
                            stream.release()
                            vm.viewModelScope.coroutineContext.job.cancelAndJoin()
                        }
                    }
                }
            }
        } finally {
            db.close()
            app.deleteDatabase(dbName)
            settings.setAssistantStickersEnabled(previous.assistantStickersEnabled)
            settings.setConversationSummaries(previous.conversationSummaries)
            settings.setWebSearch(previous.webSearch)
            settings.selectProfile(previous.activeProfileId)
            settings.removeProfile(profile)
            NetworkRouting.save(previousRoute)
        }
    }

    private suspend fun await(condition: () -> Boolean) = withTimeout(15_000) {
        while (!condition()) delay(16)
    }

    /** Hold the transport after a partial tag until the test observes what the streaming UI received. */
    private class SplitStickerStream(private val style: ApiStyle) : Interceptor {
        private val resume = CountDownLatch(1)
        @Volatile private var requestBody: JsonObject? = null

        fun release() = resume.countDown()

        fun assertRequest(stickersEnabled: Boolean) {
            val body = requireNotNull(requestBody)
            val messages = body.getValue("messages").jsonArray.map { it.jsonObject }
            val user = messages.single { it.getValue("role").jsonPrimitive.content == "user" }
            // A reminder may precede the actual message in a separate text block.
            fun textBlocks(content: JsonElement): List<String> = when (content) {
                is JsonArray -> content.map { block ->
                    assertEquals("text", block.jsonObject.getValue("type").jsonPrimitive.content)
                    block.jsonObject.getValue("text").jsonPrimitive.content
                }
                else -> listOf(content.jsonPrimitive.content)
            }
            fun plainText(content: JsonElement) = textBlocks(content).joinToString("")
            val userBlocks = textBlocks(user.getValue("content"))
            val expected = if (stickersEnabled) "[[sticker:alie_hug]]" else "（发送了「抱抱」表情）"
            assertEquals(1, userBlocks.count { it.substringBefore("\n\n【本轮应用背景】") == expected })
            assertFalse(userBlocks.any { it.contains("[表情：") })
            if (!stickersEnabled) assertFalse(userBlocks.any { it.contains("[[sticker:") })
            val system = if (style == ApiStyle.OPENAI) {
                messages.filter { it["role"]?.jsonPrimitive?.content == "system" }
                    .joinToString("\n") { plainText(it.getValue("content")) }
            } else plainText(body.getValue("system"))
            assertTrue(AlieStickers.systemInstruction(stickersEnabled) in system)
            assertEquals(stickersEnabled, "alie_hug" in system)
        }

        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            check(request.url.host == "stickers.invalid")
            val anthropic = style == ApiStyle.ANTHROPIC
            check(request.url.encodedPath.endsWith(if (anthropic) "/messages" else "/chat/completions"))
            val body = Buffer().also { requireNotNull(request.body).writeTo(it) }
            requestBody = Json.parseToJsonElement(body.readUtf8()).jsonObject
            fun delta(chunk: String): String = if (anthropic)
                """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"$chunk"}}"""
            else """{"choices":[{"index":0,"delta":{"content":"$chunk"}}]}"""
            fun Buffer.frame(data: String) = writeUtf8("data: $data\n\n")
            val first = Buffer().apply {
                if (anthropic) frame("""{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""")
                frame(delta("Hi[[sti"))
            }
            val rest = Buffer().apply {
                frame(delta("cker:alie_ok]]"))
                if (anthropic) {
                    frame("""{"type":"content_block_stop","index":0}""")
                    frame("""{"type":"message_delta","delta":{"stop_reason":"end_turn"}}""")
                    frame("""{"type":"message_stop"}""")
                } else {
                    frame("""{"choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}""")
                    frame("[DONE]")
                }
            }
            val source = object : Source {
                override fun read(sink: Buffer, byteCount: Long): Long {
                    if (!first.exhausted()) return first.read(sink, byteCount)
                    check(resume.await(20, TimeUnit.SECONDS))
                    return rest.read(sink, byteCount)
                }
                override fun timeout() = Timeout.NONE
                override fun close() = release()
            }
            return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(source.buffer().asResponseBody("text/event-stream".toMediaType())).build()
        }
    }
}
