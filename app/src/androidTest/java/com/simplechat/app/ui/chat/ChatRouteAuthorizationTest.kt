package com.simplechat.app.ui.chat

import android.content.Context
import android.content.ContextWrapper
import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.App
import com.simplechat.app.data.BranchLabelStore
import com.simplechat.app.data.ChatRepository
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.mcp.McpClient
import com.simplechat.app.mcp.McpStore
import com.simplechat.app.mcp.McpToolSpec
import com.simplechat.app.media.MediaConfigStore
import com.simplechat.app.medication.MedicationStore
import com.simplechat.app.memory.MemoryEngine
import com.simplechat.app.memory.MemoryStore
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.ModelCatalog
import com.simplechat.app.net.NetworkRouting
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.SseClient
import com.simplechat.app.net.anthropic.AnthropicApi
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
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

    @Test fun mcpPermissionIsConsumedByOneSubmissionAndClearedWhenLeavingTheConversation() = withFixture {
        open(a)
        await { vm.mcpAvailableToolCount == 1 }
        vm.toggleMcpTools()
        assertTrue(vm.mcpToolsEnabled)
        vm.send("synthetic authorized turn")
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

    private fun withFixture(test: suspend Fixture.() -> Unit) = runBlocking {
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
        val nextStop = AtomicReference("end_turn")
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            check(request.url.host in setOf(DEFAULT_HOST, REWRITE_HOST))
            check(request.url.encodedPath.endsWith("/messages"))
            val body = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
            sent += Sent(request.url.host, Json.parseToJsonElement(body).jsonObject)
            val stop = nextStop.getAndSet("end_turn")
            val fail = stop == "fail"
            val data = if (fail) """{"error":{"type":"invalid_request_error","message":"synthetic failure"}}""" else {
                listOf(
                    """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
                    """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"reply-${sent.size}"}}""",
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
                    mcpStore = mcp, mcpClient = McpClient(client))
                active = vm
                await { vm.activeProfileId == default && vm.settings.model.id == MODEL }
                Fixture(vm, default, rewrite, a, b, sent, nextStop).test()
            }
        } finally {
            withContext(Dispatchers.Main) { active?.viewModelScope?.coroutineContext?.job?.cancelAndJoin() }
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
