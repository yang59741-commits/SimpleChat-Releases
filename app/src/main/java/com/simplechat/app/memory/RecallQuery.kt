package com.simplechat.app.memory

import com.simplechat.app.data.conversationLookupAllowed

/** Only the retrieval query inherits context. Never change the actual message or its permissions. */
internal object RecallQuery {
    private val change = Regex(
        """^(?:换个|换一|另一个|另外|新问题|不说这个|先不|不聊|跑题|转个|对了|题外话|不提|算了|打住|跳过|new topic|unrelated|anyway|by the way|forget it)""",
        RegexOption.IGNORE_CASE,
    )
    private val followUp = Regex(
        """^(?:那|这|它|他|她|其实|不过|然后|所以|后来|还是|真的|终于|继续|是的|好[啊吧的了]|嗯|对[啊的了]|明白|也|还|我也|我觉得|为啥|为什么|有没有|怎么|结果|刚才|确实|没[有了]|同意|果然|原来|可是|再|可以|行吧|难怪|不错|哈哈|yes\b|no\b|and\b|so\b|then\b|that\b|it\b|what about\b|why\b|still\b|finally\b|continue\b|same\b)""",
        RegexOption.IGNORE_CASE,
    )
    private val simple = Regex("""^(?:[?？!！…。，~～]+|[\p{So}\uFE0F]+)$""")
    private val reference = Regex(
        """那(?:件事|个事|回事|一回|个约定|个计划|个地方|天说的)|后来呢|说到哪了|接着上次|有后续吗|之前聊的|""" +
            """\b(?:that (?:one|thing|time|plan|promise)|what happened (?:next|then|to it)|how did (?:that|it) go|""" +
            """where (?:were we|did we (?:stop|leave off))|pick up where we left off|any (?:news|updates?) (?:on|about) (?:that|it))\b""",
        RegexOption.IGNORE_CASE,
    )
    private val newTask = Regex("""(?:查一下|帮我|搜索|给我|写一|翻译|生成|画一|解释下|写个|评估|请问|今天.*天气|https?://)""")

    @JvmStatic
    fun isReference(current: String): Boolean = current.length in 1..512 &&
        !change.containsMatchIn(current.trim()) && !newTask.containsMatchIn(current) && reference.containsMatchIn(current)

    @JvmStatic
    fun historyRange(current: String, now: Long): LongRange? = HistoryDates.range(current, now)

    @JvmStatic
    fun forTurn(current: String, previous: String?, gapMs: Long): String {
        val text = current.trim()
        val reference = isReference(text)
        if (previous.isNullOrBlank() || previous.length > 256 || gapMs !in 0..1_800_000L || text.isEmpty() ||
            text.length > (if (reference) 48 else 20) ||
            change.containsMatchIn(text) || newTask.containsMatchIn(text) ||
            !conversationLookupAllowed(current) || !eligible(previous) || !eligible(current)
        ) return current
        if (!reference && !followUp.containsMatchIn(text) && !simple.matches(text)) return current
        val context = previous.trim()
        if (context == text || context.contains("```")) return current
        return "$current\n$context"
    }

    internal fun eligible(text: String): Boolean = !MemoryRules.deniesMemorySave(text) &&
        !MemoryRules.containsCredential(text) && !MemoryRules.isExplicitDeleteIntent(text, null) &&
        conversationLookupAllowed(text)
}
