package com.simplechat.app.media

import com.simplechat.app.R
import com.simplechat.app.data.AppText
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.ProviderProfile
import com.simplechat.app.data.StoredSettings
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceGatewayTest {
    @Test fun changingLocalOriginDropsPreviousServiceKeysBeforeTestingOrImporting() {
        val old = MediaConfig(chatBaseUrl = "https://one.example/v1", chatApiKey = "first", chatApiKeys = listOf("second"))
        val local = "http://127.0.0.1:8765/v1"
        assertEquals(emptyList<String>(), old.withChatBaseUrl(local).allChatApiKeys())
        val imported = MediaConfigStore.mergeImport("""{"chatBaseUrl":"$local","chatApiKey":"new"}""", old)
        assertEquals(listOf("new"), imported.allChatApiKeys())
        assertEquals(listOf("new"), imported.withChatBaseUrl("$local/").allChatApiKeys())
        assertEquals(emptyList<String>(), imported.withChatBaseUrl(old.chatBaseUrl).allChatApiKeys())
        assertTrue(runCatching { MediaApi.secureUrl(local) }.isFailure)
    }

    private val base = "https://gateway.test:8443/team/v1"
    private val requests = mutableListOf<Request>()
    private val references = listOf(
        Attachment(Attachment.Kind.IMAGE, "first.jpg", "image/jpeg", "AQID"),
        Attachment(Attachment.Kind.IMAGE, "second.png", "image/png", "BAUG"),
    )

    private fun directory(body: String, status: Int = 200) =
        MediaApi(OkHttpClient.Builder().addInterceptor { chain ->
            requests += chain.request()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(status).message("fixture").body(body.toResponseBody()).build()
        })

    @Test fun directoryPreservesPrefixAndMetadataAndOnlySendsGetRequests() = runBlocking {
        val catalog = """[
            {"id":"custom/001","name":"Reader","architecture":{"modality":"text+image->text"}},
            {"id":"custom/001"}, "image-alt", {"id":false}
        ]"""
        val fixtures = listOf(
            Triple("tts", "/audio/speech", """{"data":$catalog}"""),
            Triple("image", "/images/edits/", """{"models":$catalog}"""),
            Triple("vision", "/models", catalog),
        )
        for ((service, suffix, response) in fixtures) {
            val models = directory(response).serviceModels(base + suffix, "sample-key", service)
            assertEquals(listOf("custom/001", "image-alt"), models.map { it.id })
            assertEquals("Reader", models.first().name)
            assertEquals("custom/001", rankServiceModels(MediaService.VISION, models).single { it.matches }.model.id)
        }
        assertEquals(fixtures.size, requests.size)
        for (request in requests) {
            assertEquals("GET", request.method)
            assertEquals("$base/models", request.url.toString())
            assertNull(request.body)
            assertEquals("Bearer sample-key", request.header("Authorization"))
        }
    }

    @Test fun invalidCatalogAndRejectedKeyDoNotTriggerInferenceOrExposeResponseText() = runBlocking {
        val failures = listOf(
            directory("{") to AppText.of(R.string.media_err_bad_json),
            directory("""{"models":[null,{"id":""},false]}""") to AppText.of(R.string.media_err_empty_response),
            directory("""{"error":{"message":"private details"}}""", 401) to AppText.of(R.string.media_err_http, 401),
        )
        for ((api, expected) in failures) {
            val error = runCatching { api.serviceModels(base, "sample-key", "image") }.exceptionOrNull()
            assertEquals(expected, (error as AppTextException).text)
        }
        assertEquals(failures.size, requests.size)
        assertTrue(requests.all { it.method == "GET" && it.url.toString() == "$base/models" })
    }

    @Test fun switchingGatewaysClearsBothImageSlotsAndLeavesOtherServicesIntact() {
        val current = MediaConfig(
            imageBaseUrl = base, imageModel = "custom", imageApiKey = "first", imageApiKey2 = "reserve",
            imageActiveKeySlot = 1, visionBaseUrl = base, visionApiKey = "vision-key", chatApiKey = "chat-key",
        )
        assertEquals(current, current.withServiceBaseUrl(MediaService.IMAGE, "$base/images/edits/"))
        for (next in listOf("https://different.test/v1", "https://gateway.test:8443/other/v1")) {
            val switched = current.withServiceBaseUrl(MediaService.IMAGE, "$next/images/generations")
            assertEquals(next, switched.imageBaseUrl)
            assertTrue(switched.imageApiKeys().isEmpty())
            assertEquals(0, switched.imageActiveKeySlot)
            assertEquals("", switched.imageModel)
            assertEquals("vision-key", switched.visionApiKey)
            assertEquals("chat-key", switched.chatApiKey)
        }
    }

    @Test fun siteListUsesOnlySafeDistinctAddressesAndNoChatCredentials() {
        val site = ProviderProfile("first", "Relay", "CUSTOM", "$base/chat/completions/", "chat", "chat-only")
        val saved = StoredSettings(providerProfiles = listOf(
            site, site.copy(id = "same", baseUrl = "$base/models"),
            site.copy(id = "builtin", baseUrl = "$OpenAiBase/chat/completions"),
            site.copy(id = "plaintext", baseUrl = "http://gateway.test/v1"),
            site.copy(id = "query", baseUrl = "$base?key=sample"),
            site.copy(id = "userinfo", baseUrl = "https://username:password@gateway.test/v1"),
        ))
        assertEquals(listOf(ServiceSite("Relay", base)), saved.mediaSites())
    }

    @Test fun compatibleSpeechNeverUsesTheCallKeyOrCachesAGatewayErrorAsAudio() = runBlocking {
        val config = MediaConfig(
            speechApiKey = "native-only", speakerId = "native-voice", ttsModel = TtsModelExpressive,
            ttsBaseUrl = "$base/audio/speech", ttsApiKey = "read-only", ttsVoice = "reader", ttsCompatibleModel = "tts",
        )
        val api = directory("""{"error":"Gateway rejected request"}""")
        val error = runCatching { api.synthesizeForPlayback(config, "test") }.exceptionOrNull()
        assertEquals(AppText.of(R.string.media_err_tts_failed), (error as AppTextException).text)
        val request = requests.single()
        assertEquals("POST", request.method)
        assertEquals("$base/audio/speech", request.url.toString())
        assertEquals("Bearer read-only", request.header("Authorization"))
        assertNull(request.header("X-Api-Key"))
        val payload = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
        assertFalse(payload.contains("native-voice"))
        assertEquals("reader", Json.parseToJsonElement(payload).jsonObject.getValue("voice").jsonPrimitive.content)
    }

    @Test fun siliconFlowUsesOrderedUrlObjectsAndRespectsEditModelSizeRestrictions() {
        val config = MediaConfig(imageBaseUrl = SiliconFlowBase, imageModel = "Qwen/Qwen-Image")
        val options = ImageOptions("1440x2560")
        val body = MediaApi.imageBody(config, "scene", references, options)
        assertEquals("928x1664", body.getValue("image_size").jsonPrimitive.content)
        val urls = body.getValue("images").jsonArray.map { it.jsonObject.getValue("url").jsonPrimitive.content }
        assertEquals(listOf("data:image/jpeg;base64,AQID", "data:image/png;base64,BAUG"), urls)
        assertNull(body["size"])
        assertNull(body["image"])
        val edit = MediaApi.imageBody(config.copy(imageModel = "Qwen/Qwen-Image-Edit"), "scene", references, options)
        assertNull(edit["image_size"])
        assertEquals(body["images"], edit["images"])
    }

    @Test fun transparentOutputFollowsTheRequestProtocolButArkInputRestrictionsStayLocal() {
        val options = ImageOptions(transparent = true)
        for (config in listOf(
            MediaConfig(imageBaseUrl = SiliconFlowBase, imageModel = "Qwen/Qwen-Image"),
            MediaConfig(imageBaseUrl = DashScopeBase, imageModel = "qwen-image-edit"),
            MediaConfig(imageBaseUrl = base, imageModel = "doubao-seedream-5-0-lite-260628"),
        )) {
            assertFalse(MediaApi.supportsTransparentOutput(config))
            val error = assertThrows(AppTextException::class.java) {
                MediaApi.validateTransparentInput(config, options, references)
            }
            assertEquals(R.string.media_err_transparent_model, error.text.resId)
        }
        val pro = MediaConfig(imageBaseUrl = base, imageModel = "doubao-seedream-5-0-pro-260628")
        assertTrue(MediaApi.supportsTransparentOutput(pro))
        assertFalse(MediaApi.validateTransparentInput(pro, options, emptyList()))
        assertTrue(MediaApi.supportsTransparentOutput(MediaConfig(imageBaseUrl = base, imageModel = "gpt-image-1")))
    }

    @Test fun qwenAndOpenAiUseTheirOwnJsonFieldsWithoutSeedreamOptions() {
        val qwen = MediaConfig(imageBaseUrl = DashScopeBase, imageModel = "qwen-image-edit")
        val body = MediaApi.imageBody(qwen, "scene", references, ImageOptions())
        assertEquals(
            Json.parseToJsonElement(
                """{"model":"qwen-image-edit","prompt":"scene","size":"auto",
                    "image":["data:image/jpeg;base64,AQID","data:image/png;base64,BAUG"]}""",
            ),
            body,
        )
        val openAi = MediaConfig(imageBaseUrl = base, imageModel = "gpt-image-1")
        val options = ImageOptions("2560x1440", transparent = true)
        assertEquals(
            Json.parseToJsonElement(
                """{"model":"gpt-image-1","prompt":"scene","size":"1536x1024","background":"transparent"}""",
            ),
            MediaApi.imageBody(openAi, "scene", emptyList(), options),
        )
    }

    @Test fun openAiEditsCarryOrderedFilePartsWithOriginalMimeAndBytes() {
        val form = compatibleImageEdit("gpt-image-1", "scene", references, ImageOptions("1440x2560"))
        assertEquals("multipart/form-data", form.contentType().toString().substringBefore(';'))
        val files = form.parts.filter { it.headers?.get("Content-Disposition")?.contains("filename=") == true }
        assertEquals(2, files.size)
        files.forEachIndexed { index, part ->
            assertTrue(part.headers!!.get("Content-Disposition")!!.contains("name=\"image[]\""))
            assertEquals(references[index].mime, part.body.contentType().toString())
            val bytes = Buffer().also { part.body.writeTo(it) }.readByteArray()
            assertArrayEquals(if (index == 0) byteArrayOf(1, 2, 3) else byteArrayOf(4, 5, 6), bytes)
        }
        val raw = Buffer().also { form.writeTo(it) }.readUtf8()
        assertTrue(raw.contains("gpt-image-1") && raw.contains("scene") && raw.contains("1024x1536"))
        assertFalse(raw.contains("data:image"))
    }
}
