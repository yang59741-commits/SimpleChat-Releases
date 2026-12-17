package com.simplechat.app.db

import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.data.ChatDraftStore
import com.simplechat.app.data.Attachment
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CompactionScopeMigrationTest {
    @Test
    fun version12SummaryAndItsMessagesSurviveAndNewScopesRoundTrip() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext.applicationContext
        val name = "compaction-scope-${UUID.randomUUID()}.db"
        val schema = instrumentation.context.assets.open("com.simplechat.app.db.AppDatabase/12.json")
            .bufferedReader().use { JSONObject(it.readText()).getJSONObject("database") }

        try {
            context.openOrCreateDatabase(name, 0, null).use { old ->
                createVersion12Tables(old, schema)
                old.execSQL("""INSERT INTO conversations(id,title,mode,provider,model,createdAt,updatedAt,pinned)
                    VALUES ('chat','Saved conversation','CREATIVE','DEEPSEEK','test',1,4,0)""")
                old.execSQL("""INSERT INTO messages(id,conversationId,parentId,variantIndex,active,role,content,status,excluded,createdAt)
                    VALUES ('anchor','chat','',0,1,'user','Original question','DONE',0,2),
                           ('branch','chat','anchor',0,1,'assistant','Original answer','DONE',0,3)""")
                old.execSQL("""INSERT INTO compactions(id,conversationId,throughMessageId,summary,createdAt,updatedAt)
                    VALUES ('old','chat','anchor','Prior recap',3,4)""")
                old.execSQL("""INSERT INTO drafts(conversationId,text,updatedAt,title)
                    VALUES ('','Old draft',4,'Working title')""")
                old.version = 12
            }

            val migrated = AppDatabase.build(context, name)
            try {
                val drafts = ChatDraftStore(migrated, context)
                val original = drafts.load(DraftEntity.NewConversation)
                assertEquals("Old draft", original.text)
                assertEquals(emptyList<Attachment>(), original.attachments)
                val file = Attachment(Attachment.Kind.TEXT, "draft.txt", data = "note")
                drafts.save(DraftEntity.NewConversation, original.text, listOf(file))
                assertEquals("Working title", migrated.draftDao().findTitle(DraftEntity.NewConversation))
                assertEquals(listOf(file), drafts.load(DraftEntity.NewConversation).attachments)

                val old = migrated.compactionDao().getFor("chat").single()
                assertEquals("old", old.id)
                assertEquals("anchor", old.throughMessageId)
                assertEquals("Prior recap", old.summary)
                assertEquals(3L, old.createdAt)
                assertEquals(4L, old.updatedAt)
                assertNull(old.scopeMessageId)
                val anchor = requireNotNull(migrated.messageDao().findById(old.throughMessageId))
                assertEquals(old.conversationId, anchor.conversationId)
                assertEquals("Original question", anchor.content)
                val branch = requireNotNull(migrated.messageDao().findById("branch"))
                assertEquals(anchor.id, branch.parentId)
                assertEquals("Original answer", branch.content)

                val scoped = old.copy(id = "scoped", scopeMessageId = branch.id, summary = "Branch recap")
                migrated.compactionDao().upsert(scoped)
                assertEquals(setOf(old, scoped), migrated.compactionDao().getFor("chat").toSet())
            } finally {
                migrated.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    private fun createVersion12Tables(db: SQLiteDatabase, schema: JSONObject) {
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
