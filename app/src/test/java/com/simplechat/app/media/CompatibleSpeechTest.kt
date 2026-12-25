package com.simplechat.app.media

import com.simplechat.app.data.AppTextException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CompatibleSpeechTest {
    private val compatible = MediaConfig(
        ttsBaseUrl = "https://speech.example/v1",
        ttsApiKey = "compatible-key",
        ttsCompatibleModel = "reader",
        ttsVoice = "reader:voice",
    )

    @Test
    fun `legacy configs keep native speech and compatible speech needs its own fields`() {
        val legacy = Json.decodeFromString<MediaConfig>(
            """{"speechApiKey":"native-key","speakerId":"native-voice","ttsModel":"seed-tts-2.0-expressive"}""",
        )
        assertFalse(legacy.useCompatibleTts)
        assertTrue(legacy.hasSpeechOutput)
        assertEquals(SpeechToneMode.STEADY, legacy.effectiveTtsTone)
        val switched = legacy.withTtsBaseUrl(compatible.ttsBaseUrl)
        assertTrue(switched.useCompatibleTts)
        assertFalse(switched.hasSpeechOutput)
        assertNull(switched.effectiveTtsTone)
        assertEquals(legacy, switched.withTtsBaseUrl(""))
        assertTrue(compatible.hasSpeechOutput)
        assertFalse(compatible.copy(ttsApiKey = "").hasSpeechOutput)
        assertFalse(compatible.copy(ttsVoice = "  ").hasSpeechOutput)
        assertFalse(compatible.copy(ttsCompatibleModel = "").hasSpeechOutput)
    }

    @Test
    fun `request uses only compatible fields and maps rate to a multiplier`() {
        val both = compatible.copy(
            speechApiKey = "native-key", speakerId = "native-voice",
            ttsModel = TtsModelExpressive, ttsLoudnessRate = 25, speechRate = 15,
        )
        val body = compatibleSpeechBody(both, "你好")
        val expected = Json.parseToJsonElement(
            """{"model":"reader","input":"你好","voice":"reader:voice","response_format":"mp3","speed":1.15}""",
        )
        assertEquals(expected, body)
        for ((rate, expectedSpeed) in listOf(-80 to 0.5, 0 to 1.0, 120 to 2.0)) {
            val speed = compatibleSpeechBody(both.copy(speechRate = rate), "你好").getValue("speed")
            assertEquals(expectedSpeed, speed.jsonPrimitive.double, 0.0)
        }
    }

    @Test
    fun equivalentSpeechUrlsKeepTheVoiceAndKeyButDifferentRoutesClearThem() {
        val full = compatible.copy(ttsBaseUrl = compatible.ttsBaseUrl + "/audio/speech/")
        assertEquals(compatible, full.withServiceBaseUrl(MediaService.TTS, compatible.ttsBaseUrl + "/models"))
        val changed = full.withServiceBaseUrl(MediaService.TTS, "https://speech.example/new/audio/speech")
        assertEquals("https://speech.example/new", changed.ttsBaseUrl)
        assertEquals("", changed.ttsApiKey)
        assertEquals("", changed.ttsVoice)
        assertEquals("", changed.ttsCompatibleModel)
    }

    @Test
    fun `changing the service clears old credentials and private voice before applying partial imports`() {
        val target = "https://other.example/v1"
        val cleared = MediaConfig(ttsBaseUrl = target)
        assertEquals(cleared, compatible.withTtsBaseUrl(target))
        assertEquals(cleared, MediaConfigStore.mergeImport("""{"ttsBaseUrl":"$target","ttsApiKey":""}""", compatible))
        val changed = MediaConfigStore.mergeImport(
            """{"ttsBaseUrl":"$target","ttsApiKey":"new-key","ttsVoice":"new-voice","ttsCompatibleModel":"new-model"}""",
            compatible,
        )
        assertEquals(cleared.copy(ttsApiKey = "new-key", ttsVoice = "new-voice", ttsCompatibleModel = "new-model"), changed)
        val same = MediaConfigStore.mergeImport("""{"ttsBaseUrl":"$target/","ttsVoice":"another"}""", changed)
        assertEquals(changed.copy(ttsBaseUrl = "$target/", ttsVoice = "another"), same)
    }

    @Test
    fun `partial import does not move keys between multimodal services`() {
        val current = compatible.copy(
            imageApiKey = "first-key", imageApiKey2 = "reserve-key", imageActiveKeySlot = 1,
            visionBaseUrl = "https://old.example/v1", visionApiKey = "old-vision",
            embeddingBaseUrl = "https://old.example/v1", embeddingApiKey = "old-embedding",
            speechApiKey = "native-key", speakerId = "native-voice",
        )
        val imported = MediaConfigStore.mergeImport(
            """{
                "imageBaseUrl":"https://new.example/v1", "imageApiKey":"new-image",
                "visionBaseUrl":"https://new.example/v1", "visionApiKey":"",
                "embeddingBaseUrl":"https://new.example/v1",
                "ttsBaseUrl":"https://new.example/v1", "ttsApiKey":"new-speech"
            }""",
            current,
        )
        assertEquals(listOf("new-image"), imported.imageApiKeys())
        assertEquals("", imported.visionApiKey)
        assertEquals("", imported.embeddingApiKey)
        assertEquals("new-speech", imported.ttsApiKey)
        assertEquals("", imported.ttsVoice)
        assertEquals("", imported.ttsCompatibleModel)
        assertEquals("native-key", imported.speechApiKey)
        assertEquals("native-voice", imported.speakerId)
    }

    @Test
    fun `endpoint and credential validation reject insecure imports`() {
        for (json in listOf(
            """{"ttsBaseUrl":"http://speech.example/v1"}""",
            """{"ttsBaseUrl":"https://speech.example/v1?token=secret"}""",
            """{"ttsApiKey":"bad\nkey"}""",
        )) {
            assertThrows(AppTextException::class.java) { MediaConfigStore.mergeImport(json, compatible) }
        }
    }
}
