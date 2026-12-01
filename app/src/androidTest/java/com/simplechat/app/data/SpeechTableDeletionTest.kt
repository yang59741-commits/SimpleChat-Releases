package com.simplechat.app.data

import android.content.Context
import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.db.ConversationEntity
import com.simplechat.app.db.MessageEntity
import com.simplechat.app.media.SpeechTableSummaryCache
import com.simplechat.app.ui.chat.SpeechBlock
import com.simplechat.app.ui.chat.planSpeechBlocks
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpeechTableDeletionTest {
    @Test
    fun deletingSubtreesConversationsAndAllHistoryEvictsOnlyTheirSummaries() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val run = "speech-deletion-${UUID.randomUUID()}"
        val root = File(app.cacheDir, run).apply { mkdirs() }
        val storage = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getCacheDir(): File = root
            override fun getFilesDir(): File = File(root, "files")
        }
        val db = AppDatabase.build(app, run)
        try {
            val messages = db.messageDao()
            val cache = SpeechTableSummaryCache.default(storage) { messages.findExistingId(it) != null }
            val repository = ChatRepository(db, storage, tableSummaryCache = cache)
            val markdown = "| A | B |\n| --- | --- |\n| 1 | 2 |"
            for (conversation in listOf("first", "second", "kept")) {
                db.conversationDao().upsert(ConversationEntity(
                    id = conversation, title = conversation, mode = "CREATIVE", provider = "DEEPSEEK",
                    model = "test", createdAt = 1, updatedAt = 1,
                ))
            }
            suspend fun seed(id: String, conversation: String, parent: String = MessageEntity.ROOT_PARENT): SpeechBlock.Table {
                messages.upsert(MessageEntity(
                    id = id, conversationId = conversation, parentId = parent, variantIndex = 0,
                    active = true, role = "assistant", content = markdown, createdAt = 1,
                ))
                val owned = planSpeechBlocks(markdown, messageId = id).filterIsInstance<SpeechBlock.Table>().single()
                cache.put(owned, id)
                assertEquals(id, cache.get(owned))
                return owned
            }
            suspend fun assertEvicted(block: SpeechBlock.Table) {
                assertNull(cache.get(block))
                cache.put(block, "late summary")
                assertNull(cache.get(block))
            }

            val retainedParent = seed("parent", "first")
            val branch = seed("branch", "first", "parent")
            val child = seed("child", "first", "branch")
            val second = seed("another", "second")
            val kept = seed("remaining", "kept")

            repository.deleteMessage("branch")
            assertEvicted(branch)
            assertEvicted(child)
            assertEquals("parent", cache.get(retainedParent))
            assertEquals("another", cache.get(second))

            repository.deleteConversations(listOf("first", "second"))
            assertEvicted(retainedParent)
            assertEvicted(second)
            assertEquals("remaining", cache.get(kept))

            repository.deleteAllConversations()
            assertEvicted(kept)
        } finally {
            db.close()
            app.deleteDatabase(run)
            root.deleteRecursively()
        }
    }
}
