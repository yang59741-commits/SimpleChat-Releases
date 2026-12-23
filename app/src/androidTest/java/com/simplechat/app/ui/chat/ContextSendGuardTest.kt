package com.simplechat.app.ui.chat

import android.content.Context
import android.content.ContextWrapper
import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.BranchLabelStore
import com.simplechat.app.data.ChatRepository
import com.simplechat.app.data.Res
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.media.MediaApi
import com.simplechat.app.media.MediaConfig
import com.simplechat.app.media.MediaConfigStore
import com.simplechat.app.medication.MedicationStore
import com.simplechat.app.memory.MemoryEngine
import com.simplechat.app.memory.MemoryStore
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.ModelCatalog
import com.simplechat.app.net.NetworkRouting
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.SseClient
import com.simplechat.app.net.anthropic.AnthropicApi
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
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
import org.junit.Assert.*
import org.junit.Test

class ContextSendGuardTest {
    @Test
    fun rejectedContinuationKeepsOriginalReplyAndCanResumeAfterRaisingWindow() = withFixture {
        val text = "原".repeat(32_000)
        val question = repo.appendUserMessage(conversation, "continue fixture")
        val reply = repo.beginAssistantMessage(conversation, question.id, model = MODEL)
        repo.finishMessage(
            id = reply, content = text, reasoning = "prior thought", status = MessageStatus.DONE,
            ttftMs = 254, tps = 9.25f, thinkingMs = 1500,
            timeline = listOf(ReplyBlock.Thinking("prior thought", "signature", 100, 1600), ReplyBlock.Text(text)),
            stopReason = "max_tokens", tokensIn = 1234, tokensOut = 5678,
            conversationId = conversation, unseen = false,
        )
        openAt16k()
        val before = vm.messages.last()
        val saved = requireNotNull(db.messageDao().findById(reply))
        assertTrue(vm.canContinue(before))
        assertEquals(1234, saved.tokensIn)
        assertEquals(5678, saved.tokensOut)
        vm.continueMessage(before)
        awaitRejection()
        assertEquals(before, vm.messages.last())
        assertEquals(saved, db.messageDao().findById(reply))
        assertTrue(vm.canContinue(vm.messages.last()))

        vm.setConversationContextCap(96_000)
        vm.continueMessage(vm.messages.last())
        await {
            val visible = vm.messages.last()
            !vm.isStreaming && visible.status == MessageStatus.DONE && visible.content == text + "continued" &&
                db.messageDao().findById(reply)?.content == visible.content
        }
        assertEquals(reply, vm.messages.last().id)
        assertEquals(1, chatRequests.size)
        assertTrue(text in chatRequests.single())
    }

    @Test
    fun alternateModelRewriteBudgetsThePreviousImageAnswer() = withFixture(ProviderKind.DEEPSEEK) {
        val question = repo.appendUserMessage(conversation, "Describe this image.", listOf(image))
        val original = repo.beginAssistantMessage(conversation, question.id, model = "original-vision-model")
        val text = "图".repeat(32_000)
        repo.finishMessage(
            id = original, content = text, reasoning = null, status = MessageStatus.DONE,
            timeline = listOf(ReplyBlock.Text(text)), conversationId = conversation, unseen = false,
        )
        openAt16k()
        vm.regenerateWithModel(vm.messages.last(), profile, ModelCatalog.find(ProviderKind.DEEPSEEK, MODEL))
        awaitRejection()
        assertEquals(0, visionRequests.get())
        assertEquals(text, db.messageDao().findById(original)?.content)
    }

    @Test
    fun relayDescriptionIsBudgetedBeforeContactingTheChatModel() = withFixture(ProviderKind.DEEPSEEK) {
        media.save(MediaConfig(visionBaseUrl = "https://vision.invalid/v1", visionApiKey = "fixture"))
        openAt16k()
        vm.send("Describe this image.", listOf(image))
        awaitRejection()
        assertEquals(1, visionRequests.get())
    }

