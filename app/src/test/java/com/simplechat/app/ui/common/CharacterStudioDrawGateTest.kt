package com.simplechat.app.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CharacterStudioDrawGateTest {

    @Test
    fun pickerResultRestoresItsOriginalTargetWithoutUsingTheCurrentTab() {
        val targets = listOf(StudioUploadTarget.Reference) +
            CharacterAssetSlot.entries.map { StudioUploadTarget.Slot(it) } +
            CharacterKitPrompts.StickerPresets.map { StudioUploadTarget.Sticker(it) }
        for (target in targets) assertEquals(target, StudioUploadTarget.restore(target.key))
        assertNull(StudioUploadTarget.restore("slot:retired"))
        assertNull(StudioUploadTarget.restore("sticker:retired"))
    }

    @Test
    fun `missing reference blocks drawing even when image key is configured`() {
        assertEquals(
            CharacterStudioDrawGate.MISSING_REFERENCE,
            characterStudioDrawGate(hasReference = false, hasImageKey = true),
        )
        assertEquals(
            CharacterStudioDrawGate.MISSING_REFERENCE,
            characterStudioDrawGate(hasReference = false, hasImageKey = false),
        )
    }

    @Test
    fun `missing key blocks drawing when reference exists`() {
        assertEquals(
            CharacterStudioDrawGate.MISSING_KEY,
            characterStudioDrawGate(hasReference = true, hasImageKey = false),
        )
    }

    @Test
    fun `ready only when both reference and image key are present`() {
        assertEquals(
            CharacterStudioDrawGate.READY,
            characterStudioDrawGate(hasReference = true, hasImageKey = true),
        )
    }
}
