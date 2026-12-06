package com.simplechat.app.media

import com.simplechat.app.medication.RewardSettings
import com.simplechat.app.ui.chat.AlieStickers
import com.simplechat.app.ui.chat.BackupCustomStickers
import com.simplechat.app.ui.chat.CustomStickerRecord
import com.simplechat.app.ui.chat.CustomStickerStore
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VaultAndStickerRestoreTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun repeatedCardIdsAndIndexFilesAreSkippedAndHistoricalMimeUsesActualBytes() = runBlocking {
        val store = VisualVaultStore(temp.root, File(temp.root, "reward"), { RewardSettings() })
        store.dir.mkdirs()
        val jpeg = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xd9.toByte())
        File(store.dir, "old.png").writeBytes(jpeg)
        val card = VaultCard("c1", VaultCardKind.STYLE, "Style", imageFiles = listOf("old.png"))
        assertEquals(1, store.restore(BackupVisualVault(listOf(card, card))))
        assertEquals(0, store.restore(BackupVisualVault(listOf(card.copy(id = "missing", imageFiles = listOf("absent.png"))))))
        val indexCard = card.copy(id = "c2", imageFiles = listOf("vault.json"))
        assertEquals(0, store.restore(BackupVisualVault(listOf(indexCard))))
        val reopened = VisualVaultStore(temp.root, File(temp.root, "reward"), { RewardSettings() })
        assertEquals("image/jpeg", reopened.loadAttachments(reopened.read().styles.single()).single().mime)
    }

    @Test fun sharedStickerImageSurvivesDeletingOneRestoredEntry() {
        val original = AlieStickers.customFlow.value
        try {
            val store = CustomStickerStore(temp.root)
            store.dir.mkdirs()
            val file = File(store.dir, "one.png").apply { writeBytes(byteArrayOf(1)) }
            val first = CustomStickerRecord("custom_one", "One", file.name)
            val second = first.copy(id = "custom_two", label = "Two")
            assertEquals(2, store.restore(BackupCustomStickers(listOf(first, first, second))))
            assertEquals(0, store.restore(BackupCustomStickers(listOf(first.copy(id = "custom_bad", file = "stickers.json")))))
            assertEquals(0, store.restore(BackupCustomStickers(listOf(first.copy(id = "custom_missing", file = "absent.png")))))
            store.delete(first.id)
            assertTrue(file.isFile)
            assertEquals(listOf(second), CustomStickerStore(temp.root).read())
            store.delete(second.id)
            assertFalse(file.exists())
        } finally {
            AlieStickers.setCustomStickers(original)
        }
    }
}
