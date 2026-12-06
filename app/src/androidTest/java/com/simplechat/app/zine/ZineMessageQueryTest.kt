package com.simplechat.app.zine

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.db.ConversationEntity
import com.simplechat.app.db.MessageEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class ZineMessageQueryTest {
    @Test
    fun weeklyExcerptsFollowTheSelectedTreeIncludingAncestorsOutsideTheWeek() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            db.conversationDao().upsert(ConversationEntity("c", "chat", "CREATIVE", "", "", createdAt = 0, updatedAt = 0))
            val messages = db.messageDao()
            suspend fun add(id: String, parent: String, active: Boolean, variant: Int, time: Long, excluded: Boolean = false) {
                messages.upsert(MessageEntity(id, "c", parent, variant, active, "user", id, excluded = excluded, createdAt = time))
            }
            add("root", "", true, 0, 1)
            add("old", "root", false, 0, 2)
            add("hidden-descendant", "old", true, 0, 10)
            add("selected", "root", true, 1, 3, excluded = true)
            add("visible", "selected", true, 2, 11)
            add("duplicate-active", "selected", true, 1, 12)
            add("visible-child", "visible", true, 0, 13)
            assertEquals(listOf("visible", "visible-child"), messages.zineMessagesBetween(10, 13).map { it.id })
        } finally {
            db.close()
        }
    }
}
