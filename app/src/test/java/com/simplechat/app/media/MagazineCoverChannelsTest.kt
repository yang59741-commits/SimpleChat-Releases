package com.simplechat.app.media

import com.simplechat.app.R
import com.simplechat.app.data.AppText
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.AppTextIOException
import com.simplechat.app.data.ProviderProfile
import com.simplechat.app.data.StoredSettings
import java.io.IOException
import java.util.Base64
import kotlinx.coroutines.CancellationException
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
import org.junit.Assert.*
import org.junit.Test

class MagazineCoverChannelsTest {
    private val cat = MonetwlCoverConfig("sk-cover", MonetwlCoverConfig.DEFAULT_MODEL, "cat", "https://cat.example.test/v1")
    private val settings = StoredSettings(providerProfiles = listOf(
        ProviderProfile(cat.profileId, "猫猫站", "CUSTOM", cat.baseUrl, "chat", "sk-chat"),
    ))
    private val media = MediaConfig(
        monetwlCover = cat, seedreamMagazineCover = true, imageApiKey = "ark-first", imageApiKey2 = "ark-second", imageActiveKeySlot = 1,
        imageModel = "doubao-seedream-5-0-pro-260628",
    )
    private val png = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
    private val success = """{"data":[{"b64_json":"$png"}]}"""
    private val layout = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xe0.toByte())
    private val requests = mutableListOf<Request>()
    private val recorded = mutableListOf<Triple<String, Int, Int>>()

    private suspend fun generate(
        config: MediaConfig = media,
        stored: StoredSettings = settings,
        layoutRef: ByteArray? = layout,
        canFallback: suspend () -> Boolean = { true },
        exchange: (Request) -> Pair<Int, String>,
    ) {
        val api = MediaApi(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests.add(request)
            val (status, body) = exchange(request)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status)
                .message("fixture").body(body.toResponseBody()).build()
        })
        val image = api.generateMagazineCover(
            checkNotNull(config.magazineCoverChannels(stored)), "filtered cover", Base64.getDecoder().decode(png),
            "image/png", layoutRef, canFallback,
        ) { model, refs, cost -> recorded += Triple(model, refs, cost) }
        assertEquals(png, image.data)
    }

    @Test fun imageAccountAloneOrAnImportDoesNotEnablePaidMagazineCovers() {
        val unconfigured = media.copy(monetwlCover = null, seedreamMagazineCover = null)
        assertNull(media.copy(seedreamMagazineCover = null).magazineCoverChannels(settings)?.seedream)
        assertFalse(unconfigured.hasMagazineCoverChannel)
        assertNull(unconfigured.magazineCoverChannels(settings))
        val imported = MediaConfigStore.mergeImport("""{"seedreamMagazineCover":true}""", unconfigured)
        assertFalse(imported.seedreamCoverEnabled)
        assertTrue(media.seedreamCoverEnabled)
        val off = media.copy(seedreamMagazineCover = false)
        assertNull(off.magazineCoverChannels(settings)?.seedream)
        assertFalse(MediaConfigStore.mergeImport("""{"seedreamMagazineCover":true}""", off).seedreamCoverEnabled)
        assertNull(media.copy(imageBaseUrl = "https://elsewhere.example.test/v3").magazineCoverChannels(settings)?.seedream)
        assertNull(media.copy(imageApiKey = "", imageApiKey2 = "").magazineCoverChannels(settings)?.seedream)
        assertFalse(media.magazineCoverChannels(settings).toString().contains("ark-second"))
    }

    @Test fun primarySuccessUsesNoArkCredits() = runBlocking {
        generate { 200 to success }
        assertEquals(cat.baseUrl + "/images/edits", requests.single().url.toString())
        assertEquals(Triple(cat.model, 2, -1), recorded.single())
    }

    @Test fun rejectedPrimaryPassesOnlyArtworkAndLayoutInOrderToTheSelectedArkAccount() = runBlocking {
        generate { if (it.url.host == "cat.example.test") 503 to "{}" else 200 to success }
        assertEquals(2, requests.size)
        assertEquals("Bearer sk-cover", requests.first().header("Authorization"))
        val fallback = requests.last()
        assertEquals("https://ark.cn-beijing.volces.com/api/v3/images/generations", fallback.url.toString())
        assertEquals("Bearer ark-second", fallback.header("Authorization"))
        val raw = Buffer().apply { checkNotNull(fallback.body).writeTo(this) }.readUtf8()
        val body = Json.parseToJsonElement(raw).jsonObject
        assertEquals("doubao-seedream-5-5-261028", body.getValue("model").jsonPrimitive.content)
        assertEquals("filtered cover", body.getValue("prompt").jsonPrimitive.content)
        assertEquals("1664x2496", body.getValue("size").jsonPrimitive.content)
        assertEquals("false", body.getValue("watermark").jsonPrimitive.content)
        assertEquals(listOf("data:image/png;base64,$png", "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(layout)),
            body.getValue("image").jsonArray.map { it.jsonPrimitive.content })
        assertFalse(raw.contains("sk-"))
        assertEquals(Seedream55Model, recorded.single().first)
        assertEquals(2, recorded.single().second)
        assertTrue(recorded.single().third > 0)
        assertEquals("doubao-seedream-5-0-pro-260628", media.imageModel)
    }

    @Test fun seedreamAloneOrRetiredPrimaryNeverSendsTheMagazineKeyElsewhere() = runBlocking {
        for ((config, stored) in listOf(
            media.copy(monetwlCover = null, seedreamMagazineCover = true) to settings,
            media.copy(monetwlCover = cat.copy(model = "retired")) to settings,
            media to StoredSettings(),
        )) {
            requests.clear()
            generate(config, stored, layoutRef = null) { 200 to success }
            assertEquals("ark.cn-beijing.volces.com", requests.single().url.host)
            assertEquals("Bearer ark-second", requests.single().header("Authorization"))
            assertEquals(1, recorded.last().second)
        }
    }

    @Test fun rateLimitAndConnectionFailureBeforeUploadTryTheOtherServiceOnce() = runBlocking {
        for (rateLimited in listOf(true, false)) {
            requests.clear()
            generate {
                if (it.url.host == "cat.example.test") {
                    if (rateLimited) 429 to "{}" else throw IOException("connection refused")
                } else 200 to success
            }
            assertEquals(listOf("cat.example.test", "ark.cn-beijing.volces.com"), requests.map { it.url.host })
        }
    }

    @Test fun noNewDrawOnSafetyFailureUncertainChargeOrFailedDownload() = runBlocking {
        val blocked = runCatching { generate { 403 to """{"error":{"code":"content_policy"}}""" } }.exceptionOrNull()
        assertEquals(AppText.of(R.string.media_err_safety), (blocked as AppTextException).text)
        val lost = runCatching {
            generate {
                checkNotNull(it.body).writeTo(Buffer())
                throw IOException("lost response")
            }
        }.exceptionOrNull()
        assertTrue(lost is AppTextIOException)
        val failed = runCatching {
            generate {
                if (it.method == "POST") 200 to """{"data":[{"url":"https://cdn.example.test/art.png"}]}"""
                else 503 to "{}"
            }
        }.exceptionOrNull()
        assertTrue(failed is AppTextException)
        assertEquals(listOf("POST", "POST", "POST", "GET"), requests.map { it.method })
        assertFalse(requests.any { it.url.host == "ark.cn-beijing.volces.com" })
        assertTrue(recorded.isEmpty())
    }

    @Test fun cancelledOrRevokedDrawCannotReachTheFallback() = runBlocking {
        assertTrue(runCatching { generate(canFallback = { throw CancellationException() }) { 503 to "{}" } }
            .exceptionOrNull() is CancellationException)
        assertTrue(runCatching { generate(canFallback = { false }) { 429 to "{}" } }
            .exceptionOrNull() is AppTextException)
        assertEquals(listOf("cat.example.test", "cat.example.test"), requests.map { it.url.host })
        assertTrue(recorded.isEmpty())
    }

    @Test fun secondServiceFailureStopsWithoutReplayingThePaidPosts() = runBlocking {
        val error = runCatching { generate { 503 to "{}" } }.exceptionOrNull()
        assertTrue(error is AppTextException)
        assertEquals(listOf("cat.example.test", "ark.cn-beijing.volces.com"), requests.map { it.url.host })
        assertTrue(requests.all { it.body?.isOneShot() == true })
        assertTrue(recorded.isEmpty())
    }
}
