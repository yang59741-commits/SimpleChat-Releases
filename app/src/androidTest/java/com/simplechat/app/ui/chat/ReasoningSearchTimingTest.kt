package com.simplechat.app.ui.chat

import com.simplechat.app.chat.thinkingSeconds
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.App
import com.simplechat.app.MainActivity
import com.simplechat.app.R
import com.simplechat.app.data.ChatRepository
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.media.MediaConfigStore
import com.simplechat.app.medication.MedicationStore
import com.simplechat.app.memory.MemoryEngine
import com.simplechat.app.memory.MemoryStore
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.ChatStreamStage
import com.simplechat.app.net.NetworkRouting
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.SseClient
import com.simplechat.app.net.anthropic.AnthropicApi
import com.simplechat.app.ui.theme.SimpleChatTheme
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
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
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Pipe
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReasoningSearchTimingTest {
    private val instrument = InstrumentationRegistry.getInstrumentation()

    @Test fun openAiResumesReasoningAfterPreambleAndSearchAndPersistsOnlyActiveTime() = runBlocking {
        val app = instrument.targetContext.applicationContext as App
        check(app.packageName.endsWith(".debug"))
        val name = "reasoning-search-" + UUID.randomUUID()
        val dir = File(app.cacheDir, name).apply { mkdirs() }
        val prefs = ConcurrentHashMap.newKeySet<String>()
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
        val profile = settings.addProfile("Reasoning timing fixture", ProviderKind.DEEPSEEK)
        val pipe = Pipe(32 * 1024L)
        val writer = pipe.sink.buffer()
        fun frame(json: String) { writer.writeUtf8("data: $json\n\n").flush() }
        fun delta(field: String, text: String) = frame("""{"choices":[{"delta":{"$field":"$text"}}]}""")
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            check(request.url.host == "timing.invalid" && request.url.encodedPath.endsWith("/chat/completions"))
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(pipe.source.buffer().asResponseBody("text/event-stream".toMediaType())).build()
        }.build()
        val json = ChatApi.defaultJson()
        val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json)
        var active: ChatViewModel? = null
        try {
            NetworkRouting.save(oldRoute.copy(chat = "SYSTEM"))
            settings.saveProfileConnection(profile, "https://timing.invalid/v1", "fixture", "deepseek-flash")
            settings.setApiStyle("OPENAI")
            settings.setReasoningLevel("HIGH")
            settings.setWebSearch(false)
            settings.setConversationSummaries(false)
            val id = repo.createConversation(ConversationMode.CREATIVE, "DEEPSEEK", "deepseek-flash", title = "Timing fixture")
            withContext(Dispatchers.Main) {
                val vm = ChatViewModel(api, settings, repo, "test", MediaConfigStore(context), MemoryEngine(MemoryStore(context)),
                    app.container.imageGenerationController, MedicationStore(context)).also { active = it }
                await { vm.activeProfileId == profile && vm.settings.thinkingEnabled }
                vm.setChatVisible(true)
                vm.openConversation(id)
                await { !vm.switching && vm.currentConversationId == id }
                vm.send("Synthetic reasoning timing")
                delta("reasoning_content", "First thought.")
                await { vm.messages.lastOrNull()?.reasoning == "First thought." }
                val start = requireNotNull(vm.messages.last().reasoningTimerStartedAt)
                assertTrue(vm.messages.last().reasoningStreaming)

                val beforePause = System.currentTimeMillis()
                delta("content", "I will look this up.")
                await { vm.messages.last().content == "I will look this up." }
                assertFalse(vm.messages.last().reasoningStreaming)
                val afterPause = System.currentTimeMillis()

                frame("""{"type":"status","status":"searching","tool_call_id":"fixture","query":"synthetic query"}""")
                await { vm.messages.last().timeline.any { it is ReplyBlock.ToolUse } }
                frame("""{"type":"sources","tool_call_id":"fixture","sources":[{"url":"https://example.invalid/result","title":"Fixture source"}]}""")
                await { vm.messages.last().timeline.filterIsInstance<ReplyBlock.SearchResult>().any { it.results.isNotEmpty() } }
                val beforeResume = System.currentTimeMillis()
                delta("reasoning_content", "Second thought.")
                await { vm.messages.last().reasoning.orEmpty().endsWith("Second thought.") }
                val afterResume = System.currentTimeMillis()
                val resumed = vm.messages.last()
                assertTrue("reasoning must reopen after the search", resumed.reasoningStreaming)
                val effectiveStart = requireNotNull(resumed.reasoningTimerStartedAt)
                // Moving the effective start forward by precisely the paused interval excludes
                // search time while preserving the entire first reasoning segment.
                assertTrue("search gap was included or the first thought was discarded",
                    effectiveStart - start in (beforeResume - afterPause)..(afterResume - beforePause))

                val beforeAnswer = System.currentTimeMillis()
                delta("content", " Here is the answer.")
                await { vm.messages.last().content.endsWith("Here is the answer.") }
                val afterAnswer = System.currentTimeMillis()
                assertFalse(vm.messages.last().reasoningStreaming)
                val replyId = vm.messages.last().id
                frame("[DONE]")
                await { db.messageDao().findById(replyId)?.status == MessageStatus.DONE.name && vm.messages.last().status == MessageStatus.DONE }
                val saved = requireNotNull(db.messageDao().findById(replyId)?.thinkingMs)
                assertTrue("persisted active duration $saved should end at the final answer",
                    saved in (beforeAnswer - effectiveStart)..(afterAnswer - effectiveStart))
                assertEquals(thinkingSeconds(saved), vm.messages.last().reasoningSeconds)
            }
        } finally {
            writer.close()
            withContext(Dispatchers.Main) { active?.viewModelScope?.coroutineContext?.job?.cancelAndJoin() }
            repo.searchIndexer.awaitPendingRequests()
            db.close()
            app.deleteDatabase("$name.db")
            prefs.forEach { app.deleteSharedPreferences(it) }
            dir.deleteRecursively()
            settings.selectProfile(previous.activeProfileId)
            settings.removeProfile(profile)
            settings.setReasoningLevel(previous.reasoningLevelId)
            settings.setWebSearch(previous.webSearch)
            settings.setConversationSummaries(previous.conversationSummaries)
            NetworkRouting.save(oldRoute)
        }
    }

    @Test fun returningToSameReplyUsesTheCurrentEffectiveStart() {
        val activity = instrument.startActivitySync(
            Intent(instrument.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val visible = mutableStateOf(true)
        val message = mutableStateOf(UiMessage("fixture", MessageRole.ASSISTANT, "", reasoning = "First thought",
            reasoningTimerStartedAt = System.currentTimeMillis() - 20_000, status = MessageStatus.STREAMING))
        try {
            instrument.runOnMainSync {
                activity.setContent {
                    SimpleChatTheme {
                        val holder = rememberSaveableStateHolder()
                        Column(Modifier.statusBarsPadding()) {
                            if (visible.value) holder.SaveableStateProvider("fixture") { AssistantBlock(message.value) }
                        }
                    }
                }
            }
            awaitSeconds { it != null && it in 20..35 }
            instrument.runOnMainSync { visible.value = false }
            awaitSeconds { it == null }
            instrument.runOnMainSync {
                val start = System.currentTimeMillis() - 60_000
                message.value = message.value.copy(reasoning = "Second thought", reasoningTimerStartedAt = start,
                    collapseSearchThinking = true, timeline = listOf(
                        ReplyBlock.ToolUse("search", "web_search", "web_search", "search"),
                        ReplyBlock.SearchResult("search", "web_search"),
                        ReplyBlock.Thinking("Second thought", startedAt = start),
                    ))
                visible.value = true
            }
            awaitSeconds { it != null && it in 60..75 }
        } finally {
            instrument.runOnMainSync { activity.finish() }
        }
    }

    @Test fun opaqueThinkingReplacesNetworkWaitOnlyWhileItsTimerRuns() {
        val activity = instrument.startActivitySync(
            Intent(instrument.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val thinking = activity.getString(R.string.thinking_running)
        val waiting = activity.getString(R.string.net_chat_waiting)
        val connecting = activity.getString(R.string.net_chat_connecting)
        val pending = UiMessage("opaque", MessageRole.ASSISTANT, "", status = MessageStatus.STREAMING,
            streamStage = ChatStreamStage.WAITING)
        val timed = pending.copy(reasoningTimerStartedAt = System.currentTimeMillis() - 5_000)
        val message = mutableStateOf(timed.copy(streamStage = ChatStreamStage.CONNECTING))
        fun show(next: UiMessage) = instrument.runOnMainSync { message.value = next }
        fun awaitThinking() = awaitSeconds(thinking, listOf(connecting, waiting)) { it != null && it >= 5 }
        try {
            instrument.runOnMainSync {
                activity.setContent {
                    SimpleChatTheme {
                        Column(Modifier.statusBarsPadding()) { AssistantBlock(message.value) }
                    }
                }
            }
            awaitThinking()
            show(pending)
            awaitSeconds(waiting, listOf(thinking)) { it == null }
            show(timed)
            awaitThinking()
            show(pending.copy(content = "Answer", reasoningDone = true, streamStage = ChatStreamStage.RECEIVING))
            awaitSeconds("Answer", listOf(thinking, waiting)) { it == null }
            show(timed)
            awaitThinking()
            show(timed.copy(status = MessageStatus.STOPPED))
            awaitSeconds(absent = listOf(thinking, waiting)) { it == null }
        } finally {
            instrument.runOnMainSync { activity.finish() }
        }
    }

    private fun awaitSeconds(required: String? = null, absent: List<String> = emptyList(), expected: (Int?) -> Boolean) {
        val pattern = Regex("""·\s*(\d+)s""")
        val labels = StringBuilder()
        fun seconds(node: AccessibilityNodeInfo?): Int? {
            node ?: return null
            val text = node.text?.toString().orEmpty()
            labels.appendLine(text).appendLine(node.contentDescription)
            var elapsed = pattern.find(text)?.groupValues?.get(1)?.toInt()
            for (index in 0 until node.childCount) {
                val child = seconds(node.getChild(index))
                if (elapsed == null) elapsed = child
            }
            return elapsed
        }
        val deadline = SystemClock.uptimeMillis() + 12_000
        do {
            instrument.waitForIdleSync()
            val root = instrument.uiAutomation.rootInActiveWindow
            if (root != null) {
                labels.clear()
                if (expected(seconds(root)) && (required == null || required in labels) && absent.none { it in labels }) return
            }
            SystemClock.sleep(40)
        } while (SystemClock.uptimeMillis() < deadline)
        throw AssertionError("Unexpected reasoning timer or labels. Required $required, excluded $absent")
    }

    private suspend fun await(condition: suspend () -> Boolean) = withTimeout(12_000) {
        while (!condition()) delay(16)
    }
}
