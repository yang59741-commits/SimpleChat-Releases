package com.simplechat.app.ui.chat

import android.content.Context
import android.content.ContextWrapper
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.data.BranchLabelStore
import com.simplechat.app.data.ChatRepository
import com.simplechat.app.data.SettingsStore
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.media.ImageGenerationController
import com.simplechat.app.media.ImageHistoryStore
import com.simplechat.app.media.MediaApi
import com.simplechat.app.media.MediaConfig
import com.simplechat.app.media.MediaConfigStore
import com.simplechat.app.medication.MedicationStore
import com.simplechat.app.memory.MemoryEngine
import com.simplechat.app.memory.MemoryStore
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.SseClient
import com.simplechat.app.net.anthropic.AnthropicApi
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImmersiveRoleplayConversationTest {
    private suspend fun ChatViewModel.open(id: String) {
        openConversation(id)
        withTimeout(10_000) { while (switching || currentConversationId != id) delay(16) }
    }

    @Test
    fun confirmationIsBoundToOneConversationAndSurvivesReopening() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val name = "immersive-${UUID.randomUUID()}"
        val root = File(app.cacheDir, name).apply { mkdirs() }
        val prefs = ConcurrentHashMap.newKeySet<String>()
        val sandbox = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir() = root
            override fun getCacheDir() = root
            override fun getSharedPreferences(key: String, mode: Int) =
                app.getSharedPreferences("$name-$key".also(prefs::add), mode)
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val db = AppDatabase.build(app, name)
        val repo = ChatRepository(db, sandbox)
        var active: ChatViewModel? = null
        try {
            val settings = SettingsStore(sandbox, PreferenceDataStoreFactory.create(scope = scope) {
                File(root, "fixture.preferences_pb")
            })
            settings.setConversationSummaries(false)
            val client = OkHttpClient.Builder().addInterceptor { error("Unexpected network request") }.build()
            val json = ChatApi.defaultJson()
            val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json)
            val images = ImageGenerationController(
                ImageHistoryStore(root), scope, { MediaConfig() }, { it },
                generate = { _, _, _ -> error("Unexpected image generation") },
            )
            fun newModel() = ChatViewModel(
                api, settings, repo, "fixture", MediaConfigStore(sandbox, settings), MemoryEngine(MemoryStore(sandbox)),
                images, MedicationStore(sandbox), mediaApi = MediaApi(client.newBuilder()),
                branchLabelStore = BranchLabelStore(sandbox),
            ).also { active = it }

            val a = repo.createConversation(ConversationMode.CREATIVE, "CUSTOM", "fixture", title = "A")
            val b = repo.createConversation(ConversationMode.CREATIVE, "CUSTOM", "fixture", title = "B")
            val user = repo.appendUserMessage(a, "旧问题")
            val answer = repo.appendRealtimeAssistantMessage(a, user.id, "旧回答", MessageStatus.DONE, "fixture")
            val history = listOf(user.id to user.content, answer.id to answer.content)
            withContext(Dispatchers.Main) {
                val first = newModel()
                first.open(a)
                val target = first.immersiveTargetKey
                first.open(b)
                first.enableImmersiveRoleplay(target)
                assertFalse(first.immersiveRoleplay)
                first.open(a)
                assertNull(first.immersiveRoleplaySince)
                first.enableImmersiveRoleplay(first.immersiveTargetKey)
                withTimeout(10_000) { while (!first.immersiveRoleplay) delay(16) }
                val since = checkNotNull(first.immersiveRoleplaySince)
                assertEquals(history, first.messages.map { it.id to it.content })
                assertFalse(first.messages.last().isImmersiveReply(since))
                first.viewModelScope.coroutineContext.job.cancelAndJoin()

                val reopened = newModel()
                reopened.open(a)
                assertTrue(reopened.immersiveRoleplay)
                assertEquals(since, reopened.immersiveRoleplaySince)
                assertEquals(history, reopened.messages.map { it.id to it.content })
                reopened.enableImmersiveRoleplay(reopened.immersiveTargetKey)
                assertEquals(since, reopened.immersiveRoleplaySince)
                reopened.open(b)
                assertFalse(reopened.immersiveRoleplay)
                assertNull(reopened.immersiveRoleplaySince)

                reopened.newConversation()
                val draft = reopened.immersiveTargetKey
                reopened.enableImmersiveRoleplay(draft)
                reopened.enableImmersiveRoleplay(draft)
                withTimeout(10_000) { while (!reopened.immersiveRoleplay) delay(16) }
                val created = checkNotNull(reopened.currentConversationId)
                assertTrue(created != a && created != b)
                assertTrue(reopened.messages.isEmpty())
                reopened.newConversation()
                reopened.enableImmersiveRoleplay(draft)
                assertNull(reopened.currentConversationId)
                assertFalse(reopened.immersiveRoleplay)
                reopened.open(created)
                assertTrue(reopened.immersiveRoleplay)
                assertEquals(setOf(a, b, created), repo.observeConversationIds().first().toSet())
            }
        } finally {
            withContext(Dispatchers.Main) { active?.viewModelScope?.coroutineContext?.job?.cancelAndJoin() }
            scope.coroutineContext.job.cancelAndJoin()
            repo.searchIndexer.awaitPendingRequests()
            db.close()
            app.deleteDatabase(name)
            prefs.forEach { app.deleteSharedPreferences(it) }
            root.deleteRecursively()
        }
    }
}
