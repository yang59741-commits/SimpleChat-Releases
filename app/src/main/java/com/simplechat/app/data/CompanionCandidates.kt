package com.simplechat.app.data

import com.simplechat.app.db.CompanionEvidence
import com.simplechat.app.memory.CompanionSignals
import com.simplechat.app.memory.Interaction
import java.time.Instant
import java.time.ZoneId

/** Rank only rows already authorized and validated against the active path. */
internal object CompanionCandidates {
    const val LIMIT = 192
    private val filler = Regex(
        """那个|\b(?:happened|last|time|thing|that|this|which|did|would|could|promised|when|again|we|it|there)\b""",
        RegexOption.IGNORE_CASE,
    )

    // Always use the same tokenizer as the on-device index. Keep topic bigrams for
    // short names, including ones surrounded by filler such as “还记得海岛吗”.
    fun topicMatch(query: String): String {
        val text = filler.replace(SearchTokens.historyTopic(query.take(768)), " ")
        val terms = CompanionSignals.topical(text)
        val tokens = SearchTokens.runs(text).flatMap { run ->
            if (run.cjk) run.text.windowed(2) else listOf(run.text)
        }.distinct().filter { it in terms && it.any(Char::isLetter) }
        return tokens.take(16).joinToString(" OR ") { "\"$it\"" }
    }

    private fun matchAny(words: String): String =
        words.split(" ").joinToString(" OR ") { "\"" + SearchTokens.index(it) + "\"" }

    val eventMatch = matchAny(
        "毕业 录取 获奖 入职 转正 上岸 通过 拿到 成功 发布 上线 达成 第一次 周年 里程碑 庆祝 开心 一起 陪我 最喜欢 " +
            "graduated accepted passed won promoted anniversary celebrated",
    )
    val revisionMatch = matchAny(
        "取消 不用 作废 撤销 不去 不再 放弃 算了 不要 别再 改成 改叫 改为 改到 挪到 提前到 推迟到 延到 顺延 改期 延期 完成 解决 " +
            "cancelled canceled instead changed postponed rescheduled moved finished",
    )
    val preferenceMatch = matchAny("叫我 称呼 名字 建议 安慰 倾听 抱抱 call name advice comfort listen")

    /** Reciprocal rank fusion keeps a long recent list from starving an isolated older hit. */
    fun fuse(
        sources: List<List<CompanionEvidence>>,
        includeIds: Set<String>,
        range: LongRange?,
    ): List<CompanionEvidence> {
        val rows = linkedMapOf<String, CompanionEvidence>()
        val scores = mutableMapOf<String, Double>()
        for (source in sources) {
            source.distinctBy { it.replyId }.forEachIndexed { index, row ->
                rows[row.replyId] = row
                scores[row.replyId] = (scores[row.replyId] ?: 0.0) + 1.0 / (32 + index)
            }
        }
        val ranked = rows.values.sortedWith(
            compareByDescending<CompanionEvidence> { it.replyId in includeIds }
                .thenByDescending { range != null && it.createdAt in range }
                .thenByDescending { scores[it.replyId] }
                .thenByDescending { it.createdAt }.thenBy { it.replyId },
        )
        val keys = ranked.associate { it.replyId to eventText(it.user) }
        val repeats = keys.values.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        val selected = ArrayList<CompanionEvidence>()
        val seen = mutableMapOf<Event, MutableList<String>>()
        val zone = ZoneId.systemDefault()
        for (row in ranked) {
            val text = keys.getValue(row.replyId)
            val kind = if (text in repeats) CompanionSignals.detect(row.user, row.assistant)?.kind else null
            if (kind == Interaction.SHARED || kind == Interaction.COMPLETED) {
                val day = Instant.ofEpochMilli(row.createdAt).atZone(zone).toLocalDate().toEpochDay()
                val variants = seen.getOrPut(Event(text, day, kind, row.assistant)) { mutableListOf() }
                val original = row.user.trim().trimEnd { it in "。！!." }
                if (row.replyId !in includeIds && variants.any { similar(it, original) }) continue
                variants.add(original)
            }
            selected += row
            if (selected.size == LIMIT) break
        }
        return selected.sortedByDescending { it.createdAt }
    }

    // Topic overlap alone must never collapse a changed date, person, negation or promise.
    // Require the same factual text after removing only conversational interjections.
    private data class Event(val text: String, val day: Long, val kind: Interaction, val reply: String)
    private val opening = Regex("""^(?:哈哈+|嘿嘿+|哇|耶|太好了|yay|wow)[，,!！。\s]+""", RegexOption.IGNORE_CASE)
    private val emphasis = Regex("""(?<=我)终于|(?<=我)总算|(?<=我们)终于|(?<=我们)总算|(?<=I )finally |(?<=we )finally """)
    private fun eventText(text: String): String =
        emphasis.replace(opening.replace(text.trim(), ""), "").trimEnd { it in "。！!." }

    private fun similar(a: String, b: String): Boolean {
        if (a == b) return true
        val left = SearchTokens.index(a).split(' ').toSet()
        val right = SearchTokens.index(b).split(' ').toSet()
        val dice = 2.0 * left.intersect(right).size / (left.size + right.size)
        return dice >= 0.85
    }
}
