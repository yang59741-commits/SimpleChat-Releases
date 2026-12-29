package com.simplechat.app.ui.chat

import android.content.Context
import android.content.ContextWrapper
import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.data.BranchLabelStore
import com.simplechat.app.data.ChatRepository
import com.simplechat.app.data.Res
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.media.MediaConfigStore
import com.simplechat.app.medication.MedicationStore
import com.simplechat.app.memory.MemoryEngine
import com.simplechat.app.memory.MemoryStore
import com.simplechat.app.memory.PostTurnMemoryExtractor
import com.simplechat.app.memory.MemoryWriteMode
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.NetworkRouting
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.SseClient
import com.simplechat.app.net.anthropic.AnthropicApi
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Call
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

class MemorySuggestionTurnTest {
    private enum class Outcome { SUCCESS, CONFIRM_SAVE, ALREADY_DESCRIBED, FAILURE, CANCEL, PAUSE, PAUSE_EXTRACTION }

    @Test fun completedTurnOffersSuggestionUntilMemoryBecomesReadOnly() = runTurn(Outcome.SUCCESS)
    @Test fun confirmingSuggestionShowsSavedBannerAndAutoDismisses() = runTurn(Outcome.CONFIRM_SAVE)
    @Test fun preferenceInUserDescriptionNeedsNoConfirmationOrMemoryWrite() = runTurn(Outcome.ALREADY_DESCRIBED)
    @Test fun failedTurnDiscardsSuggestion() = runTurn(Outcome.FAILURE)
    @Test fun stoppedTurnDiscardsSuggestion() = runTurn(Outcome.CANCEL)
    @Test fun pausingWhileTheAnswerIsPendingDiscardsSuggestion() = runTurn(Outcome.PAUSE)

    @Test fun pauseAndResumeCancelsAnAlreadyStartedPostTurnExtraction() = runTurn(Outcome.PAUSE_EXTRACTION)

