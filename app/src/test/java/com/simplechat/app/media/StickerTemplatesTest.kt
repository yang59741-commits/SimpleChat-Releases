package com.simplechat.app.media

import com.simplechat.app.data.Attachment
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StickerTemplatesTest {
    @get:Rule val temp = TemporaryFolder()

    private val character = Attachment(
        Attachment.Kind.IMAGE, "character.png", "image/png",
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
    )
    private val style = Attachment(
        Attachment.Kind.IMAGE, "style.png", "image/png",
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==",
    )
    private val first = StickerDesign("Night", character, style, "Watercolor")
    private val second = StickerDesign("Day", style, character, "Ink")

    private suspend fun assertDesign(store: StickerTemplateStore, item: StickerTemplate, expected: StickerDesign) {
        val loaded = store.load(item)
        assertEquals(expected.name, loaded.name)
        assertEquals(expected.character?.data, loaded.character?.data)
        assertEquals(expected.style?.data, loaded.style?.data)
        assertEquals(expected.stylePrompt, loaded.stylePrompt)
    }

    @Test fun selectionPersistsAcrossRestartsAndDefaultKeepsBothDesigns() = runBlocking {
        val store = StickerTemplateStore(temp.root)
        store.save(null, first)
        val night = requireNotNull(store.flow.first().active)
        store.save(null, second)
        val day = requireNotNull(store.flow.first().active)
        val reopened = StickerTemplateStore(temp.root)
        assertEquals(day, reopened.flow.first().active)
        assertDesign(reopened, day, second)
        reopened.select(night.id)
        assertEquals(night, StickerTemplateStore(temp.root).flow.first().active)
        assertDesign(reopened, night, first)
        reopened.select("")
        val defaults = StickerTemplateStore(temp.root).flow.first()
        assertNull(defaults.active)
        assertEquals(listOf(night, day), defaults.items)
    }

    @Test fun chatCreationAndSameNameImageEditsKeepTheWorkshopSelection() = runBlocking {
        val store = StickerTemplateStore(temp.root)
        val night = store.save(null, first, activate = false)
        assertNull(StickerTemplateStore(temp.root).flow.first().active)
        assertDesign(store, night, first)

        val day = store.save(null, second)
        assertEquals(day, store.flow.first().active)
        val ink = store.save(null, StickerDesign("Ink", stylePrompt = "Ink"), activate = false)
        assertEquals(day, store.flow.first().active)
        val revised = first.copy(character = style, style = character)
        val updated = store.save(night.id, revised, activate = false)
        assertEquals(night.id, updated.id)
        assertFalse(store.file(requireNotNull(night.characterFile)).exists())
        assertFalse(store.file(requireNotNull(night.styleFile)).exists())

        val reopened = StickerTemplateStore(temp.root)
        val state = reopened.flow.first()
        assertEquals(day, state.active)
        assertEquals(listOf(updated, day, ink), state.items)
        val oldProposal = StickerDrawing(design = first, template = night)
        assertTrue(oldProposal.templateChanged(state.items))
        assertFalse(StickerDrawing(design = revised, template = updated).templateChanged(state.items))
        assertDesign(reopened, updated, revised)
        assertDesign(reopened, day, second)
    }

    @Test fun chatSaveKeepsAnActiveTemplateSelectedWhenEditingItInPlace() = runBlocking {
        val store = StickerTemplateStore(temp.root)
        val original = store.save(null, first)
        val revised = first.copy(style = null, stylePrompt = "")
        val updated = store.save(original.id, revised, activate = false)
        val reopened = StickerTemplateStore(temp.root)
        assertEquals(original.id, updated.id)
        assertEquals(updated, reopened.flow.first().active)
        assertDesign(reopened, updated, revised)
    }

    @Test fun editingClearsOnlyTheSelectedImagesAndDeletingActiveReturnsToDefault() = runBlocking {
        val store = StickerTemplateStore(temp.root)
        store.save(null, first)
        val night = requireNotNull(store.flow.first().active)
        store.save(null, second)
        val day = requireNotNull(store.flow.first().active)
        val revised = first.copy(character = null, stylePrompt = "Colored pencil")
        store.save(night.id, revised)
        val edited = requireNotNull(store.flow.first().active)
        assertEquals(night.id, edited.id)
        assertDesign(store, edited, revised)
        assertFalse(store.file(requireNotNull(night.characterFile)).exists())
        store.save(edited.id, revised.copy(style = null))
        val cleared = requireNotNull(store.flow.first().active)
        assertDesign(store, cleared, revised.copy(style = null))
        assertFalse(store.file(requireNotNull(edited.styleFile)).exists())
        assertDesign(store, day, second)

        store.select(day.id)
        store.delete(day.id)
        val reopened = StickerTemplateStore(temp.root)
        val state = reopened.flow.first()
        assertNull(state.active)
        assertEquals(listOf(cleared), state.items)
        assertFalse(reopened.file(requireNotNull(day.characterFile)).exists())
        assertFalse(reopened.file(requireNotNull(day.styleFile)).exists())
    }
}
