package com.simplechat.app.ui.chat

import android.content.ContextWrapper
import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.BackupConversation
import com.simplechat.app.data.BackupFile
import com.simplechat.app.data.BackupMessage
import com.simplechat.app.data.ChatRepository
import com.simplechat.app.data.ImportMode
import com.simplechat.app.data.Res
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.NetworkRouting
import com.simplechat.app.net.SseClient
import com.simplechat.app.net.anthropic.AnthropicApi
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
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

class CompactionAttachmentTest {
    @Test
    fun compactionIncludesFileOnlyMessagesAndKeepsOriginalBytes() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as App
        val container = app.container
        val name = "compaction-${UUID.randomUUID()}"
        val sandbox = File(app.cacheDir, name).apply { mkdirs() }
        val context = object : ContextWrapper(app) { override fun getFilesDir() = sandbox }
        val db = AppDatabase.build(app, name)
        val repo = ChatRepository(db, context)
        val imageData = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGP4H2oMAAPeAYg+TNG3AAAAAElFTkSuQmCC"
        val image = Attachment(Attachment.Kind.IMAGE, "probe.png", "image/png", imageData, 1, 1)
        val textFile = Attachment(Attachment.Kind.TEXT, "notes.txt", data = "synthetic document contents")
        val messages = (0..11).map { index ->
            BackupMessage(
                id = "m$index", parentId = if (index == 0) "" else "m${index - 1}",
                role = if (index % 2 == 0) "user" else "assistant",
                content = if (index == 0 || index == 2) "" else "dialog-$index",
                attachments = when (index) { 0 -> listOf(image); 2 -> listOf(textFile); else -> emptyList() },
                createdAt = index.toLong(),
            )
        }
        val rawRequest = CompletableDeferred<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val buffer = Buffer()
            request.body!!.writeTo(buffer)
            rawRequest.complete(buffer.readUtf8())
            val frames = "data: " + """{"choices":[{"delta":{"content":"saved summary"}}]}""" + "\n\ndata: [DONE]\n\n"
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(frames.toResponseBody("text/event-stream".toMediaType())).build()
        }.build()
        val json = ChatApi.defaultJson()
        val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json)
        val routing = NetworkRouting.flow.first()
        var active: ChatViewModel? = null
        try {
            NetworkRouting.save(routing.copy(chat = "SYSTEM"))
            val conversation = BackupConversation("c", "Fixture", "CREATIVE", createdAt = 0, updatedAt = 11, messages = messages)
            repo.importParsed(BackupFile(exportedAt = 12, conversations = listOf(conversation)), ImportMode.MERGE)
            withContext(Dispatchers.Main) {
                val vm = ChatViewModel(api, container.settingsStore, repo, "test", container.mediaConfigStore,
                    container.memoryEngine, container.imageGenerationController, container.checkInStore).also { active = it }
                vm.openConversation("c")
                withTimeout(8_000) { while (vm.switching || vm.messages.size != messages.size) delay(16) }
                vm.compactContext()
                val request = Json.parseToJsonElement(withTimeout(8_000) { rawRequest.await() })
                val transcript = request.jsonObject.getValue("messages").jsonArray.last().jsonObject.getValue("content").jsonPrimitive.content
                assertTrue(transcript.contains(Res.get(R.string.prompt_has_image)))
                assertTrue(transcript.contains("notes.txt") && transcript.contains(textFile.data))
                assertFalse(transcript.contains(imageData) || transcript.contains("dialog-11"))
                withTimeout(8_000) { while (vm.compacting) delay(16) }
                assertNull(vm.banner)
                assertEquals("saved summary", vm.compaction?.summary)
            }
            assertEquals("m5", repo.getCompactions("c").single().throughMessageId)
            assertEquals(messages.size, repo.loadActivePath("c").size)
            val restored = json.decodeFromString<BackupFile>(requireNotNull(repo.exportConversation("c")))
            assertEquals(imageData, restored.conversations.single().messages.first().attachments.single().data)
        } finally {
            withContext(Dispatchers.Main) { active?.viewModelScope?.coroutineContext?.job?.cancelAndJoin() }
            NetworkRouting.save(routing)
            db.close()
            app.deleteDatabase(name)
            sandbox.deleteRecursively()
        }
    }
}