    private class Fixture(
        val vm: ChatViewModel,
        val repo: ChatRepository,
        val db: AppDatabase,
        val media: MediaConfigStore,
        val conversation: String,
        val profile: String,
        val chatRequests: List<String>,
        val visionRequests: AtomicInteger,
    ) {
        suspend fun openAt16k() {
            vm.openConversation(conversation)
            await { !vm.switching && vm.currentConversationId == conversation }
            vm.setConversationContextCap(16_000)
        }

        suspend fun awaitRejection() {
            val suffix = Res.get(R.string.context_single_turn_too_large, "{used}", "{limit}").substringAfter("{limit}")
            await {
                vm.banner?.endsWith(suffix) == true && vm.canSelectModel &&
                    vm.conversationActivity(conversation) != ConversationActivity.STREAMING
            }
            assertTrue("oversized request reached chat backend", chatRequests.isEmpty())
        }
    }

    // Custom gateways accept original images. The two description-budget tests need a text-only route.
    private fun withFixture(
        provider: ProviderKind = ProviderKind.CUSTOM,
        test: suspend Fixture.() -> Unit,
    ) = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as App
        val name = "guard-${UUID.randomUUID()}"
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
        val media = MediaConfigStore(sandbox)
        val settings = app.container.settingsStore
        val previous = settings.flow.first()
        val route = NetworkRouting.flow.first()
        val profile = settings.addProfile("Context guard fixture", provider)
        val sent = CopyOnWriteArrayList<String>()
        val visionRequests = AtomicInteger()
        val clientBuilder = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val (type, body) = when (request.url.host) {
                "vision.invalid" -> {
                    visionRequests.incrementAndGet()
                    "application/json" to """{"choices":[{"message":{"content":"${"字".repeat(32_000)}"}}]}"""
                }
                "chat.invalid" -> {
                    sent += Buffer().also { request.body!!.writeTo(it) }.readUtf8()
                    val frames = listOf(
                        """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
                        """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"continued"}}""",
                        """{"type":"content_block_stop","index":0}""",
                        """{"type":"message_delta","delta":{"stop_reason":"end_turn"}}""",
                        """{"type":"message_stop"}""",
                    )
                    "text/event-stream" to frames.joinToString("") { "data: $it\n\n" }
                }
                else -> error("Unexpected fixture destination ${request.url.host}")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body(body.toResponseBody(type.toMediaType())).build()
        }
        val client = clientBuilder.build()
        val json = ChatApi.defaultJson()
        val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json)
        var active: ChatViewModel? = null
        try {
            NetworkRouting.save(route.copy(chat = "SYSTEM", vision = "SYSTEM"))
            settings.saveProfileConnection(profile, "https://chat.invalid", "fixture", MODEL)
            settings.setApiStyle("ANTHROPIC")
            settings.setWebSearch(false)
            settings.setAutoCompact(false)
            settings.setConversationSummaries(false)
            settings.setMaxTokens(4_096)
            val conversation = repo.createConversation(ConversationMode.CREATIVE, provider.name, MODEL, title = "Fixture")
            withContext(Dispatchers.Main) {
                val vm = ChatViewModel(
                    api, settings, repo, "fixture", media, MemoryEngine(MemoryStore(sandbox)),
                    app.container.imageGenerationController, MedicationStore(sandbox),
                    mediaApi = MediaApi(clientBuilder), branchLabelStore = BranchLabelStore(sandbox),
                ).also { active = it }
                await { vm.activeProfileId == profile && vm.settings.model.id == MODEL }
                Fixture(vm, repo, db, media, conversation, profile, sent, visionRequests).test()
            }
        } finally {
            withContext(Dispatchers.Main) { active?.viewModelScope?.coroutineContext?.job?.cancelAndJoin() }
            settings.selectProfile(previous.activeProfileId)
            settings.removeProfile(profile)
            settings.setWebSearch(previous.webSearch)
            settings.setAutoCompact(previous.autoCompact)
            settings.setConversationSummaries(previous.conversationSummaries)
            settings.setMaxTokens(previous.maxTokens)
            NetworkRouting.save(route)
            repo.searchIndexer.awaitPendingRequests()
            db.close()
            app.deleteDatabase(name)
            prefs.forEach { app.deleteSharedPreferences(it) }
            files.deleteRecursively()
        }
    }

    private companion object {
        const val MODEL = "deepseek-v4-pro"
        val image = Attachment(
            Attachment.Kind.IMAGE, "probe.png", "image/png",
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGP4H2oMAAPeAYg+TNG3AAAAAElFTkSuQmCC", 1, 1,
        )

        suspend fun await(predicate: suspend () -> Boolean) = withTimeout(12_000) {
            while (!predicate()) delay(16)
        }
    }
}
