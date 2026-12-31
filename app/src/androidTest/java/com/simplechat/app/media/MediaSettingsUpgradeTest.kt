package com.simplechat.app.media

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.data.SecretBox
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaSettingsUpgradeTest {
    @Test fun encrypted183SettingsSurviveIndependentDrawingChangesAndReload() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val file = "media-upgrade-${System.nanoTime()}"
        val prefs = app.getSharedPreferences(file, Context.MODE_PRIVATE)
        val isolated = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                check(name == "simplechat_media")
                return prefs
            }
        }
        val oldJson = """
            {
              "imageBaseUrl":"https://paint.example/v1", "imageModel":"artist-183",
              "imageApiKey":"paint-a", "imageApiKey2":"paint-b", "imageActiveKeySlot":1,
              "chatBaseUrl":"https://chat.example/v1", "chatModel":"chat-183",
              "chatApiKey":"chat-a", "chatApiKeys":["chat-b"], "searchApiKey":"search",
              "visionBaseUrl":"https://vision.example/v1", "visionApiKey":"vision",
              "asrBaseUrl":"https://asr.example/v1", "asrApiKey":"asr", "speechApiKey":"speech",
              "embeddingBaseUrl":"https://embed.example/v1", "embeddingApiKey":"embed",
              "monetwlCover":{"apiKey":"sk-cover","model":"${MonetwlCoverConfig.DEFAULT_MODEL}",
                "baseUrl":"https://cover.example/v1","profileId":"original"},
              "seedreamMagazineCover":true
            }
        """.trimIndent()
        try {
            val ciphertext = checkNotNull(SecretBox.encrypt(oldJson))
            assertTrue(prefs.edit().putString("config", ciphertext).commit())
            val store = MediaConfigStore(isolated)
            val old = store.flow.first()
            assertEquals(listOf("chat-a", "chat-b"), old.allChatApiKeys())
            assertEquals(listOf("search", "vision", "asr", "speech", "embed"),
                listOf(old.searchApiKey, old.visionApiKey, old.asrApiKey, old.speechApiKey, old.embeddingApiKey))
            assertEquals("sk-cover", old.monetwlCover?.apiKey)
            assertTrue(old.seedreamCoverEnabled)
            for (config in listOf(old, old.forStickerDrawing(), old.forRewardDrawing())) {
                assertEquals("https://paint.example/v1", config.imageBaseUrl)
                assertEquals("artist-183", config.imageModel)
                assertEquals(listOf("paint-b", "paint-a"), config.imageApiKeys())
            }
            val sticker = DrawingService(true, "https://stickers.example/v1", "sticker", model = "new")
            val reward = DrawingService(true, "https://reward.example/v1", "reward", model = "bonus")
            store.save(old.copy(stickerDrawing = sticker, rewardDrawing = reward))
            val updated = MediaConfigStore(isolated).flow.first()
            assertEquals("sticker", updated.forStickerDrawing().effectiveImageApiKey)
            assertEquals("reward", updated.forRewardDrawing().effectiveImageApiKey)
            assertEquals(old.copy(stickerDrawing = sticker, rewardDrawing = reward), updated)

            store.save(updated.copy(stickerDrawing = sticker.copy(enabled = false),
                rewardDrawing = reward.copy(enabled = false)))
            val restored = MediaConfigStore(isolated).flow.first()
            assertEquals("paint-b", restored.forStickerDrawing().effectiveImageApiKey)
            assertEquals("paint-b", restored.forRewardDrawing().effectiveImageApiKey)
            assertEquals(old, restored.copy(stickerDrawing = DrawingService(), rewardDrawing = DrawingService()))
        } finally {
            app.deleteSharedPreferences(file)
        }
    }
}
