package com.simplechat.app.media

import com.simplechat.app.ui.chat.SpeechBlock
import com.simplechat.app.ui.chat.planSpeechBlocks
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechResumePipelineTest {
    private val config = MediaConfig(
        speechApiKey = "sk-test",
        speakerId = "voice-1",
        ttsModel = TtsModelStandard,
        ttsSilentCondense = false,
    )
    private val synthesized = mutableListOf<String>()
    private val played = mutableListOf<String>()
    private val positions = mutableListOf<Pair<Int, Int>>()

    private fun synthesize(text: String): PreparedSpeechSegment {
        synthesized += text
        return PreparedSpeechSegment(text.encodeToByteArray(), fromCache = false, usedConfig = config)
    }

    private fun play(bytes: ByteArray): Boolean {
        played += bytes.decodeToString()
        return true
    }

    @Test
    fun `resume skips earlier prose and table and keeps original block and part numbers`() = runBlocking {
        val table = planSpeechBlocks("| 项目 | 值 |\n| --- | --- |\n| 价格 | 10 |")
            .filterIsInstance<SpeechBlock.Table>().single()
        val blocks = listOf(
            SpeechBlock.Prose("开头。"),
            table,
            SpeechBlock.Prose("甲".repeat(MAX_SPEECH_PART_CHARS) + "从这里继续。"),
            SpeechBlock.Prose("下一块。"),
        )
        var summaries = 0
        executeSpeechPlayback(
            raw = "分块朗读",
            createdAt = 10_000L,
            now = 20_000L,
            initialConfig = config,
            forceRefresh = false,
            startAt = SpeechCursor(block = 2, part = 1),
            planBlocks = { _, _ -> blocks },
            tableSummarizer = SpeechTableSummarizer { _, _ ->
                summaries++
                "表格摘要。"
            },
            loadSegment = { text, _ -> synthesize(text) },
            beforeSegment = { block, part -> positions += block to part },
            playAudio = { play(it) },
        )

        assertEquals(0, summaries)
        assertEquals(listOf("从这里继续。", "下一块。"), synthesized)
        assertEquals(synthesized, played)
        assertEquals(listOf(2 to 1, 3 to 0), positions)
    }

    @Test
    fun `condensed resume counts speakable parts after splitting each emission`() = runBlocking {
        executeSpeechPlayback(
            raw = "这是一段需要精简的长回复。".repeat(40),
            createdAt = 10_000L,
            now = 20_000L,
            initialConfig = config.copy(ttsSilentCondense = true),
            forceRefresh = false,
            startAt = SpeechCursor(part = 2),
            streamCondensed = {
                flowOf("开头。", " ", "？！", "乙".repeat(MAX_SPEECH_PART_CHARS) + "断点。", "结尾。")
            },
            loadSegment = { text, _ -> synthesize(text) },
            beforeSegment = { block, part -> positions += block to part },
            playAudio = { play(it) },
        )

        assertEquals(listOf("断点。", "结尾。"), synthesized)
        assertEquals(synthesized, played)
        assertEquals(listOf(0 to 2, 0 to 3), positions)
    }
}
