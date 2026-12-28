package com.simplechat.app.adventure

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdventureCoverTest {
    @get:org.junit.Rule val folder = org.junit.rules.TemporaryFolder()

    @Test
    fun customStoryCrudAndCoverFileSaveAndDeleteWorkCleanly() {
        val tempDir = folder.root
        val store = AdventureStore(tempDir)
        val initialCount = store.allStories().size
        val created = store.addOrUpdateCustomStory(
            AdventureBlueprint(
                id = "custom_bakery",
                genre = AdventureGenre.FUNNY,
                title = "凌晨面包会逃跑",
                hook = "刚出炉的牛角包长出小短腿跑遍整条街。",
                background = "你们在街角面包店帮忙看炉，刚一转身，烤盘里的十二只牛角包就排着队蹦下桌子冲进了清晨的薄雾里，你们必须在开门营业前把它们一只不落哄回来。",
                goal = "赶在七点开业前找回所有逃跑的牛角包。",
                builtIn = true, // Store must force custom stories to builtIn = false
            ),
        )
        assertFalse(created.builtIn)
        assertEquals(initialCount + 1, store.allStories().size)
        assertEquals(created, store.storyById("custom_bakery"))

        // Updating the same ID modifies in place without creating duplicates
        val updated = store.addOrUpdateCustomStory(
            created.copy(title = "凌晨牛角包大逃亡", hook = "十二只牛角包组团出逃。"),
        )
        assertEquals(1, store.read().customStories.size)
        assertEquals("凌晨牛角包大逃亡", store.storyById("custom_bakery")?.title)
        assertEquals(updated, store.storyById("custom_bakery"))

        // Cover image save, overwrite, and unsafe ID sanitization
        val bytesV1 = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x01, 0x02)
        val fileName = store.saveCoverImage("custom_bakery", bytesV1)
        assertEquals("custom_bakery.png", fileName)
        val cover = store.coverFile("custom_bakery")
        assertTrue(cover.isFile)
        assertArrayEquals(bytesV1, cover.readBytes())

        val bytesV2 = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x09, 0x0A)
        store.saveCoverImage("custom_bakery", bytesV2)
        assertArrayEquals(bytesV2, cover.readBytes())

        val sanitizedName = store.saveCoverImage("custom/unsafe:id", bytesV1)
        assertEquals("custom_unsafe_id.png", sanitizedName)
        assertTrue(store.coverFile("custom/unsafe:id").isFile)

        // Associate progress with custom story, then delete custom story
        store.registerNewRun(updated, "conv-bakery-1", "msg-b-1", now = 1_000L)
        assertTrue(store.deleteCustomStory("custom_bakery"))
        assertFalse(store.deleteCustomStory("custom_bakery"))
        assertFalse(store.deleteCustomStory("never_existed"))

        assertNull(store.storyById("custom_bakery"))
        assertTrue(store.read().customStories.isEmpty())
        assertNull(store.read().progressByStory["custom_bakery"])
        assertArrayEquals(bytesV2, cover.readBytes())
        val reopened = AdventureStore(tempDir)
        assertEquals(updated, reopened.storyForConversation("conv-bakery-1", "Renamed"))
        assertArrayEquals(bytesV2, reopened.coverFile("custom_bakery").readBytes())
        reopened.removeConversations(listOf("conv-bakery-1"))
        assertFalse(cover.exists())
        reopened.addOrUpdateCustomStory(updated)
        reopened.saveCoverImage(updated.id, bytesV1)
        assertTrue(reopened.deleteCustomStory(updated.id))
        assertFalse(cover.exists())
        assertTrue(reopened.read().archivedStories.isEmpty())
    }

}
