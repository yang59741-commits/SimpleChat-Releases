package com.simplechat.app.ui.chat

import android.content.Context
import android.content.ContextWrapper
import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.data.BackupCompaction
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompactionProgressTest {
    private enum class Scenario { FILTERED_SECOND, LONG_FIRST, SPLIT_THEN_FILTERED, REWRITE }

    @Test
    fun filteredSecondBatchDoesNotReplaceFirstCommittedSummary() = checkProgress(Scenario.FILTERED_SECOND)

    @Test
    fun interruptedOversizedTurnNeverCommitsAPartialReply() = checkProgress(Scenario.LONG_FIRST)

    @Test
    fun oversizedTurnCommitsBothFragmentsBeforeTheNextTurn() = checkProgress(Scenario.SPLIT_THEN_FILTERED)

    @Test
    fun manualRewriteKeepsCoverageAndRejectsRegrowthWithoutTouchingRecentMessages() =
        checkProgress(Scenario.REWRITE)

    private fun checkProgress(scenario: Scenario) = runBlocking {
        val split = scenario == Scenario.LONG_FIRST || scenario == Scenario.SPLIT_THEN_FILTERED
        val rewrite = scenario == Scenario.REWRITE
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
            // The short fixture fits one whole exchange. The large one splits inside the first answer.
            val textLength = maxChars * (if (split || rewrite) 6 else 3) / 10
            val messages = (0 until 12).map { i ->
                BackupMessage(
                    id = "m$i", parentId = if (i == 0) "" else "m${i - 1}",
                    role = if (i % 2 == 0) "user" else "assistant",
                    // An ASCII summary of the same character length still saves tokens over Chinese.
                    content = "BEGIN[$i]" + "文".repeat(textLength) + "END[$i]", createdAt = i.toLong(),
                )
            }
            val oldSummary = "Keep the Tuesday appointment." + " An obsolete detail.".repeat(24)
            val conversation = BackupConversation(
                "c", "Batch fixture", "CREATIVE", provider = "CUSTOM", model = mainId,
                createdAt = 0, updatedAt = 12, messages = messages,
                compactions = if (rewrite) {
                    listOf(BackupCompaction("existing", "m9", oldSummary, 10, 10, scopeMessageId = "m0"))
                } else emptyList(),
            )
            repo.importParsed(BackupFile(exportedAt = 13, conversations = listOf(conversation)), ImportMode.MERGE)

            val firstSummary = when (scenario) {
                Scenario.LONG_FIRST, Scenario.SPLIT_THEN_FILTERED -> "S".repeat(textLength)
                Scenario.FILTERED_SECOND -> "complete first summary"
                Scenario.REWRITE -> "Keep the Tuesday appointment."
            }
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
                val completeAnswer = scenario == Scenario.SPLIT_THEN_FILTERED && sent.size == 2
                val reply = when {
                    first -> firstSummary
                    rewrite -> oldSummary
                    completeAnswer -> "end of first answer"
                    else -> "partial reply"
                }
                val choice = JSONObject().put("delta", JSONObject().put("content", reply))
                    .put("finish_reason", if (first || rewrite || completeAnswer) "stop" else "content_filter")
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
                if (rewrite) {
                    val before = vm.contextStats
                    vm.compactContext(auto = true)
                    withTimeout(10_000) { while (vm.compacting) delay(16) }
                    assertTrue(sent.isEmpty())
                    vm.compactContext()
                    withTimeout(10_000) { while (vm.compacting) delay(16) }
                    assertNull(vm.banner)
                    assertTrue(oldSummary in sent.single())
                    assertEquals(firstSummary, vm.compaction?.summary)
                    assertEquals("m9", vm.compaction?.throughMessageId)
                    val after = vm.contextStats
                    assertTrue(after.summaryTokens in 1 until before.summaryTokens)
                    assertTrue(after.compactedOriginalTokens > after.summaryTokens)
                    assertEquals(before.compactedOriginalTokens, after.compactedOriginalTokens)
                    assertTrue(after.compactedTokenSaving > before.compactedTokenSaving)

                    val committed = requireNotNull(vm.compaction)
                    vm.compactContext()
                    withTimeout(10_000) { while (vm.compacting) delay(16) }
                    assertEquals(Res.get(R.string.compact_no_saving), vm.banner)
                    assertEquals(listOf("m9", "m9"), anchorsAtSend.toList())
                    assertTrue(firstSummary in sent.last())
                    assertTrue(sent.none { "BEGIN[" in it })
                    assertEquals(committed, vm.compaction)
                    assertEquals(committed, repo.getCompactions("c").single())
                    return@withContext
                }
                vm.compactContext()
                withTimeout(10_000) { while (vm.compacting || vm.banner == null) delay(16) }
                val detail = Res.get(R.string.compact_incomplete_error, "content_filter")
                assertEquals(Res.get(R.string.compact_failed_detail, detail), vm.banner)
            }

            val path = repo.loadActivePath("c")
            assertEquals(messages.map { it.id }, path.map { it.id })
            assertEquals(messages.map { it.content }, path.map { it.content })
            if (rewrite) return@runBlocking
            assertTrue(sent.all { it.length <= maxChars })
            assertTrue(messages[0].content in sent.first())
            assertTrue(sent.drop(1).none { firstSummary in it || "BEGIN[0]" in it })
            if (split) {
                assertTrue("BEGIN[1]" in sent[0] && "END[1]" !in sent[0])
                assertTrue("BEGIN[1]" !in sent[1] && "END[1]" in sent[1])
                val start = sent[0].substringAfter("BEGIN[1]").takeWhile { it == '文' }
                val end = sent[1].substringBefore("END[1]").takeLastWhile { it == '文' }
                assertEquals(messages[1].content, "BEGIN[1]$start${end}END[1]")
                assertTrue(sent.take(2).none { "BEGIN[2]" in it })
                if (scenario == Scenario.LONG_FIRST) {
                    assertEquals(listOf("", ""), anchorsAtSend.toList())
                    assertTrue(repo.getCompactions("c").isEmpty())
                    return@runBlocking
                }
                assertEquals(listOf("", "", "m1"), anchorsAtSend.toList())
                assertTrue(messages[2].content in sent[2])
                assertFalse("end of first answer" in sent[2])
            } else {
                assertEquals(listOf("", "m1"), anchorsAtSend.toList())
                sent.forEachIndexed { index, transcript ->
                    val batch = (2 * index)..(2 * index + 1)
                    for (i in batch) assertTrue(messages[i].content in transcript)
                    for (i in messages.indices.filterNot { it in batch }) assertFalse("BEGIN[$i]" in transcript)
                }
            }
            val saved = repo.getCompactions("c").single()
            assertEquals("m1", saved.throughMessageId)
            assertEquals("m0", saved.segments.single().startId)
            assertEquals("m1", saved.segments.single().endId)
            assertEquals(if (split) "$firstSummary\nend of first answer" else firstSummary, saved.summary)
            assertEquals(saved.summary, saved.segments.single().text)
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
