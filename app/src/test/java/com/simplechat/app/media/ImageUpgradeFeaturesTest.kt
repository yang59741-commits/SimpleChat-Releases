package com.simplechat.app.media

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.simplechat.app.balance.ImageUsageEntry
import com.simplechat.app.balance.TokenLedger
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.BackupImageHistory
import com.simplechat.app.data.BackupZine
import com.simplechat.app.data.PersonalArchive
import com.simplechat.app.medication.MedicationState
import com.simplechat.app.medication.RewardSettings
import com.simplechat.app.medication.RewardState
import com.simplechat.app.medication.RewardStyle
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.ui.chat.AlieStickers
import com.simplechat.app.ui.chat.CustomStickerStore
import com.simplechat.app.ui.chat.MessageRole
import com.simplechat.app.ui.chat.UiMessage
import com.simplechat.app.ui.chat.buildAnthropicRequest
import com.simplechat.app.ui.chat.generatedImageContext
import com.simplechat.app.zine.ClippedZinePolaroid
import com.simplechat.app.zine.ZineCompiler
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneId
import java.util.Base64
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class ImageUpgradeFeaturesTest {

    private val tinyPngBytes: ByteArray = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==",
    )
    private val tinyPngB64: String = Base64.getEncoder().encodeToString(tinyPngBytes)

    @After
    fun resetDynamicRegistries() {
        AlieStickers.setCustomStickers(emptyList())
    }

    // ── VisualVault ──────────────────────────────────────────────────────────

    @Test
    fun `visual vault palette extracts distinct hex swatches and skips background noise`() {
        val warmRed = 0xFFD94A38.toInt()
        val deepTeal = 0xFF287A6E.toInt()
        val honeyGold = 0xFFE3B23C.toInt()
        val pureWhite = 0xFFFFFFFF.toInt()
        val nearBlack = 0xFF0A0A0A.toInt()
        val transparent = 0x00FF00FF
        val pixels = IntArray(40) { i ->
            when {
                i < 10 -> pureWhite
                i < 16 -> nearBlack
                i < 20 -> transparent
                i < 28 -> warmRed
                i < 35 -> deepTeal
                else -> honeyGold
            }
        }
        val swatches = VisualVaultPalette.extractFromPixels(pixels, maxColors = 5)
        assertEquals(3, swatches.size)
        assertTrue(swatches.all { it.matches(Regex("#[0-9A-F]{6}")) })
        assertEquals("#D94A38", swatches[0])
        assertEquals("#287A6E", swatches[1])
        assertEquals("#E3B23C", swatches[2])
    }

    @Test
    fun `visual vault prompt composes character style palette and weather cleanly`() {
        val charCard = VaultCard(id = "c1", kind = VaultCardKind.CHARACTER, name = "阿烈", note = "黑发暖棕瞳")
        val styleCard = VaultCard(
            id = "s1",
            kind = VaultCardKind.STYLE,
            name = "暖色手账",
            note = "柔和水彩纸纹",
            paletteHex = listOf("#D94A38", "#F4E7C5"),
        )
        val prompt = VisualVaultPrompt.compose(
            basePrompt = "在咖啡馆看书",
            cards = listOf(charCard, styleCard),
            refRanges = mapOf("c1" to 1..2, "s1" to 3..3),
            weatherNote = "小雨 15°C",
        )
        assertTrue(prompt.contains("图1-图2"))
        assertTrue(prompt.contains("阿烈"))
        assertTrue(prompt.contains("图3"))
        assertTrue(prompt.contains("暖色手账"))
        assertTrue(prompt.contains("#D94A38、#F4E7C5"))
        assertTrue(prompt.contains("小雨 15°C"))
        assertTrue(prompt.endsWith("在咖啡馆看书"))
    }

    @Test
    fun `visual vault store live-merges reward assets saves custom cards and round-trips backup`() = runBlocking {
        val root = Files.createTempDirectory("vault-test").toFile()
        try {
            val rewardDir = File(root, "reward").apply { mkdirs() }
            File(rewardDir, "char-front.jpg").writeBytes(tinyPngBytes)
            File(rewardDir, "style-1.jpg").writeBytes(tinyPngBytes)

            val rewardSettings = RewardSettings(
                characterRefs = listOf("char-front.jpg"),
                characterNote = "穿米色毛衣",
                styles = listOf(RewardStyle(id = "st1", ref = "style-1.jpg", note = "奶油蜡笔")),
            )
            val store = VisualVaultStore(
                filesDir = root,
                rewardDir = rewardDir,
                readRewardSettings = { rewardSettings },
                defaultCharacterName = { "阿烈" },
            )

            val initial = store.read()
            assertEquals(1, initial.characters.size)
            assertTrue(initial.characters.single().fromReward)
            assertEquals("阿烈", initial.characters.single().name)
            assertEquals(1, initial.styles.size)
            assertTrue(initial.styles.single().fromReward)

            val custom = store.saveCard(
                kind = VaultCardKind.STYLE,
                name = "赛博胶片",
                note = "微颗粒感",
                images = listOf(Attachment(Attachment.Kind.IMAGE, "ref.png", "image/png", tinyPngB64)),
                paletteOverride = listOf("#224466", "#EE8844"),
            )
            assertFalse(custom.fromReward)
            assertEquals(2, store.read().styles.size)
            assertNotNull(store.resolveFile(custom, custom.imageFiles.single()))

            // Backup snapshot skips fromReward cards (those live in medication/reward backup).
            val backup = requireNotNull(store.snapshotForBackup())
            assertEquals(1, backup.cards.size)
            assertEquals(custom.id, backup.cards.single().id)

            // PersonalArchive emits safe visual-vault entries.
            val archiveEntries = PersonalArchive.visualVaultEntries(backup)
            assertEquals(1, archiveEntries.size)
            assertTrue(archiveEntries.single().first.startsWith(PersonalArchive.VISUAL_VAULT_DIR))

            // Deleting a fromReward card is a no-op; deleting custom card removes file and record.
            store.deleteCustomCard(VisualVaultStore.REWARD_CHARACTER_ID)
            assertEquals(1, store.read().characters.size)

            val savedFileBytes = store.resolveFile(custom, custom.imageFiles.single())!!.readBytes()
            store.deleteCustomCard(custom.id)
            assertEquals(1, store.read().styles.size)

            // Restore into clean dir with file materialized back.
            File(store.dir, custom.imageFiles.single()).writeBytes(savedFileBytes)
            assertEquals(1, store.restore(backup))
            assertEquals(0, store.restore(backup)) // idempotent
            assertEquals(2, store.read().styles.size)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `visual vault store reacts to characterNameFlow updates prompt and preserves custom character cards`() = runBlocking {
        val root = Files.createTempDirectory("vault-name-flow-test").toFile()
        try {
            val rewardDir = File(root, "reward").apply { mkdirs() }
            File(rewardDir, "char-front.jpg").writeBytes(tinyPngBytes)

            val rewardSettings = RewardSettings(
                characterRefs = listOf("char-front.jpg"),
                characterNote = "穿米色毛衣",
            )
            val rewardFlow = MutableStateFlow(RewardState(settings = rewardSettings))
            val nameFlow = MutableStateFlow("阿烈")
            var currentDefaultName = "阿烈"

            val store = VisualVaultStore(
                filesDir = root,
                rewardDir = rewardDir,
                readRewardSettings = { rewardFlow.value.settings },
                rewardFlow = rewardFlow,
                defaultCharacterName = { currentDefaultName },
                characterNameFlow = nameFlow,
            )

            val customChar = store.saveCard(
                kind = VaultCardKind.CHARACTER,
                name = "我家猫",
                note = "橘白长毛",
                images = listOf(Attachment(Attachment.Kind.IMAGE, "cat.png", "image/png", tinyPngB64)),
            )
            assertFalse(customChar.fromReward)

            val emissions = Channel<VisualVaultState>(Channel.UNLIMITED)
            val collector = launch {
                store.flow().collect { emissions.send(it) }
            }
            try {
                val initial = withTimeout(5_000) { emissions.receive() }
                assertEquals("阿烈", initial.characters.first { it.id == VisualVaultStore.REWARD_CHARACTER_ID }.name)
                assertEquals("我家猫", initial.characters.first { it.id == customChar.id }.name)

                // Emitting a new name via characterNameFlow updates REWARD_CHARACTER_ID without touching custom cards.
                nameFlow.value = "小蓝"
                val updated = withTimeout(5_000) {
                    var state = emissions.receive()
                    while (state.characters.first { it.id == VisualVaultStore.REWARD_CHARACTER_ID }.name != "小蓝") {
                        state = emissions.receive()
                    }
                    state
                }
                val updatedRewardChar = updated.characters.first { it.id == VisualVaultStore.REWARD_CHARACTER_ID }
                val updatedCustomChar = updated.characters.first { it.id == customChar.id }
                assertTrue(updatedRewardChar.fromReward)
                assertEquals("小蓝", updatedRewardChar.name)
                assertFalse(updatedCustomChar.fromReward)
                assertEquals("我家猫", updatedCustomChar.name)

                val prompt = VisualVaultPrompt.compose(
                    basePrompt = "在窗边喝热可可",
                    cards = listOf(updatedRewardChar),
                    refRanges = mapOf(updatedRewardChar.id to 1..1),
                )
                assertTrue(prompt.contains("角色「小蓝」"))
                assertFalse(prompt.contains("阿烈"))

                // Synchronous read() reflects updated defaultCharacterName without mutating custom cards.
                currentDefaultName = "云朵"
                val readState = store.read()
                assertEquals("云朵", readState.characters.first { it.id == VisualVaultStore.REWARD_CHARACTER_ID }.name)
                assertEquals("我家猫", readState.characters.first { it.id == customChar.id }.name)
            } finally {
                collector.cancel()
                emissions.close()
            }
        } finally {
            root.deleteRecursively()
        }
    }

    // ── CrayonMarkupGeometry ─────────────────────────────────────────────────

    @Test
    fun `crayon markup geometry computes seedream bbox and single vs multi stroke prompts`() {
        val stroke1 = MarkupStroke(listOf(NormPoint(0.20f, 0.30f), NormPoint(0.40f, 0.50f)))
        val stroke2 = MarkupStroke(listOf(NormPoint(0.60f, 0.10f), NormPoint(0.80f, 0.25f)))

        val singleBox = requireNotNull(CrayonMarkupGeometry.computeBBox(listOf(stroke1), pad = 0.02f))
        assertEquals(NormBBox(ymin = 280, xmin = 180, ymax = 520, xmax = 420), singleBox)
        assertEquals("<bbox>280 180 520 420</bbox>", singleBox.toSeedreamTag())
        assertFalse(CrayonMarkupGeometry.shouldAttachAnnotatedCopy(listOf(stroke1)))
        assertTrue(CrayonMarkupGeometry.shouldAttachAnnotatedCopy(listOf(stroke1, stroke2)))

        val singlePrompt = CrayonMarkupGeometry.buildPrompt("换成红帽子", listOf(stroke1))
        assertTrue(singlePrompt.contains("<bbox>280 180 520 420</bbox>"))
        assertTrue(singlePrompt.contains("换成红帽子"))
        assertFalse(singlePrompt.contains("图2"))

        val multiPrompt = CrayonMarkupGeometry.buildPrompt("把两处改成星空", listOf(stroke1, stroke2))
        assertTrue(multiPrompt.contains("图2"))
        assertTrue(multiPrompt.contains("不要保留红色圈线"))

        // Letterboxed 1000x500 image inside 1000x1000 viewport occupies y in [250, 750].
        assertNull(CrayonMarkupGeometry.screenToNormalized(Offset(500f, 100f), IntSize(1000, 1000), 1000, 500))
        val center = requireNotNull(
            CrayonMarkupGeometry.screenToNormalized(Offset(500f, 500f), IntSize(1000, 1000), 1000, 500),
        )
        assertEquals(0.5f, center.x, 0.001f)
        assertEquals(0.5f, center.y, 0.001f)
    }

    // ── CustomStickerStore & AlieStickers ────────────────────────────────────

    @Test
    fun `custom sticker store saves registers in AlieStickers and round-trips backup`() {
        val root = Files.createTempDirectory("sticker-test").toFile()
        try {
            val store = CustomStickerStore(root)
            val saved = store.saveProcessedPng(
                label = "乖巧猫猫",
                pngBytes = tinyPngBytes,
                addOutline = false,
                idOverride = "custom_cat01",
            )
            assertEquals("custom_cat01", saved.id)
            assertTrue(File(store.dir, saved.file).isFile)
            assertNotNull(AlieStickers.byId["custom_cat01"])
            assertTrue(AlieStickers.systemInstruction(true).contains("custom_cat01"))

            val backup = requireNotNull(store.snapshotForBackup())
            assertEquals(1, PersonalArchive.customStickerEntries(backup).size)

            val savedFileBytes = File(store.dir, saved.file).readBytes()
            store.delete("custom_cat01")
            assertNull(AlieStickers.byId["custom_cat01"])
            assertFalse(File(store.dir, saved.file).exists())

            File(store.dir, saved.file).writeBytes(savedFileBytes)
            assertEquals(1, store.restore(backup))
            assertNotNull(AlieStickers.byId["custom_cat01"])
        } finally {
            root.deleteRecursively()
        }
    }

    // ── ImageHistoryStore ────────────────────────────────────────────────────

    @Test
    fun `image history store persists favorite anchor deletions and safe backup restore`() = runBlocking {
        val root = Files.createTempDirectory("img-history-test").toFile()
        try {
            val store = ImageHistoryStore(root)
            val refAtt = Attachment(Attachment.Kind.IMAGE, "ref.png", "image/png", tinyPngB64)
            val anchorAtt = Attachment(Attachment.Kind.IMAGE, "anchor.png", "image/png", tinyPngB64)
            val resultAtt = Attachment(Attachment.Kind.IMAGE, "out.png", "image/png", tinyPngB64)

            val begun = store.begin(
                ImageGeneration(
                    id = "rec-1",
                    prompt = "画一只猫",
                    estimatedCostFen = 28,
                    referenceImages = listOf(refAtt),
                    anchorImage = anchorAtt,
                    sourceConversationId = "conv-1",
                    sourceMessageId = "msg-u1",
                    resultMessageId = "msg-a1",
                    options = ImageOptions.fromPreset(ImageAspectPreset.SQUARE_1_1, watermark = false, transparent = true),
                    sketchNote = "窗台晒太阳的小猫",
                    vaultLabels = listOf("阿烈"),
                ),
            )
            assertNotNull(begun.anchorImage?.path)
            val done = store.complete("rec-1", resultAtt, seconds = 5)
            assertEquals(ImageGenerationStatus.SUCCEEDED, done.status)
            assertEquals(28, done.estimatedCostFen)
            assertNotNull(done.comparisonOriginal())

            val fav = requireNotNull(store.toggleFavorite("rec-1"))
            assertTrue(fav.favorite)

            val snapshot = store.snapshotForBackup()
            assertEquals(1, snapshot.size)
            val entries = PersonalArchive.imageHistoryEntries(BackupImageHistory(snapshot))
            assertTrue(entries.isNotEmpty())
            assertTrue(entries.all { it.first.startsWith(PersonalArchive.IMAGE_HISTORY_DIR) })

            // Deleting by conversation removes record & owned files.
            val backupBytes = snapshot.flatMap { listOfNotNull(it.image, it.anchorImage) + it.referenceImages }
                .mapNotNull { it.path?.removePrefix("image-history/") }
                .distinct()
                .associateWith { File(store.ownedImagesDir, it).readBytes() }

            store.deleteByConversationIds(setOf("conv-1"))
            assertTrue(store.load().isEmpty())

            // Restoring without files skips broken records; restoring with files succeeds.
            assertEquals(0, store.restoreRecords(snapshot))
            store.ownedImagesDir.mkdirs()
            backupBytes.forEach { (name, bytes) -> File(store.ownedImagesDir, name).writeBytes(bytes) }
            assertEquals(1, store.restoreRecords(snapshot))
            assertEquals(1, store.load().size)
            assertTrue(store.load().single().favorite)
        } finally {
            root.deleteRecursively()
        }
    }

    // ── ZineCompiler clipped polaroids ───────────────────────────────────────

    @Test
    fun `zine compiler includes current week clipped polaroids and archive lists clip files`() {
        val zone = ZoneId.of("Asia/Shanghai")
        val window = ZineCompiler.weekWindow(LocalDate.of(2026, 5, 10), zone)
        val matchingClip = ClippedZinePolaroid(
            id = "clip-1",
            weekId = window.id,
            day = "周六",
            date = "05.09",
            title = "雨夜咖啡馆",
            weather = "小雨",
            imageFile = "clip-${window.id}-1715000000.jpg",
        )
        val otherWeekClip = matchingClip.copy(
            id = "clip-2",
            weekId = "2026-W01",
            imageFile = "clip-2026-W01-1715000001.jpg",
        )
        val data = ZineCompiler.collectWeekData(
            window = window,
            conversations = emptyList(),
            messages = emptyList(),
            memoryState = MemoryState(),
            medicationState = MedicationState(),
            rewardState = RewardState(),
            placeName = "上海",
            zone = zone,
            clippedPolaroids = listOf(matchingClip, otherWeekClip),
        )
        assertEquals(1, data.polaroids.size)
        assertEquals("雨夜咖啡馆", data.polaroids.single().title)
        assertEquals(matchingClip.imageFile, data.polaroids.single().imageFile)

        val coverName = "cover-2026-W49-123.jpg"
        val pending = BackupZine(clippedPolaroids = listOf(matchingClip), pendingCovers = mapOf("2026-W49" to coverName))
        val restored = kotlinx.serialization.json.Json.decodeFromString<BackupZine>(
            kotlinx.serialization.json.Json.encodeToString(pending),
        )
        assertEquals(mapOf("2026-W49" to coverName), restored.pendingCovers)
        assertTrue(PersonalArchive.zineEntries(restored).contains(PersonalArchive.ZINE_DIR + coverName to coverName))
        assertTrue(kotlinx.serialization.json.Json.decodeFromString<BackupZine>("{}").pendingCovers.isEmpty())
        val entries = PersonalArchive.zineEntries(BackupZine(clippedPolaroids = listOf(matchingClip)))
        assertEquals(listOf("${PersonalArchive.ZINE_DIR}${matchingClip.imageFile}" to matchingClip.imageFile), entries)
    }

    // ── TokenLedger image aggregation ────────────────────────────────────────

    @Test
    fun `token ledger aggregates image generation counts refs and fen cost`() {
        val summary = TokenLedger.aggregateImages(
            entries = listOf(
                ImageUsageEntry(id = "e1", model = "doubao-seedream-5-5-261028", referenceCount = 0, estimatedCostFen = 13, createdAt = 1_000L),
                ImageUsageEntry(id = "e2", model = "doubao-seedream-5-5-261028", referenceCount = 2, estimatedCostFen = 23, createdAt = 2_000L),
                ImageUsageEntry(id = "e3", model = "doubao-seedream-5-5-261028", referenceCount = 1, estimatedCostFen = 18, createdAt = 500L),
            ),
            sinceEpochMs = 1_000L,
        )
        assertEquals(2, summary.imageCount)
        assertEquals(2, summary.referenceCount)
        assertEquals(36, summary.estimatedCostFen)
        assertEquals(0.36, summary.estimatedYuan, 0.0001)
        assertEquals(mapOf("doubao-seedream-5-5-261028" to 2), summary.byModel)
    }

    // ── AnthropicRequestBuilder adjacent user / image-context coalescing ─────

    @Test
    fun `anthropic request coalesces generatedImageContext into following user turn cleanly`() {
        val img = Attachment(Attachment.Kind.IMAGE, "cat.png", "image/png", tinyPngB64)
        val rawPath = listOf(
            UiMessage("u1", MessageRole.USER, "画一只猫"),
            UiMessage("a1", MessageRole.ASSISTANT, "画好了", attachments = listOf(img)),
            UiMessage("u2", MessageRole.USER, "把它改成橘猫"),
        )
        val expanded = generatedImageContext(rawPath)
        val req = buildAnthropicRequest(
            model = "deepseek-chat",
            systemPrompt = "system",
            path = expanded,
            searchEnabled = false,
            thinkingEnabled = false,
            requestTitle = false,
            latestReminder = "2026-05-10 20:00",
            nativeClaude = false,
        )
        // Strict role alternation: user -> assistant -> latest_reminder -> user([image, note, follow-up])
        assertEquals(listOf("user", "assistant", "latest_reminder", "user"), req.messages.map { it.role })
        val finalBlocks = req.messages.last().content as JsonArray
        assertTrue(finalBlocks.any { it.jsonObject["type"]?.jsonPrimitive?.content == "image" })
        assertTrue(finalBlocks.any { it.jsonObject["text"]?.jsonPrimitive?.content == "把它改成橘猫" })

        // Native Claude merges latestReminder into the coalesced final user message to preserve strict alternation & history prompt caching.
        val nativeReq = buildAnthropicRequest(
            model = "claude-sonnet-4-6",
            systemPrompt = "",
            path = expanded,
            searchEnabled = false,
            thinkingEnabled = false,
            requestTitle = false,
            latestReminder = "time-note",
            nativeClaude = true,
        )
        assertEquals(listOf("user", "assistant", "user"), nativeReq.messages.map { it.role })
        val nativeLastBlocks = nativeReq.messages.last().content as JsonArray
        assertEquals("time-note", nativeLastBlocks.first().jsonObject["text"]?.jsonPrimitive?.content)
        assertTrue(nativeLastBlocks.any { it.jsonObject["type"]?.jsonPrimitive?.content == "image" })
        assertTrue(nativeLastBlocks.any { it.jsonObject["text"]?.jsonPrimitive?.content == "把它改成橘猫" })
    }
}
