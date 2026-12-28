package com.simplechat.app.data

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.db.ConversationEntity
import com.simplechat.app.db.ConversationSummaryEntity
import com.simplechat.app.db.MessageEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ActiveConversationSummariesTest {
    @Test fun switchedAncestorInvalidatesLateWritesAndIndexedSummaryHits() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val chats = db.conversationDao()
            val messages = db.messageDao()
            for (i in 0..8) {
                val id = "chat-$i"
                chats.upsert(ConversationEntity(
                    id, "Topic $i", "CREATIVE", "", "", createdAt = 0, updatedAt = i.toLong(),
                ))
                messages.upsert(MessageEntity(
                    "root-$i", id, "", 0, true, "user", "Hello", createdAt = 1, status = "DONE",
                ))
            }
            val id = "chat-0"
            messages.upsertAll(listOf(
                MessageEntity("a", id, "root-0", 0, true, "assistant", "A", createdAt = 2, status = "DONE"),
                MessageEntity("child", id, "a", 0, true, "user", "Follow up", createdAt = 3, status = "DONE"),
                MessageEntity("b", id, "root-0", 1, false, "assistant", "B", createdAt = 4, status = "DONE"),
            ))
            val summaries = ActiveConversationSummaries(db)
            val old = ConversationSummaryEntity(id, "saffron", "", 3, "child", 10)
            assertTrue(summaries.save(old))
            assertFalse(summaries.save(old.copy(throughMessageId = "root-0", messageCount = 1)))
            assertFalse(summaries.save(old.copy(conversationId = "chat-1")))
            val directory = ConversationDirectoryLookup(db)
            val indexer = SearchIndexer(db)
            val search = ConversationSearch(db, indexer)
            db.searchDao().markDirty("s:$id")
            assertFalse(directory.block("self", "saffron").contains("Topic 0"))
            assertTrue(indexer.sync())
            assertTrue(directory.block("self", "saffron").contains("saffron"))
            assertTrue(search.search("self", "saffron", null, null).contains("saffron"))

            // Only the parent changes. The old child is still active and the FTS row still exists.
            messages.activate("b", id, "root-0")
            assertEquals(old, db.summaryDao().find(id))
            assertNull(summaries.find(id))
            assertFalse(directory.block("self", "saffron").contains("Topic 0"))
            assertFalse(search.search("self", "saffron", null, null).contains("Topic 0"))
            assertFalse(search.search("self", "", null, null).contains("saffron"))
            val current = ConversationSummaryEntity(id, "mint", "", 2, "b", 11)
            assertTrue(summaries.save(current))
            assertFalse(summaries.save(old.copy(updatedAt = 12)))
            assertEquals(current, summaries.find(id))
        } finally {
            db.close()
        }
    }
}
