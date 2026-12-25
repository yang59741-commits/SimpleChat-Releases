package com.simplechat.app.ui.common

import com.simplechat.app.media.StickerTemplate
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CharacterTrialTest {
    @Test fun usingOnlyTheSampleNeverRequestsAnotherDrawing() = runBlocking {
        val saved = mutableMapOf<CharacterAssetSlot, String>()
        applyCharacterTrial("preview", false, draw = { _, _ -> error("unexpected drawing") }) { slot, image ->
            saved[slot] = image
        }
        assertEquals(mapOf(CharacterAssetSlot.AVATAR_DAY to "preview"), saved)
    }

    @Test fun wholeSetReusesTheSampleAndWaitsForAllOtherImages() = runBlocking {
        val drawn = mutableListOf<CharacterAssetSlot>()
        val saved = mutableMapOf<CharacterAssetSlot, String>()
        applyCharacterTrial("preview", true, draw = { slot, position ->
            assertTrue(saved.isEmpty())
            drawn.add(slot)
            assertEquals(drawn.size, position)
            slot.id
        }) { slot, image -> saved[slot] = image }
        assertEquals(13, drawn.size)
        assertFalse(CharacterAssetSlot.AVATAR_DAY in drawn)
        assertEquals("preview", saved[CharacterAssetSlot.AVATAR_DAY])
        assertEquals(CharacterAssetSlot.entries.toSet(), saved.keys)
    }

    @Test fun failureBeforeAllImagesAreReadyDoesNotChangeAnySlot() = runBlocking {
        val saved = mutableListOf<CharacterAssetSlot>()
        val result = runCatching {
            applyCharacterTrial("preview", true, draw = { slot, position ->
                if (position == 5) error("unavailable")
                slot.id
            }) { slot, _ -> saved += slot }
        }
        assertEquals("unavailable", result.exceptionOrNull()?.message)
        assertTrue(saved.isEmpty())
    }

    @Test fun cancelledBatchResumesWithOnlyTheMissingSlots() = runBlocking {
        val completed = linkedMapOf<CharacterAssetSlot, String>()
        val saved = mutableMapOf<CharacterAssetSlot, String>()
        val job = launch {
            applyCharacterTrial("sample", true, completed, draw = { slot, index ->
                if (index == 3) currentCoroutineContext().cancel()
                slot.id
            }) { slot, image -> saved[slot] = image }
        }
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(3, completed.size)
        assertTrue(saved.isEmpty())
        val alreadyDrawn = completed.keys.toSet()
        var additional = 0
        applyCharacterTrial("sample", true, completed, draw = { slot, index ->
            assertFalse(slot in alreadyDrawn)
            assertEquals(++additional, index)
            slot.id
        }) { slot, image -> saved[slot] = image }
        assertEquals(10, additional)
        assertEquals(CharacterAssetSlot.entries.toSet(), saved.keys)
        assertEquals("sample", saved[trialSlot])
    }

    @Test fun sampleAloneLeavesOtherCompletedImagesUnapplied() = runBlocking {
        val completed = linkedMapOf(remainingCharacterSlots.first() to "unused")
        val saved = mutableMapOf<CharacterAssetSlot, String>()
        applyCharacterTrial("sample", false, completed, draw = { _, _ -> error("unexpected drawing") }) {
            slot, image -> saved[slot] = image
        }
        assertEquals(mapOf(trialSlot to "sample"), saved)
    }

    @Test fun stickerTemplatesKeepCharacterAndStyleReferencesSeparate() {
        val preset = CharacterKitPrompts.StickerPresets.first()
        val template = StickerTemplate("a", "My design", "subject", "ink", "黑白版画")
        val prompt = CharacterKitPrompts.buildStickerPrompt(preset, "全局画风", true, false, template)
        assertTrue(prompt.contains("图1") && prompt.contains("图2") && prompt.contains("黑白版画"))
        assertFalse(prompt.contains("全局画风"))
        assertEquals(
            CharacterKitPrompts.buildStickerPrompt(preset, "全局画风", true, false),
            CharacterKitPrompts.buildStickerPrompt(preset, "全局画风", true, false, StickerTemplate("b", "Default")),
        )
    }
}
