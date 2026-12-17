package com.simplechat.app.db

import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.data.MessageDigests
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageDigestMigrationTest {

    @Test
    fun version14MigratesTo15WithIndexNoForeignKeysAndCleanupTriggers() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext.applicationContext
        val name = "message-digest-v14-v15-${UUID.randomUUID()}.db"
        val schema = instrumentation.context.assets.open("com.simplechat.app.db.AppDatabase/14.json")
            .bufferedReader().use { JSONObject(it.readText()).getJSONObject("database") }

        try {
            context.openOrCreateDatabase(name, 0, null).use { old ->
                createVersion14Tables(old, schema)
                old.execSQL(
                    """INSERT INTO conversations(id,title,mode,provider,model,createdAt,updatedAt,pinned,unseenReply)
                    VALUES ('conv-1','Saved v14 chat','CREATIVE','DEEPSEEK','test',1,4,0,0),
                           ('conv-2','Second v14 chat','CREATIVE','DEEPSEEK','test',1,5,0,0)""",
                )
                old.execSQL(
                    """INSERT INTO messages(id,conversationId,parentId,variantIndex,active,role,content,status,excluded,createdAt)
                    VALUES ('u1','conv-1','',0,1,'user','User prompt','DONE',0,2),
                           ('a1','conv-1','u1',0,1,'assistant','Original assistant answer','DONE',0,3),
                           ('a2','conv-1','a1',0,1,'assistant','Second assistant answer','DONE',0,4),
                           ('u2','conv-2','',0,1,'user','Other prompt','DONE',0,2),
                           ('b1','conv-2','u2',0,1,'assistant','Other answer','DONE',0,3)""",
                )
                old.version = 14
            }

            val migrated = AppDatabase.build(context, name)
            try {
                // 1. Existing v14 data survives migration.
                assertEquals("Saved v14 chat", migrated.conversationDao().findById("conv-1")?.title)
                assertEquals("Original assistant answer", migrated.messageDao().findById("a1")?.content)

                // 2. Schema invariants: conversationId index exists, NO foreign keys, all 3 digest triggers present.
                val rawDb = migrated.openHelper.writableDatabase
                val foreignKeys = rawDb.query("PRAGMA foreign_key_list(message_digests)").use { it.count }
                assertEquals(0, foreignKeys)

                val indexNames = mutableSetOf<String>()
                rawDb.query("PRAGMA index_list(message_digests)").use { cursor ->
                    val nameIdx = cursor.getColumnIndex("name")
                    while (cursor.moveToNext()) {
                        if (nameIdx >= 0) indexNames += cursor.getString(nameIdx)
                    }
                }
                assertTrue("index_message_digests_conversationId" in indexNames)

                val triggerNames = mutableSetOf<String>()
                rawDb.query("SELECT name FROM sqlite_master WHERE type = 'trigger'").use { cursor ->
                    while (cursor.moveToNext()) triggerNames += cursor.getString(0)
                }
                assertTrue("digest_messages_ad" in triggerNames)
                assertTrue("digest_messages_au" in triggerNames)
                assertTrue("digest_conversations_ad" in triggerNames)

                // 3. Upsert and query by conversationId / conversationIds.
                val dao = migrated.messageDigestDao()
                val d1 = MessageDigestEntity(
                    messageId = "a1",
                    conversationId = "conv-1",
                    contentHash = MessageDigests.contentHash("Original assistant answer"),
                    spokenSummary = "第一条精简摘要。",
                    updatedAt = 100L,
                )
                val d2 = MessageDigestEntity(
                    messageId = "a2",
                    conversationId = "conv-1",
                    contentHash = MessageDigests.contentHash("Second assistant answer"),
                    spokenSummary = "第二条精简摘要。",
                    updatedAt = 101L,
                )
                val d3 = MessageDigestEntity(
                    messageId = "b1",
                    conversationId = "conv-2",
                    contentHash = MessageDigests.contentHash("Other answer"),
                    spokenSummary = "另一会话精简摘要。",
                    updatedAt = 102L,
                )
                dao.upsert(d1)
                dao.upsertAll(listOf(d2, d3))
                assertEquals(setOf(d1, d2), dao.getForConversation("conv-1").toSet())
                assertEquals(d1, dao.find("a1"))
                assertEquals(setOf(d1, d2, d3), dao.getForConversations(listOf("conv-1", "conv-2")).toSet())

                // 4. digest_messages_au: non-content or identical-content update preserves digest; content edit deletes it.
                rawDb.execSQL("UPDATE messages SET status = 'STOPPED' WHERE id = 'a1'")
                rawDb.execSQL("UPDATE messages SET content = 'Original assistant answer' WHERE id = 'a1'")
                assertNotNull(dao.find("a1"))

                rawDb.execSQL("UPDATE messages SET content = 'Edited assistant answer' WHERE id = 'a1'")
                assertNull(dao.find("a1"))
                assertNotNull(dao.find("a2"))
                assertNotNull(dao.find("b1"))

                // 5. digest_messages_ad: deleting a message deletes its digest automatically.
                migrated.messageDao().deleteByIds(listOf("a2"))
                assertNull(dao.find("a2"))
                assertTrue(dao.getForConversation("conv-1").isEmpty())
                assertNotNull(dao.find("b1"))

                // 6. digest_conversations_ad: deleting a conversation deletes all of its digests automatically.
                migrated.conversationDao().delete("conv-2")
                assertNull(dao.find("b1"))
                assertTrue(dao.getForConversation("conv-2").isEmpty())
            } finally {
                migrated.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    private fun createVersion14Tables(db: SQLiteDatabase, schema: JSONObject) {
        val entities = schema.getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val entity = entities.getJSONObject(i)
            val name = entity.getString("tableName")
            fun create(sql: String) = db.execSQL(sql.replace("\${TABLE_NAME}", name))
            create(entity.getString("createSql"))
            val indices = entity.optJSONArray("indices") ?: continue
            for (j in 0 until indices.length()) create(indices.getJSONObject(j).getString("createSql"))
        }
        val setup = schema.getJSONArray("setupQueries")
        for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
    }
}
