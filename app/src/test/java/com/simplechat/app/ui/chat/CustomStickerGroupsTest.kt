package com.simplechat.app.ui.chat

import com.simplechat.app.zine.journalLine
import java.io.File
import java.io.IOException
import java.util.Base64
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CustomStickerGroupsTest {
    @get:Rule val temp = TemporaryFolder()
    private val registry = AlieStickers.customFlow.value
    private val png = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==",
    )

    @After fun resetRegistry() = AlieStickers.setCustomStickers(registry)

    @Test fun movingPreservesMessageTokensAndOriginalPngAndKeepsEmptyGroups() {
        val store = CustomStickerStore(temp.root)
        val first = store.saveProcessedPng("挥手", png, addOutline = false)
        val second = store.saveProcessedPng("早安", png, addOutline = false)
        val original = first.toAlieSticker()
        store.createGroup("  假期  ", first.id)
        store.createGroup("日常")
        assertEquals("假期", store.read().first().group)
        store.moveToGroup(first.id, "日常")

        val reopened = CustomStickerStore(temp.root)
        assertEquals(listOf(first.copy(group = "日常"), second), reopened.read())
        assertEquals(listOf("假期", "日常"), reopened.groups.value)
        assertEquals(original, AlieStickers.parse(original.token).trailing.single())
        val journal = journalLine("今天出发了${original.token}", "missing", chinese = true)
        assertEquals("今天出发了", journal.body)
        assertEquals(listOf(original), journal.art)
        val exported = reopened.exportSticker(first.id)
        assertEquals("image/png", exported.mime)
        assertArrayEquals(png, Base64.getDecoder().decode(exported.data))
        reopened.moveToGroup(first.id, "")
        assertEquals(listOf(first, second), reopened.read())
        reopened.delete(first.id)
        assertEquals(listOf(second), reopened.read())
        assertEquals(listOf("假期", "日常"), reopened.snapshotForBackup()!!.groups)
    }

    @Test fun backupRestoresMembersAndEmptyGroupsWithoutOverwritingLocalAssignments() {
        val source = CustomStickerStore(temp.newFolder("source"))
        val item = source.saveProcessedPng("Hello", png, addOutline = false)
        source.createGroup("Gifts", item.id)
        source.createGroup("Inbox")
        val encoded = Json.encodeToString(BackupCustomStickers.serializer(), source.snapshotForBackup()!!)
        val incoming = Json.decodeFromString<BackupCustomStickers>(encoded)

        val local = CustomStickerStore(temp.newFolder("local"))
        local.createGroup("Local")
        File(local.dir, item.file).writeBytes(png)
        assertEquals(1, local.restore(incoming))
        assertEquals(listOf("Local", "Gifts", "Inbox"), local.groups.value)
        assertEquals("Gifts", local.read().single().group)
        local.moveToGroup(item.id, "Local")
        assertEquals(0, local.restore(incoming))
        assertEquals("Local", local.read().single().group)
        local.delete(item.id)
        assertEquals(listOf("Local", "Gifts", "Inbox"), local.snapshotForBackup()!!.groups)
    }

    @Test fun legacyIndexAndBackupStartUngroupedAndInvalidTargetsCannotCreateGroups() {
        val dir = temp.newFolder(CustomStickerStore.DIR_NAME)
        val legacy = """{"stickers":[{"id":"custom_old","label":"Old","file":"old.png","createdAt":1}]}"""
        File(dir, "stickers.json").writeText(legacy)
        File(dir, "old.png").writeBytes(png)
        val store = CustomStickerStore(temp.root)
        val item = store.read().single()
        assertEquals("", item.group)
        assertEquals(store.snapshotForBackup(), Json.decodeFromString<BackupCustomStickers>(legacy))
        assertThrows(IllegalArgumentException::class.java) { store.createGroup("Only custom", "alie_hug") }
        assertThrows(IllegalArgumentException::class.java) { store.createGroup("   ") }
        assertThrows(IllegalArgumentException::class.java) { store.moveToGroup(item.id, "missing") }
        assertTrue(store.groups.value.isEmpty())
        store.createGroup("Group")
        assertThrows(IllegalArgumentException::class.java) { store.createGroup(" Group ", item.id) }
        assertEquals(item, store.read().single())
    }

    @Test fun failedGroupWriteDoesNotPublishEitherTheNewGroupOrTheMove() {
        val store = CustomStickerStore(temp.root)
        val sticker = store.saveProcessedPng("Hi", png, addOutline = false)
        assertTrue(File(store.dir, "stickers.json.tmp").mkdir())
        assertThrows(IOException::class.java) { store.createGroup("Draft", sticker.id) }
        assertTrue(store.groups.value.isEmpty())
        assertEquals(listOf(sticker), store.read())
        assertEquals(listOf(sticker), CustomStickerStore(temp.root).read())
    }
}
