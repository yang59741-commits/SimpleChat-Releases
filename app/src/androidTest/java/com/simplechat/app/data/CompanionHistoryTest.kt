package com.simplechat.app.data

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.db.ConversationEntity
import com.simplechat.app.db.MessageEntity
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanionHistoryTest {
    @Test fun olderThanTheRecentWindowStillRequiresConsentRoleAndActiveAncestors() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val day = 86_400_000L
        val now = LocalDate.of(2026, 6, 15).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        try {
            val chats = db.conversationDao()
            val messages = db.messageDao()
            val history = CompanionHistory(db)
            suspend fun pair(
                id: String, at: Long, text: String, role: String = "role", fiction: Boolean = false,
                excluded: Boolean = false, parent: String = "",
            ) {
                chats.upsert(ConversationEntity(
                    id, "Topic $id", "CREATIVE", "", "", createdAt = at, updatedAt = at, fictionalChat = fiction,
                ))
                if (parent.isNotEmpty()) {
                    messages.upsert(MessageEntity(
                        parent, id, "", 0, false, "user", "abandoned", createdAt = at - 2,
                    ))
                }
                messages.upsertAll(listOf(
                    MessageEntity("u$id", id, parent, 0, true, "user", text, createdAt = at - 1, excluded = excluded),
                    MessageEntity("a$id", id, "u$id", 0, true, "assistant", "Yes", createdAt = at, companionScope = role),
                ))
            }
            val old = now - 150 * day + day / 2
            val subject = "We discussed the aquarium"
            db.withTransaction {
                for (n in 1..125) pair("recent$n", now - n * day, "我准备看第${n}集")
                pair("old", old, subject)
                pair("date", old - day, "我们一起看展")
                pair("paused", old, subject)
                pair("fiction", old, subject, fiction = true)
                pair("other", old, subject, role = "different")
                pair("unselected", old, subject, parent = "inactive")
                pair("excluded", old, subject, excluded = true)
                pair("future", now, subject)
                for (id in listOf("old", "paused", "fiction", "other", "unselected", "excluded", "future")) {
                    db.searchDao().markDirty("m:u$id")
                }
            }
            assertTrue(SearchIndexer(db).sync())
            val blocked = setOf("paused", "fiction", "other", "unselected", "excluded", "future")
            suspend fun lookup(text: String, include: Set<String> = emptySet()) = history.candidates(
                "role", now, "self", setOf("paused"), text, text, include,
            ).map { it.conversationId }.toSet()

            assertFalse(db.messageDao().companionEvidence("role", now).any { it.conversationId == "old" })
            val matches = lookup("Do you remember the aquarium?")
            assertTrue("old" in matches)
            assertTrue(matches.intersect(blocked).isEmpty())
            val continued = lookup("后来呢？", (blocked + "old").mapTo(hashSetOf()) { "a$it" })
            assertTrue("old" in continued && continued.intersect(blocked).isEmpty())
            val date = LocalDate.of(2026, 6, 15).minusDays(151)
            assertTrue("date" in lookup("${date}我们聊过什么？"))
            val directory = ConversationDirectoryLookup(db)
            val dated = directory.block("self", "${date}我们聊过什么？", now)
            assertTrue("Topic date" in dated)
            assertFalse("Topic old" in dated)
            assertFalse("Topic date" in directory.block("self", "我准备${date}去看海", now))
            assertTrue(lookup("别查其他会话").isEmpty())
            db.searchDao().markDirty("m:uold")
            assertFalse("old" in lookup("Do you remember the aquarium?"))
        } finally {
            db.close()
        }
    }
}
