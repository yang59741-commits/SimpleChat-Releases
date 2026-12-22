package com.simplechat.app.media

import com.simplechat.app.data.ProviderProfile
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.data.auxiliaryConnection
import com.simplechat.app.data.auxiliaryModel
import com.simplechat.app.ui.chat.SpeechBlock
import com.simplechat.app.ui.chat.planSpeechBlocks
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SpeechTablePipelineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `table summary cache reuses within 7 days expires afterwards and isolates context`() = runBlocking {
        var now = 1_000_000L
        val dir = tempFolder.newFolder("table-summary-cache")
        val cache = SpeechTableSummaryCache(directory = dir, clock = { now })

        val markdownA = """
            前文甲。

            | 情形 | 算式 | 合计 |
            | --- | --- | --- |
            | 方案一 | 10×2 | 20 |
            | 方案二 | 10×5 | 50 |
        """.trimIndent()
        val markdownB = markdownA.replace("前文甲。", "前文乙。")
        val tableA = planSpeechBlocks(markdownA).filterIsInstance<SpeechBlock.Table>().single()
        val tableB = planSpeechBlocks(markdownB).filterIsInstance<SpeechBlock.Table>().single()

        assertNull(cache.get(tableA))
        cache.put(tableA, "分两种方案，方案一二十，方案二五十。")
        assertEquals("分两种方案，方案一二十，方案二五十。", cache.get(tableA))
        assertNull(cache.get(tableB))

        now += SpeechTableSummaryCache.DEFAULT_TTL_MS - 1_000L
        assertEquals("分两种方案，方案一二十，方案二五十。", cache.get(tableA))

        now += 2_000L
        assertNull(cache.get(tableA))
        assertTrue(dir.listFiles()!!.isEmpty())
    }

    @Test
    fun `flash summarizer skips llm for simple tables caches complex summaries and falls back safely`() = runBlocking {
        val dir = tempFolder.newFolder("flash-summarizer")
        val cache = SpeechTableSummaryCache(directory = dir)
        val calls = AtomicInteger(0)
        var nextReply: suspend () -> String? = { "分三种情形，1小时缓存写入约1480美元，缓存命中只要137美元。" }

        val summarizer = FlashSpeechTableSummarizer(
            cache = cache,
            requestSummary = { _, _ ->
                calls.incrementAndGet()
                nextReply()
            },
            timeoutMillis = 200L,
        )

        // 1. 极简小表：0 次模型请求
        val simpleBlock = planSpeechBlocks(
            """
            | 参数 | 值 |
            | --- | --- |
            | 端口 | 8080 |
            | 超时 | 30秒 |
            """.trimIndent(),
        ).filterIsInstance<SpeechBlock.Table>().single()
        val simpleResult = summarizer.summarize(simpleBlock, forceRefresh = false)
        assertEquals(0, calls.get())
        assertTrue(simpleResult.contains("8080") && simpleResult.contains("30秒"))

        // 2. 复杂表：首次调 Flash 并落缓存，二次直接命中缓存
        val complexBlock = planSpeechBlocks(
            """
            先设总用量 = 1 亿 token。

            | 情形 | 算式 | 合计 |
            | --- | --- | --- |
            | 缓存写入（1h TTL） | 8500万×16 + 1500万×8 | 1480 美元 |
            | 缓存命中 | 8500万×0.20 + 1500万×8 | 137 美元 |
            """.trimIndent(),
        ).filterIsInstance<SpeechBlock.Table>().single()

        val first = summarizer.summarize(complexBlock, forceRefresh = false)
        assertEquals(1, calls.get())
        assertTrue(first.contains("1480美元"))

        val second = summarizer.summarize(complexBlock, forceRefresh = false)
        assertEquals(1, calls.get())
        assertEquals(first, second)

        // 3. forceRefresh 重新请求并更新缓存
        nextReply = { "更新后的口语总结：写入约1480美元，命中约137美元。" }
        val refreshed = summarizer.summarize(complexBlock, forceRefresh = true)
        assertEquals(2, calls.get())
        assertTrue(refreshed.contains("更新后的口语总结"))

        // 4. 超时或失败平滑降级到本地规则，且不污染已有缓存
        val otherComplex = planSpeechBlocks(
            """
            | 方案 | 计算 | 结果 |
            | --- | --- | --- |
            | 甲 | 100×2 | 200 |
            | 乙 | 100×3 | 300 |
            """.trimIndent(),
        ).filterIsInstance<SpeechBlock.Table>().single()
        nextReply = {
            delay(500L)
            "不会返回"
        }
        val fallback = summarizer.summarize(otherComplex, forceRefresh = false)
        assertTrue(fallback.contains("200") || fallback.contains("对比表格"))
        assertNull(cache.get(otherComplex))
    }

    @Test
    fun `oversized tables send bounded complete data rows or fall back without a request`() = runBlocking {
        val limit = FlashSpeechTableSummarizer.MAX_TABLE_INPUT_CHARS
        val longCell = "x".repeat(limit)
        val prompts = mutableListOf<String>()
        val cache = SpeechTableSummaryCache(tempFolder.newFolder("bounded-summary"))
        val summarizer = FlashSpeechTableSummarizer(cache, { _, prompt ->
            prompts += prompt
            "A complete summary."
        })
        fun table(header: String, rows: String) = planSpeechBlocks(
            "| $header | B | C |\n|---|---|---|\n$rows",
        ).filterIsInstance<SpeechBlock.Table>().single()

        val hugeHeader = table(longCell, "| A | 2 | 3 |")
        val hugeFirstRow = table("A", "| | | |\n| $longCell | 2 | 3 |")
        for (block in listOf(hugeHeader, hugeFirstRow)) {
            assertFalse(summarizer.summarize(block, false).isBlank())
            assertNull(cache.get(block))
        }
        assertTrue(prompts.isEmpty())

        val excerpt = table("A", "| first | 2 | 3 |\n| $longCell | 5 | 6 |")
        assertEquals("A complete summary.", summarizer.summarize(excerpt, false))
        val tableText = prompts.single().substringAfter("[Table]\n")
        assertTrue(tableText.length <= limit)
        assertTrue(tableText.contains("| first | 2 | 3 |"))
        assertFalse(tableText.contains(longCell))
    }

    @Test
    fun `table helper uses official Flash unless another model is selected`() {
        val deepseek = StoredSettings(providerId = "DEEPSEEK", modelId = "deepseek-v4-pro", apiKey = "test")
        assertEquals(
            "deepseek-flash",
            deepseek.auxiliaryConnection()?.auxiliaryModel()?.id,
        )

        val customNoFlash = StoredSettings(
            providerId = "CUSTOM",
            modelId = "custom-main",
            activeProfileId = "p1",
            providerProfiles = listOf(
                ProviderProfile(
                    id = "p1",
                    name = "Custom",
                    providerId = "CUSTOM",
                    baseUrl = "https://example.com/v1",
                    modelId = "custom-main",
                    apiKey = "sk-test",
                    modelIds = listOf("custom-main", "custom-pro"),
                ),
            ),
        )
        assertNull(customNoFlash.auxiliaryConnection())
        val selected = customNoFlash.copy(auxiliaryProfileId = "p1", auxiliaryModelId = "custom-pro")
        assertEquals("custom-pro", selected.auxiliaryConnection()?.auxiliaryModel()?.id)
        assertEquals("custom-main", selected.modelId)
    }

    @Test
    fun `playSpeechBlocks starts preceding prose immediately while summarizing table in parallel`() = runBlocking {
        val markdown = """
            先设总用量 = 1 亿 token，其中 85% 走缓存、15% 按原价。

            | 情形 | 算式 | 合计 |
            | --- | --- | --- |
            | 缓存写入（1h TTL） | 8500万×16 + 1500万×8 | 1480 美元 |
            | 缓存命中 | 8500万×0.20 + 1500万×8 | 137 美元 |

            换算成人民币差距非常明显。
        """.trimIndent()
        val blocks = planSpeechBlocks(markdown, filterStageDirections = true, normalizeProsody = true)

        val tableSummaryStarted = CompletableDeferred<Unit>()
        val releaseTableSummary = CompletableDeferred<Unit>()
        val firstProsePlaying = CompletableDeferred<Unit>()
        val spokenTexts = mutableListOf<String>()

        val summarizer = SpeechTableSummarizer { _, _ ->
            tableSummaryStarted.complete(Unit)
            releaseTableSummary.await()
            "分两种情形，缓存写入大约一千四百八十美元，缓存命中只要一百三十七美元。"
        }

        val runner = launch {
            val played = playSpeechBlocks(
                blocks = blocks,
                forceRefresh = false,
                tableSummarizer = summarizer,
                invalidateAudioCache = {},
                loadSegment = { part, _ ->
                    PreparedSpeechSegment(part.toByteArray(Charsets.UTF_8), fromCache = false, usedConfig = MediaConfig())
                },
                invalidateCorruptSegment = { _, _ -> },
                onLoadingChanged = {},
                onBeforeFirstPlay = {},
                playAudio = { bytes ->
                    val text = String(bytes, Charsets.UTF_8)
                    spokenTexts += text
                    if (spokenTexts.size == 1) {
                        firstProsePlaying.complete(Unit)
                        // 模拟正文播放期间表格概括在后台完成
                        tableSummaryStarted.await()
                        releaseTableSummary.complete(Unit)
                    }
                    true
                },
            )
            assertTrue(played)
        }

        // 断言：在表格概括尚未释放时，第一段正文已经开始播放（零首字延迟）且表格概括已并行启动
        firstProsePlaying.await()
        assertTrue(tableSummaryStarted.isCompleted)
        runner.join()

        assertEquals(3, spokenTexts.size)
        assertTrue(spokenTexts[0].contains("先设总用量"))
        assertTrue(spokenTexts[1].contains("一千四百八十美元"))
        assertTrue(spokenTexts[2].contains("换算成人民币"))
    }

    @Test
    fun `playSpeechBlocks defers distant table summary and falls back when summarizer throws`() = runBlocking {
        // 超过 3 段长正文后的表格：若用户在首段停止播放，绝不应浪费 LLM 摘要请求
        val longProse = "这是一段比较长的铺垫说明文字，用来把前文拉长到多段朗读。".repeat(40)
        val markdown = """
            $longProse

            | 情形 | 算式 | 合计 |
            | --- | --- | --- |
            | 甲 | 10×2 | 20 |
            | 乙 | 10×5 | 50 |
        """.trimIndent()
        val blocks = planSpeechBlocks(markdown, filterStageDirections = true, normalizeProsody = true)
        val tableCalls = AtomicInteger(0)

        val stoppedEarlyJob = launch {
            playSpeechBlocks(
                blocks = blocks,
                forceRefresh = false,
                tableSummarizer = { _, _ ->
                    tableCalls.incrementAndGet()
                    "摘要"
                },
                invalidateAudioCache = {},
                loadSegment = { part, _ ->
                    PreparedSpeechSegment(part.toByteArray(Charsets.UTF_8), fromCache = false, usedConfig = MediaConfig())
                },
                invalidateCorruptSegment = { _, _ -> },
                onLoadingChanged = {},
                onBeforeFirstPlay = {},
                playAudio = {
                    // 模拟用户听完第一段就点了停止
                    throw kotlinx.coroutines.CancellationException("stopped by user")
                },
            )
        }
        stoppedEarlyJob.join()
        assertEquals(0, tableCalls.get())

        // 仅含表格的消息 + 摘要器异常：仍能降级朗读，不中断
        val tableOnlyBlocks = planSpeechBlocks(
            """
            | 情形 | 算式 | 合计 |
            | --- | --- | --- |
            | 方案甲 | 10×2 | 20 |
            | 方案乙 | 10×5 | 50 |
            """.trimIndent(),
        )
        val spokenFallback = mutableListOf<String>()
        val played = playSpeechBlocks(
            blocks = tableOnlyBlocks,
            forceRefresh = false,
            tableSummarizer = { _, _ -> error("boom") },
            invalidateAudioCache = {},
            loadSegment = { part, _ ->
                PreparedSpeechSegment(part.toByteArray(Charsets.UTF_8), fromCache = false, usedConfig = MediaConfig())
            },
            invalidateCorruptSegment = { _, _ -> },
            onLoadingChanged = {},
            onBeforeFirstPlay = {},
            playAudio = { bytes ->
                spokenFallback += String(bytes, Charsets.UTF_8)
                true
            },
        )
        assertTrue(played)
        assertEquals(1, spokenFallback.size)
        assertFalse(spokenFallback.single().isBlank())
        assertTrue(spokenFallback.single().contains("20") && spokenFallback.single().contains("50"))
    }
}
