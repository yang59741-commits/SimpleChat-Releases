package com.simplechat.app.media

import com.simplechat.app.data.AppTextException
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class DrawingServiceTest {
    private val general = MediaConfig(imageApiKey = "studio", imageModel = "general")
    private val sticker = DrawingService(true, "https://stickers.example/v1", "a", "b", 1, "sticker-model")
    private val reward = DrawingService(true, "https://rewards.example/v1", "reward-key", model = "reward-model")

    @Test fun olderSettingsKeepUsingGeneralDrawing() {
        val config = Json.decodeFromString<MediaConfig>("""{"imageApiKey":"studio","imageModel":"general"}""")
        assertEquals(general, config)
        assertSame(config, config.forStickerDrawing())
        assertSame(config, config.forRewardDrawing())
    }

    @Test fun savedChoicesKeepTheirOwnKeysAndTurningOneOffRestoresTheGeneralRoute() {
        val draft = general.withDrawingService(DrawingUse.STICKER, sticker).withDrawingService(DrawingUse.REWARD, reward)
        val saved = Json.decodeFromString<MediaConfig>(Json.encodeToString(MediaConfig.serializer(), draft))
        assertEquals(listOf("studio"), saved.imageApiKeys())
        assertEquals("sticker-model", saved.forStickerDrawing().imageModel)
        assertEquals(listOf("b", "a"), saved.forStickerDrawing().imageApiKeys())
        assertEquals("reward-model", saved.forRewardDrawing().imageModel)
        assertEquals(listOf("reward-key"), saved.forRewardDrawing().imageApiKeys())
        assertFalse(saved.hasMagazineCoverChannel)
        val changed = saved.withDrawingService(DrawingUse.REWARD, reward.copy(enabled = false))
        assertSame(changed, changed.forRewardDrawing())
        assertEquals("reward-key", changed.rewardDrawing.apiKey)
        assertEquals("b", changed.forStickerDrawing().effectiveImageApiKey)
    }

    @Test fun siteChangesClearOnlyThatDestinationsKeysAndNeverSilentlyFallBackToStudio() {
        val draft = general.copy(stickerDrawing = sticker, rewardDrawing = reward)
        assertEquals(sticker, sticker.changeSite(sticker.baseUrl + "/images/edits"))
        val changed = draft.withDrawingService(DrawingUse.STICKER, sticker.changeSite("https://third.example/v1"))
        assertFalse(changed.forStickerDrawing().hasImageApiKey)
        assertEquals("", changed.forStickerDrawing().imageModel)
        assertEquals("studio", changed.effectiveImageApiKey)
        assertEquals(reward, changed.rewardDrawing)
    }

    @Test fun generalImportDoesNotRepointDedicatedDrawingOrSendSavedKeysToAnotherSite() {
        val saved = general.copy(stickerDrawing = sticker, rewardDrawing = reward)
        val imported = MediaConfigStore.mergeImport(
            """{"imageBaseUrl":"https://new.example/v1","stickerDrawing":{"enabled":false},
               "rewardDrawing":{"enabled":true,"baseUrl":"https://other.example/v1"}}""", saved,
        )
        assertFalse(imported.hasImageApiKey)
        assertEquals(sticker, imported.stickerDrawing)
        assertEquals(reward, imported.rewardDrawing)
    }

    @Test fun pendingStickerRequiresTheSameSiteAndModelButAcceptsKeyRotation() {
        val config = general.copy(stickerDrawing = sticker)
        val proposal = config.forStickerDrawing().drawingTarget
        assertThrows(AppTextException::class.java) { general.confirmStickerDrawing(proposal) }
        for (changed in listOf(sticker.copy(baseUrl = "https://other.example/v1"), sticker.copy(model = "new"))) {
            assertThrows(AppTextException::class.java) {
                config.copy(stickerDrawing = changed).confirmStickerDrawing(proposal)
            }
        }
        val rotated = config.copy(stickerDrawing = sticker.copy(apiKey2 = "replacement"))
        assertEquals("replacement", rotated.confirmStickerDrawing(proposal).effectiveImageApiKey)
    }
}
