package com.simplechat.app.media

import com.simplechat.app.data.Attachment
import com.simplechat.app.net.*
import com.simplechat.app.ui.chat.MessageRole
import com.simplechat.app.ui.chat.UiMessage
import com.simplechat.app.ui.chat.generatedImageContext
import com.simplechat.app.ui.chat.userContent
import java.io.File
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The delivery callback is a file-backed chat fixture, not an Android Room integration. */
class ChatImageIntegrationTest {
    @get:Rule val temporary = TemporaryFolder()
    private val root get() = temporary.root
    private fun image(text: String) = Attachment(Attachment.Kind.IMAGE, "original.png", "image/png",
        Base64.getEncoder().encodeToString(text.toByteArray()))
    private fun inline(image: Attachment): Attachment = if (!image.isStored) image else image.copy(
        path = null, data = Base64.getEncoder().encodeToString(File(root, "attachments/${image.path}").readBytes()),
    )

    private fun sse(vararg frames: JsonObject): Flow<StreamEvent> = flow {
        val parser = SseLineParser(ChatApi.defaultJson())
        frames.forEach { frame ->
            val parsed = parser.parse("data: $frame")
            if (parsed is SseLineParser.Result.Events) {
                parsed.events.forEach { emit(it) }
                parsed.finishReason?.let { emit(StreamEvent.Stopped(it)) }
            }
        }
        emit(StreamEvent.Done)
    }

    private fun toolFrame(arguments: String) = buildJsonObject {
        putJsonArray("choices") { addJsonObject { putJsonObject("delta") {
            putJsonArray("tool_calls") { addJsonObject {
                put("index", 0); put("id", "image-tool-call"); put("type", "function")
                putJsonObject("function") { put("name", "generate_image"); put("arguments", arguments) }
            } }
        } } }
    }
    private fun finished(reason: String) = buildJsonObject {
        putJsonArray("choices") { addJsonObject { putJsonObject("delta") {}; put("finish_reason", reason) } }
    }

