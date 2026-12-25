package com.simplechat.app.media

import com.simplechat.app.ui.chat.SpeechBlock
import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CloudSpeechCacheTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private suspend fun playProse(
        vararg paragraphs: String,
        load: (String) -> Unit,
        play: suspend (String) -> Unit,
    ) = playSpeechBlocks(
        blocks = paragraphs.map { SpeechBlock.Prose(it) },
        forceRefresh = false,
        tableSummarizer = LocalFallbackTableSummarizer,
        invalidateAudioCache = {},
        loadSegment = { text, _ ->
            load(text)
            PreparedSpeechSegment(text.encodeToByteArray(), fromCache = false, usedConfig = MediaConfig())
        },
        invalidateCorruptSegment = { _, _ -> },
        onLoadingChanged = {},
        onBeforeFirstPlay = {},
        playAudio = { audio ->
            play(audio.decodeToString())
            true
        },
    )

    @Test
    fun `first synthesis failure reaches the caller after a single request`() {
        val requests = mutableListOf<String>()
        assertThrows(IOException::class.java) {
            runBlocking {
                playProse(
                    "首段",
                    load = { text ->
                        requests += text
                        throw IOException("服务不可用")
                    },
                    play = { error("合成失败后不应开始播放") },
                )
            }
        }
        assertEquals(listOf("首段"), requests)
    }

    @Test
    fun `prefetch failure during playback is retried once on demand`() = runBlocking {
        val events = mutableListOf<String>()
        var failSecond = true
        playProse(
            "甲", "乙",
            load = { text ->
                events += "加载$text"
                if (text == "乙" && failSecond) {
                    failSecond = false
                    throw IOException("预取中断")
                }
            },
            play = { text ->
                events += "开始$text"
                yield()
                events += "结束$text"
            },
        )
        assertEquals(listOf("加载甲", "开始甲", "加载乙", "结束甲", "加载乙", "开始乙", "结束乙"), events)
    }

    @Test
    fun `replaying with a new tone synthesizes it despite cached speech without a tone`() = runBlocking {
        val cache = CloudSpeechCache(tempFolder.newFolder("speech-tones"))
        val off = MediaConfig(speakerId = "voice", ttsModel = TtsModelExpressive, ttsToneMode = SpeechToneMode.OFF)
        val warm = off.copy(ttsToneMode = SpeechToneMode.WARM)
        val text = "欢迎回来"
        val warmAudio = byteArrayOf(2)
        cache.put(off, text, byteArrayOf(1))

        val fresh = loadSpeechSegment(cache, warm, text, skipCache = false) { config, spoken ->
            assertEquals(warm, config)
            assertEquals(text, spoken)
            SynthesizedSpeech(warmAudio, config)
        }
        assertFalse(fresh.fromCache)
        assertArrayEquals(warmAudio, fresh.audio)
        val replay = loadSpeechSegment(cache, warm, text, skipCache = false) { _, _ -> error("already cached") }
        assertTrue(replay.fromCache)
        assertArrayEquals(warmAudio, replay.audio)
    }

    @Test
    fun `cached speech stays reusable within 7 days and expires afterwards`() = runBlocking {
        var now = 1_000_000L
        val dir = tempFolder.newFolder("tts-cache")
        val cache = CloudSpeechCache(
            directory = dir,
            ttlMillis = CloudSpeechCache.DEFAULT_TTL_MS,
            clock = { now },
        )
        val config = MediaConfig(speechApiKey = "sk-secret", speakerId = "S_alie", speechRate = 0)
        val audio = byteArrayOf(11, 22, 33, 44)

        assertNull(cache.get(config, "你好，今天过得怎么样？"))
        cache.put(config, "你好，今天过得怎么样？", audio)

        // 同一句后续再读、切会话或过了 6 天 23 小时，均直接命中缓存，且目录中不包含明文密钥
        assertTrue(dir.listFiles()!!.none { it.name.contains("sk-secret") })
        now += CloudSpeechCache.DEFAULT_TTL_MS - 1_000L
        assertArrayEquals(audio, cache.get(config, "你好，今天过得怎么样？"))

        // 满 7 天后过期并自动清理文件
        now += 2_000L
        assertNull(cache.get(config, "你好，今天过得怎么样？"))
        assertTrue(dir.listFiles()!!.isEmpty())
    }

    @Test
    fun `cache key isolates speaker model rate and text while ignoring api key rotation`() = runBlocking {
        val dir = tempFolder.newFolder("tts-keys")
        val cache = CloudSpeechCache(directory = dir)
        val base = MediaConfig(speechApiKey = "key-1", speakerId = "S_v1", ttsModel = "seed-tts-2.0-expressive", speechRate = 0)
        val rotatedKey = base.copy(speechApiKey = "key-2")

        assertEquals(CloudSpeechCache.keyFor(base, "测试"), CloudSpeechCache.keyFor(rotatedKey, "测试"))
        assertNotEquals(CloudSpeechCache.keyFor(base, "测试"), CloudSpeechCache.keyFor(base.copy(speakerId = "S_v2"), "测试"))
        assertNotEquals(CloudSpeechCache.keyFor(base, "测试"), CloudSpeechCache.keyFor(base.copy(speechRate = 10), "测试"))
        assertNotEquals(CloudSpeechCache.keyFor(base, "测试"), CloudSpeechCache.keyFor(base.copy(ttsLoudnessRate = 10), "测试"))
        assertNotEquals(CloudSpeechCache.keyFor(base, "测试"), CloudSpeechCache.keyFor(base.copy(ttsToneMode = SpeechToneMode.OFF), "测试"))
        assertNotEquals(CloudSpeechCache.keyFor(base, "测试"), CloudSpeechCache.keyFor(base.copy(ttsModel = "seed-tts-2.0-standard"), "测试"))
        assertNotEquals(CloudSpeechCache.keyFor(base, "测试"), CloudSpeechCache.keyFor(base, "测试2"))

        val standard = base.copy(ttsModel = TtsModelStandard)
        assertEquals(CloudSpeechCache.keyFor(standard, "测试"), CloudSpeechCache.keyFor(standard.copy(ttsToneMode = SpeechToneMode.WARM), "测试"))

        cache.put(base, "同一句", byteArrayOf(1, 2, 3))
        assertArrayEquals(byteArrayOf(1, 2, 3), cache.get(rotatedKey, "同一句"))
        assertNull(cache.get(base.copy(speakerId = "S_v2"), "同一句"))
        assertNull(cache.get(base.copy(speechRate = 15), "同一句"))
    }

    @Test
    fun `compatible cache follows the active endpoint voice model and speed only`() {
        val native = MediaConfig(speakerId = "voice", ttsModel = TtsModelExpressive)
        val service = native.copy(
            ttsBaseUrl = "https://speech.example/v1", ttsApiKey = "key",
            ttsVoice = native.speakerId, ttsCompatibleModel = native.ttsModel,
        )
        fun key(config: MediaConfig) = CloudSpeechCache.keyFor(config, "你好")
        val cached = key(service)
        assertEquals(cached, key(service.copy(ttsBaseUrl = service.ttsBaseUrl + "/audio/speech/")))
        assertNotEquals(cached, key(native))
        assertNotEquals(cached, key(service.copy(ttsBaseUrl = "https://other.example/v1")))
        assertNotEquals(cached, key(service.copy(ttsVoice = "another")))
        assertNotEquals(cached, key(service.copy(ttsCompatibleModel = "other")))
        assertNotEquals(cached, key(service.copy(speechRate = 5)))
        assertEquals(cached, key(service.copy(
            ttsApiKey = "rotated", ttsBaseUrl = service.ttsBaseUrl + "/",
            speakerId = "ignored", ttsModel = TtsModelStandard, ttsLoudnessRate = 20,
        )))
    }

    @Test
    fun `prune removes expired files and stray tmp files and enforces max size oldest first`() = runBlocking {
        var now = 10_000_000L
        val dir = tempFolder.newFolder("tts-prune")
        val cache = CloudSpeechCache(
            directory = dir,
            ttlMillis = 10_000L,
            maxBytes = 15L,
            clock = { now },
        )
        val config = MediaConfig(speakerId = "S_alie")

        cache.put(config, "oldest", ByteArray(6) { 1 })
        now += 1_000L
        cache.put(config, "middle", ByteArray(6) { 2 })
        now += 1_000L
        // 写入第 3 条（累计 18 字节 > 15 字节上限），oldest 应被淘汰，middle 与 newest 保留
        cache.put(config, "newest", ByteArray(6) { 3 })
        assertNull(cache.get(config, "oldest"))
        assertArrayEquals(ByteArray(6) { 2 }, cache.get(config, "middle"))
        assertArrayEquals(ByteArray(6) { 3 }, cache.get(config, "newest"))

        // 模拟异常中断留下的 .tmp 文件与过期文件
        val orphanTmp = File(dir, "orphan.tmp").apply { writeBytes(byteArrayOf(9, 9)) }
        assertTrue(orphanTmp.exists())
        now += 9_500L // middle (t+1000 -> age 9500 <= 10000? wait: t_middle=10001000, now=10011500 -> age=10500 > 10000!)
        cache.prune()

        assertFalse(orphanTmp.exists())
        assertNull(cache.get(config, "middle"))
        assertArrayEquals(ByteArray(6) { 3 }, cache.get(config, "newest"))

        cache.invalidate(config, "newest")
        assertNull(cache.get(config, "newest"))

        cache.put(config, "again", byteArrayOf(7, 8))
        cache.clear()
        assertTrue(dir.listFiles()!!.isEmpty())
    }

    @Test
    fun `speechParts splits long replies along sentence boundaries under 300 chars`() {
        val sentence = "这是一句用来验证朗读分段上限的完整中文句子，确保每段不会太长导致后半段声音发虚。"
        val longText = sentence.repeat(20)
        val parts = speechParts(longText)
        assertEquals(300, FIRST_SPEECH_PART_CHARS)
        assertEquals(300, MAX_SPEECH_PART_CHARS)
        assertTrue(parts.size >= 3)
        assertTrue(parts.first().length <= FIRST_SPEECH_PART_CHARS)
        assertTrue(parts.all { it.length <= MAX_SPEECH_PART_CHARS })
        assertTrue(parts.dropLast(1).all { it.endsWith("。") })

        // 不超过 300 字的回复保持单段，不拆成 120 + 180 的多余请求
        val medium = sentence.repeat(7) + "一二三四五六七八九十，一二三四五六七八。"
        assertEquals(300, medium.length)
        assertEquals(listOf(medium), speechParts(medium))

        // 超过 300 字的长回复按句界拆分，且首段不再压短到 120 字
        val justOver = sentence.repeat(8)
        val overParts = speechParts(justOver)
        assertEquals(2, overParts.size)
        assertEquals(280, overParts.first().length)
        assertTrue(overParts.first().length <= FIRST_SPEECH_PART_CHARS)
        assertTrue(overParts.all { it.length <= MAX_SPEECH_PART_CHARS })
    }

    @Test
    fun `speechParts keeps closing quotes attached avoids splitting decimals and drops punctuation-only tails`() {
        // 361 字且末尾为 `。”`：绝不能在第 360 字 `。` 处截断而留下孤立的 `"”"` 分段
        val body359 = "前文铺垫句子。".repeat(51) + "结"
        assertEquals(358, body359.length)
        val exact361 = body359 + "尾。”"
        assertEquals(361, exact361.length)
        val quoteParts = speechParts(exact361, maxChars = 360, firstMaxChars = 360)
        assertEquals(2, quoteParts.size)
        assertTrue(quoteParts.all { it.length <= 360 && hasSpeakableContent(it) })
        assertTrue(quoteParts.last().endsWith("。”"))
        assertFalse(quoteParts.any { it.startsWith("”") || it.startsWith("」") })

        // 对话右引号与感叹问号组合不拆散
        val dialogue = "「真的吗？！」她惊讶地问道。" + "随后两人沿着河岸慢慢往前走去。".repeat(25)
        val dialogueParts = speechParts(dialogue)
        assertTrue(dialogueParts.none { it.startsWith("」") || it.startsWith("！") || it.startsWith("”") })

        // 小数点与版本号不应被当成英文句号劈开
        val withNumbers = "前文说明，".repeat(16) + "当前版本 1.1.36 的圆周率近似值为 3.1415926，后续还有一整段补充说明文字用来凑够总长度。" +
            "继续补充更多测试文字确保总长超过上限。".repeat(15)
        val numberParts = speechParts(withNumbers)
        assertTrue(numberParts.any { "1.1.36" in it && "3.1415926" in it })

        // 纯标点碎片不会单独发往云端合成
        assertTrue(speechParts("……”——~~~").isEmpty())
        assertEquals(listOf("正常句子。"), speechParts("正常句子。\n\n***", maxChars = 6, firstMaxChars = 6))
        // 33×9 = 297（单段 ≤ 300），使 `\n\n***` 正好落在段界之后被过滤
        val longWithTrailingSymbols = "正常句子内容铺垫。".repeat(33) + "\n\n***"
        val symbolParts = speechParts(longWithTrailingSymbols)
        assertTrue(symbolParts.all { hasSpeakableContent(it) })
        assertFalse(symbolParts.last().contains("***"))
    }
}
