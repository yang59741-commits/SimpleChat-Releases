package com.simplechat.app.media

import com.simplechat.app.R
import com.simplechat.app.data.AppText
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.Attachment
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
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
        assertNull(body["background"])
        assertEquals("2K", body["size"]?.jsonPrimitive?.content)
    }

    @Test fun `transparent generation respects model and gateway capability`() {
        val pro = MediaConfig(imageModel = "doubao-seedream-5-0-pro-260628")
        val options = ImageOptions(transparent = true)
        val png = Attachment(Attachment.Kind.IMAGE, "alpha.png", "image/png", "AQID")
        assertFalse(MediaApi.validateTransparentInput(MediaConfig(), options, emptyList()))
        assertTrue(MediaApi.validateTransparentInput(pro, options, listOf(png)))
        assertFalse(MediaApi.validateTransparentInput(pro.copy(imageBaseUrl = "https://other.test"), options, emptyList()))
        for (refs in listOf(emptyList(), listOf(png, png), listOf(png.copy(mime = "image/jpeg")))) {
            val error = runCatching { MediaApi.validateTransparentInput(pro, options, refs) }.exceptionOrNull()
            assertEquals(R.string.media_err_transparent_reference, (error as AppTextException).text.resId)
        }
        assertEquals(18, ImageOptions.estimatedCostFen(1, output = png.copy(width = 1024, height = 1024)))
    }

    @Test fun `transparent option sends background transparent and aspect presets meet seedream 2k floor`() {
        val body = MediaApi.imageBody(
            MediaConfig(),
            "透明贴纸小猫",
            emptyList(),
            ImageOptions.fromPreset(ImageAspectPreset.PORTRAIT_3_4, watermark = false, transparent = true),
        )
        assertEquals("1728x2304", body["size"]?.jsonPrimitive?.content)
        assertEquals("png", body["output_format"]?.jsonPrimitive?.content)
        assertEquals(false, body["watermark"]?.jsonPrimitive?.boolean)
        assertEquals("transparent", body["background"]?.jsonPrimitive?.content)
        assertNull(body["stream"])
        assertNull(body["sequential_image_generation"])

        ImageAspectPreset.entries.filter { it != ImageAspectPreset.AUTO }.forEach { preset ->
            val parts = preset.seedreamSize.split("x").map { it.toInt() }
            assertEquals(2, parts.size)
            assertEquals("${preset.apiLabel} width multiple of 32", 0, parts[0] % 32)
            assertEquals("${preset.apiLabel} height multiple of 32", 0, parts[1] % 32)
            assertTrue("${preset.apiLabel} total pixels >= 3,686,400", parts[0].toLong() * parts[1] >= 3_686_400L)
            assertEquals(preset, ImageAspectPreset.fromLabel(preset.apiLabel))
        }
        assertEquals(23, ImageOptions.estimatedCostFen(0))
        assertEquals(13, ImageOptions.estimatedCostFen(0, ImageOptions(size = "1.5K")))
        assertEquals(57, ImageOptions.estimatedCostFen(1, ImageOptions(size = "3840x2160")))
        assertEquals(62, ImageOptions.estimatedCostFen(2, model = "doubao-seedream-5-0-pro-260628"))
        assertEquals(-1, ImageOptions.estimatedCostFen(2, model = "unknown"))
        assertEquals("", ImageOptions.pricingModel(MediaConfig(imageBaseUrl = "https://other.test/v3")))
        assertEquals(38, ImageOptions.estimatedCostFen(3))
        assertEquals(73, ImageOptions.estimatedCostFen(99))
    }

    @Test fun `whitelisted provider error codes map cleanly without leaking raw payloads`() {
        assertEquals(
            AppText.of(R.string.media_err_safety),
            MediaApi.httpErrorMessage(400, """{"error":{"code":"SensitiveContentDetected","message":"secret-token"}}"""),
        )
        assertEquals(
            AppText.of(R.string.media_err_quota),
            MediaApi.httpErrorMessage(403, """{"error":{"code":"AccountOverdue","message":"secret-token"}}"""),
        )
        assertEquals(
            AppText.of(R.string.media_err_rate_limit),
            MediaApi.httpErrorMessage(429, """{"error":{"message":"secret-token"}}"""),
        )
        assertEquals(
            AppText.of(R.string.media_err_payload_too_big),
            MediaApi.httpErrorMessage(413, "secret-token"),
        )
    }

    @Test fun `total reference payload guard blocks oversized batches`() {
        val bigChunk = ByteArray(3 * 1024 * 1024) { 1 }
        val encoded = java.util.Base64.getEncoder().encodeToString(bigChunk)
        val refs = List(6) { idx -> Attachment(Attachment.Kind.IMAGE, "r$idx.jpg", "image/jpeg", encoded) }
        try {
            MediaApi.imageBody(MediaConfig(), "draw", refs, ImageOptions())
            fail("Expected payload guard failure")
        } catch (expected: AppTextException) {
            assertEquals(AppText.of(R.string.media_err_payload_too_big), expected.text)
        }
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

    private fun directoryApi(body: String, requests: MutableList<Request> = mutableListOf()) =
        MediaApi(OkHttpClient.Builder().addInterceptor { chain ->
            requests += chain.request()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("fixture").body(body.toResponseBody()).build()
        })

    @Test fun `directory reads usable models from the service prefix without invoking inference`() = kotlinx.coroutines.runBlocking {
        val requests = mutableListOf<Request>()
        val api = directoryApi(
            """{"data":[{"id":"  a  "},{"id":"a"},{"id":1},{"id":false},{"id":" "},{},{"id":"b"}]}""", requests,
        )
        val base = "https://gateway.test:8443/team/v1"
        for ((service, suffix) in listOf("image" to "", "image" to "/models/", "image" to "/images/generations",
                "vision" to "/chat/completions/", "embedding" to "/embeddings")) {
            assertEquals(listOf("a", "b"), api.checkModelDirectory(base + suffix, "sample-key", service))
        }
        assertEquals(5, requests.size)
        for (request in requests) {
            assertEquals("GET", request.method)
            assertEquals("$base/models", request.url.toString())
            assertEquals("Bearer sample-key", request.header("Authorization"))
        }
    }

    @Test fun `empty or unrecognizable directories do not confirm service access`() = kotlinx.coroutines.runBlocking {
        val base = "https://gateway.test/v1"
        for (body in listOf("""{"data":[]}""", """{"data":[{},{"id":null},{"id":false},{"id":"  "}]}""", "{}")) {
            val error = runCatching { directoryApi(body).checkModelDirectory(base, "sample", "vision") }.exceptionOrNull()
            assertEquals(AppText.of(R.string.media_err_empty_response), (error as AppTextException).text)
        }
        assertTrue(directoryApi("""{"data":[]}""").fetchMonetwlModels(base, "sk-sample").getOrThrow().isEmpty())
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

    @Test fun `image api keys respect active slot and backward-compatible json`() {
        val legacy = Json.decodeFromString<MediaConfig>("""{"imageApiKey":"key-1"}""")
        assertEquals(listOf("key-1"), legacy.imageApiKeys())
        assertEquals("key-1", legacy.effectiveImageApiKey)
        assertTrue(legacy.hasImageApiKey)

        val bothSlot1 = MediaConfig(imageApiKey = " key-1 ", imageApiKey2 = " key-2 ", imageActiveKeySlot = 0)
        assertEquals(listOf("key-1", "key-2"), bothSlot1.imageApiKeys())
        assertEquals("key-1", bothSlot1.effectiveImageApiKey)

        val bothSlot2 = bothSlot1.copy(imageActiveKeySlot = 1)
        assertEquals(listOf("key-2", "key-1"), bothSlot2.imageApiKeys())
        assertEquals("key-2", bothSlot2.effectiveImageApiKey)

        val onlySecond = MediaConfig(imageApiKey = "", imageApiKey2 = "key-2", imageActiveKeySlot = 0)
        assertEquals(listOf("key-2"), onlySecond.imageApiKeys())
        assertTrue(onlySecond.hasImageApiKey)

        val duplicate = MediaConfig(imageApiKey = "same", imageApiKey2 = " same ", imageActiveKeySlot = 1)
        assertEquals(listOf("same"), duplicate.imageApiKeys())

        val restored = Json.decodeFromString<MediaConfig>(Json.encodeToString(MediaConfig.serializer(), bothSlot2))
        assertEquals(bothSlot2, restored)
        assertEquals(0, MediaConfig(imageActiveKeySlot = 99).normalizedImageConfig().imageActiveKeySlot)
        assertEquals(1, MediaConfig(imageActiveKeySlot = 1).normalizedImageConfig().imageActiveKeySlot)
        try {
            MediaConfig(imageApiKey2 = "bad\nkey").validateImageKeys()
            fail("Expected invalid second key rejection")
        } catch (expected: AppTextException) {
            assertEquals(R.string.media_err_key_format, expected.text.resId)
        }
    }

    @Test fun `volcano ark limit and model errors map cleanly without misclassifying rate limit`() {
        assertEquals(
            AppText.of(R.string.media_err_quota),
            MediaApi.httpErrorMessage(403, """{"error":{"code":"SetLimitExceeded","message":"secret-token"}}"""),
        )
        assertEquals(
            AppText.of(R.string.media_err_quota),
            MediaApi.httpErrorMessage(400, """{"error":{"code":"FreeQuotaExhausted","message":"secret-token"}}"""),
        )
        assertEquals(
            AppText.of(R.string.media_err_rate_limit),
            MediaApi.httpErrorMessage(429, """{"error":{"code":"RateLimitExceeded","message":"secret-token"}}"""),
        )
        assertEquals(
            AppText.of(R.string.media_err_model_not_open),
            MediaApi.httpErrorMessage(404, """{"error":{"code":"InvalidEndpointOrModel.NotFound","message":"secret-token"}}"""),
        )
    }

    @Test fun `image requests fall back to backup key on quota or rate limit but not safety`() = kotlinx.coroutines.runBlocking {
        val api = MediaApi()
        val body = buildJsonObject { put("prompt", "cat") }
        val ok = buildJsonObject { put("ok", true) }
        val config = MediaConfig(imageApiKey = "key-1", imageApiKey2 = "key-2", imageActiveKeySlot = 1)

        val fallbackAttempts = mutableListOf<String>()
        val result = api.requestImageJson(config, body) { key, _ ->
            fallbackAttempts += key
            if (fallbackAttempts.size == 1) throw AppTextException(R.string.media_err_quota)
            ok
        }
        assertEquals(listOf("key-2", "key-1"), fallbackAttempts)
        assertEquals(ok, result)

        val safetyAttempts = mutableListOf<String>()
        try {
            api.requestImageJson(config, body) { key, _ ->
                safetyAttempts += key
                throw AppTextException(R.string.media_err_safety)
            }
            fail("Expected safety error without fallback")
        } catch (expected: AppTextException) {
            assertEquals(AppText.of(R.string.media_err_safety), expected.text)
            assertEquals(listOf("key-2"), safetyAttempts)
        }
    }

    private fun assertFails(block: () -> Unit) {
        try { block() } catch (_: IllegalArgumentException) { return } catch (_: IllegalStateException) { return }
        fail("Expected a validation failure")
    }
}
