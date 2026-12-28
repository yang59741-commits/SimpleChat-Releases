package com.simplechat.app.data

import java.text.Normalizer
import java.util.Locale
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max

/**
 * 跨会话检索的**分词**：在 App 侧切好词，再交给 FTS4 的 `simple` 分词器。
 *
 * 为什么不用 FTS5 trigram：Android 系统自带的 SQLite 不保证编进 FTS5，trigram 分词器
 * 更要 3.34+（Android 13 及以下都没有）；为它捆绑一份 SQLite 要多出 1MB+ 每 ABI。
 * `simple` 分词器只按 ASCII 标点切分、把所有非 ASCII 字符当成词的一部分，
 * 所以只要我们**预先**把中文切成以空格分隔的二元组，它就会原样收下 —— 在所有系统版本上一致。
 *
 * - 中日韩连续文字 → 重叠二元组（「减脂计划」→ 减脂 脂计 计划）；单字成段时保留单字。
 * - 其他字母 / 数字 → 整词。
 *
 * 索引与查询走**同一套**切分，短语查询（相邻二元组）因此等价于子串匹配。
 */
internal object SearchTokens {
    private const val MAX_WORD = 40
    private const val MAX_INDEX_CHARS = 200_000

    data class Run(val cjk: Boolean, val text: String)

    private fun isCjk(c: Char): Boolean = when (Character.UnicodeScript.of(c.code)) {
        Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA,
        Character.UnicodeScript.KATAKANA, Character.UnicodeScript.HANGUL -> true
        else -> false
    }

