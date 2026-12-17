package com.simplechat.app.media

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.media.AudioManager
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.R
import com.simplechat.app.data.Res
import com.simplechat.app.net.NetworkRouting
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudPlaybackTest {
    @Test
    fun readAloudSendsFilteredDialogueAndSpokenTableTextToTheSpeechService() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val directory = Files.createTempDirectory(app.cacheDir.toPath(), "read-aloud-test-").toFile()
        val preferencesName = directory.name
        val context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getCacheDir(): File = directory
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                check(name == "simplechat_media")
                return app.getSharedPreferences(preferencesName, mode)
            }
        }
        val store = MediaConfigStore(context)
        val config = store.importJson("""{"speechApiKey":"test-key","speakerId":"test-voice"}""")
        val sent = CopyOnWriteArrayList<String>()
        val audio = Base64.getEncoder().encodeToString(wave(220))
        val api = MediaApi(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val buffer = Buffer()
            requireNotNull(request.body).writeTo(buffer)
            val params = Json.parseToJsonElement(buffer.readUtf8()).jsonObject.getValue("req_params").jsonObject
            sent.add(params.getValue("text").jsonPrimitive.content)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"code":20000000,"data":"$audio"}""".toResponseBody("application/json".toMediaType()))
                .build()
        })
        val controller = CloudSpeechOutputController(context, store, api, CloudSpeechCache(File(directory, "clips")))
        val aside = "（低头，认真补一句）"
        val longAside = "（被摸到头的一瞬间，耳朵「唰」地立起来，又慢慢软下去，尾巴在身后不争气地摇来摇去）"
        val dialogue = listOf(
            longAside,
            "主、主人，在下正在认真练剑的。", "不过，被摸头，也不是不可以。",
            "在下会继续努力，不会辜负主人的期望的。", "尾巴又摇了一下。",
        ).joinToString("\n\n")
        val raw = """
            $longAside

            （耳朵「唰」地立起来）

            主、主人……在下正在认真练剑的。

            （小声）不过……被摸头，也不是不可以。

            ${aside}在下会继续努力，不会辜负主人的期望的。

            尾巴又摇了一下。
        """.trimIndent()
        suspend fun read(action: () -> Unit): String? = withContext(Dispatchers.Main) {
            action()
            withTimeout(8_000) { while (controller.speakingId != null) delay(20) }
            controller.error
        }
        val routing = NetworkRouting.flow.first()
        try {
            // The interceptor supplies the audio locally, including on emulators with no validated network.
            NetworkRouting.save(routing.copy(tts = "SYSTEM"))
            store.save(config)
            assertNull(read { controller.toggle("dialogue", raw) })
            assertEquals(listOf(dialogue), sent.toList())
            assertNull(read { controller.regenerate("dialogue", raw) })
            assertEquals(listOf(dialogue, dialogue), sent.toList())
            assertEquals(Res.get(R.string.tts_empty), read { controller.toggle("aside", aside) })
            assertEquals(2, sent.size)

            val table = "| 套餐 | 价格 |\n| --- | --- |\n| 基础版 | 12.50元 |"
            assertNull(read { controller.toggle("price-table", table) })
            assertEquals("基础版的价格是12.50元。", sent.last())

            store.save(config.copy(ttsFilterStageDirections = false))
            assertNull(read { controller.toggle("aside", aside) })
            assertEquals(listOf(dialogue, dialogue, "基础版的价格是12.50元。", aside), sent.toList())
        } finally {
            withContext(Dispatchers.Main) { controller.release() }
            app.deleteSharedPreferences(preferencesName)
            directory.deleteRecursively()
            NetworkRouting.save(routing)
        }
    }

    @Test
    fun stoppingAndFinishingBothCleanUpAndAllowAnotherPlayback() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val directory = Files.createTempDirectory(app.cacheDir.toPath(), "playback-test-").toFile()
        val playback = CloudPlayback(object : ContextWrapper(app) {
            override fun getCacheDir(): File = directory
        })
        val audio = requireNotNull(app.getSystemService(AudioManager::class.java))
        try {
            withContext(Dispatchers.Main) {
                val interrupted = CompletableDeferred<Boolean>()
                playback.play(wave(10_000)) { interrupted.complete(it) }
                withTimeout(8_000) { while (!audio.isMusicActive) delay(25) }
                assertEquals(1, directory.listFiles()!!.size)
                playback.stop()
                assertTrue(directory.listFiles()!!.isEmpty())

                val finished = CompletableDeferred<Boolean>()
                playback.play(wave(220)) { finished.complete(it) }
                assertTrue(withTimeout(8_000) { finished.await() })
                assertTrue(directory.listFiles()!!.isEmpty())
                assertFalse(interrupted.isCompleted)
            }
        } finally {
            withContext(Dispatchers.Main) { playback.stop() }
            directory.deleteRecursively()
        }
    }

    /** Quiet 16-bit mono PCM. Android sniffs the WAV header of the downloaded audio. */
    private fun wave(milliseconds: Int): ByteArray {
        val sampleRate = 8_000
        val samples = sampleRate * milliseconds / 1_000
        val bytes = samples * 2
        return ByteBuffer.allocate(44 + bytes).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + bytes)
            put("WAVEfmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(sampleRate)
            putInt(sampleRate * 2)
            putShort(2)
            putShort(16)
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(bytes)
            repeat(samples) { index -> putShort(if (index % 40 < 20) 128 else -128) }
        }.array()
    }
}
