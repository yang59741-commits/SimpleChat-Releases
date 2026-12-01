package com.simplechat.app.data

import android.content.ContextWrapper
import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.net.Citation
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.WebSource
import com.simplechat.app.ui.chat.buildTimelineView
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DataTransferTest {
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext

    private suspend fun withDatabase(name: String, check: suspend (AppDatabase) -> Unit) {
        val database = AppDatabase.build(app, name)
        try {
            check(database)
        } finally {
            database.close()
        }
    }

    @Test
    fun migratingVersion11PreservesTheConversationAndStartsItAsRead() = runBlocking {
        val dbName = "migration-${UUID.randomUUID()}.db"
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val schema = assets.open("com.simplechat.app.db.AppDatabase/11.json").bufferedReader().use {
            JSONObject(it.readText()).getJSONObject("database")
        }
        try {
            SQLiteDatabase.openOrCreateDatabase(app.getDatabasePath(dbName), null).use { db ->
                val entities = schema.getJSONArray("entities")
                for (i in 0 until entities.length()) {
                    val entity = entities.getJSONObject(i)
                    val name = entity.getString("tableName")
                    fun create(sql: String) = db.execSQL(sql.replace("\${TABLE_NAME}", name))
                    create(entity.getString("createSql"))
                    val indices = entity.optJSONArray("indices")
                    if (indices != null) for (j in 0 until indices.length()) create(indices.getJSONObject(j).getString("createSql"))
                }
                val setup = schema.getJSONArray("setupQueries")
                for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
                db.execSQL("""INSERT INTO conversations(id,title,mode,provider,model,createdAt,updatedAt,pinned)
                    VALUES('old','Existing title','CREATIVE','DEEPSEEK','test',1,2,0)""")
                db.execSQL("""INSERT INTO messages(id,conversationId,parentId,variantIndex,active,role,content,status,excluded,createdAt)
                    VALUES('m','old','',0,1,'user','Original text','DONE',0,2)""")
                db.version = 11
            }
            withDatabase(dbName) { migrated ->
                val repo = ChatRepository(migrated, app)
                assertEquals("Existing title", repo.findConversation("old")?.title)
                assertEquals(false, repo.findConversation("old")?.unseenReply)
                assertEquals("Original text", repo.loadActivePath("old").single().content)
            }
        } finally {
            app.deleteDatabase(dbName)
        }
    }

    @Test
    fun deepSeekReportIncludesFailuresEncounteredAfterStreamingStarts() = runBlocking {
        val name = "import-report-${UUID.randomUUID()}"
        val archive = File(app.cacheDir, "$name.zip")
        try {
            ZipOutputStream(archive.outputStream()).use { zip ->
                fun entry(path: String, text: String) {
                    zip.putNextEntry(ZipEntry(path))
                    zip.write(text.toByteArray())
                    zip.closeEntry()
                }
                entry("manifest.json", """{"export_format_version":3}""")
                entry("chat_session_index.json", """{"sessions":[{"id":"ok","title":"OK"},{"id":"bad","title":"Missing messages"}]}""")
                entry("chat_sessions/ok.json", """{"id":"ok","title":"OK","messages":[{"id":1,"role":"USER","fragments":[
                    {"type":"REQUEST","content":"Image?"},
                    {"type":"FILE","files":[{"is_image":true,"export_path":"chat_sessions/ok_files/no-image.png"}]}]}]}""")
                entry("chat_sessions/bad.json", """{"id":"bad","messages":[]}""")
            }
            withDatabase(name) { db ->
                val (report, _) = ChatRepository(db, app).importExternal(archive, app.cacheDir, ImportMode.MERGE)
                assertEquals(2, report.expected)
                assertEquals(1, report.conversations)
                assertEquals(1, report.droppedImages)
                assertEquals(ImportFailure("Missing messages", "bad", ImportFailure.Reason.EMPTY), report.failures.single())
            }
        } finally {
            app.deleteDatabase(name)
            archive.delete()
        }
    }

    @Test
    fun archiveAndPlainTextPreserveTheActiveBranchAndOrphanSweepRespectsOwnership() = runBlocking {
        val run = UUID.randomUUID().toString()
        val root = File(app.cacheDir, "transfer-$run").apply { mkdirs() }
        fun storage(name: String) = object : ContextWrapper(app) {
            override fun getFilesDir(): File = File(root, name).apply { mkdirs() }
        }
        val from = storage("source")
        val to = storage("destination")
        val sourceDb = "transfer-from-$run.db"
        val destDb = "transfer-to-$run.db"
        val imageData = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGP4H2oMAAPeAYg+TNG3AAAAAElFTkSuQmCC"
        val image = Attachment(Attachment.Kind.IMAGE, "sample.png", "image/png", imageData, 1, 1)
        val document = Attachment(Attachment.Kind.TEXT, "sample.txt", data = "attached text")
        val url = "https://example.com/synthetic"
        val blocks = listOf(
            ReplyBlock.ToolUse("s", "deepseek_web_search", "search", "search", listOf("test")),
            ReplyBlock.SearchResult("s", "search", listOf(WebSource(url, title = "source"))),
            ReplyBlock.Text("active answer", listOf(Citation(url))),
        )
        val conversation = BackupConversation("c", "Archive title", "CREATIVE", createdAt = 1, updatedAt = 4, messages = listOf(
            BackupMessage("u", role = "user", content = "question", attachments = listOf(image, document), createdAt = 1),
            BackupMessage("old", "u", active = false, role = "assistant", content = "old answer", createdAt = 2),
            BackupMessage("new", "u", variantIndex = 1, role = "assistant", content = "active answer", timeline = blocks, createdAt = 3),
        ))
        try {
            val archive = File(root, "transfer.zip")
            withDatabase(sourceDb) { db ->
                val repo = ChatRepository(db, from)
                repo.importParsed(BackupFile(exportedAt = 4, conversations = listOf(conversation)), ImportMode.MERGE)
                val fork = requireNotNull(repo.forkConversation("new"))
                val stored = repo.messageAttachments("u").first()
                val orphan = requireNotNull(AttachmentFiles.save(from, byteArrayOf(8, 3), "image/png"))
                val external = File(from.filesDir, "attachments/image-history/sentinel.png").apply {
                    parentFile!!.mkdirs()
                    writeBytes(byteArrayOf(9))
                }
                repo.deleteConversations(listOf(fork))
                repo.cleanOrphanAttachments()
                assertNull(AttachmentFiles.read(from, orphan))
                assertArrayEquals(java.util.Base64.getDecoder().decode(imageData), AttachmentFiles.read(from, stored.path))
                assertTrue(external.exists())
                val txt = requireNotNull(repo.exportConversationText("c"))
                assertTrue(txt.startsWith("Archive title"))
                assertTrue(txt.contains("sample.png") && txt.contains("attached text") && txt.contains("active answer"))
                assertFalse(txt.contains("old answer") || txt.contains(imageData))
                archive.outputStream().use { repo.exportArchive(it) }
            }
            ZipFile(archive).use { zip ->
                val doc = zip.entries().asSequence().single { it.name.endsWith(".md") }
                val md = zip.getInputStream(doc).bufferedReader().use { it.readText() }
                assertTrue(md.startsWith("# Archive title") && md.contains("sample.png") && md.contains("attached text"))
                assertFalse(md.contains("old answer") || md.contains(imageData))
            }
            withDatabase(destDb) { db ->
                val repo = ChatRepository(db, to)
                val (report, _) = repo.importExternal(archive, root, ImportMode.MERGE)
                assertEquals(1, report.conversations)
                assertEquals(3, report.messages)
                assertTrue(report.failures.isEmpty())
                val restored = Json { ignoreUnknownKeys = true }
                    .decodeFromString<BackupFile>(requireNotNull(repo.exportConversation("c"))).conversations.single()
                assertEquals(imageData, restored.messages.single { it.id == "u" }.attachments.first().data)
                assertEquals(false, restored.messages.single { it.id == "old" }.active)
                assertEquals(listOf("u", "new"), repo.loadActivePath("c").map { it.id })
                val recovered = restored.messages.single { it.id == "new" }.timeline
                assertEquals(blocks, recovered)
                val view = buildTimelineView(recovered, streaming = false)
                assertTrue(view.answer.contains("#cite-1"))
                assertEquals(url, view.sources.single().url)
            }
        } finally {
            app.deleteDatabase(sourceDb)
            app.deleteDatabase(destDb)
            root.deleteRecursively()
        }
    }
}
