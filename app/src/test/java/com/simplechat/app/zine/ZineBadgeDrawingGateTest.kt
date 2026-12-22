package com.simplechat.app.zine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZineBadgeDrawingGateTest {
    @Test
    fun automaticCoverRespectsBothDrawingAndScheduledCloudPreferences() {
        val enabled = ZineSettings(autoCover = true, allowBackgroundCloud = true)
        assertTrue(enabled.allowsAutoCover(scheduled = true))
        val local = enabled.copy(allowBackgroundCloud = false)
        assertFalse(local.allowsAutoCover(scheduled = true))
        assertTrue(local.allowsAutoCover(scheduled = false))
        assertFalse(enabled.copy(autoCover = false).allowsAutoCover(scheduled = true))
        assertFalse(enabled.copy(autoCover = false).allowsAutoCover(scheduled = false))
    }


    @Test
    fun drawGateRequiresReferenceBeforeKeyAndReadyOnlyWhenBothPresent() {
        assertEquals(
            ZineBadgeDrawGate.MISSING_REFERENCE,
            zineBadgeDrawGate(hasReference = false, hasImageKey = false),
        )
        assertEquals(
            ZineBadgeDrawGate.MISSING_REFERENCE,
            zineBadgeDrawGate(hasReference = false, hasImageKey = true),
        )
        assertEquals(
            ZineBadgeDrawGate.MISSING_KEY,
            zineBadgeDrawGate(hasReference = true, hasImageKey = false),
        )
        assertEquals(
            ZineBadgeDrawGate.READY,
            zineBadgeDrawGate(hasReference = true, hasImageKey = true),
        )
    }

    @Test
    fun promptWithReferenceIncludesBothSlotMotifAndReferenceGuidanceForAllSlots() {
        val customStyle = "Warm brown rubber stamp style"
        val prompts = ZineBadgeSlot.entries.map { slot ->
            val prompt = ZineBadgePrompts.buildGenerationPrompt(
                baseStylePrompt = customStyle,
                slot = slot,
                hasReference = true,
            )
            assertTrue(
                "Prompt for $slot should include base style",
                prompt.contains(customStyle),
            )
            assertTrue(
                "Prompt for $slot should include its specific slot motif",
                prompt.contains(ZineBadgePrompts.slotMotifPrompt(slot)),
            )
            assertTrue(
                "Prompt for $slot should include reference image guidance",
                prompt.contains("reference image", ignoreCase = true),
            )
            prompt
        }
        assertEquals(ZineBadgeSlot.entries.size, prompts.toSet().size)
    }

    @Test
    fun blankStylePromptFallsBackToDefaultStyleWhileKeepingSlotMotifAndReference() {
        for (slot in ZineBadgeSlot.entries) {
            val prompt = ZineBadgePrompts.buildGenerationPrompt(
                baseStylePrompt = "   ",
                slot = slot,
                hasReference = true,
            )
            assertTrue(prompt.contains(ZineBadgePrompts.DEFAULT_STYLE_PROMPT))
            assertTrue(prompt.contains(ZineBadgePrompts.slotMotifPrompt(slot)))
            assertTrue(prompt.contains("reference image", ignoreCase = true))
        }
    }
}
