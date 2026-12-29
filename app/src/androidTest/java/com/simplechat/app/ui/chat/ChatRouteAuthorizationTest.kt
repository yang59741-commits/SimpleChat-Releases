package com.simplechat.app.ui.chat

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.App
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.AttachmentImport
import com.simplechat.app.data.OriginalFileImport
import com.simplechat.app.data.BranchLabelStore
import com.simplechat.app.data.ChatRepository
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.mcp.McpClient
import com.simplechat.app.mcp.McpStore
import com.simplechat.app.mcp.McpToolSpec
import com.simplechat.app.media.MediaConfigStore
import com.simplechat.app.media.SilentSpeechCondenser
import com.simplechat.app.media.SpeechCondenseCache
import com.simplechat.app.medication.MedicationStore
import com.simplechat.app.memory.MemoryEngine
import com.simplechat.app.memory.MemoryStore
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.ModelCatalog
import com.simplechat.app.net.NetworkRouting
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.SseClient
import com.simplechat.app.net.StreamEvent
import com.simplechat.app.net.anthropic.AnthropicApi
import java.io.File
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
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

class ChatRouteAuthorizationTest {
    private data class Sent(val host: String, val body: JsonObject)

    private class Fixture(
        val vm: ChatViewModel,
        val defaultProfile: String,
        val rewriteProfile: String,
        val a: String,
        val b: String,
        val sent: List<Sent>,
        val nextStop: AtomicReference<String>,
        val storage: Context,
        val speechJob: Job,
        val settings: com.simplechat.app.data.SettingsStore,
    ) {
        suspend fun open(id: String) {
            vm.openConversation(id)
            await { vm.currentConversationId == id && !vm.switching }
        }

        suspend fun finished(count: Int, status: MessageStatus = MessageStatus.DONE): UiMessage {
            await { sent.size >= count && vm.canSelectModel && vm.messages.lastOrNull()?.status == status }
            assertEquals(count, sent.size)
            return vm.messages.last()
        }
    }

    @Test fun lockingAConversationPreservesAndRestoresTheDefault() = withFixture {
        open(a)
        vm.toggleConversationModelLock()
        vm.selectModel(rewriteProfile, ModelCatalog.find(ProviderKind.CUSTOM, MODEL))
        await { vm.canSelectModel && vm.activeProfileId == rewriteProfile }
        open(b)
        assertEquals(defaultProfile, vm.activeProfileId)
        assertFalse(vm.conversationModelLocked)
        open(a)
        assertEquals(rewriteProfile, vm.activeProfileId)
        assertTrue(vm.conversationModelLocked)
        vm.newConversation()
        await { vm.currentConversationId == null }
        assertEquals(defaultProfile, vm.activeProfileId)
        open(a)
        vm.toggleConversationModelLock()
        assertFalse(vm.conversationModelLocked)
        assertEquals(defaultProfile, vm.activeProfileId)

        // 同名模型也必须按行绑定到正确服务商，不能短暂切换全局连接。
        val row = ModelCatalog.find(ProviderKind.CUSTOM, MODEL)
        vm.toggleConversationModelLock(rewriteProfile, row)
        assertEquals(rewriteProfile, vm.activeProfileId)
        assertEquals(defaultProfile, settings.flow.first().activeProfileId)
        vm.toggleConversationModelLock(defaultProfile, row)
        assertTrue(vm.conversationModelLocked)
        assertEquals(defaultProfile, vm.activeProfileId)
        vm.toggleConversationModelLock(defaultProfile, row)
        assertFalse(vm.conversationModelLocked)
    }

    @Test fun removedConversationLockDoesNotRouteSpeechToTheDefaultProfile() = withFixture {
        open(a)
        vm.toggleConversationModelLock()
        vm.selectModel(rewriteProfile, ModelCatalog.find(ProviderKind.CUSTOM, MODEL))
        await { vm.canSelectModel && vm.activeProfileId == rewriteProfile }
        val reply = UiMessage("local", MessageRole.ASSISTANT, "Synthetic reply")
        assertEquals(rewriteProfile, vm.speechSettingsFor(reply)?.activeProfileId)
        settings.removeProfile(rewriteProfile)
        await { vm.activeProfileId == defaultProfile }
        assertTrue(vm.conversationModelLocked)
        assertNull(vm.speechSettingsFor(reply))
    }