    private fun runTurn(outcome: Outcome) = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as App
        val name = "suggestion-${UUID.randomUUID()}"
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
        val profile = settings.addProfile("Memory suggestion fixture", ProviderKind.CUSTOM)
        val allowAnswer = CountDownLatch(1)
        val extractionStarted = CompletableDeferred<Call>()
        val extractionReleased = CompletableDeferred<Unit>()
        val suggestionReceipt = CompletableDeferred<String>()
        val description = if (outcome == Outcome.ALREADY_DESCRIBED) "我叫小林。平时喜欢喝冰美式。" else ""
        val initialMessages = CompletableDeferred<JSONArray>()
        var active: ChatViewModel? = null
        try {
            NetworkRouting.save(routing.copy(chat = "SYSTEM"))
            val model = "deepseek-v4-pro"
            settings.saveProfileConnection(profile, "https://fixture.invalid/v1", "fixture", model)
            // A custom primary connection is never implicitly reused for background extraction.
            if (outcome == Outcome.PAUSE_EXTRACTION) settings.setAuxiliaryModel(profile, model)
            settings.setApiStyle("OPENAI")
            settings.setWebSearch(false)
            settings.setConversationSummaries(false)
            settings.setUserDescription(description)
            val conversation = repo.createConversation(ConversationMode.CREATIVE, "CUSTOM", model, title = "Fixture")

            val userText = "我平时喜欢喝冰美式"
            val content = "喜欢喝冰美式"
            val args = JSONObject().put("topic", "饮品偏好").put("category", "preference")
                .put("content", content).put("evidence", userText).toString()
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
                var code = 200
                val requestNumber = round.incrementAndGet()
                val frames = if (outcome == Outcome.PAUSE_EXTRACTION) {
                    when (requestNumber) {
                        1 -> stream(JSONObject().put("content", "收到。"), "stop")
                        2 -> {
                            check(messages.getJSONObject(0).getString("content") == PostTurnMemoryExtractor.SYSTEM_PROMPT)
                            extractionStarted.complete(chain.call())
                            check(allowAnswer.await(20, TimeUnit.SECONDS))
                            val candidate = JSONObject().put("candidates", JSONArray().put(JSONObject(args)))
                            stream(JSONObject().put("content", candidate.toString()), "stop").also { extractionReleased.complete(Unit) }
                        }
                        else -> error("Unexpected extraction request $requestNumber")
                    }
                } else when (requestNumber) {
                    1 -> {
                        initialMessages.complete(messages)
                        call("read_memories", "{}")
                    }
                    2 -> call("save_memory", args)
                    3 -> {
                        // This request exists only after the real memory tool returned its receipt.
                        suggestionReceipt.complete(messages.getJSONObject(messages.length() - 1).getString("content"))
                        check(allowAnswer.await(20, TimeUnit.SECONDS))
                        if (outcome == Outcome.FAILURE) {
                            code = 400
                            """{"error":{"message":"fixture continuation failed"}}"""
                        } else stream(JSONObject().put("content", "收到。"), "stop")
                    }
                    else -> error("Unexpected model call ${round.get()}")
                }
                val type = if (code == 200) "text/event-stream" else "application/json"
                Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("fixture")
                    .body(frames.toResponseBody(type.toMediaType())).build()
            }.build()
            val json = ChatApi.defaultJson()
            val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json)
            withContext(Dispatchers.Main) {
                val vm = ChatViewModel(
                    api, settings, repo, "fixture", MediaConfigStore(sandbox), MemoryEngine(memory),
                    app.container.imageGenerationController, MedicationStore(sandbox),
                    branchLabelStore = BranchLabelStore(sandbox), memoryStore = memory,
                ).also { active = it }
                await { vm.activeProfileId == profile && vm.settings.model.id == model }
                vm.openConversation(conversation)
                await { !vm.switching && vm.currentConversationId == conversation }
                vm.send(userText)
                if (outcome == Outcome.PAUSE_EXTRACTION) {
                    val extraction = withTimeout(12_000) { extractionStarted.await() }
                    assertEquals(MessageStatus.DONE.name, db.messageDao().findById(vm.messages.last().id)?.status)
                    assertTrue(!extraction.isCanceled())
                    vm.toggleCurrentConversationMemoryPaused()
                    await { conversation in memory.read().pausedConversationIds && extraction.isCanceled() }
                    vm.toggleCurrentConversationMemoryPaused()
                    await { conversation !in memory.read().pausedConversationIds && !vm.currentConversationMemoryPaused }
                    allowAnswer.countDown()
                    withTimeout(12_000) { extractionReleased.await() }
                    assertTrue(extraction.isCanceled())
                    assertTrue(vm.pendingMemorySuggestions.isEmpty())
                    assertTrue(memory.read().entries.isEmpty())
                    return@withContext
                }
                val receipt = withTimeout(12_000) { suggestionReceipt.await() }
                if (outcome == Outcome.ALREADY_DESCRIBED) {
                    val system = initialMessages.await().getJSONObject(0)
                    assertEquals("system", system.getString("role"))
                    assertTrue(system.getString("content").contains(description))
                    assertEquals("already_described", JSONObject(receipt).getString("status"))
                } else {
                    assertEquals("queued_for_confirmation", JSONObject(receipt).getString("status"))
                }
                assertTrue("Suggestion became visible before the reply was committed", vm.pendingMemorySuggestions.isEmpty())
                val replyId = vm.messages.last().id
                if (outcome == Outcome.CANCEL) vm.stop()
                if (outcome == Outcome.PAUSE) {
                    vm.toggleCurrentConversationMemoryPaused()
                    await { conversation in memory.read().pausedConversationIds }
                }
                allowAnswer.countDown()
                val status = when (outcome) {
                    Outcome.SUCCESS, Outcome.CONFIRM_SAVE, Outcome.ALREADY_DESCRIBED,
                    Outcome.PAUSE, Outcome.PAUSE_EXTRACTION -> MessageStatus.DONE
                    Outcome.FAILURE -> MessageStatus.ERROR
                    Outcome.CANCEL -> MessageStatus.STOPPED
                }
                await { !vm.isStreaming && db.messageDao().findById(replyId)?.status == status.name }
                if (outcome == Outcome.ALREADY_DESCRIBED) {
                    assertEquals("收到。", db.messageDao().findById(replyId)?.content)
                }
                when (outcome) {
                    Outcome.SUCCESS -> {
                        await { vm.pendingMemorySuggestions.size == 1 }
                        assertEquals(content, vm.pendingMemorySuggestions.single().content)
                        memory.setWriteMode(MemoryWriteMode.READ_ONLY)
                        await { vm.currentMemoryWriteMode == MemoryWriteMode.READ_ONLY && vm.pendingMemorySuggestions.isEmpty() }
                        assertTrue(memory.read().entries.isEmpty())
                    }
                    Outcome.CONFIRM_SAVE -> {
                        await { vm.pendingMemorySuggestions.size == 1 }
                        vm.transientBannerDurationMs = 150L
                        vm.savePendingMemorySuggestions(vm.pendingMemorySuggestions)
                        val expectedBanner = Res.get(R.string.memory_suggest_saved, 1)
                        await { vm.pendingMemorySuggestions.isEmpty() && vm.banner == expectedBanner }
                        assertEquals(listOf(content), memory.read().entries.map { it.content })
                        await { vm.banner == null }
                        assertNull(vm.banner)
                    }
                    else -> {
                        assertTrue(vm.pendingMemorySuggestions.isEmpty())
                        assertTrue(memory.read().entries.isEmpty())
                    }
                }
            }
        } finally {
            allowAnswer.countDown()
            withContext(Dispatchers.Main) { active?.viewModelScope?.coroutineContext?.job?.cancelAndJoin() }
            settings.selectProfile(previous.activeProfileId)
            if (outcome == Outcome.PAUSE_EXTRACTION) {
                settings.setAuxiliaryModel(previous.auxiliaryProfileId, previous.auxiliaryModelId)
            }
            settings.removeProfile(profile)
            settings.setWebSearch(previous.webSearch)
            settings.setConversationSummaries(previous.conversationSummaries)
            settings.setUserDescription(previous.userDescription)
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
