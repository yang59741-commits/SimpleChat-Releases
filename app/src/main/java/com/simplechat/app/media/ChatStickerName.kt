package com.simplechat.app.media

internal const val CHAT_STICKER_NAME_GUIDE =
    "独立概括表情的情绪或动作，不照搬用户原句、构图速记或绘图提示词。中文用 2–4 个汉字，优先 2 字，如挥手、委屈、递爱心。英文只用一个不超过 10 个字母的单词，如 Wave。"

private val shortName = Regex("""\p{IsHan}{2,4}|[A-Za-z]{1,10}""")

/** 兼容未按新工具格式命名的模型，仍保留本轮待确认的绘制提议。 */
internal fun chatStickerName(label: String?): String =
    label?.trim()?.takeIf(shortName::matches) ?: "新表情"
