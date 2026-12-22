package com.simplechat.app.data

import android.content.Context
import android.content.ContextWrapper
import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.net.Citation
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.WebSource
import com.simplechat.app.ui.chat.ConversationMode
import com.simplechat.app.ui.chat.MessageRole
import com.simplechat.app.ui.chat.MessageStatus
import com.simplechat.app.ui.chat.UiMessage
import com.simplechat.app.ui.chat.buildTimelineView
import com.simplechat.app.ui.chat.localReferences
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

    private suspend fun withReplyDatabase(prefix: String, check: suspend (AppDatabase, ChatRepository) -> Unit) {
        val name = "$prefix-${UUID.randomUUID()}.db"
        try {
            withDatabase(name) { db ->
                val repo = ChatRepository(db, app)
                try {
                    check(db, repo)
                } finally {
                    repo.searchIndexer.awaitPendingRequests()
                }
            }
        } finally {
            app.deleteDatabase(name)
        }
    }

    @Test
    fun legacyReceiptsRestoreOnlyTheCitedAssistantProse() = runBlocking {
        withReplyDatabase("legacy-citation") { _, repo ->
            val sourceChat = repo.createConversation(ConversationMode.CREATIVE, "DEEPSEEK", "test", title = "资料甲")
            val real = repo.appendUserMessage(sourceChat, "被引用的段落")
            val other = repo.appendUserMessage(sourceChat, "无关段落")
            val target = repo.createConversation(ConversationMode.CREATIVE, "DEEPSEEK", "test", title = "提问")
            val mark = "【会话：资料甲；消息：${real.id}】"
            val codeMark = "【会话：资料甲；消息：${other.id}】"
            val wrongTitle = "【会话：无关标题；消息：${other.id}】"
            val question = repo.appendUserMessage(target, "说明 $mark")
            val answer = repo.beginAssistantMessage(target, question.id)
            repo.finishMessage(answer, "答案 $mark，示例 `$codeMark`，$wrongTitle", null, MessageStatus.DONE, conversationId = target, unseen = false)

            val path = repo.loadActivePath(target)
            assertTrue(localReferences(path.first().timeline).isEmpty())
            val restored = localReferences(path.last().timeline).single()
            assertEquals(real.id, restored.id)
            assertEquals("被引用的段落", restored.preview)
            val recorded = ReplyBlock.Text("", localReferences = listOf(restored.copy(alias = "C1")))
            repo.finishMessage(answer, "实际来源[C1]，另一个标记 $codeMark", null, MessageStatus.DONE,
                timeline = listOf(recorded), conversationId = target, unseen = false)
            assertEquals(listOf(real.id), localReferences(repo.loadActivePath(target).last().timeline).map { it.id })
        }
    }

    @Test
    fun forkingAndContinuingKeepTheVisibleReplyAheadOfItsLastCheckpoint() = runBlocking {
        withReplyDatabase("fork-settled") { db, repo ->
            val conversation = repo.createConversation(ConversationMode.CREATIVE, "DEEPSEEK", "test")
            val user = repo.appendUserMessage(conversation, "first")
            val reply = repo.beginAssistantMessage(conversation, user.id)
            val child = repo.appendUserMessage(conversation, "follow-up")
            val dao = db.messageDao()
            val checkpoint = requireNotNull(dao.findById(reply)).copy(
                content = "part", thinkingMs = 1456L,
                attachments = Attachments.encode(listOf(Attachment(Attachment.Kind.TEXT, "notes", data = "kept"))),
            )
            dao.upsert(checkpoint)
            val settled = checkpoint.toUi().copy(
                content = "partial answer completed", reasoning = "explanation", status = MessageStatus.DONE,
                timeline = listOf(ReplyBlock.Text("partial answer completed")), stopReason = "length",
            )
            val fork = requireNotNull(repo.forkConversation(child.id, mapOf(reply to settled)))
            val path = repo.loadActivePath(fork)
            assertEquals(listOf("first", settled.content, "follow-up"), path.map { it.content })
            val copied = requireNotNull(dao.findById(path[1].id))
            assertNotEquals(reply, copied.id)
            assertEquals(path.first().id, copied.parentId)
            assertEquals(copied.id, path.last().parentId)
            assertEquals(checkpoint.attachments, copied.attachments)
            assertEquals(checkpoint.thinkingMs, copied.thinkingMs)
            assertEquals(checkpoint.createdAt, copied.createdAt)
            assertEquals(settled.reasoning, copied.reasoning)
            assertEquals(settled.status, path[1].status)
            assertEquals(settled.timeline, path[1].timeline)
            assertEquals(settled.stopReason, copied.stopReason)
            assertEquals(checkpoint, dao.findById(reply))

            for (seconds in listOf(5L, null)) {
                val revised = settled.copy(reasoningSeconds = seconds)
                val revisedFork = requireNotNull(repo.forkConversation(reply, mapOf(reply to revised)))
                val copiedReply = dao.getAllFor(revisedFork).single { it.role == "assistant" }
                assertEquals(seconds?.times(1000), copiedReply.thinkingMs)
            }

            repo.resumeStreaming(settled)
            val resumed = requireNotNull(dao.findById(reply))
            assertEquals(checkpoint.copy(
                content = settled.content, reasoning = settled.reasoning, timeline = copied.timeline,
                status = "STREAMING", errorMessage = null, stopReason = null,
            ), resumed)
        }
    }

    @Test
    fun stoppingAnOlderReplyPreservesSiblingStreamsAndNewerUnreadReceipts() = runBlocking {
        withReplyDatabase("reply-cleanup") { db, repo ->
            val conversation = repo.createConversation(ConversationMode.CREATIVE, "DEEPSEEK", "test")
            val user = repo.appendUserMessage(conversation, "test")
            val old = repo.beginAssistantMessage(conversation, user.id)
            val current = repo.beginAssistantMessage(conversation, user.id)
            repo.stopDanglingReply(old)
            assertEquals("STOPPED", db.messageDao().findById(old)?.status)
            assertEquals("STREAMING", db.messageDao().findById(current)?.status)
            repo.finishMessage(current, "answer", null, MessageStatus.DONE, conversationId = conversation, unseen = true)
            repo.stopDanglingReply(current)
            repo.finishMessage(old, "", null, MessageStatus.STOPPED, conversationId = conversation, unseen = false)
            assertEquals("DONE", db.messageDao().findById(current)?.status)
            assertEquals(true, repo.findConversation(conversation)?.unseenReply)
            repo.setReplyUnseen(conversation, false)
            assertEquals(false, repo.findConversation(conversation)?.unseenReply)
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
    fun importingCompactionAnchorsDoesNotReadLargeMessageRows() = runBlocking {
        withReplyDatabase("large-compaction-anchor") { _, repo ->
            val conversation = BackupConversation(
                id = "c",
                title = "large message",
                mode = "CREATIVE",
                createdAt = 1,
                updatedAt = 2,
                messages = listOf(
                    BackupMessage(
                        id = "m",
                        role = "assistant",
                        content = "answer",
                        reasoning = "x".repeat(4 * 1024 * 1024),
                        createdAt = 1,
                    ),
                ),
                compactions = listOf(BackupCompaction("s", "m", "summary", 2, 2)),
            )
            val backup = BackupFile(exportedAt = 2, conversations = listOf(conversation))
            val report = repo.importParsed(backup, ImportMode.MERGE)
            assertTrue(report.failures.isEmpty())
            assertEquals(1, report.messages)
            assertEquals("m", repo.getCompactions("c").single().throughMessageId)
        }
    }

    @Test
    fun originalSurvivesDraftRecoverySendingAndDeletionOfEitherCopy() = runBlocking {
        val run = UUID.randomUUID().toString()
        val database = "draft-original-$run.db"
        val root = File(app.cacheDir, "draft-original-$run").apply { mkdirs() }
        val storage = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = root
            override fun getCacheDir(): File = File(root, "cache").apply { mkdirs() }
        }
        val bytes = "%PDF-1.7\n% draft\n%%EOF".toByteArray()
        val previous = "drafts/$run/report.pdf"
        val original = Attachment(
            Attachment.Kind.ORIGINAL, "report.pdf", "application/pdf",
            data = "", path = previous, byteCount = bytes.size,
        )
        try {
            val oldFile = File(AttachmentFiles.dirOf(storage), previous)
            val oldDirectory = requireNotNull(oldFile.parentFile).apply { mkdirs() }
            oldFile.writeBytes(bytes)
            val orphan = File(oldDirectory, "abandoned.pdf").apply { writeBytes(bytes) }
            withDatabase(database) { db ->
                ChatDraftStore(db, storage).save("", "", listOf(original))
            }
            withDatabase(database) { db ->
                val repo = ChatRepository(db, storage)
                val drafts = repo.draftStore
                try {
                    // 本次进程刚选中的文件尚未写库，旧进程的空键草稿已持久化。
                    val pending = OriginalFileImport.readOriginal(
                        OriginalDraftFiles.directory(storage), "pending.pdf", "", bytes.size.toLong(), emptyList(),
                    ) { bytes.inputStream() }
                    drafts.cleanOrphanOriginals()
                    repo.cleanOrphanAttachments()
                    assertFalse(orphan.exists())
                    assertArrayEquals(bytes, AttachmentFiles.read(storage, pending.path))
                    val restored = drafts.load("").attachments
                    assertEquals(listOf(original), restored)
                    assertArrayEquals(bytes, oldFile.readBytes())

                    val id = repo.createConversation(ConversationMode.CREATIVE, "DEEPSEEK", "test")
                    drafts.save(id, "", restored, moveFrom = "")
                    drafts.cleanOrphanOriginals()
                    assertTrue(drafts.load("").attachments.isEmpty())
                    val message = repo.appendUserMessage(id, "read", drafts.load(id).attachments)
                    val sent = repo.messageAttachments(message.id).single()
                    assertTrue(sent.isStored && !OriginalDraftFiles.owns(sent) && sent.data.isEmpty())
                    drafts.releaseOriginals(restored)
                    assertTrue(oldFile.exists())
                    drafts.save(id, "", emptyList())
                    drafts.releaseOriginals(restored)
                    assertFalse(oldFile.exists())
                    assertArrayEquals(bytes, AttachmentFiles.read(storage, sent.path))

                    drafts.save(id, "", listOf(sent))
                    repo.deleteMessage(message.id)
                    assertNull(AttachmentFiles.read(storage, sent.path))
                    val copy = drafts.load(id).attachments.single()
                    assertTrue(OriginalDraftFiles.owns(copy) && copy.data.isEmpty())
                    assertArrayEquals(bytes, AttachmentFiles.read(storage, copy.path))
                } finally {
                    repo.searchIndexer.awaitPendingRequests()
                }
            }
        } finally {
            app.deleteDatabase(database)
            root.deleteRecursively()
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
        val bytes = "%PDF-1.4\n% test\n%%EOF".toByteArray()
        val original = Attachment(
            Attachment.Kind.ORIGINAL, "report.pdf", "application/pdf",
            java.util.Base64.getEncoder().encodeToString(bytes), byteCount = bytes.size,
        )
        fun legacyMedia(name: String, mime: String, content: String): Attachment {
            val payload = content.toByteArray()
            return Attachment(
                Attachment.Kind.ORIGINAL, name, mime,
                java.util.Base64.getEncoder().encodeToString(payload), byteCount = payload.size,
            )
        }
        val originals = listOf(
            original, legacyMedia("old.mp3", "audio/mpeg", "ID3clip"),
            legacyMedia("old.mp4", "video/mp4", "....ftypisom"),
        )
        val inline = listOf(UiMessage("inline", MessageRole.USER, "question", listOf(original, document), model = null))
        for (exported in listOf(formatConversationText("test", inline), formatConversationMarkdown("test", "model", inline))) {
            assertTrue(exported.contains(original.name) && exported.contains(document.data))
            assertFalse(exported.contains(original.data))
        }
        val url = "https://example.com/synthetic"
        val blocks = listOf(
            ReplyBlock.ToolUse("s", "deepseek_web_search", "search", "search", listOf("test")),
            ReplyBlock.SearchResult("s", "search", listOf(WebSource(url, title = "source"))),
            ReplyBlock.Text("active answer", listOf(Citation(url))),
        )
        val conversation = BackupConversation("c", "Archive title", "CREATIVE", createdAt = 1, updatedAt = 4, messages = listOf(
            BackupMessage("u", role = "user", content = "question", attachments = listOf(image, document) + originals, createdAt = 1),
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
                val sourceOriginal = repo.messageAttachments("u").single { it.isOriginal && it.name == original.name }
                assertTrue(sourceOriginal.isStored && sourceOriginal.data.isEmpty())
                assertArrayEquals(bytes, AttachmentFiles.read(from, sourceOriginal.path))
                val txt = requireNotNull(repo.exportConversationText("c"))
                assertTrue(txt.startsWith("Archive title"))
                assertTrue(txt.contains("sample.png") && txt.contains("attached text") && txt.contains("active answer"))
                assertFalse(txt.contains("old answer") || txt.contains(imageData))
                assertTrue(txt.contains(original.name) && !txt.contains(original.data))
                archive.outputStream().use { repo.exportArchive(it) }
            }
            ZipFile(archive).use { zip ->
                val doc = zip.entries().asSequence().single { it.name.endsWith(".md") }
                val md = zip.getInputStream(doc).bufferedReader().use { it.readText() }
                assertTrue(md.startsWith("# Archive title") && md.contains("sample.png") && md.contains("attached text"))
                assertFalse(md.contains("old answer") || md.contains(imageData))
                assertTrue(md.contains(original.name) && !md.contains(original.data))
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
                assertEquals(originals, restored.messages.single { it.id == "u" }.attachments.filter { it.isOriginal })
                val stored = repo.messageAttachments("u").filter { it.isOriginal }
                assertEquals(originals.map { it.name }, stored.map { it.name })
                for ((expected, actual) in originals.zip(stored)) {
                    assertTrue(actual.data.isEmpty() && actual.path?.endsWith("." + expected.name.substringAfterLast('.')) == true)
                    assertEquals(expected.byteCount, actual.byteCount)
                    assertArrayEquals(java.util.Base64.getDecoder().decode(expected.data), AttachmentFiles.read(to, actual.path))
                }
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
