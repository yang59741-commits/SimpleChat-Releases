package com.simplechat.app.data

import com.simplechat.app.net.TokenizerFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 估算器不追求精确，但**单调性、分词器差异与量级**必须成立 ——
 * 圆环和阈值提醒都建立在这上面：估偏一倍会让"该压缩了"的提示变得毫无意义。
 */
class TokenEstimateTest {

    @Test
    fun `empty text costs nothing`() {
        assertEquals(0, TokenEstimate.of(""))
        assertEquals(0, TokenEstimate.of("", TokenizerFamily.CLAUDE))
        assertEquals(0, TokenEstimate.ofAll("", ""))
    }

    @Test
    fun `non empty text costs at least one token`() {
        // "÷4 后取整"会把一个字符压成 0，而 0 token 在 UI 上等于"空"
        assertEquals(1, TokenEstimate.of("a"))
        assertEquals(1, TokenEstimate.of("的"))
    }

    @Test
    fun `cjk is counted denser than latin`() {
        val chinese = "这是一段中文文本内容"          // 10 个 CJK
        val english = "abcdefghij"                    // 10 个拉丁

        assertTrue(
            "单字中文应比单字英文贵：${TokenEstimate.of(chinese)} vs ${TokenEstimate.of(english)}",
            TokenEstimate.of(chinese) > TokenEstimate.of(english),
        )
    }

    @Test
    fun `cjk punctuation and fullwidth forms count as cjk`() {
        // 10 个中文标点 / 全角符号（U+3000..303F & U+FF00..FFEF）
        val punct = "，。！？；：「」《》（）" // 12 chars, all CJK punct / fullwidth
        val counts = TokenEstimate.countCharacters(punct)
        assertEquals(12, counts.cjk)
        assertEquals(12, counts.total)
        assertEquals(0, counts.emoji)
        // Claude 下 12 * 1.6 = 19.2 -> 19；DeepSeek 下 12 * 0.75 = 9
        assertEquals(9, TokenEstimate.of(punct, TokenizerFamily.DEEPSEEK))
        assertEquals(19, TokenEstimate.of(punct, TokenizerFamily.CLAUDE))
    }

    @Test
    fun `emoji counts two tokens each without double counting surrogate pair as latin`() {
        val singleEmoji = "😀" // UTF-16 length = 2, 1 high surrogate
        val counts = TokenEstimate.countCharacters(singleEmoji)
        assertEquals(0, counts.cjk)
        assertEquals(2, counts.total)
        assertEquals(1, counts.emoji)
        assertEquals(2, TokenEstimate.of(singleEmoji, TokenizerFamily.DEEPSEEK))
        assertEquals(2, TokenEstimate.of(singleEmoji, TokenizerFamily.CLAUDE))

        val threeEmojis = "😀🎉🚀"
        assertEquals(6, TokenEstimate.of(threeEmojis))
    }

    @Test
    fun `tokenizer family changes chinese estimate dramatically while keeping latin close`() {
        val chinese100 = "汉".repeat(100)
        assertEquals(75, TokenEstimate.of(chinese100, TokenizerFamily.DEEPSEEK))
        assertEquals(100, TokenEstimate.of(chinese100, TokenizerFamily.GEMINI))
        assertEquals(135, TokenEstimate.of(chinese100, TokenizerFamily.DEFAULT))
        assertEquals(145, TokenEstimate.of(chinese100, TokenizerFamily.OPENAI))
        assertEquals(160, TokenEstimate.of(chinese100, TokenizerFamily.CLAUDE))

        val latin100 = "a".repeat(100)
        assertEquals(25, TokenEstimate.of(latin100, TokenizerFamily.DEEPSEEK))
        assertEquals(25, TokenEstimate.of(latin100, TokenizerFamily.OPENAI))
        assertEquals(26, TokenEstimate.of(latin100, TokenizerFamily.CLAUDE))
    }

    @Test
    fun `scales linearly with repeated content`() {
        val once = TokenEstimate.of("你好世界")
        val tenTimes = TokenEstimate.of("你好世界".repeat(10))

        val ratio = tenTimes.toDouble() / once
        assertTrue(
            "十倍内容应约等于十倍 token：$once -> $tenTimes（比值 $ratio）",
            ratio in 8.0..12.0,
        )
    }

    @Test
    fun `ofAll avoids per segment rounding`() {
        val joined = TokenEstimate.ofAll(*Array(10) { "aaaa" })
        assertTrue("十段 4 字符合计应约 10 token，实际 $joined", joined in 9..11)

        val claudeAll = TokenEstimate.ofAll(listOf("中文", "测试"), TokenizerFamily.CLAUDE)
        // 4 * 1.6 = 6.4 -> 6
        assertEquals(6, claudeAll)
    }

    @Test
    fun `cached counts and prompt counts are rounded together`() {
        val messages = listOf("a", "b", "中", "😀", "")
        val cached = messages.map(TokenEstimate::countCharacters)
        val counts = TokenEstimate.sumCounts(cached) { it } + TokenEstimate.countCharacters("c")

        // cjk=1, emoji=1 (2 code units), latin=3 -> DeepSeek: 0.75 + 2.0 + 0.75 = 3.5 -> 4
        assertEquals(1, counts.cjk)
        assertEquals(1, counts.emoji)
        assertEquals(6, counts.total)
        assertEquals(4, counts.estimate(TokenizerFamily.DEEPSEEK))
        // Claude: 1.6 + 2.0 + 0.78 = 4.38 -> 4
        assertEquals(4, counts.estimate(TokenizerFamily.CLAUDE))
        assertEquals(TokenEstimate.ofAll(messages + "c"), counts.estimate())
        assertEquals(0, TokenEstimate.sumCounts(cached.takeLast(1)) { it }.estimate())
        assertEquals(5, TokenEstimate.MESSAGE_FRAMING_TOKENS)
    }

    @Test
    fun `format is compact enough for the ring label`() {
        assertEquals("0", TokenEstimate.format(0))
        assertEquals("980", TokenEstimate.format(980))
        assertEquals("1k", TokenEstimate.format(1_000))
        // 一位小数只在 10k 以下保留；再往上位数更重要
        assertEquals("9.9k", TokenEstimate.format(9_940))
        assertEquals("12k", TokenEstimate.format(12_345))
        assertEquals("64k", TokenEstimate.format(64_000))
        assertEquals("128k", TokenEstimate.format(128_000))
        assertEquals("1M", TokenEstimate.format(1_000_000))
        assertEquals("1.2M", TokenEstimate.format(1_200_000))
    }

    @Test
    fun `format never exceeds five characters`() {
        listOf(1, 999, 1_000, 9_999, 12_345, 123_456, 999_999, 1_048_576).forEach { value ->
            val text = TokenEstimate.format(value)
            assertTrue("format($value) = $text 太长了", text.length <= 5)
        }
    }
}
