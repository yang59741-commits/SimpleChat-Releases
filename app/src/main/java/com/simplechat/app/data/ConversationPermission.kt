package com.simplechat.app.data

private const val SCOPE = "(?:其他|其它|其余|别的|别处的|之前的|以前的|过往的)(?:聊天|会话|对话)(?:记录)?"
private const val ENGLISH_SCOPE = "(?:other|previous|past)\\s+(?:chats?|conversations?)(?:\\s+history)?"

/** A follow-up may inherit a grant only while it stays this short; a long message is a new task. */
private const val FOLLOW_UP_MAX_CHARS = 80

/** Text that cannot grant or deny anything: code, quotes and blockquotes. */
private fun directText(message: String): String = message
    .replace(Regex("```[\\s\\S]*?(?:```|$)|~~~[\\s\\S]*?(?:~~~|$)"), " ")
    .replace(Regex("`[^`]*`|“[^”]*”|\"[^\"]*\"|‘[^’]*’|(?<![A-Za-z])'[^']*'"), " ")
    .lineSequence().filterNot { it.trimStart().startsWith(">") }.joinToString("\n")

private val historyRefusal = Regex(
    """(?:不要|不许|禁止|不能|不可以|不可|不允许|无需|不用|别)(?:.{0,35}$SCOPE|""" +
        """(?:再|去|主动){0,3}(?:翻|看|查|搜|读|参考)(?:看|阅|找|一下)?""" +
        """(?:旧账|旧对话|旧聊天|聊天记录|对话记录|历史(?:消息|会话|对话|聊天|记录|(?=[了啦吧呀啊，,。.!！?？\s]|$))))|""" +
        """(?:don't|don’t|do not|must not|never).{0,50}(?:$ENGLISH_SCOPE|(?:chat|conversation) history\b)""",
    RegexOption.IGNORE_CASE,
)

private fun deniesConversationLookup(direct: String): Boolean = historyRefusal.containsMatchIn(direct)

/** Permission belongs to the current user turn; quoted examples and previous turns grant nothing. */
internal fun permitsConversationLookup(message: String): Boolean {
    val direct = directText(message)
    // A denial takes precedence over a positive phrase elsewhere in the same turn.
    if (deniesConversationLookup(direct)) return false
    return direct.split(Regex("[。！？!?；;\\n]")).any { clause ->
        val text = clause.trim()
        if (text.endsWith("吗") || (text.endsWith("么") && !Regex("(?:什|怎|那|这|多)么$").containsMatchIn(text)) || text.contains("能否") || text.contains("是否") || text.contains("假如") || text.contains("如果") || text.contains("示例") || text.contains("举例") ||
            Regex("\\b(?:if|suppose|hypothetically|can you|could you|would you|may I|whether)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)) return@any false
        Regex("(?:你可以|允许你|授权你|同意你|请你|请|帮我|麻烦你|让你|想让你|需要你).{0,20}(?:查看|查阅|检索|搜索|读取|参考|引用|结合|查找|看看|看一下|翻翻|回顾|回看|总结|梳理).{0,12}$SCOPE").containsMatchIn(text) ||
            Regex("^(?:查看|查阅|检索|搜索|读取|参考|引用|结合|查找|看看|看一下|翻翻|回顾|回看|总结|梳理).{0,8}$SCOPE").containsMatchIn(text) ||
            Regex("(?:please|you (?:may|can)|I (?:allow|authorize) you to)\\s+(?:look (?:at|through)|search|read|check|use|reference).{0,25}$ENGLISH_SCOPE", RegexOption.IGNORE_CASE).containsMatchIn(text)
    }
}

/**
 * One short follow-up turn may continue an explicit grant from the user turn right before it
 * (e.g. the model asked "which topic?" and the user answers "diet"). The grant is never chained:
 * [previousUser] must itself carry explicit permission, and a denial in [message] always wins.
 */
internal fun continuesConversationLookup(previousUser: String?, message: String): Boolean {
    if (previousUser == null || message.length > FOLLOW_UP_MAX_CHARS) return false
    if (!permitsConversationLookup(previousUser)) return false
    return !deniesConversationLookup(directText(message))
}

/** Authorization for a user turn: explicit wording in the turn itself, or a one-step follow-up. */
internal fun conversationLookupAuthorized(message: String, previousUser: String?): Boolean =
    permitsConversationLookup(message) || continuesConversationLookup(previousUser, message)

/**
 * Open access: the model decides when other conversations are relevant, so no trigger wording is
 * required. Only an explicit refusal in the current turn (e.g. "不要查看其他对话") switches it off.
 */
internal fun conversationLookupAllowed(message: String): Boolean = !deniesConversationLookup(directText(message))
