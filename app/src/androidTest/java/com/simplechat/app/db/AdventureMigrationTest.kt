package com.simplechat.app.db

import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.adventure.AdventureBlueprint
import com.simplechat.app.adventure.AdventureStore
import com.simplechat.app.data.ChatRepository
import com.simplechat.app.data.ImportMode
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdventureMigrationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext.applicationContext

    @Test fun stableAndEarlyAlphaKeepTheirOwnHistoryWhenUpgrading() = runBlocking {
        for (version in listOf(1, 15, 16, 17, 18)) {
            withDatabase(version) { db, _ ->
                val chats = db.conversationDao()
                val ordinary = requireNotNull(chats.findById("ordinary"))
                assertEquals(19, db.openHelper.writableDatabase.version)
                assertNull(db.messageDao().getAllFor(ordinary.id).single().companionScope)
                assertFalse(ordinary.fictionalChat)
                assertNull(ordinary.adventureState)
                assertNull(ordinary.adventureEndedAt)
                assertEquals("Previous message", db.messageDao().getAllFor(ordinary.id).single().content)
                if (version == 16) {
                    val legacy = requireNotNull(chats.findById("legacy"))
                    assertTrue(legacy.fictionalChat)
                    assertNull(legacy.adventureState)
                    assertNull(legacy.adventureEndedAt)
                    assertEquals("Old fiction", db.messageDao().getAllFor(legacy.id).single().content)
                }
            }
        }
    }

    @Test fun onlyFullBackupRestoresRenamedStoryAndCommittedEnding() = runBlocking {
        val dir = java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(), "story-backup-").toFile()
        try {
            val source = AdventureStore(dir.resolve("source"))
            val target = AdventureStore(dir.resolve("target"))
            val story = source.addOrUpdateCustomStory(AdventureBlueprint(
                id = "custom_train", title = "灯火列车", hook = "光", background = "夜", goal = "到站",
                customCoverFile = "/local/private-cover.png",
            ))
            withDatabase(adventureStore = source) { _, repo ->
                val run = repo.createAdventureChatWithOpening("DEEPSEEK", "test", "改过的会话名", "你好")
                val id = run.conversationId
                source.registerNewRun(story, id, run.openingMessageId)
                assertTrue(repo.finishAdventure(id))
                source.markRunCompleted(story.id, id, story.endingNodes().first(), run.openingMessageId)
                val share = requireNotNull(repo.exportConversation(id))
                assertFalse(share.contains("adventureBlueprint"))
                assertFalse(share.contains("adventureEndingId"))
                val backup = repo.exportBackup()
                assertFalse(backup.contains("private-cover.png"))
                assertFalse(backup.contains("visitsByConversation"))
                withDatabase(adventureStore = target) { db, restored ->
                    db.openHelper.writableDatabase.execSQL(
                        """CREATE TRIGGER reject_story BEFORE INSERT ON messages
                            BEGIN SELECT RAISE(ABORT, 'reject'); END""",
                    )
                    assertEquals(0, restored.importBackup(backup, ImportMode.MERGE).conversations)
                    assertNull(target.backupBlueprint(id))
                    db.openHelper.writableDatabase.execSQL("DROP TRIGGER reject_story")
                    assertEquals(1, restored.importBackup(backup, ImportMode.MERGE).conversations)
                    assertEquals(story.title, target.storyForConversation(id).title)
                    assertEquals("ending_a", target.endingIdForConversation(id))
                    assertEquals(1, restored.importBackup(backup, ImportMode.RENAME).conversations)
                    val copy = db.conversationDao().allIds().single { it != id }
                    assertEquals(story.id, target.storyForConversation(copy).id)
                    assertEquals("ending_a", target.endingIdForConversation(copy))
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun fullBackupsRestoreTheUnreadShelfAndKeepArchivesHidden() = runBlocking {
        val dir = java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(), "story-shelf-").toFile()
        try {
            val source = AdventureStore(dir.resolve("source"))
            val archived = source.addOrUpdateCustomStory(AdventureBlueprint(
                id = "archive", title = "旧书", hook = "钟声", background = "午后", goal = "寻找时钟",
            ))
            val unread = source.addOrUpdateCustomStory(archived.copy(
                id = "unread", title = "未读", customCoverFile = "/local/private-cover.png",
            ))
            withDatabase(adventureStore = source) { _, repo ->
                val run = repo.createAdventureChatWithOpening("DEEPSEEK", "test", "改过的会话名", "你好")
                val id = run.conversationId
                source.registerNewRun(archived, id, run.openingMessageId)
                assertTrue(source.deleteCustomStory(archived.id))
                val share = requireNotNull(repo.exportConversation(id))
                assertFalse(share.contains("adventureShelf"))
                assertFalse(share.contains("adventureArchived"))
                val json = repo.exportBackup()
                assertFalse(json.contains("private-cover.png"))
                val zip = java.io.ByteArrayOutputStream()
                repo.exportArchive(zip)
                for (format in listOf("json", "zip")) {
                    val target = AdventureStore(dir.resolve(format))
                    withDatabase(adventureStore = target) { _, restored ->
                        val report = if (format == "json") restored.importBackup(json, ImportMode.MERGE)
                            else restored.importExternal(zip.toByteArray(), dir, ImportMode.MERGE).first
                        assertEquals(1, report.conversations)
                        assertEquals(unread.id, target.read().customStories.single().id)
                        assertNull(target.read().customStories.single().customCoverFile)
                        assertTrue(target.isArchivedRun(id))
                        assertEquals(archived.id, target.storyForConversation(id).id)
                        assertEquals(1, restored.importBackup(share, ImportMode.REPLACE_SAME).conversations)
                        assertTrue(target.isArchivedRun(id))
                        assertEquals(archived.id, target.storyForConversation(id).id)
                        assertEquals(unread.id, target.read().customStories.single().id)
                    }
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun adventureForkValidatesOriginAndOnlyCopiesItsAnchorPath() = runBlocking {
        withDatabase { db, repo ->
            val run = repo.createAdventureChatWithOpening("DEEPSEEK", "test", "Train", "Hello")
            val id = run.conversationId
            val first = run.openingMessageId
            assertTrue(repo.isActiveAdventureReply(id, first))
            repo.appendUserMessage(id, "Stay", emptyList())
            assertFalse(repo.isActiveAdventureReply(id, first))
            assertFalse(repo.finishAdventure(id, first))
            assertTrue(repo.finishAdventure(id))
            val home = repo.createAdventureChatWithOpening("DEEPSEEK", "test", "Home", "Back", id)
            assertNull(repo.forkAdventureBranch(home.conversationId, home.openingMessageId))
            assertNull(repo.forkAdventureBranch(id, home.openingMessageId))
            assertNull(repo.forkAdventureBranch(home.conversationId, first))
            val fork = requireNotNull(repo.forkAdventureBranch(id, first))
            checkOpening(db, fork.conversationId, "Hello")
            assertEquals(repo.tailId(fork.conversationId), fork.oldToNewMessageIds[first])
            assertEquals("active", repo.findConversation(fork.conversationId)?.adventureState)
            assertEquals("returned", repo.findConversation(id)?.adventureState)
            assertEquals(listOf(id), db.adventureDao().completedBetween(0L, Long.MAX_VALUE).map { it.id })
        }
    }

    @Test fun oneOpeningOneFinishOneReturnAndBackupRoundTrip() = runBlocking {
        withDatabase { db, repo ->
            val story = repo.createAdventureChat("DEEPSEEK", "test", "Train", "All aboard!")
            val active = requireNotNull(repo.findConversation(story))
            assertTrue(active.fictionalChat)
            assertEquals("active", active.adventureState)
            assertNull(active.adventureEndedAt)
            checkOpening(db, story, "All aboard!")
            assertTrue(db.adventureDao().completedBetween(0L, Long.MAX_VALUE).isEmpty())

            assertTrue(repo.finishAdventure(story))
            val ended = requireNotNull(repo.findConversation(story))
            val endTime = requireNotNull(ended.adventureEndedAt)
            assertTrue(endTime > 0L)
            assertEquals("ended", ended.adventureState)
            assertEquals(listOf(ended), db.adventureDao().completedBetween(endTime, endTime))
            assertTrue(db.adventureDao().completedBetween(0L, endTime - 1).isEmpty())
            assertFalse(repo.finishAdventure(story))
            assertEquals(ended, repo.findConversation(story))

            // 在回程状态已写入、首条感想还未写入时制造失败，检查整个事务都回滚。
            db.openHelper.writableDatabase.execSQL(
                """CREATE TRIGGER reject_return BEFORE INSERT ON messages
                    WHEN new.content = 'reject' BEGIN SELECT RAISE(ABORT, 'reject'); END""",
            )
            val failed = runCatching { repo.createAdventureChat("DEEPSEEK", "test", "Home", "reject", story) }
            assertTrue(failed.isFailure)
            assertEquals(ended, repo.findConversation(story))
            assertEquals(listOf(story), db.conversationDao().allIds())

            val failedPreferences = runCatching {
                repo.createAdventureChatWithOpening("DEEPSEEK", "test", "Home", "Back", story) { _, _ ->
                    error("Unable to inherit privacy preferences")
                }
            }
            assertTrue(failedPreferences.isFailure)
            assertEquals(ended, repo.findConversation(story))
            assertEquals(listOf(story), db.conversationDao().allIds())

            val home = repo.createAdventureChat("DEEPSEEK", "test", "Home", "I remember the bridge.", story)
            assertNotEquals(story, home)
            val returned = requireNotNull(repo.findConversation(story))
            assertEquals("returned", returned.adventureState)
            assertEquals(endTime, returned.adventureEndedAt)
            assertEquals(listOf(returned), db.adventureDao().completedBetween(endTime, endTime))
            assertTrue(returned.fictionalChat)
            val daily = requireNotNull(repo.findConversation(home))
            assertEquals("home", daily.adventureState)
            assertEquals("CREATIVE", daily.mode)
            assertFalse(daily.fictionalChat)
            assertNull(daily.adventureEndedAt)
            checkOpening(db, home, "I remember the bridge.")
            val duplicate = runCatching { repo.createAdventureChat("DEEPSEEK", "test", "Home", "Again", story) }
            assertTrue(duplicate.exceptionOrNull() is IllegalStateException)
            assertEquals(setOf(story, home), db.conversationDao().allIds().toSet())
            assertFalse(repo.finishAdventure(home))

            val backup = repo.exportBackup()
            withDatabase { restored, imported ->
                val report = imported.importBackup(backup, ImportMode.MERGE)
                assertFalse(report.hasLoss)
                assertEquals(2, report.conversations)
                assertEquals(2, report.messages)
                assertEquals(returned, imported.findConversation(story))
                assertEquals(daily, imported.findConversation(home))
                checkOpening(restored, story, "All aboard!")
                checkOpening(restored, home, "I remember the bridge.")
            }
        }
    }

    private suspend fun checkOpening(db: AppDatabase, conversationId: String, text: String) {
        val opening = db.messageDao().getAllFor(conversationId).single()
        assertEquals(MessageEntity.ROOT_PARENT, opening.parentId)
        assertTrue(opening.active)
        assertEquals("assistant", opening.role)
        assertEquals("DONE", opening.status)
        assertEquals(text, opening.content)
    }

    private suspend fun withDatabase(
        version: Int? = null,
        adventureStore: AdventureStore? = null,
        check: suspend (AppDatabase, ChatRepository) -> Unit,
    ) {
        val name = "adventure-${UUID.randomUUID()}.db"
        try {
            if (version != null) {
                context.openOrCreateDatabase(name, 0, null).use { seed(it, version) }
            }
            val db = AppDatabase.build(context, name)
            try {
                val repo = ChatRepository(db, context, adventureStore = adventureStore)
                try {
                    check(db, repo)
                } finally {
                    repo.searchIndexer.awaitPendingRequests()
                }
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    private fun seed(db: SQLiteDatabase, version: Int) {
        val schema = instrumentation.context.assets.open("com.simplechat.app.db.AppDatabase/$version.json")
            .bufferedReader().use { JSONObject(it.readText()).getJSONObject("database") }
        val tables = schema.getJSONArray("entities")
        for (i in 0 until tables.length()) {
            val table = tables.getJSONObject(i)
            fun create(obj: JSONObject) = db.execSQL(
                obj.getString("createSql").replace("\${TABLE_NAME}", table.getString("tableName")),
            )
            create(table)
            val indices = table.optJSONArray("indices") ?: continue
            for (j in 0 until indices.length()) create(indices.getJSONObject(j))
        }
        val setup = schema.getJSONArray("setupQueries")
        for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
        fun conversation(id: String, content: String) {
            db.execSQL(
                """INSERT INTO conversations(id,title,mode,provider,model,createdAt,updatedAt,pinned)
                    VALUES (?,?,'CREATIVE','DEEPSEEK','test',1,2,0)""", arrayOf(id, id),
            )
            db.execSQL(
                """INSERT INTO messages(id,conversationId,parentId,variantIndex,active,role,content,status,excluded,createdAt)
                    VALUES (?,?,'',0,1,'user',?,'DONE',0,2)""", arrayOf("m-$id", id, content),
            )
        }
        conversation("ordinary", "Previous message")
        if (version == 16) {
            conversation("legacy", "Old fiction")
            db.execSQL("UPDATE conversations SET tavernChat = 1 WHERE id = 'legacy'")
        }
        db.version = version
    }
}
