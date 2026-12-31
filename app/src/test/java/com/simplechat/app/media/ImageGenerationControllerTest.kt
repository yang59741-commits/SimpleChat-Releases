package com.simplechat.app.media

import com.simplechat.app.data.Attachment
import java.io.File
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ImageGenerationControllerTest {
    @get:Rule val temporary = TemporaryFolder()
    private val root get() = temporary.root
    private fun image(text: String) = Attachment(Attachment.Kind.IMAGE, "test.png", "image/png",
        Base64.getEncoder().encodeToString(text.toByteArray()))
    private fun materialize(image: Attachment): Attachment = if (image.path == null) image else image.copy(
        data = Base64.getEncoder().encodeToString(File(root, "attachments/${image.path}").readBytes()), path = null,
    )

    @Test fun `deleting pending messages and conversations prevents generation after config resumes`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val calls = AtomicInteger()
            val release = CompletableDeferred<MediaConfig>()
            val entered = AtomicInteger()
            val ready = CompletableDeferred<Unit>()
            val controller = ImageGenerationController(ImageHistoryStore(root), scope, {
                if (entered.incrementAndGet() == 2) ready.complete(Unit)
                release.await()
            }, ::materialize, { _, _, _ -> calls.incrementAndGet(); image("result") })
            controller.submit("one", sourceConversationId = "conversation", id = "one")
            controller.submit("two", resultMessageId = "message", id = "two")
            withTimeout(5000) {
                ready.await()
                controller.deleteByConversationIds(setOf("conversation"))
                controller.deleteByMessageIds(setOf("message"))
            }
            release.complete(MediaConfig())
            for (id in listOf("one", "two")) assertTrue(runCatching { controller.await(id) }.isFailure)
            assertEquals(0, calls.get())
            assertTrue(controller.state.value.pendingRequests.isEmpty())
            assertTrue(controller.state.value.records.isEmpty())
            assertTrue(ImageHistoryStore(root).load().isEmpty())
        } finally { scope.cancel() }
    }

    @Test fun `shared task survives observers leaving and duplicate submission executes once`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val calls = AtomicInteger()
        val deliveries = mutableListOf<ImageGeneration>()
        val controller = ImageGenerationController(ImageHistoryStore(root), scope, { MediaConfig(imageModel = "snapshot") },
            ::materialize, { _, _, _ -> calls.incrementAndGet(); started.complete(Unit); finish.await(); image("result") },
            { synchronized(deliveries) { deliveries += it } })
        try {
            controller.awaitReady()
            val id = controller.submit("first page", id = "shared", sourceConversationId = "chat-a", resultMessageId = "reply-a")
            withTimeout(5000) { started.await() }
            // A reopened page reads the same controller; loading does not interrupt a live request.
            assertEquals(ImageGenerationStatus.RUNNING, controller.state.value.records.single().status)
            assertEquals(id, controller.submit("other page", id = "shared"))
            val detachedCaller = launch { controller.await(id) }
            detachedCaller.cancelAndJoin()
            assertEquals(ImageGenerationStatus.RUNNING, controller.state.value.records.single().status)
            finish.complete(Unit)
            val result = withTimeout(5000) { controller.await(id) }
            assertEquals(1, calls.get())
            assertEquals("first page", result.prompt)
            assertEquals("snapshot", result.imageModel)
            assertEquals("chat-a", result.sourceConversationId)
            assertEquals(ImageGenerationStatus.SUCCEEDED, result.status)
            assertEquals(1, synchronized(deliveries) { deliveries.count { it.status == ImageGenerationStatus.SUCCEEDED } })
        } finally { scope.cancel() }
    }

    @Test fun onlyChatStickersUseTheDedicatedDrawingServiceAndItsPrice() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val config = MediaConfig(
            imageModel = Seedream55Model,
            stickerDrawing = DrawingService(enabled = true, baseUrl = "https://example.com/v1", model = "nano-banana-3"),
        )
        val models = mutableListOf<String>()
        val controller = ImageGenerationController(
            ImageHistoryStore(root), scope, { config }, ::materialize,
            generateWithOptions = { selected, _, _, _ -> models += selected.imageModel; image("result") },
            saveChatSticker = { _, _ -> },
        )
        try {
            controller.awaitReady()
            val sticker = controller.await(controller.submit("wave", stickerLabel = "挥手", managedReply = false))
            val artwork = controller.await(controller.submit("portrait"))
            assertEquals(listOf("nano-banana-3", Seedream55Model), models)
            assertEquals("nano-banana-3", sticker.imageModel)
            assertEquals(-1, sticker.estimatedCostFen)
            assertEquals(Seedream55Model, artwork.imageModel)
        } finally { scope.cancel() }
    }

    @Test fun stickerIsSavedOnceAndSaveFailureDoesNotLoseTheReply() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val attempts = mutableListOf<String>()
        val history = ImageHistoryStore(root)
        val controller = ImageGenerationController(
            history, scope, { MediaConfig() }, ::materialize,
            generateWithOptions = { _, _, _, _ -> image("result") },
            saveChatSticker = { _, label ->
                attempts += label
                if (label == "full") throw java.io.IOException("Disk full")
            },
        )
        try {
            controller.awaitReady()
            for (label in listOf("wave", "full", "")) {
                val id = controller.submit("drawing", sourceConversationId = "chat-a",
                    resultMessageId = "reply-$label", managedReply = false, stickerLabel = label)
                val result = withTimeout(5000) { controller.await(id) }
                assertEquals(ImageGenerationStatus.SUCCEEDED, result.status)
                assertNotNull(result.image)
                assertEquals(label, result.stickerLabel)
                assertEquals(label == "full", result.stickerSaveFailed)
                assertEquals(label.isNotBlank(), result.isChatSticker)
            }
            controller.retryLoad().join()
            assertEquals(listOf("wave", "full"), attempts)
            assertTrue(controller.state.value.records.single { it.stickerLabel == "full" }.stickerSaveFailed)
        } finally { scope.cancel() }
    }

    @Test fun `explicit stop persists terminal state without late result or automatic restart`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val entered = CompletableDeferred<Unit>()
        val controller = ImageGenerationController(ImageHistoryStore(root), scope, { MediaConfig() }, ::materialize,
            { _, _, _ -> entered.complete(Unit); CompletableDeferred<Unit>().await(); image("late") })
        try {
            val id = controller.submit("stop this")
            withTimeout(5000) { entered.await() }
            controller.stop(id)
            assertEquals(ImageGenerationStatus.STOPPED, withTimeout(5000) { controller.await(id) }.status)
            assertEquals(ImageGenerationStatus.STOPPED, ImageHistoryStore(root).load().single().status)
        } finally { scope.cancel() }
    }

    @Test fun `pending requests stay owner scoped while config is suspended`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val configCalls = AtomicInteger()
        val bothInConfig = CompletableDeferred<Unit>()
        val releaseConfig = CompletableDeferred<MediaConfig>()
        val generating = CompletableDeferred<String>()
        val finish = CompletableDeferred<Attachment>()
        val controller = ImageGenerationController(ImageHistoryStore(root), scope, {
            if (configCalls.incrementAndGet() == 2) bothInConfig.complete(Unit)
            releaseConfig.await()
        }, ::materialize, { _, prompt, _ ->
            generating.complete(prompt)
            finish.await()
        })
        try {
            val references = listOf(image("first"), image("second"))
            val a = controller.submit("stop me", references, sourceConversationId = "owner-a", id = "request-a")
            val b = controller.submit("keep going", sourceConversationId = "owner-b", id = "request-b")
            val pending = controller.state.value
            assertTrue(pending.records.isEmpty())
            assertEquals(mapOf("owner-a" to a, "owner-b" to b),
                pending.pendingRequests.associate { it.sourceConversationId to it.id })
            val pendingA = pending.pendingRequests.single { it.id == a }
            assertEquals(ImageGenerationStatus.RUNNING, pendingA.status)
            assertEquals(references, pendingA.referenceImages)
            assertEquals(a, controller.submit("duplicate", sourceConversationId = "owner-b", id = a))
            assertEquals(pending.pendingRequests, controller.state.value.pendingRequests)

            withTimeout(5000) { bothInConfig.await() }
            controller.stop(a)
            assertEquals(ImageGenerationStatus.STOPPED, withTimeout(5000) { controller.await(a) }.status)
            val afterStop = controller.state.value
            assertEquals(a, afterStop.records.single().id)
            assertEquals(b, afterStop.pendingRequests.single().id)

            releaseConfig.complete(MediaConfig(imageModel = "snapshot"))
            assertEquals("keep going", withTimeout(5000) { generating.await() })
            val running = controller.state.value
            assertTrue(running.pendingRequests.isEmpty())
            val runningB = running.records.single { it.id == b }
            assertEquals(ImageGenerationStatus.RUNNING, runningB.status)
            assertEquals("owner-b", runningB.sourceConversationId)
            assertEquals("snapshot", runningB.imageModel)
            finish.complete(image("result"))
            assertEquals(ImageGenerationStatus.SUCCEEDED, withTimeout(5000) { controller.await(b) }.status)
            assertEquals(2, configCalls.get())
        } finally { scope.cancel() }
    }

    @Test fun `stop clears pending and releases the id when the request cannot be saved`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val inConfig = CompletableDeferred<Unit>()
        val releaseConfig = CompletableDeferred<MediaConfig>()
        val controller = ImageGenerationController(ImageHistoryStore(root), scope, {
            inConfig.complete(Unit)
            releaseConfig.await()
        }, ::materialize, { _, _, _ -> image("result") })
        try {
            val missing = image("missing").copy(data = "", path = "missing.png")
            val id = controller.submit("stop this", listOf(missing), id = "retryable")
            withTimeout(5000) { inConfig.await() }
            controller.stop(id)
            withTimeout(5000) {
                try {
                    controller.await(id)
                    fail("The stopped request could not be saved")
                } catch (_: IllegalStateException) {
                    assertTrue(controller.state.value.records.isEmpty())
                    assertTrue(controller.state.value.pendingRequests.isEmpty())
                }
            }

            controller.submit("retry", id = id)
            assertEquals(id, controller.state.value.pendingRequests.single().id)
            releaseConfig.complete(MediaConfig())
            assertEquals(ImageGenerationStatus.SUCCEEDED, withTimeout(5000) { controller.await(id) }.status)
        } finally { scope.cancel() }
    }

    @Test fun `recovery synchronizes interrupted chat before ready and never submits network request`() = runBlocking {
        ImageHistoryStore(root).begin(ImageGeneration(id = "interrupted", prompt = "old", resultMessageId = "reply"))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val notified = CompletableDeferred<ImageGeneration>()
        val controller = ImageGenerationController(ImageHistoryStore(root), scope,
            { error("Recovery must not request config") }, ::materialize, { _, _, _ -> error("Must not generate") },
            { notified.complete(it) })
        try {
            withTimeout(5000) { controller.awaitReady() }
            assertTrue(notified.isCompleted)
            assertEquals(ImageGenerationStatus.INTERRUPTED, notified.await().status)
            assertEquals(ImageGenerationStatus.INTERRUPTED, controller.await("interrupted").status)
        } finally { scope.cancel() }
    }

    @Test fun `failed delivery preserves generated image and reports error instead of changing task status`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = ImageGenerationController(ImageHistoryStore(root), scope, { MediaConfig() }, ::materialize,
            { _, _, _ -> image("saved result") }, { if (it.status == ImageGenerationStatus.SUCCEEDED) error("delivery failed") })
        try {
            val result = withTimeout(5000) { controller.await(controller.submit("generate")) }
            assertEquals(ImageGenerationStatus.SUCCEEDED, result.status)
            assertEquals("delivery failed", controller.state.value.error)
            assertEquals(result, ImageHistoryStore(root).load().single())
        } finally { scope.cancel() }
    }

    @Test fun `generation failure retains original reference and deletion cannot remove chat copy`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = ImageGenerationController(ImageHistoryStore(root), scope, { MediaConfig() }, ::materialize,
            { _, _, _ -> error("service unavailable") })
        try {
            val original = image("reference")
            val result = withTimeout(5000) { controller.await(controller.submit("modify", listOf(original))) }
            assertEquals(ImageGenerationStatus.FAILED, result.status)
            assertEquals("service unavailable", result.error)
            assertEquals(original.data, materialize(result.referenceImages.single()).data)
            val chatCopy = File(root, "attachments/chat-copy.png").also { it.writeBytes(Base64.getDecoder().decode(original.data)) }
            controller.delete(result.id)
            assertTrue(controller.state.value.records.isEmpty())
            assertEquals("reference", chatCopy.readText())
        } finally { scope.cancel() }
    }

    @Test fun `several references reach the generator in the order they were given`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val received = CompletableDeferred<List<Attachment>>()
        val controller = ImageGenerationController(ImageHistoryStore(root), scope, { MediaConfig() }, ::materialize,
            { _, prompt, references -> assertEquals("图1放进图2", prompt); received.complete(references); image("merged") })
        try {
            val sent = listOf(image("first"), image("second"), image("third"))
            val result = withTimeout(5000) { controller.await(controller.submit("图1放进图2", sent)) }
            assertEquals(ImageGenerationStatus.SUCCEEDED, result.status)
            assertEquals(ImageReferenceSource.SELECTED, result.referenceSource)
            // 按给定顺序、字节完整地交给生成函数：「图N」对应第 N 张。
            assertEquals(sent.map { it.data }, withTimeout(5000) { received.await() }.map { it.data })
            assertEquals(sent.map { it.data }, result.referenceImages.map { materialize(it).data })
        } finally { scope.cancel() }
    }

    @Test fun `request without references sends an empty list and records no source`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val received = CompletableDeferred<List<Attachment>>()
        val controller = ImageGenerationController(ImageHistoryStore(root), scope, { MediaConfig() }, ::materialize,
            { _, _, references -> received.complete(references); image("plain") })
        try {
            val result = withTimeout(5000) { controller.await(controller.submit("just text")) }
            assertTrue(withTimeout(5000) { received.await() }.isEmpty())
            assertTrue(result.referenceImages.isEmpty())
            assertNull(result.referenceSource)
        } finally { scope.cancel() }
    }

    @Test fun `more than the maximum references fails the task without calling the generator`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val calls = AtomicInteger()
        val controller = ImageGenerationController(ImageHistoryStore(root), scope, { MediaConfig() }, ::materialize,
            { _, _, _ -> calls.incrementAndGet(); image("must not happen") })
        try {
            val tooMany = List(MediaApi.MAX_REFERENCES + 1) { image("r$it") }
            val failed = withTimeout(5000) { controller.await(controller.submit("too many", tooMany, resultMessageId = "reply")) }
            assertEquals(ImageGenerationStatus.FAILED, failed.status)
            assertEquals(0, calls.get())
            assertTrue(ImageHistoryStore(root).load().none { it.status == ImageGenerationStatus.RUNNING })
        } finally { scope.cancel() }
    }

    @Test fun `active history record is not interrupted by a reader with its task id`() = runBlocking {
        val store = ImageHistoryStore(root)
        store.begin(ImageGeneration(id = "live", prompt = "live"))
        store.begin(ImageGeneration(id = "old", prompt = "old"))
        val records = store.load(setOf("live"))
        assertEquals(ImageGenerationStatus.RUNNING, records[0].status)
        assertEquals(ImageGenerationStatus.INTERRUPTED, records[1].status)
    }

    @Test fun `missing reference publishes failed chat record instead of leaving placeholder running`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val changed = mutableListOf<ImageGeneration>()
        val controller = ImageGenerationController(ImageHistoryStore(root), scope, { MediaConfig() }, ::materialize,
            { _, _, _ -> error("Must not generate without reference") }, { synchronized(changed) { changed += it } })
        try {
            val missing = image("missing").copy(data = "", path = "missing.png")
            val id = controller.submit("modify missing", listOf(missing), sourceConversationId = "chat", resultMessageId = "reply")
            val failed = withTimeout(5000) { controller.await(id) }
            assertEquals(ImageGenerationStatus.FAILED, failed.status)
            assertTrue(failed.error.contains("could not be saved"))
            assertEquals("reply", failed.resultMessageId)
            assertEquals(failed, synchronized(changed) { changed.last() })
            assertTrue(ImageHistoryStore(root).load().isEmpty())
            assertNotNull(controller.state.value.error)
        } finally { scope.cancel() }
    }

    @Test fun `begin storage failure publishes terminal failure with no running record`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = ImageGenerationController(ImageHistoryStore(root), scope, { MediaConfig() }, ::materialize,
            { _, _, _ -> error("Must not generate if request cannot be saved") })
        try {
            controller.awaitReady()
            // Force metadata creation to fail without damaging any previously saved records.
            File(root, "image-history").writeText("blocks history directory creation")
            val failed = withTimeout(5000) { controller.await(controller.submit("cannot save", resultMessageId = "reply")) }
            assertEquals(ImageGenerationStatus.FAILED, failed.status)
            assertTrue(failed.error.contains("could not be saved"))
            assertTrue(controller.state.value.records.none { it.status == ImageGenerationStatus.RUNNING })
            assertNotNull(controller.state.value.error)
        } finally { scope.cancel() }
    }
}
