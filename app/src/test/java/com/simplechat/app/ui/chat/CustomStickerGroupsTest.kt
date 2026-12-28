package com.simplechat.app.ui.chat

import com.simplechat.app.stickers.StickerGroupNameLimit
import com.simplechat.app.stickers.reservedStickerGroup
import com.simplechat.app.zine.journalLine
import java.io.File
import java.io.IOException
import java.util.Base64
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test fun reservedNamesInBothLanguagesStillResolveAsLegacyGroups() {
        val names = listOf("最近", "角色贴纸", "自制", "全部自制", "未分组", "Recent", "Character stickers", "CUSTOM", "All custom", "Ungrouped")
        val store = CustomStickerStore(temp.root)
        for (name in names) {
            assertThrows(IllegalArgumentException::class.java) { store.createGroup(" $name ") }
        }
        assertTrue(store.groups.value.isEmpty())
        store.restore(BackupCustomStickers(stickers = emptyList(), groups = names))
        val tabs = buildStickerTabs(store.groups.value)
        for (name in names) {
            assertTrue(reservedStickerGroup(" $name "))
            val legacy = StickerTab.CustomGroup(name)
            assertEquals(legacy, resolveStickerTab(decodeStickerTab(encodeStickerTab(legacy)), tabs))
        }
        assertEquals(tabs.size, tabs.map(::encodeStickerTab).distinct().size)
        assertFalse(reservedStickerGroup("最近收藏"))
    }

    @Test fun restoredGroupCanResolveAfterColdStartAndCustomOnlyShowsUnassignedStickers() {
        val saved = decodeStickerTab(encodeStickerTab(StickerTab.CustomGroup("旅行")))
        val loading = buildStickerTabs(emptyList())
        assertEquals(StickerTab.Custom, resolveStickerTab(saved, loading))

        val store = CustomStickerStore(temp.root)
        val first = store.saveProcessedPng("地图", png, addOutline = false)
        val second = store.saveProcessedPng("咖啡", png, addOutline = false)
        val originals = listOf(first, second).map { it.toAlieSticker() }
        assertEquals(originals, stickersForTab(StickerTab.Custom, emptyList()))
        store.createGroup("旅行", first.id)
        val tabs = buildStickerTabs(store.groups.value)
        assertEquals(saved, resolveStickerTab(saved, tabs))
        assertEquals(StickerTab.Custom, resolveStickerTab(decodeStickerTab("ungrouped"), tabs))
        assertEquals(listOf(first.id), stickersForTab(saved, emptyList()).map { it.id })
        assertEquals(listOf(second.toAlieSticker()), stickersForTab(StickerTab.Custom, emptyList()))
        assertEquals(listOf(first.id, second.id), AlieStickers.catalogIndex.customAll.map { it.id })
        assertEquals(listOf(second.toAlieSticker()), AlieStickers.catalogIndex.stickersForGroup(""))
        store.moveToGroup(first.id, "")
        assertTrue(stickersForTab(saved, emptyList()).isEmpty())
        assertEquals(originals, stickersForTab(StickerTab.Custom, emptyList()))
        assertEquals(originals, AlieStickers.catalogIndex.stickersForGroup(""))
    }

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
        val moved = first.copy(group = "日常").toAlieSticker()
        assertEquals(original.token, moved.token)
        assertEquals(listOf(first.copy(group = "日常"), second), reopened.read())
        assertEquals(listOf("假期", "日常"), reopened.groups.value)
        assertEquals(moved, AlieStickers.parse(original.token).trailing.single())
        val journal = journalLine("今天出发了${original.token}", "missing", chinese = true)
        assertEquals("今天出发了", journal.body)
        assertEquals(listOf(moved), journal.art)
        val exported = reopened.exportSticker(first.id)
        assertEquals("image/png", exported.mime)
        assertArrayEquals(png, Base64.getDecoder().decode(exported.data))
        reopened.moveToGroup(first.id, "")
        assertEquals(listOf(first, second), reopened.read())
        reopened.delete(first.id)
        assertEquals(listOf(second), reopened.read())
        assertEquals(listOf("假期", "日常"), reopened.snapshotForBackup()!!.groups)
    }

    @Test fun renameAndDeleteKeepStickerFilesTokensAndOtherGroupsAcrossReload() {
        val store = CustomStickerStore(temp.root)
        val first = store.saveProcessedPng("地图", png, addOutline = false)
        val second = store.saveProcessedPng("车票", png, addOutline = false)
        val third = store.saveProcessedPng("茶", png, addOutline = false)
        store.createGroup("空组")
        store.createGroup("山野行程", first.id)
        store.moveToGroup(second.id, "山野行程")
        store.createGroup("茶室", third.id)
        val other = third.copy(group = "茶室")

        store.renameGroup("山野行程", "  星轨行程  ")
        val renamed = listOf(first, second).map { it.copy(group = "星轨行程") }
        val snapshot = BackupCustomStickers(renamed + other, listOf("空组", "星轨行程", "茶室"))
        assertEquals(snapshot, store.snapshotForBackup())
        assertEquals(renamed.map { it.toAlieSticker() }, AlieStickers.catalogIndex.suggest("星轨行程"))
        assertTrue(AlieStickers.catalogIndex.suggest("山野行程").isEmpty())
        assertEquals(renamed.first().toAlieSticker(), AlieStickers.parse(first.toAlieSticker().token).trailing.single())

        val reopened = CustomStickerStore(temp.root)
        assertEquals(snapshot, reopened.snapshotForBackup())
        assertTrue(stickersForTab(StickerTab.Custom, emptyList()).isEmpty())
        reopened.deleteGroup("星轨行程")
        val ungrouped = listOf(first, second).map { it.toAlieSticker() }
        assertEquals(ungrouped, stickersForTab(StickerTab.Custom, emptyList()))
        assertEquals(listOf(other.toAlieSticker()), stickersForTab(StickerTab.CustomGroup("茶室"), emptyList()))
        assertEquals(ungrouped, AlieStickers.catalogIndex.stickersForGroup(""))
        assertTrue(AlieStickers.catalogIndex.suggest("星轨行程").isEmpty())
        for (item in listOf(first, second)) {
            assertArrayEquals(png, File(reopened.dir, item.file).readBytes())
            assertEquals(item.toAlieSticker(), AlieStickers.parse(item.toAlieSticker().token).trailing.single())
        }
        val expected = BackupCustomStickers(listOf(first, second, other), listOf("空组", "茶室"))
        assertEquals(expected, reopened.snapshotForBackup())
        assertEquals(expected, CustomStickerStore(temp.root).snapshotForBackup())
    }

    @Test fun legacyAndEmptyGroupsCanBeRenamedAndDeletedButInvalidChangesAreRejected() {
        val store = CustomStickerStore(temp.root)
        store.restore(BackupCustomStickers(groups = listOf("Recent", "其他")))
        for (bad in listOf("", "  ", " 其他 ", "自制", "uNgRoUpEd", "a\nb", "长".repeat(StickerGroupNameLimit + 1))) {
            assertThrows(IllegalArgumentException::class.java) { store.renameGroup("Recent", bad) }
        }
        assertThrows(IllegalArgumentException::class.java) { store.renameGroup("其他", " 其他 ") }
        assertThrows(IllegalArgumentException::class.java) { store.renameGroup("不存在", "新组") }
        assertThrows(IllegalArgumentException::class.java) { store.deleteGroup("") }
        assertThrows(IllegalArgumentException::class.java) { store.deleteGroup("不存在") }
        assertEquals(listOf("Recent", "其他"), store.groups.value)
        store.renameGroup("Recent", "旅行")
        assertEquals(listOf("旅行", "其他"), store.groups.value)
        store.deleteGroup("旅行")
        assertEquals(BackupCustomStickers(groups = listOf("其他")), CustomStickerStore(temp.root).snapshotForBackup())
    }

    @Test fun failedRenameAndDeleteKeepOriginalGroupsMembersAndIndex() {
        val store = CustomStickerStore(temp.root)
        val item = store.saveProcessedPng("地图", png, addOutline = false)
        store.createGroup("旅行", item.id)
        val before = store.snapshotForBackup()
        assertTrue(File(store.dir, "stickers.json.tmp").mkdir())
        assertThrows(IOException::class.java) { store.renameGroup("旅行", "出行") }
        assertThrows(IOException::class.java) { store.deleteGroup("旅行") }
        assertEquals(before, store.snapshotForBackup())
        assertEquals(listOf(item.id), AlieStickers.catalogIndex.stickersForGroup("旅行").map { it.id })
        assertEquals(before, CustomStickerStore(temp.root).snapshotForBackup())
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