    @Test fun rewriteRetryAndContinuationKeepTheirProviderWhileNewMessagesUseTheDefault() = withFixture {
        open(a)
        vm.send("synthetic first turn")
        val first = finished(1)
        nextStop.set("fail")
        vm.regenerateWithModel(first, rewriteProfile, ModelCatalog.find(ProviderKind.CUSTOM, MODEL))
        val failed = finished(2, MessageStatus.ERROR)
        assertNotEquals(first.id, failed.id)
        assertEquals(defaultProfile, vm.activeProfileId)

        open(b)
        open(a)
        nextStop.set("max_tokens")
        vm.retryMessage(vm.messages.last())
        val truncated = finished(3)
        assertEquals(failed.id, truncated.id)
        assertTrue(vm.canContinue(truncated))
        assertEquals(rewriteProfile, vm.speechSettingsFor(truncated)?.activeProfileId)
        vm.continueMessage(truncated)
        val continued = finished(4)
        assertEquals(truncated.id, continued.id)
        assertTrue(continued.content.startsWith(truncated.content))
        assertTrue(continued.content.endsWith("reply-4"))
        vm.send("synthetic next turn")
        finished(5)
        assertEquals(listOf(DEFAULT_HOST, REWRITE_HOST, REWRITE_HOST, REWRITE_HOST, DEFAULT_HOST), sent.map { it.host })
        assertTrue(sent.all { it.body.getValue("model").jsonPrimitive.content == MODEL })
    }

    @Test fun savingAnEditedAssistantReplyKeepsItsTextLocal() {
        val requests = CopyOnWriteArrayList<String>()
        withFixture(speechRequests = requests) {
            open(a)
            vm.send("synthetic first turn")
            val first = finished(1)
            await { requests.size == 1 }

            val edited = "Local changes only. ".repeat(25).trim()
            vm.editMessage(first, edited, resend = false)
            await { vm.canSelectModel && vm.messages.lastOrNull()?.id != first.id }
            // 入队和精简会分别启动协程，等提交完毕并排空两者后再断言。
            withTimeout(5_000) {
                while (speechJob.children.any()) speechJob.children.toList().joinAll()
            }
            assertEquals(1, requests.size)
            assertEquals(1, sent.size)
            open(b)
            open(a)
            assertEquals(edited, vm.messages.last().content)
        }
    }

    @Test fun regeneratingResendsOriginalsButSendingAnEditedAssistantReplyUsesOnlyTheirNames() = withFixture {
        val pdf = Attachment(
            Attachment.Kind.ORIGINAL, "fixture.pdf", "application/pdf",
            Base64.getEncoder().encodeToString("%PDF-1.4\n% fixture\n%%EOF".toByteArray()),
        )
        val photo = Attachment(
            Attachment.Kind.IMAGE, "fixture.png", "image/png",
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGP4H2oMAAPeAYg+TNG3AAAAAElFTkSuQmCC",
            width = 1, height = 1,
        )
        fun Sent.binaryParts() = body.getValue("messages").jsonArray.flatMap { msg ->
            val parts = msg.jsonObject["content"] as? JsonArray ?: return@flatMap emptyList<Pair<String, String>>()
            parts.mapNotNull { part ->
                val block = part.jsonObject
                val type = block.getValue("type").jsonPrimitive.content
                if (type != "document" && type != "image") return@mapNotNull null
                type to block.getValue("source").jsonObject.getValue("data").jsonPrimitive.content
            }
        }

        open(a)
        vm.send("synthetic files", listOf(pdf, photo))
        val first = finished(1)
        val expected = listOf("document" to pdf.data, "image" to photo.data)
        assertEquals(expected, sent[0].binaryParts())
        vm.regenerate(first)
        val regenerated = finished(2)
        assertEquals(expected, sent[1].binaryParts())

        vm.editMessage(regenerated, "edited assistant reply", resend = true)
        finished(3)
        assertTrue(sent[2].binaryParts().isEmpty())
        val messages = sent[2].body.getValue("messages").toString()
        assertTrue(messages.contains("edited assistant reply"))
        for (file in listOf(pdf, photo)) {
            assertTrue(messages.contains(file.name))
            assertFalse(messages.contains(file.data))
        }
    }

