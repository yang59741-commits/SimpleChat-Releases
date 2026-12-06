package com.simplechat.app.ui.chat

import android.content.Context
import android.content.ContextWrapper
import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.data.BackupConversation
import com.simplechat.app.data.BackupFile
import com.simplechat.app.data.BackupMessage
import com.simplechat.app.data.BranchLabelStore
import com.simplechat.app.data.ChatRepository
import com.simplechat.app.data.ContextBudget
import com.simplechat.app.data.ImportMode
import com.simplechat.app.data.Res
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.media.MediaConfigStore
import com.simplechat.app.medication.MedicationStore
import com.simplechat.app.memory.MemoryEngine
import com.simplechat.app.memory.MemoryStore
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.NetworkRouting
import com.simplechat.app.net.ModelCatalog
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.SseClient
import com.simplechat.app.net.TokenizerFamily
import com.simplechat.app.net.anthropic.AnthropicApi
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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompactionProgressTest {
    @Test
    fun filteredSecondBatchDoesNotReplaceFirstCommittedSummary() = checkProgress(longSummary = false)

    @Test
    fun aLongFirstSummaryStopsBeforeSubmittingUnreadMessages() = checkProgress(longSummary = true)

    private fun checkProgress(longSummary: Boolean) = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as App
        val name = "progress-${UUID.randomUUID()}"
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
        val settings = app.container.settingsStore
        val previous = settings.flow.first()
        val previousRoute = NetworkRouting.flow.first()
        val profile = settings.addProfile("Batch fixture", ProviderKind.CUSTOM)
        var active: ChatViewModel? = null
        try {
            NetworkRouting.save(previousRoute.copy(chat = "SYSTEM"))
            val compactId = "deepseek-batch-fixture"
            val mainId = "deepseek-v4-pro"
            val window = 4_096
            settings.saveProfileConnection(profile, "https://fixture.invalid/v1", "fixture", mainId)
            settings.setApiStyle("OPENAI")
            settings.setProfileModels(profile, listOf(mainId, compactId), mapOf(compactId to window))
            settings.setCompactModel(profile, compactId)
            settings.setAutoCompact(false)
            val model = ModelCatalog.find(ProviderKind.CUSTOM, compactId).copy(contextWindow = window, isKnownWindow = true)
            val maxChars = ContextBudget.maxCompactionTranscriptChars(model, TokenizerFamily.forModel(compactId).cjkTokensPerChar)
            // A complete message fits, two never fit. A 60%-of-budget summary prevents even the next one.
            val textLength = maxChars * 6 / 10
            val messages = (0 until 12).map { i ->
                BackupMessage(
                    id = "m$i", parentId = if (i == 0) "" else "m${i - 1}",
                    role = if (i % 2 == 0) "user" else "assistant",
                    content = "BEGIN[$i]" + "x".repeat(textLength) + "END[$i]", createdAt = i.toLong(),
                )
            }
            val conversation = BackupConversation(
                "c", "Batch fixture", "CREATIVE", provider = "CUSTOM", model = mainId,
                createdAt = 0, updatedAt = 12, messages = messages,
            )
            repo.importParsed(BackupFile(exportedAt = 13, conversations = listOf(conversation)), ImportMode.MERGE)

            val firstSummary = if (longSummary) "S".repeat(textLength) else "complete first summary"
            val sent = CopyOnWriteArrayList<String>()
            val anchorsAtSend = CopyOnWriteArrayList<String>()
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                check(request.url.host == "fixture.invalid")
                val json = JSONObject(Buffer().also { request.body!!.writeTo(it) }.readUtf8())
                check(json.getString("model") == compactId)
                val wire = json.getJSONArray("messages")
                sent += wire.getJSONObject(wire.length() - 1).getString("content")
                val anchor = runBlocking { repo.getCompactions("c").singleOrNull()?.throughMessageId }
                anchorsAtSend += anchor.orEmpty()
                val first = sent.size == 1
                val choice = JSONObject().put("delta", JSONObject().put("content", if (first) firstSummary else "partial reply"))
                    .put("finish_reason", if (first) "stop" else "content_filter")
                val frame = JSONObject().put("choices", JSONArray().put(choice))
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                    .body("data: $frame\n\ndata: [DONE]\n\n".toResponseBody("text/event-stream".toMediaType())).build()
            }.build()
            val json = ChatApi.defaultJson()
            val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json)
            withContext(Dispatchers.Main) {
                val vm = ChatViewModel(
                    api, settings, repo, "fixture", MediaConfigStore(sandbox), MemoryEngine(MemoryStore(sandbox)),
                    app.container.imageGenerationController, MedicationStore(sandbox), branchLabelStore = BranchLabelStore(sandbox),
                ).also { active = it }
                withTimeout(10_000) { while (vm.activeProfileId != profile || vm.settings.model.id != mainId) delay(16) }
                vm.openConversation("c")
                withTimeout(10_000) { while (vm.switching || vm.messages.size != messages.size) delay(16) }
                vm.compactContext()
                withTimeout(10_000) { while (vm.compacting || vm.banner == null) delay(16) }
                val detail = if (longSummary) {
                    Res.get(R.string.compact_input_too_large)
                } else {
                    Res.get(R.string.compact_incomplete_error, "content_filter")
                }
                assertEquals(Res.get(R.string.compact_failed_detail, detail), vm.banner)
            }

            assertEquals(if (longSummary) listOf("") else listOf("", "m0"), anchorsAtSend.toList())
            sent.forEachIndexed { i, transcript ->
                assertTrue(transcript.length <= maxChars)
                assertTrue(messages[i].content in transcript)
                for (other in messages.indices.filter { it != i }) assertFalse("BEGIN[$other]" in transcript)
            }
            if (!longSummary) assertTrue(firstSummary in sent[1])
            val saved = repo.getCompactions("c").single()
            assertEquals("m0", saved.throughMessageId)
            assertEquals(firstSummary, saved.summary)
            assertEquals(messages.map { it.id }, repo.loadActivePath("c").map { it.id })
        } finally {
            withContext(Dispatchers.Main) { active?.viewModelScope?.coroutineContext?.job?.cancelAndJoin() }
            settings.selectProfile(previous.activeProfileId)
            settings.setCompactModel(previous.compactModelProfileId, previous.compactModelId)
            settings.removeProfile(profile)
            settings.setAutoCompact(previous.autoCompact)
            NetworkRouting.save(previousRoute)
            repo.searchIndexer.awaitPendingRequests()
            db.close()
            app.deleteDatabase(name)
            prefs.forEach { app.deleteSharedPreferences(it) }
            files.deleteRecursively()
        }
    }
}
