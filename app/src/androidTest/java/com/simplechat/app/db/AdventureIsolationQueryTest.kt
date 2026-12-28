package com.simplechat.app.db

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AdventureIsolationQueryTest {
    @Test fun drawerAndBackupKeepStoriesWhileDailyQueriesExcludeThem() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val chats = db.conversationDao()
            val messages = db.messageDao()
            val search = db.searchDao()
            val daily = setOf("daily", "home")
            val fiction = setOf("legacy", "active", "ended", "returned")
            val all = daily + fiction
            all.forEachIndexed { index, id ->
                chats.upsert(ConversationEntity(
                    id, "Train $id", "CREATIVE", "", "", createdAt = 0, updatedAt = index.toLong(),
                    fictionalChat = id in fiction, adventureState = id.takeUnless { it == "legacy" || it == "daily" },
                ))
                messages.upsert(MessageEntity(
                    "m-$id", id, "", 0, true, "user", "Train", createdAt = index.toLong(), status = "DONE",
                    attachments = """[{"kind":"TEXT","data":"Test"}]""",
                ))
            }
            assertEquals(all, chats.observeAll().first().map { it.id }.toSet())
            assertEquals(all, chats.importCandidates().map { it.id }.toSet())
            assertEquals(daily, chats.allLinkedHeaders().map { it.id }.toSet())
            assertEquals(daily, chats.linkedRecentConversations("other", 2).map { it.id }.toSet())
            assertEquals(daily, chats.linkedTitleCandidates("other", "train").map { it.id }.toSet())
            assertEquals(daily, chats.linkedBodyCandidates("other", "train").map { it.id }.toSet())
            assertEquals(daily, db.summaryDao().stale("other", 2).map { it.id }.toSet())
            assertEquals(daily, search.activeUserMessagesForEmbedding(2).map { it.conversationId }.toSet())
            assertEquals(daily, messages.zineMessagesBetween(0, 9).map { it.conversationId }.toSet())
            assertFalse(messages.hasZineUserMessageBetween(2, 9))
            assertTrue(messages.zineDraftMessagesBetween(2, 9, "voice").isEmpty())
            // 旧索引或备份替换可能留下同 ID 摘要，读取时仍以当前会话的隔离标记为准。
            for (id in all) db.summaryDao().upsert(ConversationSummaryEntity(id, "Train", "", 1, "m-$id", 10))
            assertEquals(daily, db.summaryDao().getAll().map { it.conversationId }.toSet())
            assertEquals(daily, db.summaryDao().findAll(all.toList()).map { it.conversationId }.toSet())
            for (id in fiction) {
                assertNull(db.summaryDao().find(id))
                assertEquals("Train $id", chats.findTitle(id))
                assertNull(chats.linkedHeader(id))
                assertTrue(messages.linkedMessageRows(id, "").isEmpty())
                assertNull(search.title(id))
                assertNull(search.sourceMessage("m-$id"))
                assertNull(search.sourceTextAttachmentChunk("m-$id"))
            }
        } finally {
            db.close()
        }
    }
}