    @Test fun sameNamedBatchSkipsIncompatibleMediaAndReplaysBothOriginalsInOrder() = withFixture {
        open(a)
        val composer = vm.composerFor(a)
        await { composer.loaded }
        val documents = listOf("%PDF-1.4\nfirst\n%%EOF", "%PDF-1.7\nsecond\n%%EOF")
        val uris = withContext(Dispatchers.IO) {
            fun source(path: String, data: String): Uri {
                val file = File(storage.filesDir, path)
                file.parentFile!!.mkdirs()
                file.writeText(data)
                return Uri.fromFile(file)
            }
            listOf(
                source("a/report.pdf", documents[0]), source("audio.mp3", "ID3clip"),
                source("video.mp4", "....ftypisom"), source("b/report.pdf", documents[1]),
            )
        }
        val policy = vm.originalFilePolicy()
        val result = composer.importChatFiles(uris, { _, _ -> error("originals never request pages") }) { uri, selected, _ ->
            try {
                val item = OriginalFileImport.read(storage, uri, selected, policy::mimeProblem)
                Result.success(AttachmentImport.DocumentImport(listOf(item)))
            } catch (error: AppTextException) {
                Result.failure(error)
            }
        }
        assertEquals(setOf(2, 3), result?.notes?.keys)
        val pending = composer.pending.value
        assertEquals(listOf("report.pdf", "report.pdf"), pending.map { it.name })
        assertTrue(pending.all { it.isStored && it.data.isEmpty() })
        assertNotEquals(pending.first().path, pending.last().path)
        vm.send("", pending) {
            composer.pending.value = emptyList()
            vm.flushComposer(composer, pending)
        }
        val first = finished(1)
        vm.regenerate(first)
        finished(2)
        val expected = documents.map { Base64.getEncoder().encodeToString(it.toByteArray()) }
        for (request in sent) {
            val actual = request.body.getValue("messages").jsonArray.flatMap { msg ->
                val parts = msg.jsonObject["content"] as? JsonArray ?: return@flatMap emptyList<String>()
                parts.mapNotNull { part ->
                    val block = part.jsonObject
                    if (block["type"]?.jsonPrimitive?.content != "document") null
                    else block.getValue("source").jsonObject.getValue("data").jsonPrimitive.content
                }
            }
            assertEquals(expected, actual)
        }
    }

    @Test fun mcpPermissionIsConsumedByOneSubmissionAndClearedWhenLeavingTheConversation() = withFixture {
        open(a)
        await { vm.mcpAvailableToolCount == 1 }
        vm.toggleMcpTools()
        assertTrue(vm.mcpToolsEnabled)
        vm.send("synthetic authorized turn")
        // send 先异步写入消息，开始回复时才消费本轮授权。以提交进度同步，不等待开关本身。
        await { vm.isStreaming || sent.isNotEmpty() }
        assertFalse(vm.mcpToolsEnabled)
        finished(1)
        vm.send("synthetic second turn")
        finished(2)
        vm.toggleMcpTools()
        open(b)
        assertFalse(vm.mcpToolsEnabled)
        vm.send("synthetic other conversation")
        finished(3)
        assertEquals(listOf(true, false, false), sent.map { "fixture_lookup" in it.body["tools"].toString() })
    }

