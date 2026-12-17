package com.simplechat.app.media

import com.simplechat.app.data.Attachment
import java.io.File
import java.util.Base64
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ImageHistoryStoreTest {
    @get:Rule val temporary = TemporaryFolder()
    private val root get() = temporary.root
    private fun store() = ImageHistoryStore(root)
    private fun image(content: String, width: Int = 64, height: Int = 32) = Attachment(
        Attachment.Kind.IMAGE, "synthetic.png", "image/png",
        Base64.getEncoder().encodeToString(content.toByteArray()), width, height,
    )
    private fun bytes(image: Attachment) = File(root, "attachments/${image.path}").readText()

    @Test fun `bad row is retained separately and later valid requests stay readable`() = runBlocking {
        val path = File(root, "image-history/history.json")
        path.parentFile!!.mkdirs()
        path.writeText("""{"version":1,"records":[{"id":"bad-row","prompt":false,"status":"BAD"},{"id":"good","prompt":"draw","effectivePrompt":"draw with anchor","status":"SUCCEEDED"}]}""")
        val history = store()
        val record = history.load().single()
        assertEquals("draw", record.prompt)
        assertEquals("draw with anchor", record.effectivePrompt)
        assertEquals(1, history.damagedCount)
        history.begin(ImageGeneration(prompt = "second"))
        assertTrue(path.readText().contains("bad-row"))
        val restored = store()
        assertEquals(2, restored.load().size)
        assertEquals(1, restored.damagedCount)
    }

    @Test fun `unreadable history fails backup and merge without overwriting existing data`() = runBlocking {
        val metadata = File(root, "image-history/history.json")
        metadata.parentFile!!.mkdirs()
        val original = """{"version":2,"records":[]}"""
        metadata.writeText(original)
        assertTrue(runCatching { store().snapshotForBackup() }.isFailure)
        assertTrue(runCatching { store().restoreRecords(listOf(ImageGeneration(prompt = "restore"))) }.isFailure)
        assertEquals(original, metadata.readText())
    }

    @Test fun `legacy version one history loads without chat linkage fields`() = runBlocking {
        val metadata = File(root, "image-history/history.json")
        metadata.parentFile!!.mkdirs()
        metadata.writeText("""{"version":1,"records":[{"id":"old","prompt":"old prompt","status":"SUCCEEDED"}]}""")
        val old = store().load().single()
        assertEquals("", old.sourceConversationId)
        assertEquals("", old.resultMessageId)
        assertEquals("", old.imageModel)
        assertEquals(ImageGenerationStatus.SUCCEEDED, old.status)
    }

    @Test fun `successful request restores exact original description reference and result`() = runBlocking {
        val history = store()
        val original = ImageGeneration(prompt = "  原始描述\nwith details  ", referenceImages = listOf(image("reference")),
            referenceSource = ImageReferenceSource.SELECTED, createdAt = 1234,
            sourceConversationId = "chat", sourceMessageId = "user", resultMessageId = "reply",
            managedReply = false, imageModel = "image-model")
        val started = history.begin(original)
        val completed = history.complete(started.id, image("generated", 2048, 1024), 17)
        val restored = store().load().single()
        assertEquals(completed, restored)
        assertEquals("chat", restored.usageSource)
        assertEquals(original.prompt, restored.prompt)
        assertEquals(1234L, restored.createdAt)
        assertEquals("chat", restored.sourceConversationId)
        assertEquals("user", restored.sourceMessageId)
        assertEquals("reply", restored.resultMessageId)
        assertFalse(restored.managedReply)
        assertEquals("image-model", restored.imageModel)
        assertEquals(ImageReferenceSource.SELECTED, restored.referenceSource)
        assertEquals("reference", bytes(restored.referenceImages.single()))
        assertEquals("generated", bytes(restored.image!!))
        assertEquals(2048, restored.image.width)
        assertEquals(1024, restored.image.height)
        assertEquals(17, restored.seconds)
        assertEquals(ImageGenerationStatus.SUCCEEDED, restored.status)
        val metadata = File(root, "image-history/history.json").readText()
        assertFalse(metadata.contains(original.referenceImages.single().data))
        assertFalse(metadata.contains(image("generated").data))
    }

    @Test fun `unfinished request recovers as interrupted durably without resubmission`() = runBlocking {
        val started = store().begin(ImageGeneration(prompt = "synthetic pending"))
        val recovered = store().load().single()
        assertEquals(started.id, recovered.id)
        assertEquals(ImageGenerationStatus.INTERRUPTED, recovered.status)
        assertEquals(recovered, store().load().single())
        assertNull(recovered.image)
    }

    @Test fun `failed and explicitly stopped requests retain terminal states`() = runBlocking {
        val history = store()
        val failed = history.begin(ImageGeneration(prompt = "failure"))
        history.fail(failed.id, "synthetic error")
        val stopped = history.begin(ImageGeneration(prompt = "cancel"))
        history.stop(stopped.id)
        val restored = store().load()
        assertEquals(ImageGenerationStatus.FAILED, restored[0].status)
        assertEquals("synthetic error", restored[0].error)
        assertEquals(ImageGenerationStatus.STOPPED, restored[1].status)
        assertEquals(restored[1], history.complete(stopped.id, image("late result"), 1))
        assertEquals(restored[1], history.fail(stopped.id, "late failure"))
        assertEquals(restored[1], store().load()[1])
        assertNull(restored[1].image)
    }

    @Test fun `stored chat reference is copied and survives deletion of chat file`() = runBlocking {
        val source = File(root, "attachments/chat-source.png")
        source.parentFile!!.mkdirs()
        source.writeText("chat reference")
        val inbound = image("unused").copy(data = "", path = "chat-source.png")
        val record = store().begin(ImageGeneration(prompt = "reference test", referenceImages = listOf(inbound)))
        assertNotEquals(inbound.path, record.referenceImages.single().path)
        source.delete()
        assertEquals("chat reference", bytes(store().load().single().referenceImages.single()))
    }

    @Test fun `deleting original generation preserves another request reference copy`() = runBlocking {
        val history = store()
        val first = history.begin(ImageGeneration(prompt = "first"))
        val completed = history.complete(first.id, image("first output"), 2)
        val next = history.begin(ImageGeneration(prompt = "second", referenceImages = listOf(completed.image!!),
            referenceSource = ImageReferenceSource.PREVIOUS))
        assertNotEquals(completed.image.path, next.referenceImages.single().path)
        history.delete(first.id)
        assertFalse(File(root, "attachments/${completed.image.path}").exists())
        assertEquals("first output", bytes(store().load().single().referenceImages.single()))
        assertEquals(ImageReferenceSource.PREVIOUS, store().load().single().referenceSource)
        history.delete(next.id)
        assertTrue(store().load().isEmpty())
        assertTrue(File(root, "attachments/image-history").listFiles()!!.isEmpty())
    }

    @Test fun `corrupt metadata is reported and never overwritten by begin`() = runBlocking {
        val metadata = File(root, "image-history/history.json")
        metadata.parentFile!!.mkdirs()
        metadata.writeText("broken synthetic metadata")
        assertTrue(runCatching { store().load() }.isFailure)
        assertTrue(runCatching { store().begin(ImageGeneration(prompt = "must not replace")) }.isFailure)
        assertEquals("broken synthetic metadata", metadata.readText())
    }

    @Test fun `unknown format version is not overwritten`() = runBlocking {
        val metadata = File(root, "image-history/history.json")
        metadata.parentFile!!.mkdirs()
        metadata.writeText("""{"version":2,"records":[]}""")
        assertTrue(runCatching { store().load() }.isFailure)
        assertTrue(runCatching { store().begin(ImageGeneration(prompt = "must not replace")) }.isFailure)
        assertEquals("""{"version":2,"records":[]}""", metadata.readText())
    }

    @Test fun `missing reference does not commit a request`() = runBlocking {
        val missing = image("unused").copy(data = "", path = "missing.png")
        assertTrue(runCatching { store().begin(ImageGeneration(prompt = "missing", referenceImages = listOf(missing))) }.isFailure)
        assertTrue(store().load().isEmpty())
    }

    @Test fun `reference paths cannot escape attachment storage`() = runBlocking {
        File(root, "outside.png").writeText("synthetic private content")
        val escaping = image("unused").copy(data = "", path = "../outside.png")
        assertTrue(runCatching { store().begin(ImageGeneration(prompt = "invalid", referenceImages = listOf(escaping))) }.isFailure)
        assertTrue(store().load().isEmpty())
    }

    @Test fun `redo restores original reference even when a newer result exists`() = runBlocking {
        val history = store()
        val first = history.begin(ImageGeneration(prompt = "original description",
            referenceImages = listOf(image("original reference")), referenceSource = ImageReferenceSource.SELECTED))
        history.complete(first.id, image("first result"), 4)
        val second = history.begin(ImageGeneration(prompt = "newer description",
            referenceImages = listOf(image("newer reference")), referenceSource = ImageReferenceSource.PREVIOUS))
        history.complete(second.id, image("newer result"), 8)
        val restored = store().load()
        val source = restored.first()
        val redo = history.begin(ImageGeneration(prompt = source.prompt, referenceImages = source.referenceImages,
            referenceSource = source.referenceSource))
        assertEquals("original description", redo.prompt)
        assertEquals("original reference", bytes(redo.referenceImages.single()))
        assertEquals(ImageReferenceSource.SELECTED, redo.referenceSource)
        assertNotEquals(source.referenceImages.single().path, redo.referenceImages.single().path)
        assertEquals("newer result", bytes(restored.last().image!!))
    }

    @Test fun `delete reports byte cleanup failure after committing record removal`() = runBlocking {
        val history = store()
        val started = history.begin(ImageGeneration(prompt = "cleanup failure", referenceImages = listOf(image("reference"))))
        val completed = history.complete(started.id, image("result"), 1)
        val blockedImage = File(root, "attachments/${completed.image!!.path}")
        assertTrue(blockedImage.delete())
        assertTrue(blockedImage.mkdir())
        File(blockedImage, "blocker").writeText("nonempty directory")

        val deletion = history.delete(started.id)

        assertTrue(deletion.cleanupFailed)
        assertTrue(store().load().isEmpty())
        assertFalse(File(root, "attachments/${completed.referenceImages.single().path}").exists())
        assertTrue(blockedImage.exists())
    }

    // ── 多张参考图 ──────────────────────────────────────────────────────────────

    private fun ownedFiles() = File(root, "attachments/image-history").listFiles().orEmpty().toList()

    @Test fun `several references keep their order and each gets its own copy`() = runBlocking {
        val record = store().begin(ImageGeneration(prompt = "图1放进图2的场景",
            referenceImages = listOf(image("one"), image("two"), image("three")),
            referenceSource = ImageReferenceSource.SELECTED))
        assertEquals(listOf("one", "two", "three"), record.referenceImages.map { bytes(it) })
        assertEquals(3, record.referenceImages.map { it.path }.distinct().size)
        assertTrue(record.referenceImages.all { it.data.isEmpty() })
        // 没跑完的请求重新载入时会标成「中断」，其余字段（含参考图顺序）原样保留。
        assertEquals(record.copy(status = ImageGenerationStatus.INTERRUPTED), store().load().single())
        assertEquals(3, ownedFiles().size)
    }

    @Test fun `the same image can be referenced twice with independent copies`() = runBlocking {
        val same = image("same")
        val record = store().begin(ImageGeneration(prompt = "twice", referenceImages = listOf(same, same)))
        assertEquals(2, record.referenceImages.map { it.path }.distinct().size)
        store().delete(record.id)
        assertTrue(ownedFiles().isEmpty())
    }

    @Test fun `history with the maximum number of references is accepted and one more is rejected`() = runBlocking {
        val max = MediaApi.MAX_REFERENCES
        val accepted = store().begin(ImageGeneration(prompt = "max", referenceImages = List(max) { image("r$it") }))
        assertEquals(max, accepted.referenceImages.size)
        assertEquals(max, ownedFiles().size)

        val before = store().load()
        val rejected = runCatching {
            store().begin(ImageGeneration(prompt = "too many", referenceImages = List(max + 1) { image("x$it") }))
        }
        assertTrue(rejected.isFailure)
        assertEquals(before, store().load())
        assertEquals(max, ownedFiles().size)
    }

    @Test fun `a bad reference in the middle rolls back the copies already made`() = runBlocking {
        val missing = image("unused").copy(data = "", path = "missing.png")
        val failure = runCatching {
            store().begin(ImageGeneration(prompt = "partial", referenceImages = listOf(image("ok-1"), image("ok-2"), missing)))
        }
        assertTrue(failure.isFailure)
        assertTrue(store().load().isEmpty())
        assertTrue(ownedFiles().isEmpty())
    }

    @Test fun `deleting one request keeps files that another request still references`() = runBlocking {
        val history = store()
        val first = history.begin(ImageGeneration(prompt = "first", referenceImages = listOf(image("a"), image("b"))))
        val firstDone = history.complete(first.id, image("result"), 1)
        // 第二条把第一条的结果和一张新图作参考：复制一份，互不牵连。
        val second = history.begin(ImageGeneration(prompt = "second",
            referenceImages = listOf(firstDone.image!!, image("c")), referenceSource = ImageReferenceSource.SELECTED))
        // 第一条：a、b 两张参考图 + 结果；第二条：结果的副本 + c。
        assertEquals(5, ownedFiles().size)

        history.delete(first.id)

        assertEquals(listOf("result", "c"), store().load().single().referenceImages.map { bytes(it) })
        assertEquals(2, ownedFiles().size)
        history.delete(second.id)
        assertTrue(ownedFiles().isEmpty())
    }

    @Test fun `legacy single reference record is folded into the list`() = runBlocking {
        val owned = File(root, "attachments/image-history").also { it.mkdirs() }
        File(owned, "legacy.png").writeText("legacy bytes")
        val metadata = File(root, "image-history/history.json")
        metadata.parentFile!!.mkdirs()
        metadata.writeText(
            """{"version":1,"records":[{"id":"old","prompt":"old prompt","status":"SUCCEEDED",""" +
                """"referenceSource":"SELECTED","referenceImage":{"kind":"IMAGE","name":"r.png","mime":"image/png",""" +
                """"data":"","path":"image-history/legacy.png"}}]}""",
        )
        val restored = store().load().single()
        assertNull(restored.legacyReferenceImage)
        assertEquals("legacy bytes", bytes(restored.referenceImages.single()))
        assertEquals(ImageReferenceSource.SELECTED, restored.referenceSource)
    }

    @Test fun `rewriting history migrates the legacy key and keeps the file alive`() = runBlocking {
        val owned = File(root, "attachments/image-history").also { it.mkdirs() }
        File(owned, "legacy.png").writeText("legacy bytes")
        val metadata = File(root, "image-history/history.json")
        metadata.parentFile!!.mkdirs()
        metadata.writeText(
            """{"version":1,"records":[{"id":"old","prompt":"old prompt","status":"SUCCEEDED",""" +
                """"referenceImage":{"kind":"IMAGE","name":"r.png","mime":"image/png","data":"","path":"image-history/legacy.png"}}]}""",
        )
        val history = store()
        history.begin(ImageGeneration(prompt = "new one"))

        val records = store().load()
        assertEquals(2, records.size)
        assertEquals("old", records[0].id)
        assertEquals("legacy bytes", bytes(records[0].referenceImages.single()))
        assertTrue(File(owned, "legacy.png").exists())

        // 迁移后删掉这条记录，老的那一张也要被清掉，而不是变成孤儿文件。
        history.delete("old")
        assertFalse(File(owned, "legacy.png").exists())
    }

    @Test fun `new records serialize both reference keys without leaking bytes`() = runBlocking {
        store().begin(ImageGeneration(prompt = "keys", referenceImages = listOf(image("secret one"), image("secret two"))))
        val text = File(root, "image-history/history.json").readText()
        assertTrue(text.contains("\"referenceImages\""))
        assertFalse(text.contains(image("secret one").data))
        assertFalse(text.contains(image("secret two").data))
    }
}
