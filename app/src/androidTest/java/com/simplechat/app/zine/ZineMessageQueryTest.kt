package com.simplechat.app.zine

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.db.ConversationEntity
import com.simplechat.app.db.MessageEntity
import com.simplechat.app.media.DoubaoRealtimeProtocol
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZineMessageQueryTest {
    @Test
    fun weeklyExcerptsFollowTheSelectedTreeIncludingAncestorsOutsideTheWeek() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            db.conversationDao().upsert(ConversationEntity("c", "chat", "CREATIVE", "", "", createdAt = 0, updatedAt = 0))
            val messages = db.messageDao()
            suspend fun add(
                id: String, parent: String, active: Boolean, variant: Int, time: Long,
                excluded: Boolean = false, role: String = "user", model: String? = null, status: String = "DONE", content: String = id,
            ) {
                messages.upsert(MessageEntity(
                    id, "c", parent, variant, active, role, content,
                    excluded = excluded, createdAt = time, model = model, status = status,
                ))
            }
            add("root", "", true, 0, 1)
            add("old", "root", false, 0, 2)
            add("hidden-descendant", "old", true, 0, 10)
            add("selected", "root", true, 1, 3, excluded = true)
            add("visible", "selected", true, 2, 11)
            add("duplicate-active", "selected", true, 1, 12)
            add("visible-child", "visible", true, 0, 13)
            assertEquals(listOf("visible", "visible-child"), messages.zineMessagesBetween(10, 13).map { it.id })
            assertFalse(messages.hasZineUserMessageBetween(10, 10))
            assertFalse(messages.hasZineUserMessageBetween(12, 12))
            assertTrue(messages.hasZineUserMessageBetween(11, 11))

            val voice = DoubaoRealtimeProtocol.MODEL_LABEL
            add("excluded", "visible-child", true, 0, 14, excluded = true)
            add("error", "excluded", true, 0, 15, status = "ERROR")
            add("stream", "error", true, 0, 16, status = "STREAMING")
            add("reply", "stream", true, 0, 17, role = "assistant")
            add("voice", "reply", true, 0, 18, role = "assistant", model = voice)
            add("stopped", "voice", true, 0, 19, role = "UsEr", status = "STOPPED")
            add("another", "stopped", true, 0, 19, role = "assistant", model = voice)
            assertFalse(messages.hasZineUserMessageBetween(14, 18))
            assertTrue(messages.hasZineUserMessageBetween(19, 19))
            val draft = messages.zineDraftMessagesBetween(10, 19, voice)
            assertEquals(listOf("visible", "visible-child", "voice", "stopped", "another"), draft.map { it.id })
            val full = messages.zineMessagesBetween(10, 19)
            assertEquals("reply", full.single { it.id == "reply" }.content)
            assertEquals(full.filter { it.role.equals("user", true) || it.model == voice }.map { it.copy(content = "") }, draft)

        } finally {
            db.close()
        }
    }
}
