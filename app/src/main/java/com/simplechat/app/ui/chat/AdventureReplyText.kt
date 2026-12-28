package com.simplechat.app.ui.chat

// 有些模型会把 [动作](心声) 连着写。先把它们拆到各自的行，避免 Markdown 把心声当成链接地址。
private val storyPart = Regex(
    """\[[^\]\n]*]\(https?://[^\s)]+\)|\[[^\]\n]*]|［[^］\n]*］|\([^\n)]*\)|（[^）\n]*）|“[^”\n]*”|"[^"\n]*"""",
)

/** 只排版角色正文。未标记的旁白原样保留，不猜测说话人，不改写原文和结束信号。 */
internal fun adventureReplyText(raw: String): String = buildString {
    fun line(value: String) {
        val part = value.trim()
        if (part.isEmpty()) return
        if (isNotEmpty()) append('\n')
        append(part)
    }

    for (text in raw.trimEnd().removeSuffix(AdventureStory.END).lineSequence()) {
        var start = 0
        for (match in storyPart.findAll(text)) {
            line(text.substring(start, match.range.first))
            val part = match.value
            line(when (part.first()) {
                '"' -> "“" + part.substring(1, part.lastIndex) + "”"
                '（' -> "(" + part.substring(1, part.lastIndex) + ")"
                '［' -> "[" + part.substring(1, part.lastIndex) + "]"
                else -> part
            })
            start = match.range.last + 1
        }
        line(text.substring(start))
    }
}
