package com.simplechat.app.media

import com.simplechat.app.R
import com.simplechat.app.data.AppText
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.ProviderProfile
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.net.modelsUrl
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class MonetwlCoverTest {
    private val config = MonetwlCoverConfig(
        apiKey = "sk-test-cover", model = "gpt-image-2.5-flare-azure",
        profileId = "cat", baseUrl = "https://proxy.example.test:8443/sec/v1",
    )

    @Test fun `older media settings keep the new cover service disabled`() {
        assertNull(Json.decodeFromString<MediaConfig>("""{"imageApiKey":"sk-test-cover"}""").monetwlCover)
    }

    @Test fun `a generic media import cannot opt into or redirect paid decoration generation`() {
        val incoming = """{"monetwlCover":{"apiKey":"sk-other","model":"gpt-image-2-official","profileId":"other","baseUrl":"https://other.example.test"}}"""
        assertNull(MediaConfigStore.mergeImport(incoming, MediaConfig()).monetwlCover)
        assertEquals(config, MediaConfigStore.mergeImport(incoming, MediaConfig(monetwlCover = config)).monetwlCover)
    }

    @Test fun `directory keeps only supported image variants and prefers the default once`() {
        val expected = listOf(
            "gpt-image-2-official",
            "gpt-image-2.5-flare-official", "gpt-image-2.5-flare-azure",
            "gpt-image-2.5-sunburst-official", "gpt-image-2.5-sunburst-azure",
            "gpt-image-2.6-flare-official", "gpt-image-2.6-flare-azure",
            "gpt-image-2.6-sunburst-official", "gpt-image-2.6-sunburst-azure",
        )
        val excluded = listOf(
            "gpt-6", "doubao-seedream-5-5", "gpt-image-2", "gpt-image-2.6-sunburst",
            "gpt-image-2.6-upscaling-official", "gpt-image-2.6-sunburst-official-extra",
        )
        val models = MonetwlCoverConfig.supportedModels(expected + excluded + expected)
        assertEquals(expected.size, models.size)
        assertEquals(expected.toSet(), models.toSet())
        assertEquals("gpt-image-2.6-sunburst-official", models.first())
        assertTrue(MonetwlCoverConfig.supportedModels(excluded).isEmpty())
    }

    @Test fun `cover key stays bound to the chosen secure route independently of active chat`() {
        val chat = ProviderProfile("active", "Chat", "CUSTOM", "https://chat.example.test/v1", "chat", "sk-test-chat")
        val cat = ProviderProfile("cat", "猫猫站", "CUSTOM", "${config.baseUrl}/chat/completions/", "chat", "sk-test-cat")
        val stored = StoredSettings(
            baseUrl = chat.baseUrl, apiKey = chat.apiKey, activeProfileId = chat.id,
            providerProfiles = listOf(chat, cat),
        )
        val route = MonetwlCoverConfig.routes(stored).single()
        assertEquals(cat.id, route.profileId)
        assertEquals(config.baseUrl, route.baseUrl)
        assertEquals("https://proxy.example.test:8443/sec/v1/models", modelsUrl(route.baseUrl))
        val direct = cat.copy(id = "official", baseUrl = "https://monetwl.com/v1")
        assertEquals(route, MonetwlCoverConfig.routes(stored.copy(providerProfiles = listOf(direct, cat))).first())
        assertFalse(config.matches(stored.copy(providerProfiles = listOf(direct))))
        assertTrue(config.matches(stored))
        assertFalse(config.matches(stored.copy(providerProfiles = listOf(chat))))
        assertFalse(config.matches(stored.copy(providerProfiles = listOf(cat.copy(id = "new")))))
        assertFalse(config.matches(stored.copy(providerProfiles = listOf(cat.copy(baseUrl = "https://proxy.example.test/v1")))))
        for (invalid in listOf("http://proxy.example.test/v1", "${config.baseUrl}?key=unsafe", "${config.baseUrl}#fragment")) {
            val changed = stored.copy(providerProfiles = listOf(cat.copy(baseUrl = invalid)))
            assertTrue(MonetwlCoverConfig.routes(changed).isEmpty())
            assertFalse(config.matches(changed))
        }
    }

    @Test fun `decoration sends only text generation parameters and decodes a base64 result`() = runBlocking {
        val png = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
        val requests = mutableListOf<Request>()
        val api = stub(requests, 200, """{"data":[{"b64_json":"$png"}]}""")
        val image = api.generateMonetwlDecoration(config, "十二月的雪")
        val request = requests.single()
        assertEquals("POST", request.method)
        assertEquals("https://proxy.example.test:8443/sec/v1/images/generations", request.url.toString())
        assertEquals("Bearer ${config.apiKey}", request.header("Authorization"))
        val body = checkNotNull(request.body)
        assertTrue(body.isOneShot())
        assertEquals("application/json", body.contentType().toString().substringBefore(';'))
        val payload = Buffer().apply { body.writeTo(this) }.readUtf8()
        assertFalse(payload.contains(config.apiKey))
        assertEquals(
            Json.parseToJsonElement(
                """{"model":"${config.model}","prompt":"十二月的雪","n":1,"size":"1024x1536","quality":"high"}"""
            ),
            Json.parseToJsonElement(payload),
        )
        assertEquals("image/png", image.mime)
        assertEquals(png, image.data)
        assertEquals(1, image.width)
        assertEquals(1, image.height)
    }

    @Test fun `auth and rate limit errors neither retry nor expose echoed credentials`() = runBlocking {
        for (status in listOf(401, 403, 429)) {
            val requests = mutableListOf<Request>()
            val api = stub(requests, status, """{"error":{"message":"Bearer ${config.apiKey}"}}""")
            val failure = runCatching { api.generateMonetwlDecoration(config, "winter") }.exceptionOrNull()
            assertEquals("Bearer ${config.apiKey}", requests.single().header("Authorization"))
            assertTrue(failure is AppTextException)
            val expected = if (status == 429) AppText.of(R.string.media_err_rate_limit)
                else AppText.of(R.string.media_err_http, status)
            assertEquals(expected, (failure as AppTextException).text)
            assertFalse(failure.toString().contains(config.apiKey))
        }
    }

    @Test fun `unsupported stored model deserializes without breaking media config and is rejected on request`() = runBlocking {
        val raw = """{"imageApiKey":"sk-img","monetwlCover":{"apiKey":"sk-test-cover","model":"gpt-image-retired","profileId":"cat","baseUrl":"https://proxy.example.test:8443/sec/v1"}}"""
        val decoded = Json.decodeFromString<MediaConfig>(raw)
        assertEquals("sk-img", decoded.imageApiKey)
        val storedCover = checkNotNull(decoded.monetwlCover)
        assertEquals("gpt-image-retired", storedCover.model)
        assertFalse(storedCover.isSupportedModel())
        assertTrue(config.isSupportedModel())

        val requests = mutableListOf<Request>()
        val api = stub(requests, 200, """{"data":[]}""")
        val failure = runCatching { api.generateMonetwlDecoration(storedCover, "winter") }.exceptionOrNull()
        assertTrue(requests.isEmpty())
        assertTrue(failure is AppTextException)
        assertEquals(AppText.of(R.string.zine_cover_model_unsupported), (failure as AppTextException).text)
    }

    @Test fun `routes normalize anthropic or bare monetwl urls and exclude native anthropic`() {
        val messages = ProviderProfile("m1", "猫猫站 Claude", "ANTHROPIC", "https://proxy.example.test/v1/messages/", "claude", "sk-c")
        val modelsSuffix = ProviderProfile("m2", "猫猫站 Models", "CUSTOM", "https://proxy.example.test/v1/models", "chat", "sk-c")
        val bare = ProviderProfile("m3", "官方", "CUSTOM", "https://monetwl.com", "chat", "sk-c")
        val nativeAnthropic = ProviderProfile("m4", "猫猫 Anthropic", "ANTHROPIC", "https://api.anthropic.com/v1/messages", "claude", "sk-c")
        val userInfo = ProviderProfile("m5", "猫猫 Bad", "CUSTOM", "https://user:pass@monetwl.com/v1", "chat", "sk-c")
        val stored = StoredSettings(providerProfiles = listOf(bare, messages, modelsSuffix, nativeAnthropic, userInfo))

        val routes = MonetwlCoverConfig.routes(stored)
        assertEquals(listOf("m1", "m2", "m3"), routes.map { it.profileId })
        assertEquals("https://proxy.example.test/v1", routes[0].baseUrl)
        assertEquals("https://proxy.example.test/v1", routes[1].baseUrl)
        assertEquals("https://monetwl.com/v1", routes[2].baseUrl)
    }

    @Test fun `url download follows bounded https redirects without forwarding auth and rejects http downgrade`() = runBlocking {
        val pngBytes = java.util.Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
        )
        val requests = mutableListOf<Request>()
        val api = MediaApi(OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            requests.add(req)
            when (req.url.toString()) {
                "https://proxy.example.test:8443/sec/v1/images/generations" ->
                    Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .body("""{"data":[{"url":"https://cdn.example.test/start?sig=1"}]}""".toResponseBody()).build()
                "https://cdn.example.test/start?sig=1" ->
                    Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(302).message("Found")
                        .header("Location", "/final/image.png?token=2").body("".toResponseBody()).build()
                "https://cdn.example.test/final/image.png?token=2" ->
                    Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .body(pngBytes.toResponseBody()).build()
                else -> error("unexpected url ${req.url}")
            }
        })
        val image = api.generateMonetwlDecoration(config, "winter")
        assertEquals("image/png", image.mime)
        assertEquals(1, image.width)
        assertEquals(1, image.height)
        assertEquals(3, requests.size)
        assertEquals("Bearer ${config.apiKey}", requests[0].header("Authorization"))
        assertNull(requests[1].header("Authorization"))
        assertNull(requests[2].header("Authorization"))

        val downgradeApi = MediaApi(OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            when (req.url.toString()) {
                "https://proxy.example.test:8443/sec/v1/images/generations" ->
                    Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .body("""{"data":[{"url":"https://cdn.example.test/start"}]}""".toResponseBody()).build()
                else ->
                    Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(302).message("Found")
                        .header("Location", "http://cdn.example.test/insecure.png").body("".toResponseBody()).build()
            }
        })
        val downgradeFailure = runCatching { downgradeApi.generateMonetwlDecoration(config, "winter") }.exceptionOrNull()
        assertTrue(downgradeFailure is AppTextException)
        assertEquals(AppText.of(R.string.media_err_https), (downgradeFailure as AppTextException).text)
    }

    @Test fun `decoration decodes mime-wrapped and data-uri base64 and parses openai error type`() = runBlocking {
        val png = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
        val wrapped = "data:image/png;base64,${png.chunked(24).joinToString("\r\n ")}"
        val requests = mutableListOf<Request>()
        val api = stub(requests, 200, """{"data":[{"b64_json":"${wrapped.replace("\r", "\\r").replace("\n", "\\n")}"}]}""")
        val image = api.generateMonetwlDecoration(config, "winter")
        assertEquals("image/png", image.mime)
        assertEquals(png, image.data)

        assertEquals(
            AppText.of(R.string.media_err_quota),
            MediaApi.httpErrorMessage(429, """{"error":{"message":"exceeded","type":"insufficient_quota","code":null}}"""),
        )
    }

    @Test fun `fetchMonetwlModels returns model ids and rejects redirects or invalid keys`() = runBlocking {
        val requests = mutableListOf<Request>()
        val api = stub(
            requests,
            200,
            """{"data":[{"id":"gpt-image-2.6-sunburst-official"},{"id":"gpt-5"},{"id":" "}]}""",
        )
        val ok = api.fetchMonetwlModels(config.baseUrl, config.apiKey)
        assertEquals(listOf("gpt-image-2.6-sunburst-official", "gpt-5"), ok.getOrThrow())
        assertEquals("GET", requests.single().method)
        assertEquals("https://proxy.example.test:8443/sec/v1/models", requests.single().url.toString())
        assertEquals("Bearer ${config.apiKey}", requests.single().header("Authorization"))

        val redirectApi = MediaApi(OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(302).message("Found").header("Location", "https://other.example.test/v1/models")
                .body("".toResponseBody()).build()
        })
        assertTrue(redirectApi.fetchMonetwlModels(config.baseUrl, config.apiKey).isFailure)
        assertTrue(api.fetchMonetwlModels(config.baseUrl, "mqb_balance_only").isFailure)
    }

    @Test fun `magazine cover edit posts multipart images-edits with image array when layout ref provided`() = runBlocking {
        val png = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
        val sourcePng = java.util.Base64.getDecoder().decode(png)
        val layoutJpg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10)
        val requests = mutableListOf<Request>()
        val api = stub(requests, 200, """{"data":[{"b64_json":"$png"}]}""")

        val image = api.generateMonetwlMagazineCover(
            config = config,
            prompt = "TIME editorial cover prompt",
            sourceImage = sourcePng,
            sourceMimeType = "image/png",
            layoutReference = layoutJpg,
        )

        val request = requests.single()
        assertEquals("POST", request.method)
        assertEquals("https://proxy.example.test:8443/sec/v1/images/edits", request.url.toString())
        assertEquals("Bearer ${config.apiKey}", request.header("Authorization"))
        val body = checkNotNull(request.body)
        assertTrue(body.isOneShot())
        assertTrue(body.contentType().toString().startsWith("multipart/form-data"))
        val rawBody = Buffer().apply { body.writeTo(this) }.readUtf8()
        assertTrue(rawBody.contains("""name="model"""") && rawBody.contains(config.model))
        assertTrue(rawBody.contains("""name="prompt"""") && rawBody.contains("TIME editorial cover prompt"))
        assertTrue(rawBody.contains("""name="size"""") && rawBody.contains("1024x1536"))
        assertTrue(rawBody.contains("""name="quality"""") && rawBody.contains("high"))
        assertTrue(rawBody.contains("""name="n""""))
        val coverPartIdx = rawBody.indexOf("""name="image[]"; filename="cover.png"""")
        val layoutPartIdx = rawBody.indexOf("""name="image[]"; filename="layout_ref.jpg"""")
        assertTrue("cover part missing", coverPartIdx >= 0)
        assertTrue("layout_ref part missing", layoutPartIdx > coverPartIdx)
        assertFalse(rawBody.contains("""name="image";"""))
        assertFalse(rawBody.contains(config.apiKey))
        assertEquals("image/png", image.mime)
        assertEquals(png, image.data)
    }

    @Test fun `magazine cover edit uses singular image field without layout ref and validates inputs`() = runBlocking {
        val png = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
        val sourceJpg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        val requests = mutableListOf<Request>()
        val api = stub(requests, 200, """{"data":[{"b64_json":"$png"}]}""")

        val image = api.generateMonetwlMagazineCover(
            config = config,
            prompt = "single image editorial prompt",
            sourceImage = sourceJpg,
            sourceMimeType = "image/jpeg",
            layoutReference = null,
        )
        assertEquals("image/png", image.mime)
        val rawBody = Buffer().apply { checkNotNull(requests.single().body).writeTo(this) }.readUtf8()
        assertTrue(rawBody.contains("""name="image"; filename="cover.jpg""""))
        assertFalse(rawBody.contains("""name="image[]""""))

        val badMime = runCatching {
            api.generateMonetwlMagazineCover(config, "prompt", sourceJpg, sourceMimeType = "image/gif")
        }.exceptionOrNull()
        assertTrue(badMime is AppTextException)
        assertEquals(AppText.of(R.string.media_err_image_format), (badMime as AppTextException).text)

        val emptyImg = runCatching {
            api.generateMonetwlMagazineCover(config, "prompt", ByteArray(0), sourceMimeType = "image/jpeg")
        }.exceptionOrNull()
        assertTrue(emptyImg is AppTextException)
        assertEquals(AppText.of(R.string.media_err_media_size), (emptyImg as AppTextException).text)

        val retired = config.copy(model = "gpt-image-retired")
        val unsupported = runCatching {
            api.generateMonetwlMagazineCover(retired, "prompt", sourceJpg)
        }.exceptionOrNull()
        assertTrue(unsupported is AppTextException)
        assertEquals(AppText.of(R.string.zine_cover_model_unsupported), (unsupported as AppTextException).text)

        val errRequests = mutableListOf<Request>()
        val errApi = stub(errRequests, 429, """{"error":{"message":"Bearer ${config.apiKey}","type":"rate_limit"}}""")
        val err = runCatching { errApi.generateMonetwlMagazineCover(config, "prompt", sourceJpg) }.exceptionOrNull()
        assertEquals(1, errRequests.size)
        assertTrue(err is AppTextException)
        assertEquals(AppText.of(R.string.media_err_rate_limit), (err as AppTextException).text)
        assertFalse(err.toString().contains(config.apiKey))
    }

    private fun stub(requests: MutableList<Request>, status: Int, json: String): MediaApi =
        MediaApi(OkHttpClient.Builder().addInterceptor { chain ->
            requests.add(chain.request())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(status).message("test").body(json.toResponseBody()).build()
        })
}