    private fun withFixture(
        speechRequests: MutableList<String>? = null,
        test: suspend Fixture.() -> Unit,
    ) = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as App
        val name = "route-test-" + UUID.randomUUID()
        val dir = File(app.cacheDir, name).apply { mkdirs() }
        val prefs = mutableSetOf<String>()
        val context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir() = dir
            override fun getSharedPreferences(key: String, mode: Int) =
                app.getSharedPreferences("$name-$key".also { prefs.add(it) }, mode)
        }
        val db = AppDatabase.build(app, "$name.db")
        val repo = ChatRepository(db, context)
        val settings = app.container.settingsStore
        val previous = settings.flow.first()
        val oldRoute = NetworkRouting.flow.first()
        val profiles = mutableListOf<String>()
        val sent = CopyOnWriteArrayList<Sent>()
        val speechScope = CoroutineScope(Dispatchers.Default)
        val condenser = speechRequests?.let { requests ->
            SilentSpeechCondenser(
                cache = SpeechCondenseCache(File(dir, "speech")),
                isSilentCondenseEnabled = { true },
                streamCondense = { _, _, _, prompt ->
                    requests += prompt
                    flowOf(StreamEvent.Content("Synthetic summary."), StreamEvent.Done)
                },
                scope = speechScope,
            )
        }
        val nextStop = AtomicReference("end_turn")
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            check(request.url.host in setOf(DEFAULT_HOST, REWRITE_HOST))
            check(request.url.encodedPath.endsWith("/messages"))
            val body = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
            sent += Sent(request.url.host, Json.parseToJsonElement(body).jsonObject)
            val stop = nextStop.getAndSet("end_turn")
            val reply = if (condenser == null) "reply-${sent.size}" else "Synthetic long reply. ".repeat(20)
            val fail = stop == "fail"
            val data = if (fail) """{"error":{"type":"invalid_request_error","message":"synthetic failure"}}""" else {
                listOf(
                    """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
                    """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"$reply"}}""",
                    """{"type":"content_block_stop","index":0}""",
                    """{"type":"message_delta","delta":{"stop_reason":"$stop"}}""",
                    """{"type":"message_stop"}""",
                ).joinToString("") { "data: $it\n\n" }
            }
            val type = if (fail) "application/json" else "text/event-stream"
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(if (fail) 400 else 200)
                .message(if (fail) "Bad Request" else "OK").body(data.toResponseBody(type.toMediaType())).build()
        }.build()
        val json = ChatApi.defaultJson()
        val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json)
        var active: ChatViewModel? = null
        try {
            NetworkRouting.save(oldRoute.copy(chat = "SYSTEM"))
            suspend fun profile(host: String): String {
                val id = settings.addProfile("Fixture $host", ProviderKind.CUSTOM).also { profiles.add(it) }
                settings.saveProfileConnection(id, "https://$host/v1", "synthetic", MODEL)
                settings.setProfileModels(id, listOf(MODEL))
                settings.setApiStyle("ANTHROPIC")
                return id
            }
            val default = profile(DEFAULT_HOST)
            val rewrite = profile(REWRITE_HOST)
            settings.selectProfile(default)
            settings.setConversationSummaries(false)
            settings.setWebSearch(false)
            val a = repo.createConversation(ConversationMode.CREATIVE, "CUSTOM", MODEL, title = "Fixture A")
            val b = repo.createConversation(ConversationMode.CREATIVE, "CUSTOM", MODEL, title = "Fixture B")
            val mcp = McpStore(context)
            val server = mcp.upsert(name = "Fixture", url = "https://unused.invalid/mcp", apiToken = "")
            check(mcp.updateTools(server, listOf(McpToolSpec("fixture_lookup"))))
            withContext(Dispatchers.Main) {
                val vm = ChatViewModel(api, settings, repo, "test", MediaConfigStore(context), MemoryEngine(MemoryStore(context)),
                    app.container.imageGenerationController, MedicationStore(context), branchLabelStore = BranchLabelStore(context),
                    mcpStore = mcp, mcpClient = McpClient(client), speechCondenser = condenser)
                active = vm
                await { vm.activeProfileId == default && vm.settings.model.id == MODEL }
                Fixture(vm, default, rewrite, a, b, sent, nextStop, context, speechScope.coroutineContext.job, settings).test()
            }
        } finally {
            withContext(Dispatchers.Main) { active?.viewModelScope?.coroutineContext?.job?.cancelAndJoin() }
            speechScope.coroutineContext.job.cancelAndJoin()
            repo.searchIndexer.awaitPendingRequests()
            settings.selectProfile(previous.activeProfileId)
            profiles.forEach { settings.removeProfile(it) }
            settings.setWebSearch(previous.webSearch)
            settings.setConversationSummaries(previous.conversationSummaries)
            NetworkRouting.save(oldRoute)
            db.close()
            app.deleteDatabase("$name.db")
            prefs.forEach { app.deleteSharedPreferences(it) }
            dir.deleteRecursively()
        }
    }

    private companion object {
        const val DEFAULT_HOST = "default-fixture.invalid"
        const val REWRITE_HOST = "rewrite-fixture.invalid"
        const val MODEL = "deepseek-v4-pro"

        suspend fun await(check: () -> Boolean) = withTimeout(15_000) {
            while (!check()) delay(16)
        }
    }
}
