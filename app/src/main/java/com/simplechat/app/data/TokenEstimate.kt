package com.simplechat.app.data

import com.simplechat.app.net.TokenizerFamily
import kotlin.math.roundToInt

/**
 * Token 数的**本地估算**。
 *
 * 刻意不引 tiktoken 之类的分词器：
 * - 它是按目标模型精确编码的，换个服务商就不准；
 * - 体积与耗时都不小，而这里只要"够用的量级感"（12k 还是 120k）。
 *
 * 按模型所属的 [TokenizerFamily] 对 CJK、Emoji（UTF-16 代理对）与拉丁字符分别加权，
 * 再结合服务端回报的真实 `prompt_tokens` 做乘性校准（见 [TokenCalibration]）。
 *
 * 用途：上下文占用圆环、统计面板、压缩阈值提醒。
 * **不用于**计费或任何需要精确值的场合。
 */
object TokenEstimate {

    /** 每条消息的角色/结构包装固定开销（估算）。 */
    const val MESSAGE_FRAMING_TOKENS = 5

    /** 单个补充平面字符（Emoji 等）的估算 token 数。 */
    private const val TOKENS_PER_EMOJI = 2.0

    fun of(text: String, family: TokenizerFamily = TokenizerFamily.DEEPSEEK): Int =
        countCharacters(text).estimate(family)

    /** 多段文本的合计，避免逐段取整带来的累计误差。 */
    fun ofAll(texts: Iterable<String>, family: TokenizerFamily = TokenizerFamily.DEEPSEEK): Int {
        var cjk = 0
        var total = 0
        var emoji = 0
        for (text in texts) {
            val counts = countCharacters(text)
            cjk += counts.cjk
            total += counts.total
            emoji += counts.emoji
        }
        return estimate(cjk, total, emoji, family)
    }

    fun ofAll(vararg texts: String, family: TokenizerFamily = TokenizerFamily.DEEPSEEK): Int =
        ofAll(texts.asIterable(), family)

    internal data class CharacterCounts(
        val cjk: Int,
        val total: Int,
        val emoji: Int = 0,
    ) {
        operator fun plus(other: CharacterCounts): CharacterCounts =
            CharacterCounts(cjk + other.cjk, total + other.total, emoji + other.emoji)

        fun estimate(family: TokenizerFamily = TokenizerFamily.DEEPSEEK): Int =
            TokenEstimate.estimate(cjk, total, emoji, family)
    }

    internal fun countCharacters(text: String): CharacterCounts {
        var cjk = 0
        var emoji = 0
        for (i in 0 until text.length) {
            val ch = text[i]
            when {
                Character.isHighSurrogate(ch) -> emoji++
                isCjk(ch) -> cjk++
            }
        }
        return CharacterCounts(cjk = cjk, total = text.length, emoji = emoji)
    }

    internal inline fun <T> sumCounts(items: Iterable<T>, count: (T) -> CharacterCounts): CharacterCounts {
        var cjk = 0
        var total = 0
        var emoji = 0
        for (item in items) {
            val counts = count(item)
            cjk += counts.cjk
            total += counts.total
            emoji += counts.emoji
        }
        return CharacterCounts(cjk = cjk, total = total, emoji = emoji)
    }

    private fun estimate(
        cjk: Int,
        total: Int,
        emoji: Int,
        family: TokenizerFamily,
    ): Int {
        if (total <= 0) return 0
        val latin = (total - cjk - emoji * 2).coerceAtLeast(0)
        val tokens = cjk * family.cjkTokensPerChar +
            emoji * TOKENS_PER_EMOJI +
            latin * family.latinTokensPerChar
        return tokens.roundToInt().coerceAtLeast(1)
    }

    /**
     * 人类可读的紧凑写法：`12k` / `1.2M` / `980`。
     *
     * 圆环旁边只有 ~4 个字符的位置，写不下 `1,048,576`。
     */
    fun format(count: Int): String = when {
        count < 1_000 -> count.toString()
        count < 999_500 -> {
            val k = count / 1000.0
            if (k < 10) trimZero(k) + "k" else k.roundToInt().toString() + "k"
        }
        else -> {
            val m = count / 1_000_000.0
            trimZero(m) + "M"
        }
    }

    private fun trimZero(value: Double): String {
        val rounded = (value * 10).roundToInt() / 10.0
        return if (rounded % 1.0 == 0.0) rounded.toInt().toString() else rounded.toString()
    }

    /**
     * CJK 判定：汉字、扩展 A、CJK 符号与标点、平假名/片假名、谚文、全角/半角形式。
     */
    private fun isCjk(ch: Char): Boolean {
        val code = ch.code
        return code in 0x4E00..0x9FFF ||   // 中日韩统一表意
            code in 0x3400..0x4DBF ||      // 扩展 A
            code in 0x3000..0x303F ||      // CJK 符号和标点
            code in 0x3040..0x30FF ||      // 平假名 / 片假名
            code in 0xAC00..0xD7AF ||      // 谚文
            code in 0xFF00..0xFFEF         // 全角/半角形式
    }
}