    @Test fun `chat tool stream produces one bound task across observer switch and independent followup image context`() = runBlocking {
        withTimeout(10_000) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val generated = AtomicInteger()
            val deliveries = AtomicInteger()
            val chatCopy = CompletableDeferred<Attachment>()
            val history = ImageHistoryStore(root)
            val controller = ImageGenerationController(history, scope, { MediaConfig(imageModel = "image-service") }, ::inline,
                { config, prompt, reference ->
                    assertEquals("image-service", config.imageModel)
                    assertEquals("night background", prompt)
                    assertEquals(image("reference").data, reference.single().data)
                    generated.incrementAndGet(); entered.complete(Unit); release.await(); image("generated")
                }, { record ->
                    assertEquals("chat-a", record.sourceConversationId)
                    assertEquals("user-a", record.sourceMessageId)
                    assertEquals("reply-a", record.resultMessageId)
                    if (record.image != null && !chatCopy.isCompleted) {
                        // Simulate the production callback's independent chat attachment ownership.
                        val target = File(root, "attachments/chat-owned.png")
                        target.writeBytes(Base64.getDecoder().decode(inline(record.image).data))
                        chatCopy.complete(record.image.copy(name = "generated-${record.id}", path = "chat-owned.png", data = ""))
                        deliveries.incrementAndGet()
                    }
                })
            try {
                controller.awaitReady()
                val arguments = """{"prompt":"night background","reference_id":"ref-a"}"""
                val imageTools = ChatImageTools("把这张图背景换成夜晚", mapOf("ref-a" to image("reference"))) { prompt, reference ->
                    controller.await(controller.submit(prompt, listOfNotNull(reference), "chat-a", "user-a", "reply-a", managedReply = false, id = "generation-a"))
                }
                val memory = object : MemoryTools {
                    override val policy = "fixture memory tools"
                    override val definitions = listOf(ToolDto(function = buildJsonObject { put("name", "read_memories") }))
                    override suspend fun execute(name: String, arguments: String): String = error("Image call reached memory owner")
                }
                val tools = combineClientTools(memory, imageTools)!!
                val requests = mutableListOf<ChatRequestDto>()
                val observed = CompletableDeferred<Unit>()
                val observer = launch {
                    controller.state.collect { state ->
                        if (state.records.any { it.status == ImageGenerationStatus.RUNNING }) observed.complete(Unit)
                    }
                }
                val stream = async {
                    SearchChatStream(null, memoryTools = tools, complete = { next ->
                        requests += next
                        if (requests.size == 1) sse(toolFrame(arguments), finished("tool_calls"))
                        else {
                            val receipt = Json.parseToJsonElement(next.messages.last().content.jsonPrimitive.content).jsonObject
                            assertEquals("succeeded", receipt["status"]!!.jsonPrimitive.content)
                            assertEquals("generation-a", receipt["generation_id"]!!.jsonPrimitive.content)
                            sse(buildJsonObject { putJsonArray("choices") { addJsonObject { putJsonObject("delta") { put("content", "完成") } } } }, finished("stop"))
                        }
                    }).stream(ChatRequestDto("chat-model", listOf(OutMessageDto("user", MessageContent.text("把这张图背景换成夜晚"))), true)).toList()
                }
                entered.await(); observed.await()
                observer.cancelAndJoin()
                // Navigating away only detaches this observer; the app-owned controller keeps running.
                assertEquals(ImageGenerationStatus.RUNNING, controller.state.value.records.single().status)
                release.complete(Unit)
                assertTrue(stream.await().any { it is StreamEvent.Content && it.text == "完成" })
                val completed = controller.await("generation-a")
                assertEquals(ImageGenerationStatus.SUCCEEDED, completed.status)
                assertFalse(completed.managedReply)
                assertEquals(1, generated.get())
                assertEquals(2, requests.size)
                assertTrue(requests.all { it.tools!!.any { tool -> tool.function["name"]!!.jsonPrimitive.content == "generate_image" } })
                val duplicate = Json.parseToJsonElement(tools.execute("generate_image", arguments)).jsonObject
                assertEquals("succeeded", duplicate["status"]!!.jsonPrimitive.content)
                assertEquals(1, generated.get())
                assertEquals(1, deliveries.get())

                val owned = chatCopy.await()
                assertNotEquals(completed.image!!.path, owned.path)
                controller.delete(completed.id)
                assertTrue(controller.state.value.records.isEmpty())
                assertTrue(history.load().isEmpty())
                assertEquals("generated", File(root, "attachments/${owned.path}").readText())
                tools.execute("generate_image", arguments)
                assertEquals(1, generated.get())
                assertEquals(1, deliveries.get())

                val original = inline(owned)
                val description = VisionDescriptions.attachment(0, "relay sees a night background")
                val saved = UiMessage("reply-a", MessageRole.ASSISTANT, "完成", listOf(owned, description))
                val directContext = generatedImageContext(listOf(saved.copy(attachments = directVisionAttachments(saved.attachments).map(::inline)),
                    UiMessage("next", MessageRole.USER, "评价图片")))
                val directImage = directContext.single { it.id == "reply-a-image-context" }
                assertEquals(MessageRole.USER, directImage.role)
                val directBody = userContent(directImage.content, directImage.attachments).toString()
                assertTrue(directBody.contains("relay sees a night background"))
                assertFalse(directBody.contains("image_url"))
                assertFalse(directBody.contains(original.data))
                assertTrue(isDeepSeekModel("deepseek/deepseek-flash"))
                val relayContext = generatedImageContext(listOf(saved.copy(attachments = saved.attachments.filterNot { it.isImage })))
                val relayBody = userContent(relayContext.last().content, relayContext.last().attachments).toString()
                assertTrue(relayBody.contains("relay sees a night background"))
                assertFalse(relayBody.contains("image_url"))
                assertEquals(listOf(owned, description), saved.attachments)
                assertEquals(image("generated").data, inline(saved.attachments.first()).data)
            } finally { scope.cancel() }
        }
    }

    @Test fun `stopped tool returns stopped receipt and deleting it cannot submit or deliver again`() = runBlocking {
        withTimeout(10_000) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val entered = CompletableDeferred<Unit>()
            val requests = AtomicInteger()
            val imageDeliveries = AtomicInteger()
            val controller = ImageGenerationController(ImageHistoryStore(root), scope, { MediaConfig() }, ::inline,
                { _, _, _ -> requests.incrementAndGet(); entered.complete(Unit); CompletableDeferred<Unit>().await(); image("late") },
                { if (it.image != null) imageDeliveries.incrementAndGet() })
            try {
                val tools = combineClientTools(ChatImageTools("画一张图", emptyMap()) { prompt, reference ->
                    controller.await(controller.submit(prompt, listOfNotNull(reference), "chat", "user", "reply", false, "stopped-task"))
                })!!
                val arguments = """{"prompt":"cat"}"""
                val call = async { tools.execute("generate_image", arguments) }
                entered.await()
                controller.stop("stopped-task")
                val receipt = Json.parseToJsonElement(call.await()).jsonObject
                assertEquals("stopped", receipt["status"]!!.jsonPrimitive.content)
                controller.delete("stopped-task")
                assertEquals(receipt, Json.parseToJsonElement(tools.execute("generate_image", arguments)).jsonObject)
                assertEquals(1, requests.get())
                assertEquals(0, imageDeliveries.get())
                assertTrue(controller.state.value.records.isEmpty())
                assertTrue(ImageHistoryStore(root).load().isEmpty())
            } finally { scope.cancel() }
        }
    }
}