    fun normalize(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase(Locale.ROOT)

    fun runs(text: String): List<Run> {
        val result = mutableListOf<Run>()
        val current = StringBuilder()
        var currentCjk = false
        fun close() {
            if (current.isNotEmpty()) result += Run(currentCjk, current.toString())
            current.clear()
        }
        for (c in normalize(text)) {
            val cjk = isCjk(c)
            if (!cjk && !Character.isLetterOrDigit(c)) { close(); continue }
            if (current.isNotEmpty() && cjk != currentCjk) close()
            currentCjk = cjk
            current.append(c)
        }
        close()
        return result
    }

    private fun tokensOf(run: Run): List<String> = when {
        !run.cjk -> listOf(run.text.take(MAX_WORD))
        run.text.length == 1 -> listOf(run.text)
        else -> run.text.windowed(2)
    }

    /** 落进 FTS 表 `tokens` 列的文本。 */
    fun index(text: String): String = runs(text.take(MAX_INDEX_CHARS)).flatMap(::tokensOf).joinToString(" ")

    /** 一个 FTS 短语；[group] 是它来自查询里的第几个关键词，用于计算覆盖率。 */
    data class Phrase(val expression: String, val group: Int)

    data class Query(val phrases: List<Phrase>, val groups: Int) {
        val match: String get() = phrases.joinToString(" OR ") { it.expression }
        val isEmpty: Boolean get() = phrases.isEmpty()
    }

    fun query(raw: String): Query {
        val chunks = raw.take(500).split(Regex("[\\s,，、;；。.!！?？/|:：()（）\\[\\]【】\"'“”‘’]+"))
            .map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(8)
        val phrases = mutableListOf<Phrase>()
        var groups = 0
        for (chunk in chunks) {
            val runs = runs(chunk)
            // A lone CJK character next to other runs is a bigram fragment in the index, not a token.
            val kept = runs.filter { !(it.cjk && it.text.length == 1 && runs.size > 1) }
            val tokens = kept.flatMap(::tokensOf).toMutableList()
            if (tokens.isEmpty()) continue
            val group = groups++
            val last = kept.last()
            if (!last.cjk && last.text.length >= 3) tokens[tokens.lastIndex] = tokens.last() + "*"
            phrases += Phrase(quote(tokens), group)
            // Long CJK runs also match partially: overlapping three-character windows.
            kept.filter { it.cjk && it.text.length > 4 }.forEach { run ->
                run.text.windowed(3, 2).forEach { window -> phrases += Phrase(quote(window.windowed(2)), group) }
            }
        }
        return Query(phrases.distinctBy { it.expression }.take(24), groups)
    }

    private val recallLead = Regex(
        """还记得吗?|你记得|我记得|那件事|这件事|那次|上次|上回|后来呢|聊过的?|提过的?|说过的?|你答应|""" +
            """\b(?:(?:do you )?remember(?: the)?|previously|what happened|last time|that thing|did we|we discussed|you promised)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val recallFiller = Regex("""当时|之前|我们(?:一起)?|关于|的事|怎么样了?|[吗呢呀啊](?=[?？!！。\s]|$)""")

    fun historyTopic(text: String): String {
        if (!recallLead.containsMatchIn(text)) return text
        return recallFiller.replace(recallLead.replace(text, " "), " ")
    }

    /** Bound FTS work for a whole user turn. Keep short phrases and partial matches. */
    fun directoryQuery(raw: String): Query {
        val parsed = query(historyTopic(raw.take(500)))
        val selected = parsed.phrases.filter { phrase -> phrase.expression.count { it == ' ' } < 4 }.take(10)
        return Query(selected, selected.distinctBy { it.group }.size)
    }

    private fun quote(tokens: List<String>) = "\"" + tokens.joinToString(" ") + "\""
}

/**
 * FTS4 `matchinfo(t, 'pcnalx')` 的解码与 BM25 打分。
 *
 * 布局（32 位无符号整数，本机字节序；Android 与测试 JVM 都是小端）：
 * `p c n a[c] l[c] x[3*c*p]`，其中 x 的三元组是
 * （本行命中次数，全表命中次数，含命中的行数）。
 */
internal class MatchInfo private constructor(private val values: IntArray) {
    val phrases get() = values[0]
    val columns get() = values[1]
    private val rows get() = values[2]
    private fun average(column: Int) = values[3 + column]
    private fun length(column: Int) = values[3 + columns + column]
    private fun x(phrase: Int, column: Int, k: Int) = values[3 + 2 * columns + 3 * (phrase * columns + column) + k]

    fun hits(phrase: Int, column: Int) = x(phrase, column, 0)

    /** 每个短语在 [column] 上的 BM25 分。 */
    fun bm25(column: Int, k1: Double = 1.2, b: Double = 0.75): DoubleArray = DoubleArray(phrases) { phrase ->
        val tf = hits(phrase, column).toDouble()
        if (tf <= 0) return@DoubleArray 0.0
        val df = x(phrase, column, 2).toDouble()
        val idf = ln(1 + (rows - df + 0.5) / (df + 0.5))
        val norm = 1 - b + b * length(column) / max(1, average(column)).toDouble()
        idf * tf * (k1 + 1) / (tf + k1 * norm)
    }

    companion object {
        fun parse(blob: ByteArray?): MatchInfo? {
            if (blob == null || blob.size < 12 || blob.size % 4 != 0) return null
            val values = IntArray(blob.size / 4) { i ->
                (blob[i * 4].toInt() and 0xff) or ((blob[i * 4 + 1].toInt() and 0xff) shl 8) or
                    ((blob[i * 4 + 2].toInt() and 0xff) shl 16) or ((blob[i * 4 + 3].toInt() and 0xff) shl 24)
            }
            val p = values[0]; val c = values[1]
            if (p < 0 || c <= 0 || values.size != 3 + 2 * c + 3 * c * p) return null
            return MatchInfo(values)
        }
    }
}

/**
 * 统一召回排序：标题、摘要、正文的命中在**同一个** BM25 量纲上比较，再按会话聚合。
 *
 * 会话分 = 标题×3 + 摘要×2 + 正文最佳三条（1、½、¼ 递减），
 * 再乘以关键词覆盖率（命中了几个不同的关键词）与一个温和的近期加成。
 */
internal object HistoryRanking {
    const val KIND_TITLE = "t"
    const val KIND_SUMMARY = "s"
    const val KIND_USER = "u"
    const val KIND_ASSISTANT = "a"

    data class Hit(
        val conversationId: String,
        val refId: String,
        val kind: String,
        val createdAt: Long,
        val phraseScores: DoubleArray,
    )

    data class Ranked(
        val conversationId: String,
        val score: Double,
        /** 命中的正文消息，分高在前。 */
        val messageIds: List<String>,
        val coverage: Double,
    )

    private fun weight(kind: String) = when (kind) {
        KIND_TITLE -> 3.0
        KIND_SUMMARY -> 2.0
        KIND_USER -> 1.2
        else -> 1.0
    }

    fun rank(
        hits: List<Hit>,
        query: SearchTokens.Query,
        updatedAt: (String) -> Long,
        now: Long,
    ): List<Ranked> = hits.groupBy { it.conversationId }.map { (conversationId, group) ->
        val matchedGroups = mutableSetOf<Int>()
        group.forEach { hit ->
            hit.phraseScores.forEachIndexed { index, score ->
                if (score > 0) query.phrases.getOrNull(index)?.let { matchedGroups += it.group }
            }
        }
        fun total(hit: Hit) = hit.phraseScores.sum() * weight(hit.kind)
        val messages = group.filter { it.kind == KIND_USER || it.kind == KIND_ASSISTANT }
            .sortedByDescending(::total)
        val base = group.filter { it.kind == KIND_TITLE }.maxOfOrNull(::total).orZero() +
            group.filter { it.kind == KIND_SUMMARY }.maxOfOrNull(::total).orZero() +
            messages.take(3).mapIndexed { index, hit -> total(hit) / (1 shl index) }.sum()
        val coverage = if (query.groups == 0) 0.0 else matchedGroups.size.toDouble() / query.groups
        val ageDays = ((now - updatedAt(conversationId)).coerceAtLeast(0)) / 86_400_000.0
        Ranked(
            conversationId = conversationId,
            score = base * (0.5 + 0.5 * coverage) * (1 + 0.2 * exp(-ageDays / 30)),
            messageIds = messages.map { it.refId }.distinct(),
            coverage = coverage,
        )
    }.filter { it.score > 0 }.sortedWith(
        compareByDescending<Ranked> { it.score }.thenByDescending { updatedAt(it.conversationId) },
    )

    private fun Double?.orZero() = this ?: 0.0
}
