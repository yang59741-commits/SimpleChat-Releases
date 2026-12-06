package com.simplechat.app.ui.chat

import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.App
import com.simplechat.app.data.BackupCompaction
import com.simplechat.app.data.BackupConversation
import com.simplechat.app.data.BackupFile
import com.simplechat.app.data.BackupMessage
import com.simplechat.app.data.ChatRepository
import com.simplechat.app.data.ImportMode
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.SseClient
import com.simplechat.app.net.anthropic.AnthropicApi
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BranchCompactionActionsTest {
    @Test
    fun editAndClearSharedSummaryStayOnTheSelectedBranchAfterReopening() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as App
        val name = "branch-compaction-${UUID.randomUUID()}"
        val db = AppDatabase.build(app, name)
        val repo = ChatRepository(db, app)
        val client = OkHttpClient.Builder().addInterceptor {
            error("A local summary edit must not make an HTTP request")
        }.build()
        val json = ChatApi.defaultJson()
        val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json)
        val services = app.container
        fun newViewModel() = ChatViewModel(
            api, services.settingsStore, repo, "fixture", services.mediaConfigStore, services.memoryEngine,
            services.imageGenerationController, services.medicationStore,
        )

        // Both assistant variants inherit the summary of the same user message.
        val conversation = BackupConversation(
            id = name, title = "Fixture", mode = "CREATIVE", createdAt = 1, updatedAt = 3,
            messages = listOf(
                BackupMessage("root", role = "user", content = "question", createdAt = 1),
                BackupMessage("a", "root", role = "assistant", content = "A", createdAt = 2),
                BackupMessage("b", "root", variantIndex = 1, active = false, role = "assistant", content = "B", createdAt = 3),
            ),
            compactions = listOf(BackupCompaction("shared", "root", "shared summary", 3, 3)),
        )
        suspend fun await(check: () -> Boolean) = withTimeout(10_000) {
            while (!check()) delay(16)
        }
        suspend fun switch(vm: ChatViewModel, index: Int, expected: String) {
            vm.switchVariant(vm.messages.last(), index)
            await { vm.messages.lastOrNull()?.id == expected }
        }
        var active: ChatViewModel? = null
        try {
            val report = repo.importParsed(BackupFile(exportedAt = 4, conversations = listOf(conversation)), ImportMode.MERGE)
            assertTrue(report.failures.isEmpty())
            withContext(Dispatchers.Main) {
                val vm = newViewModel().also { active = it }
                vm.openConversation(name)
                await { !vm.switching && vm.messages.lastOrNull()?.id == "a" }
                assertEquals("shared summary", vm.compaction?.summary)

                vm.updateCompactionSummary("edited on A")
                await { vm.compaction?.summary == "edited on A" }
                switch(vm, 1, "b")
                assertEquals("shared summary", vm.compaction?.summary)
                switch(vm, 0, "a")
                assertEquals("edited on A", vm.compaction?.summary)

                vm.clearCompaction()
                await { vm.compaction == null }
                vm.viewModelScope.coroutineContext.job.cancelAndJoin()
                val reopened = newViewModel().also { active = it }
                reopened.openConversation(name)
                await { !reopened.switching && reopened.messages.lastOrNull()?.id == "a" }
                assertNull(reopened.compaction)
                switch(reopened, 1, "b")
                assertEquals("shared summary", reopened.compaction?.summary)
                switch(reopened, 0, "a")
                assertNull(reopened.compaction)
            }
            val records = repo.getCompactions(name)
            assertEquals("shared summary", records.single { it.id == "shared" }.summary)
            assertTrue(records.any { it.scopeMessageId == "a" && it.summary.isEmpty() })
        } finally {
            withContext(Dispatchers.Main) { active?.viewModelScope?.coroutineContext?.job?.cancelAndJoin() }
            db.close()
            app.deleteDatabase(name)
        }
    }
}
