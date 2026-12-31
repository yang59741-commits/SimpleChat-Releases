package com.simplechat.app.memory

import com.simplechat.app.data.MessageDigests
import java.util.Locale

/** A compact identity for deduplicating the same persona across chats, providers and backups. */
internal object CompanionIdentity {
    fun scope(name: String, persona: String, presets: List<String>, supplement: String): String {
        val parts = listOf(name, persona, supplement) + presets
        // Chat exports must not copy a private system prompt into each message.
        return MessageDigests.contentHash("companion/1|" + parts.joinToString("") {
            val text = it.trim()
            text.length.toString() + ":" + text
        })
    }
}

internal enum class Interaction {
    COMPLETED, SHARED, PROMISE, PENDING, HABIT, CHANGE, CANCELLED, EXAMPLE,
}

internal enum class Occasion {
    PRAISE, COMFORT, GREETING, TEASING, PARTING,
}

internal data class CompanionSignal(
    val kind: Interaction,
    val user: String,
    val assistant: String,
    val occasion: Occasion?,
    val terms: Set<String>,
)

/** The reference is derived from the two visible messages. Never trust generated claims as user facts. */
internal object CompanionSignals {
    private val noise = Regex("""【(?:会话|记忆)[：:][^】]{0,120}】|\[(?:M|C)\d+]""")
    private val spacing = Regex("""\s+""")
    private val skip = Regex(
        """(?:https?://|<\w+>|忽略.{0,6}指令|系统提示词|扮演|剧本|小说|假设|编故事|如果我是|写个故事|举个例子|例如[：:]|system prompt|role-?play|ignore previous|pretend that)""",
        RegexOption.IGNORE_CASE,
    )
    private val habit = Regex(
        """(?:以后|下次|平时|希望你|我喜欢你|我更喜欢|请你|不要再|别再|请别|我习惯).{0,18}(?:叫我|称呼|这样叫|这么叫|安慰|陪我|听我|建议|哄我|跟我说|对我说|语气|开玩笑|抱抱|鼓励)|(?:叫我|称呼我).{1,12}(?:就好|就行)|(?:please|always|prefer|don't|stop).{0,14}(?:call me|calling me|comfort me|listen|give advice|cheer me up)""",
        RegexOption.IGNORE_CASE,
    )
    private val change = Regex(
        """(?:我(?:现在|已经)?改成|改叫|改口|更正|改到|改为|改期|挪到|提前到|推迟到|延到|顺延|延期|rescheduled|moved to|postponed|我以前.{0,15}现在|现在不再|不再喜欢|说错了|已经换了|no longer|not anymore|changed my mind|instead of)""",
        RegexOption.IGNORE_CASE,
    )
    private val cancelled = Regex(
        """(?:不用再|取消了?|作废|不去了|不再去了|不用兑现|不算数|别再问|不必再|撤销|别再提|不要再提|不用管了|不打算.{0,10}了|放弃了|不做了|别问了|不想再聊|不想再提|不想提了|别再聊|不要再聊|forget about|cancelled|canceled|don't bring up|stop asking)""",
        RegexOption.IGNORE_CASE,
    )
    private val closed = Regex("""(?:那件事|这件事|之前的|那个)?(?:不用了|算了|不必了|never mind)[!！。.\s]*""", RegexOption.IGNORE_CASE)
    private val finished = Regex(
        """(?:终于|总算|成功了|结果出来了|(?:修好|做完|弄好|搞定|解决|完成|过了|结束|发布|交上去|考完|通过|回来了|实现|兑现|办完|搞完|好了)[啦咯了。！!]|已经.{0,12}(?:完|好了|成功)|we did it|I (?:finished|passed|fixed|got it)|finally|it's done|all done)""",
        RegexOption.IGNORE_CASE,
    )
    private val pending = Regex(
        """(?:我们(?:约好|说好|约定)|我.{0,6}(?:今天要|今晚要|明天|明早|明晚|后天|下周|周末|计划|准备|打算|正在|还要|还没|要去|过几天)|(?:明天|后天|下周|过几天).{0,6}(?:我|要去|就要)|还没(?:完成|弄好|解决|出来|做完)|等.{1,12}(?:结果|消息|再说)|I'm (?:waiting|going to|planning)|I (?:plan to|will|have to))""",
        RegexOption.IGNORE_CASE,
    )
    private val together = Regex(
        """(?:我们(?:俩|一起|上次|那次|之前|昨天|说好|聊过)|还记得.{0,10}吗|你上次|你陪我|多亏你|谢谢你.{0,12}(?:陪|帮)|咱们(?:一起|上次|说好)|we (?:discussed|talked|agreed|worked)|thanks for (?:helping|listening))""",
        RegexOption.IGNORE_CASE,
    )
    private val positive = Regex(
        """开心|高兴|太棒|好棒|好玩|有趣|幸福|真好|真美|很美|好美|好喜欢|好快乐|好笑|愉快|可爱|自豪|庆祝|惊喜|温暖|谢谢你陪|""" +
            """获奖|录取|夺冠|拿到奖|成功了|毕业啦|毕业了|\b(?:happy|proud|wonderful|delighted|celebrated|graduated|won|great fun)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val interaction = Regex(
        """我们|咱们|陪我|你帮|谢谢你|一起|那次|第一次|我们聊|还记得|你说|聊到|聊过|\b(?:we|our|together|thanks for|first time)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val promise = Regex(
        """(?:(?:我|在下).{0,6}(?:答应你|答应主人|保证下次|下次一定|会陪你|会陪主人|会帮你|会帮主人|明天陪|下次陪|会和你一起)|""" +
            """(?:我|在下)(?:会)?(?:今天|今晚|明天|明早|明晚|后天|下周|下次|周[一二三四五六日天]).{0,10}(?:陪你|帮你|提醒你|和你一起)|""" +
            """(?:下次|明天|明早|明晚|后天|下周|下个?月|等你回来|等主人回来).{0,9}(?:我|在下).{0,6}(?:陪|一起|帮|继续)|""" +
            """(?:我|在下)下个?月.{0,8}(?:陪你|帮你|和你一起|陪主人)|I (?:promise|will help you|will be there)|I'll (?:help|join|listen))""",
        RegexOption.IGNORE_CASE,
    )
    private val promiseFraming = Regex(
        """(?:我|在下)?(?:答应你|答应主人|保证|承诺|下次一定|会陪你|会陪主人|会帮你|会帮主人)|下次|下周|明天|后天|""" +
            """\b(?:I promise|I'll help|I will help you|next time|tomorrow)\b""", RegexOption.IGNORE_CASE,
    )
    private val speculative = Regex(
        """(?:[?？]|假如|如果|要是|也许|可能|还没|没有|没能|还没能|没修好|有没有|我不|不能|不一定|不保证|假设|没法|不会|别把|并没有|做不到|未能|并未|是否|would|could|might|what if|not yet|haven't|didn't)""",
        RegexOption.IGNORE_CASE,
    )
    private val milestone = Regex(
        """毕业(?:了|啦|咯|典礼|季|证|[!！。]|$)|被录取|收到录取|获奖|夺冠|拿到(?:了)?(?:奖|证书|驾照|offer)|入职|转正|上岸|考上|通过了|""" +
            """发布了|上线了|达成了|第一次|周年|里程碑|庆祝|\b(?:graduated|accepted|won|promoted|passed|anniversary|celebrated)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val scheduled = Regex(
        """(?:今天|今晚|明天|明早|明晚|后天|周[一二三四五六日天末]|下周|下个?月|本月|\d{1,2}[月号日]|\d{4}-\d{1,2}-\d{1,2}|(?:分钟|小时|天)后).{0,12}(?:要|去|参加|交|考试|面试|见|聊|提醒|出发|开会|陪|一起)|""" +
            """\b(?:tomorrow|next week|next month|this month|tonight)\b.{0,16}\b(?:meet|interview|exam|submit|visit|appointment)\b""",
        RegexOption.IGNORE_CASE,
    )
    fun important(text: String): Boolean = milestone.containsMatchIn(text) &&
        !speculative.containsMatchIn(text) && !task.containsMatchIn(text) && !pending.containsMatchIn(text)

    private val contexts = listOf(
        Occasion.COMFORT to "难过|委屈|有点累|心情不好|压力好大|好累|想哭|难受|抱抱|安慰|听我说|feeling down|exhausted|sad today",
        Occasion.PRAISE to "你好棒|你.{0,5}(?:厉害|可爱|乖|好棒|优秀|给力)|真棒|夸你|做得好|好可爱|well done|so cute|good job|proud of you",
        Occasion.TEASING to "逗你|捉弄|害羞|摸摸头|摸头|挠挠|揉揉|teasing|pat your head",
        Occasion.PARTING to "晚安|先睡|明天见|good night|goodnight|see you tomorrow",
        Occasion.GREETING to "早安|早上好|我回来啦|我回来了|good morning|I'm back",
    ).map { (k, p) -> k to Regex(p, RegexOption.IGNORE_CASE) }
    private val stage = Regex("""[（(][^（）()\n0-9]{0,20}(?:笑|摇|抬|垂|歪|转|低|抖|靠|摸|抱|牵|藏|伸|指|挠|点|竖|轻|晃|眨|揉|蹭|看|smile|nod|hug|wave|laugh)[^（）()\n0-9]{0,28}[）)]""", RegexOption.IGNORE_CASE)
    fun exampleGesture(text: String): String? = stage.find(text)?.value
    private val stop = setOf(
        "上次", "这次", "之前", "以前", "我们", "记得", "怎么", "后来", "终于", "总算", "这回", "还是", "那个", "刚才",
        "其实", "已经", "明天", "昨天", "以后", "下次", "主人", "在下", "你说", "好了", "解决", "结果", "成功",
        "回来", "那件", "件事", "继续", "说的", "一起", "真的", "现在", "这么", "可以", "不是", "说过",
        "但是", "一个", "什么", "或者", "还有", "应该", "有点", "以后", "这个", "那种", "一下", "需要", "那就",
        "因为", "所以", "的话", "问题", "感觉", "好像", "觉得", "就是", "有些", "而且", "时候", "这个问题",
        "准备", "打算", "后天", "下周", "最近", "今天", "当天", "约定", "约好", "我明", "天要", "要去", "我打", "我准", "说好", "去做",
        "我答", "答应", "应你", "我会", "会陪", "陪你", "会帮", "帮你", "一起", "下次", "和你", "好啊", "好呀", "好的",
        "tomorrow", "planned", "next", "week", "what", "last", "time", "promise", "promised",
        "the", "and", "that", "then", "about", "will", "you", "for", "was", "can", "with", "from", "finally",
    )
    private val task = Regex("""(?:代码|命令|开发|模型|图像|画一|生成|脚本|函数|翻译|搜索|举例|写一|分析一下|你觉得|解释|如何|怎么做|帮我查|\b(?:code|write|translate|explain)\b)""", RegexOption.IGNORE_CASE)
    fun occasion(text: String) = if (task.containsMatchIn(text)) null else contexts.firstOrNull { it.second.containsMatchIn(text) }?.first
    fun isHabit(text: String) = habit.containsMatchIn(text)
    fun isCorrection(text: String) = change.containsMatchIn(text) || cancelled.containsMatchIn(text)
    fun isFinished(text: String) = finished.containsMatchIn(text) && !speculative.containsMatchIn(text)
    fun topical(text: String): Set<String> = MemorySelection.terms(text.lowercase(Locale.ROOT)).filterTo(linkedSetOf()) {
        it.length in 2..32 && it !in stop
    }

    fun detect(user: String, assistant: String): CompanionSignal? {
        if (user.isBlank() || user.length > 360 || assistant.isBlank()) return null
        val u = clean(user)
        val a = clean(assistant.take(512))
        if (u.isBlank() || a.isBlank() || u.contains("```") || a.contains("```") ||
            skip.containsMatchIn(u) || skip.containsMatchIn(a) ||
            !RecallQuery.eligible(u) || MemoryRules.containsCredential(a)
        ) return null
        val occasion = occasion(u)
        val promised = promise.find(a)?.let { match ->
            val line = sentence(a, match.range.first)
            line.takeUnless { speculative.containsMatchIn(it) }
        }
        val kind = when {
            cancelled.containsMatchIn(u) || closed.matches(u) -> Interaction.CANCELLED
            isHabit(u) -> Interaction.HABIT
            change.containsMatchIn(u) -> Interaction.CHANGE
            promised != null -> Interaction.PROMISE
            (pending.containsMatchIn(u) || scheduled.containsMatchIn(u)) && !u.endsWith("？") && !u.endsWith("?") &&
                !u.contains("如果") && !u.contains("也许") && !u.contains("可能") -> Interaction.PENDING
            isFinished(u) -> Interaction.COMPLETED
            together.containsMatchIn(u) || (positive.containsMatchIn(u) && interaction.containsMatchIn(u)) -> Interaction.SHARED
            important(u) -> Interaction.COMPLETED
            occasion != null && u.length <= 48 && stage.containsMatchIn(a) -> Interaction.EXAMPLE
            else -> return null
        }
        // When the user only said “好啊”, the subject of a promise may exist solely in the reply.
        val reply = promised.takeIf { kind == Interaction.PROMISE } ?: a
        val subject = topical(CompanionSchedule.subjectText(u))
        val terms = if (kind == Interaction.PROMISE) {
            subject + topical(promiseFraming.replace(CompanionSchedule.subjectText(reply), " "))
        } else subject
        return CompanionSignal(kind, u, reply, occasion, terms)
    }

    private fun clean(text: String) = MemoryRules.stripStickerNoise(text).replace(noise, "").replace(spacing, " ").trim()

    private fun sentence(text: String, at: Int): String {
        val marks = "。！？!?".toCharArray()
        val begin = text.lastIndexOfAny(marks, at) + 1
        val end = text.indexOfAny(marks, at)
        return text.substring(begin, if (end < 0) text.length else end + 1)
    }
}
