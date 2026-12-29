package com.simplechat.app.data

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.R
import com.simplechat.app.balance.TokenLedgerStore
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.mcp.McpStore
import com.simplechat.app.mcp.McpToolSpec
import com.simplechat.app.medication.MedicationStore
import com.simplechat.app.medication.RewardStore
import com.simplechat.app.memory.MemoryStore
import com.simplechat.app.ui.chat.ConversationMode
import com.simplechat.app.zine.ZineIssue
import com.simplechat.app.zine.ZineStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class EncryptedArchiveRoundTripTest {
    private class Fixture(val app: Context, val root: File) : ContextWrapper(app) {
        private val id = UUID.randomUUID().toString()
        private val names = mutableSetOf<String>()
        override fun getApplicationContext(): Context = this
        override fun getFilesDir() = File(root, "files").apply { mkdirs() }
        override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
        override fun getSharedPreferences(name: String, mode: Int) =
            app.getSharedPreferences("encrypted-archive-$id-$name".also(names::add), mode)
        override fun getSystemService(name: String): Any? =
            if (name == Context.ALARM_SERVICE) null else super.getSystemService(name)

        private val storeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val settings = SettingsStore(this, PreferenceDataStoreFactory.create(scope = storeScope) {
            File(filesDir, "fixture.preferences_pb")
        })
        val labels = BranchLabelStore(this)
        val mcp = McpStore(this)
        val zine = ZineStore(this)
        val avatar get() = File(filesDir, "assistant/avatar.png")
        private val dbName = "archive-test-$id.db"
        private val db = AppDatabase.build(app, dbName)
        private val personal = PersonalBackup(this, MemoryStore(this), MedicationStore(this), RewardStore(this), zine,
            assets = PersonalAssetStore(this, settings, mcp, TokenLedgerStore(this)))
        val repo = ChatRepository(db, this, personal, branchLabelStore = labels)

        suspend fun close() {
            repo.searchIndexer.awaitPendingRequests()
            db.close()
            app.deleteDatabase(dbName)
            storeScope.cancel()
            names.forEach(app::deleteSharedPreferences)
        }
    }

    @Test fun cancellingLargeEncryptedImportKeepsOnlyTheCommittedAttachment() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val root = File(app.cacheDir, "encrypted-cancel-${UUID.randomUUID()}").apply { mkdirs() }
        val source = Fixture(app, File(root, "source"))
        val target = Fixture(app, File(root, "target"))
        try {
            val random = Random(83)
            val width = 1024
            val height = 768
            val pixels = IntArray(width * height) { random.nextInt() or 0xff000000.toInt() }
            val bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
            val image = try { ByteArrayOutputStream().use { out ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
                out.toByteArray()
            } } finally { bitmap.recycle() }
            repeat(3) { index ->
                val conv = source.repo.createConversation(ConversationMode.CREATIVE, "DEEPSEEK", "fixture", title = "Image $index")
                val path = requireNotNull(AttachmentFiles.save(source, image, "image/png"))
                source.repo.appendUserMessage(conv, "Image $index", listOf(
                    Attachment(Attachment.Kind.IMAGE, "fixture.png", "image/png", "", width, height, path = path)))
            }
            val archive = File(root, "images.encrypted")
            archive.outputStream().use { source.repo.exportArchive(it, "cancel-test".toCharArray()) }
            assertTrue("Expected multiple MiB of encrypted data", archive.length() > 6L * 1024 * 1024)
            val scratch = File(target.cacheDir, "scratch").apply { mkdirs() }
            val progress = mutableListOf<Float>()
            val importing = async {
                val job = currentCoroutineContext().job
                target.repo.importExternal(archive, scratch, ImportMode.MERGE, "cancel-test".toCharArray()) { fraction ->
                    progress += fraction
                    assertTrue(scratch.listFiles().orEmpty().any { it.name.startsWith("import-verified-") && it.length() > 0 })
                    job.cancel(CancellationException("Cancel after the first committed conversation"))
                }
            }
            try {
                importing.await()
                fail("Import should propagate cancellation")
            } catch (_: CancellationException) {
                assertTrue(importing.isCancelled)
            }
            assertEquals(listOf(1f / 3), progress)
            assertTrue("Import scratch contains ${scratch.list()?.toList()}", scratch.listFiles()!!.isEmpty())
            val committed = target.repo.observeConversationIds().first().single()
            val attachment = target.repo.loadActivePath(committed).single().attachments.single()
            assertEquals(setOf(requireNotNull(attachment.path)), AttachmentFiles.ownedFileNames(target))
            assertArrayEquals(image, AttachmentFiles.read(target, attachment.path))
        } finally {
            source.close()
            target.close()
            root.deleteRecursively()
        }
    }

    @Test fun rejectedPasswordIsAtomicAndVerifiedArchiveRestoresPersonalAssets() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val root = File(app.cacheDir, "encrypted-roundtrip-${UUID.randomUUID()}").apply { mkdirs() }
        val source = Fixture(app, File(root, "source"))
        val target = Fixture(app, File(root, "target"))
        try {
            val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
            val png = try { ByteArrayOutputStream().use { stream ->
                bitmap.eraseColor(android.graphics.Color.BLUE)
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream))
                stream.toByteArray()
            } } finally { bitmap.recycle() }
            val conv = source.repo.createConversation(ConversationMode.CREATIVE, "DEEPSEEK", "fixture-model", title = "Round trip")
            val imagePath = requireNotNull(AttachmentFiles.save(source, png, "image/png"))
            val msg = source.repo.appendUserMessage(conv, "Fixture image", listOf(
                Attachment(Attachment.Kind.IMAGE, "sample.png", "image/png", "", 4, 4, path = imagePath)))
            source.labels.setLabel(msg.id, "Alternative")
            source.labels.setConversationModelLock(conv, "fixture-profile", "fixture-model")
            source.settings.setAssistantName("Fixture assistant")
            source.settings.setGlobalSystemPrompt("Fixture persona")
            source.settings.setUserDescription("我叫小林。平时喜欢喝冰美式。")
            source.avatar.parentFile!!.mkdirs()
            source.avatar.writeBytes(png)
            source.settings.setAssistantAvatarVersion(1)
            val issue = ZineIssue("2026-W49", 1, "2026-12", "2026-11-30", "2026-12-06",
                "11.30–12.06", "Fixture", "2026.12.06", "Test issue", "Epigraph")
            source.zine.saveIssue(issue)
            val lanUrl = "http://192.168.10.33:8844/mcp"
            val server = source.mcp.upsert(name = "LAN fixture", url = "$lanUrl?access=fixture-query",
                apiToken = "fixture-token", allowLanHttp = true, headers = mapOf("X-Test" to "fixture-header"))
            source.mcp.setToolEnabled(server.id, "write", false)
            val duplicate = "https://example.test/sse"
            source.mcp.upsert(name = "Imported name", url = duplicate, apiToken = "")
            val existing = target.mcp.upsert(name = "Local name", url = "$duplicate?session=local", apiToken = "")
            val localBefore = target.mcp.servers.value.single()
            val archive = File(root, "fixture.encrypted")
            archive.outputStream().use { source.repo.exportArchive(it, "test-passphrase".toCharArray()) }

            val initial = target.settings.flow.first()
            val rejected = runCatching { target.repo.importExternal(archive, target.cacheDir, ImportMode.MERGE, "incorrect".toCharArray()) }.exceptionOrNull()
            assertEquals(R.string.backup_password_invalid, (rejected as? AppTextException)?.text?.resId)
            assertEquals(0, target.repo.conversationCount())
            assertTrue(AttachmentFiles.ownedFileNames(target).isEmpty())
            assertTrue(target.zine.read().issues.isEmpty())
            assertNull(target.labels.modelLockFor(conv))
            assertNull(target.labels.labelFor(msg.id))
            assertEquals(initial, target.settings.flow.first())
            assertFalse(target.avatar.exists())
            assertEquals(listOf(localBefore), target.mcp.servers.value)
            assertTrue(target.cacheDir.listFiles().orEmpty().none { it.name.startsWith("import-verified-") })

            val (report, _) = target.repo.importExternal(archive, target.cacheDir, ImportMode.MERGE, "test-passphrase".toCharArray())
            assertTrue(report.failures.toString(), report.failures.isEmpty())
            val image = target.repo.loadActivePath(conv).single().attachments.single()
            assertTrue(image.isStored)
            assertNotEquals(imagePath, image.path)
            assertArrayEquals(png, AttachmentFiles.read(target, image.path))
            assertEquals("Alternative", target.labels.labelFor(msg.id))
            assertEquals(ConversationModelLock("fixture-profile", "fixture-model"), target.labels.modelLockFor(conv))
            val changed = target.settings.flow.first()
            assertEquals("Fixture assistant", changed.assistantName)
            assertEquals("Fixture persona", changed.globalSystemPrompt)
            assertEquals("我叫小林。平时喜欢喝冰美式。", changed.userDescription)
            assertTrue(changed.assistantAvatarVersion > 0)
            assertArrayEquals(png, target.avatar.readBytes())
            assertEquals(issue.id, target.zine.read().issues.single().id)
            assertEquals(2, target.mcp.servers.value.size)
            assertEquals(localBefore, target.mcp.servers.value.single { it.id == existing.id })
            val lan = target.mcp.servers.value.single { it.url == lanUrl }
            assertTrue(lan.allowLanHttp)
            assertFalse(lan.enabled)
            assertTrue(lan.apiToken.isEmpty() && lan.headers.isEmpty() && lan.tools.isEmpty())
            assertEquals(setOf("write"), lan.disabledTools)
            assertTrue(target.mcp.updateTools(lan, listOf(McpToolSpec("read"), McpToolSpec("write"))))
            assertTrue(target.mcp.enabledWithTools().isEmpty())
            target.mcp.setEnabled(lan.id, true)
            assertEquals(listOf("read"), target.mcp.enabledWithTools().single().tools.map { it.name })
            assertTrue(target.cacheDir.listFiles().orEmpty().none { it.name.startsWith("import-verified-") })
        } finally {
            source.close()
            target.close()
            root.deleteRecursively()
        }
    }
}
