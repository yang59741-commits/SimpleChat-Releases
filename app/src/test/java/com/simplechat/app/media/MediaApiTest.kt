package com.simplechat.app.media

import com.simplechat.app.R
import com.simplechat.app.data.AppText
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.Attachment
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class MediaApiTest {
    @Test fun `seedream requests preserve references and watermark`() {
        val reference = Attachment(Attachment.Kind.IMAGE, "ref.png", "image/png", "AQID")
        val body = MediaApi.imageBody(MediaConfig(), "画一只猫", reference)
        assertEquals("doubao-seedream-5-5-261028", body["model"]?.jsonPrimitive?.content)
        assertEquals("2K", body["size"]?.jsonPrimitive?.content)
        assertEquals("url", body["response_format"]?.jsonPrimitive?.content)
        assertEquals("png", body["output_format"]?.jsonPrimitive?.content)
        assertEquals(true, body["watermark"]?.jsonPrimitive?.boolean)
        assertEquals("data:image/png;base64,AQID", body["image"]?.jsonPrimitive?.content)
    }

    @Test fun `several references go as an ordered array with custom size and watermark`() {
        val character = Attachment(Attachment.Kind.IMAGE, "a.jpg", "image/jpeg", "AQID")
        val style = Attachment(Attachment.Kind.IMAGE, "b.png", "image/png", "BAUG")
        val body = MediaApi.imageBody(MediaConfig(), "reward", listOf(character, style), ImageOptions("1440x2560", watermark = false))
        assertEquals("1440x2560", body["size"]?.jsonPrimitive?.content)
        assertEquals(false, body["watermark"]?.jsonPrimitive?.boolean)
        val images = body["image"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("data:image/jpeg;base64,AQID", "data:image/png;base64,BAUG"), images)
    }

    @Test fun `no reference means no image field`() {
        val body = MediaApi.imageBody(MediaConfig(), "reward", emptyList(), ImageOptions())
        assertNull(body["image"])
        assertEquals("2K", body["size"]?.jsonPrimitive?.content)
    }

    @Test fun `qwen asr uses correct protocol for each model family`() {
        val native = MediaApi.asrBody(MediaConfig(), byteArrayOf(1, 2, 3))
        assertEquals("16000", native["parameters"]?.jsonObject?.get("sample_rate")?.jsonPrimitive?.content)
        assertEquals("wav", native["parameters"]?.jsonObject?.get("format")?.jsonPrimitive?.content)
        assertNull(native["messages"])
        val compatible = MediaApi.asrBody(MediaConfig(asrModel = "qwen3-asr-flash"), byteArrayOf(1, 2, 3))
        assertNull(compatible["input"])
        val audio = compatible["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonArray[0].jsonObject
        assertEquals("input_audio", audio["type"]?.jsonPrimitive?.content)
        assertEquals("data:audio/wav;base64,AQID", audio["input_audio"]?.jsonObject?.get("data")?.jsonPrimitive?.content)
        assertFalse(native.toString().contains("language"))
        assertEquals("https://example.com/api/v1/services/aigc/multimodal-generation/generation",
            MediaApi.nativeAsrUrl("https://example.com/compatible-mode/v1"))
    }

    @Test fun `text response handles openai and native multimodal shapes`() {
        assertEquals("你好", MediaApi.parseText(Json.parseToJsonElement("""{"choices":[{"message":{"content":"你好"}}]}""").jsonObject))
        assertEquals("你好世界", MediaApi.parseText(Json.parseToJsonElement("""{"output":{"choices":[{"message":{"content":[{"text":"你好"},{"text":"世界"}]}}]}}""").jsonObject))
    }

    @Test fun `asr parses sentence text from native gateway responses`() {
        val text = "你好，这是语音聊天测试。Hello, this is a voice test. "
        val sentence = buildJsonObject { putJsonObject("sentence") { put("text", text) } }
        val outputSentence = buildJsonObject { put("output", sentence) }
        val outputText = buildJsonObject { putJsonObject("output") { put("text", text) } }
        val nestedOutput = buildJsonObject { put("output", outputSentence) }
        listOf(sentence, outputSentence, outputText, nestedOutput).forEach {
            assertEquals(text, MediaApi.parseText(it))
        }
    }

    @Test fun `tts requests use configured voice model rate loudness and tone additions`() {
        val params = MediaApi.ttsBody(MediaConfig(speakerId = "voice", ttsModel = TtsModelExpressive, speechRate = 12, ttsLoudnessRate = 15), "你好")["req_params"]!!.jsonObject
        assertEquals("voice", params["speaker"]?.jsonPrimitive?.content)
        assertEquals(TtsModelExpressive, params["model"]?.jsonPrimitive?.content)
        val audioParams = params["audio_params"]!!.jsonObject
        assertEquals(24000, audioParams["sample_rate"]?.jsonPrimitive?.int)
        assertEquals(12, audioParams["speech_rate"]?.jsonPrimitive?.int)
        assertEquals(15, audioParams["loudness_rate"]?.jsonPrimitive?.int)
        val additions = Json.parseToJsonElement(params["additions"]!!.jsonPrimitive.content).jsonObject
        val contexts = additions["context_texts"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf(SpeechToneMode.STEADY.contextText!!), contexts)

        val unconstrained = MediaApi.ttsBody(
            MediaConfig(speakerId = "voice", ttsModel = TtsModelExpressive, ttsToneMode = SpeechToneMode.OFF),
            "你好",
        )["req_params"]!!.jsonObject
        assertEquals(TtsModelExpressive, unconstrained["model"]?.jsonPrimitive?.content)
        assertNull(unconstrained["audio_params"]!!.jsonObject["loudness_rate"])
        assertNull(unconstrained["additions"])

        val standard = MediaConfig(speakerId = "voice", ttsToneMode = SpeechToneMode.WARM)
        val standardParams = MediaApi.ttsBody(standard, "你好")["req_params"]!!.jsonObject
        assertEquals(TtsModelStandard, standardParams["model"]?.jsonPrimitive?.content)
        assertNull(standardParams["additions"])
        assertEquals(SpeechToneMode.WARM, standard.copy(ttsModel = TtsModelExpressive).effectiveTtsTone)
    }

    @Test fun `tone rejected by an expressive voice retries once and reports the actual cache configuration`() = kotlinx.coroutines.runBlocking {
        val api = MediaApi()
        val config = MediaConfig(ttsModel = TtsModelExpressive, ttsToneMode = SpeechToneMode.WARM)
        val attempts = mutableListOf<MediaConfig>()
        val audio = byteArrayOf(1, 2, 3)
        val result = api.synthesizeForPlayback(config, "你好") { requested, _ ->
            attempts += requested
            if (attempts.size == 1) throw AppTextException(R.string.media_err_http, 400)
            audio
        }
        val fallback = config.copy(ttsToneMode = SpeechToneMode.OFF)
        assertEquals(listOf(config, fallback), attempts)
        assertEquals(fallback, result.config)
        assertArrayEquals(audio, result.audio)
        assertNull(MediaApi.ttsBody(result.config, "你好")["req_params"]!!.jsonObject["additions"])

        // Stream-level code != 0 rejection (HTTP 200 + error event) also falls back cleanly to OFF.
        val streamAttempts = mutableListOf<MediaConfig>()
        val streamFallbackResult = api.synthesizeForPlayback(config, "你好") { requested, _ ->
            streamAttempts += requested
            if (streamAttempts.size == 1) throw AppTextException(R.string.media_err_tts_failed)
            audio
        }
        assertEquals(listOf(config, fallback), streamAttempts)
        assertEquals(fallback, streamFallbackResult.config)
    }

    @Test fun `tts accepts consecutive json and jsonl only after terminal event`() {
        val first = """{"code":0,"data":"AQID","message":"escaped \" brace }"}"""
        val second = """{"code":0,"data":"BAU="}"""
        val terminal = """{"code":20000000}"""
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5), MediaApi.parseSpeech(first + second + terminal))
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5), MediaApi.parseSpeech("$first\n$second\n$terminal\n"))
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5), MediaApi.parseSpeech(first + """{"code":20000000,"data":"BAU="}"""))
        assertFails { MediaApi.parseSpeech(first) }
        assertFails { MediaApi.parseSpeech(first + "{" ) }
        assertFails { MediaApi.parseSpeech(first + terminal + second) }
        assertFails { MediaApi.parseSpeech("""{"code":123,"message":"secret"}""") }
        assertFails { MediaApi.parseSpeech("""{"code":0,"data":"%%%"}{"code":20000000}""") }
    }

    @Test fun `credential endpoints reject plaintext userinfo query and fragments`() {
        listOf("http://example.com", "https://user:secret@example.com", "https://example.com?token=secret", "https://example.com#secret").forEach {
            assertFails { MediaApi.secureUrl(it) }
        }
        assertEquals("https://example.com/image?signature=abc", MediaApi.secureUrl("https://example.com/image?signature=abc", allowQuery = true))
    }

    @Test fun `server error payloads are not exposed`() {
        // 报错只带资源 ID 与状态码，服务端原文（可能回显密钥）进不了文案
        assertEquals(AppText.of(R.string.media_err_model_not_open),
            MediaApi.httpErrorMessage(404, """{"error":{"code":"ModelNotOpen","message":"private-api-key"}}"""))
        assertEquals(AppText.of(R.string.media_err_http, 401),
            MediaApi.httpErrorMessage(401, """{"error":{"message":"private-api-key"}}"""))
        assertEquals(AppText.of(R.string.media_err_http, 502), MediaApi.httpErrorMessage(502, "private-api-key"))
        try {
            MediaApi.parseSpeech("""{"code":123,"message":"private-api-key"}""")
            fail("Expected failure")
        } catch (expected: AppTextException) {
            assertEquals(AppText.of(R.string.media_err_tts_failed), expected.text)
            assertFalse(expected.message.orEmpty().contains("private-api-key"))
        }
    }

    private fun assertFails(block: () -> Unit) {
        try { block() } catch (_: IllegalArgumentException) { return } catch (_: IllegalStateException) { return }
        fail("Expected a validation failure")
    }
}
