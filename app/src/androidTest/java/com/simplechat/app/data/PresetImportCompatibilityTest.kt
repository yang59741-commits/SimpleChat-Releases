package com.simplechat.app.data

import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.db.AppDatabase
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PresetImportCompatibilityTest {
    // Keep the 1.8.1 wire format independent of the current serializer, including the unsegmented recap.
    private fun legacyBackup(id: String, persona: String, order: List<String>) = """
        {
          "format":"simplechat-backup","version":2,"exportedAt":10,
          "presets":[
            {"id":"persona","name":"Role","content":"$persona","createdAt":1,"updatedAt":9},
            {"id":"style","name":"Style","content":"Concise","createdAt":1}
          ],
          "conversations":[{
            "id":"$id","title":"Chat $id","mode":"CREATIVE","createdAt":2,"updatedAt":8,
            "enabledPresetIds":[${order.joinToString { "\"$it\"" }}],
            "messages":[
              {"id":"$id-q","role":"user","content":"Where?","createdAt":3},
              {"id":"$id-a","role":"assistant","parentId":"$id-q","content":"At sea","createdAt":4}
            ],
            "compactions":[{
              "id":"$id-recap","throughMessageId":"$id-a","summary":"At sea, $id","createdAt":5,"updatedAt":6
            }]
          }]
        }
    """.trimIndent()

    @Test
    fun legacyImportCreatesPresetsFirstAndKeepsExistingLinksWhenUpdatingThem() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val name = "preset-import-${UUID.randomUUID()}.db"
        val db = AppDatabase.build(app, name)
        val repo = ChatRepository(db, app)
        try {
            val oldOrder = listOf("style", "persona")
            val newOrder = listOf("persona", "style")
            val first = legacyBackup("old", "Pilot", oldOrder)
            val second = legacyBackup("new", "Captain", newOrder)
            for (backup in listOf(first, second)) {
                val report = repo.importBackup(backup, ImportMode.MERGE)
                assertTrue(report.failures.isEmpty())
                assertEquals(1, report.conversations)
                assertEquals(2, report.messages)
                assertEquals(oldOrder, repo.getEnabledPresetIds("old"))
            }
            assertEquals(newOrder, repo.getEnabledPresetIds("new"))
            val exported = backupJson.decodeFromString<BackupFile>(repo.exportBackup())
            assertEquals("Captain", exported.presets.single { it.id == "persona" }.content)
            val chats = exported.conversations.associateBy { it.id }
            assertEquals(setOf("old", "new"), chats.keys)
            for ((id, expected) in mapOf("old" to oldOrder, "new" to newOrder)) {
                val chat = chats.getValue(id)
                assertEquals(expected, chat.enabledPresetIds)
                val recap = chat.compactions.single()
                assertEquals("At sea, $id", recap.summary)
                assertEquals("$id-a", recap.throughMessageId)
                assertTrue(recap.segments.isEmpty())
            }
        } finally {
            try {
                repo.searchIndexer.awaitPendingRequests()
            } finally {
                db.close()
                app.deleteDatabase(name)
            }
        }
    }
}
