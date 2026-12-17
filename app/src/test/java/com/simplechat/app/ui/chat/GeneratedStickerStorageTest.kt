package com.simplechat.app.ui.chat

import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GeneratedStickerStorageTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun failedIndexWriteDoesNotPublishOrLeaveAnOrphanImage() {
        val registry = AlieStickers.customFlow.value
        try {
            val store = CustomStickerStore(temp.root)
            val first = store.saveProcessedPng("Original", byteArrayOf(42), addOutline = false)
            val backup = store.snapshotForBackup()
            val existing = AlieStickers.customFlow.value
            assertTrue(File(store.dir, "stickers.json.tmp").mkdir())
            assertThrows(IOException::class.java) {
                store.saveProcessedPng("Failed", byteArrayOf(123), addOutline = false)
            }
            assertEquals(listOf(first), store.flow.value)
            assertEquals(existing, AlieStickers.customFlow.value)
            assertEquals(backup, store.snapshotForBackup())
            assertEquals(listOf(first.file), store.dir.listFiles()!!.filter { it.extension == "png" }.map { it.name })
            assertEquals(listOf(first), CustomStickerStore(temp.root).read())
        } finally {
            AlieStickers.setCustomStickers(registry)
        }
    }

    @Test fun unreadableLibraryIsNotReplacedByAnEmptyOne() {
        val registry = AlieStickers.customFlow.value
        try {
            val directory = temp.newFolder(CustomStickerStore.DIR_NAME)
            val index = File(directory, "stickers.json").apply { writeText("{invalid") }
            val store = CustomStickerStore(temp.root)
            assertThrows(IOException::class.java) {
                store.saveProcessedPng("New", byteArrayOf(42), addOutline = false)
            }
            assertEquals("{invalid", index.readText())
            assertEquals(listOf(index), directory.listFiles()!!.toList())
        } finally {
            AlieStickers.setCustomStickers(registry)
        }
    }
}
