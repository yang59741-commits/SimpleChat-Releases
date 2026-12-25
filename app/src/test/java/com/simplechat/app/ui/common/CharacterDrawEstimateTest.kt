package com.simplechat.app.ui.common

import com.simplechat.app.media.MediaConfig
import com.simplechat.app.media.ServiceRate
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CharacterDrawEstimateTest {
    @Test fun drawingAllCountsExistingCustomSlotsAndAddsStickersWithoutReplacements() {
        val state = CharacterKitState(
            slotVersions = mapOf(
                CharacterAssetSlot.AVATAR_DAY to 1L,
                CharacterAssetSlot.AVATAR_NIGHT to 0L,
                CharacterAssetSlot.DRAWER_1 to 2L,
                CharacterAssetSlot.DRAWER_2 to 3L,
            ),
        )
        fun counts(category: CharacterAssetCategory) = CharacterDrawBatch(category, state).let { it.count to it.replacements }
        assertEquals(2 to 1, counts(CharacterAssetCategory.AVATAR))
        assertEquals(6 to 0, counts(CharacterAssetCategory.SPLASH))
        assertEquals(6 to 2, counts(CharacterAssetCategory.DRAWER))
        assertEquals(CharacterKitPrompts.StickerPresets.size to 0, counts(CharacterAssetCategory.STICKER))
    }

    @Test fun arkEstimateIncludesReferenceChargesForEveryRequest() {
        val oneRef = requireNotNull(characterDrawRate(MediaConfig(), null, referenceCount = 1))
        assertEquals("¥0.28", oneRef.characterDrawPrice(1))
        assertEquals("¥1.68", oneRef.characterDrawPrice(6))
        val twoRefs = requireNotNull(characterDrawRate(MediaConfig(), null, referenceCount = 2))
        assertEquals("¥2.64", twoRefs.characterDrawPrice(8))
    }

    @Test fun explicitUnitRateWinsAndUnknownGatewaysNeverInheritArkPricing() {
        val config = MediaConfig()
        val gateway = config.copy(imageBaseUrl = "https://gateway.test/v1")
        val quote = ServiceRate(BigDecimal("0.0123"), "USD", "image")
        assertNull(characterDrawRate(gateway, null, 1))
        assertNull(characterDrawRate(config.copy(imageModel = "unknown"), null, 1))
        for (source in listOf(config, gateway)) {
            val rate = requireNotNull(characterDrawRate(source, quote, 1))
            assertEquals("USD 0.0738", rate.characterDrawPrice(6))
        }
    }
}
