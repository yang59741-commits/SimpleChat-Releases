package com.simplechat.app.notes

/** 先在本地响应明确的计划话题。需要结合上下文判断的指代仍由模型的 show_note_board 补充。 */
internal enum class StickyNoteDiscussion {
    PLAN,
    FOLLOW_UP,
}

private val planWords = Regex(
    """计划(?!经济|生育)|待办|待做|便签|日程|行程|排期|规划|任务清单|时间表|安排|打算|""" +
        """(?<!以前|曾经|本来|原本|去年|之前|过去)准备(?!好了?|好吗|好没|好么|就绪|充分|不足)|""" +
        """截止(?:时间|日期)?|月底前|年底前|这周内|本周内|下周前|下个?月前|(?:周|星期|礼拜)[一二三四五六日天]之?前|[0-9]{1,2}[号日]之?前|""" +
        """下一步|接下来.{0,6}(?:要|先|做|准备)|""" +
        """\b(?:plans?|planning|to[ -]?dos?|tasks?|schedule[ds]?|reschedule|itinerary|sticky notes?|deadlines?|ddl|remind(?:er)?s?|appointments?|errands?)\b""",
    RegexOption.IGNORE_CASE,
)
private const val date =
    """(?:今天|今日|今晚|明[天早晚日]|后天|大后天|周末|这周|本周|月底|下(?:个)?[周月]|(?:周|星期|礼拜)[一二三四五六日天]|[0-9]{1,2}[号日])"""
private const val time = """(?:早上|上午|中午|下午|晚上)?(?:[0-9一二三四五六七八九十两]{1,3}点半?|[0-9]{1,2}[:：][0-9]{2})"""
private val plannedAction = Regex(
    """(?:$date|$time)[^，。！？\n]{0,10}(?:准备|记得|提醒|别忘|我要|需要|得去|得把|要(?:去|做|买|交|写|考|办|开会?|见|看|学|练|洗|修|换|寄|取|领|还|送|回|飞|搬|整理|提交|完成|复习|预约|报名|出差|出发|处理|联系|把|开始|改)|去|买|做|开会|交|提交|出发|出差|完成|复习|预约|约|见面|截止|考|报[名考]|去办|办卡|办理)|""" +
        """(?:我|咱)们?(?:还|也|就)?(?:准备|得把|想先|想做(?:一?个|一款)|想开发|想开始)|""" +
        """(?<!以前|曾经|本来|原本|去年|之前|过去)想(?:学|考|练|买|开始|报[名考]|去办)|""" +
        """记得要|别忘了?|不要忘|提醒我|帮我记(?:下|一下|进便签)?|约了|要交|去办|推迟到|提前到|改到|定在|排到|""" +
        """\b(?:plan(?:ning)?\s+to|going\s+to|need\s+to|remind\s+me|by\s+(?:monday|tuesday|wednesday|thursday|friday|saturday|sunday|tomorrow|next\s+week))\b""",
    RegexOption.IGNORE_CASE,
)

// 简短的改期或排序回复只延长当前讨论，不能单独打开便签板。
private val followUp = Regex(
    """第[一二三四五六七八九十0-9]+(?:条|项|个|件事)|[那这上下]一?项|(?:先|再)(?:做|处理|完成)|改期|延期|推后|优先级|划掉|划去|做完了|完成了|""" +
        """^(?:那就?|就)?(?:$date(?:$time)?|$time)(?:吧|呢|可以吗|怎么样|如何)?[。？！?!]*$""",
)

internal fun stickyNoteDiscussion(text: String, notes: List<StickyNote>): StickyNoteDiscussion? {
    val body = text.trim()
    if (body.isEmpty()) return null
    if (planWords.containsMatchIn(body) || plannedAction.containsMatchIn(body)) return StickyNoteDiscussion.PLAN
    val standalone = body.trimEnd('。', '！', '.', '!')
    for (note in notes) {
        if (note.status != StickyNoteStatus.ACTIVE) continue
        val task = note.content.trim().trimEnd('。', '！', '.', '!')
        // 两字短便签（如“寄件”）单独出现时也能识别，避免在无关长句里误命中。
        if (task.length == 2 && standalone == task) return StickyNoteDiscussion.PLAN
        if (task.length >= 3 && body.contains(task, ignoreCase = true)) return StickyNoteDiscussion.PLAN
    }
    return if (followUp.containsMatchIn(body)) StickyNoteDiscussion.FOLLOW_UP else null
}
