package com.simplechat.app.data

/**
 * 仅供沉浸式历史阅读。调用方先校验口语摘要与原文版本，不修改语音、持久化摘要或分支预览。
 * 原文可能是数据库返回的局部窗口，因此只摘录窗口中完整出现的动作。
 */
internal object ImmersiveHistoryDigest {
    private val spaces = Regex("""\s+""")
    private val number = Regex("""\d++(?:[.:/-]\d++)*+%?""")
    private val aside = Regex("""（([^（）()\r\n]{1,36})）|\(([^（）()\r\n]{1,36})\)""")
    private val technical = Regex(
        """`|~~~|https?://|代码|伪码|函数|正则|示例|条款|合同|协议|第[一二三四五六七八九十百\d]+条|""" +
            """剂量|用法用量|处方|公式|方程|\b(?:code|clause|contract|terms of service|dosage|function|class|return)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val protectedFact = Regex(
        """\d++(?:[.:/-]\d++)*+%?[\p{L}]{0,3}|不|没|尚未|未能|禁止|取消|改为|改成|延期|除非|仅限|别|并非|""" +
            """\b(?:no|never|not|cannot|unless|only|cancelled|canceled|instead|postponed)\b|n['’]t\b""",
        RegexOption.IGNORE_CASE,
    )
    private val gesture = Regex(
        """(?:耳朵|尾巴|翅膀|爪子|手掌|指尖|眼睛|眼眸|嘴角|肩膀).{0,10}(?:摇|竖|垂|立|晃|抖|扬|动了|眨|蜷|弯|亮|眯|颤|抬|落|拢|收|藏|搭|贴|蹭|拍|挠|捂|摸|捏|揉|抱)|""" +
        """^(?:我)?(?:轻轻|轻|微微|慢慢|悄悄|默默|温柔地|小心地|深深|下意识地?|不自觉地?|忍不住)?""" +
            """(?:笑(?:了|着|得|起来|$)|微笑|浅笑|点头|点了点头|摇头|摇了摇头|眨眼|眨了眨眼|叹气|叹了口气|抬眼|垂眼|低头|抬头|歪头|""" +
            """抬手|伸手|牵|握|抱(?:住|紧|了|抱)|搂|揉|摸|拍|靠近|靠在|凑|递|拉住|轻声|小声|(?:把|将).{1,14}(?:递|推|披|放|揽|卷|塞|移|搭|藏|收|抱|拉))""" +
            """|^(?:两只|一双|毛茸茸的|毛绒绒的|柔软的|长长的|小小的|小)?(?:耳朵|尾巴|翅膀|爪子|双手|指尖|眼睛|双眼|眼眸|嘴角|肩膀)""" +
            """[^，。！？]{0,9}(?:摇|竖|垂|立|晃|抖|扑扇|支棱|蜷|弯|扬|亮|眯|颤|抬|落|拢|收|藏)""" +
            """|^(?:smiles?|sighs?|nods?|waves?|shrugs?|laughs?|whispers?|hugs?|holds? your hand)\b""",
        RegexOption.IGNORE_CASE,
    )

    @JvmStatic
    fun render(raw: String, validSpokenSummary: String?, terms: List<String>, limit: Int): String =
        project(raw, validSpokenSummary, terms, limit).text

    internal data class Projection(val text: String, val fromSummary: Boolean)

    internal fun project(raw: String, validSpokenSummary: String?, terms: List<String>, limit: Int): Projection {
        require(limit >= 2)
        // A citation alias such as M12 is metadata. It must not displace speech as a missing number.
        val original = com.simplechat.app.chat.withoutLocalCitationMarkers(raw).replace(spaces, " ").trim()
        val summary = validSpokenSummary?.replace(spaces, " ")?.trim()?.takeIf { it.isNotEmpty() }
        // 口语版有时会略去检索命中词，或把数字改成口语。此时优先呈现可核验的原句。
        val matches = terms.filter { it.isNotBlank() && original.contains(it, ignoreCase = true) }
        val missingKeyword = matches.firstOrNull { summary?.contains(it, ignoreCase = true) != true }
        val missingNumber = if (summary != null) {
            val spokenNumbers = number.findAll(summary).map { it.value }.toSet()
            number.findAll(original).firstOrNull { it.value !in spokenNumbers }?.value
        } else null
        val keyword = missingKeyword ?: matches.firstOrNull()
        val useSummary = summary != null && missingNumber == null && missingKeyword == null
        val source = if (useSummary) requireNotNull(summary) else original
        val body = focusedExcerpt(source, keyword, missingNumber, limit)
        val baseline = Projection(body, useSummary)
        if ((!useSummary && original.length <= limit) || technical.containsMatchIn(raw) ||
            aside.containsMatchIn(body) || limit < 80
        ) return baseline

        // 只给原本已裁剪的长文重新分配空间。完整短摘要不因动作而缩短。
        val available = if (source.length > limit) 40 else limit - body.length
        if (available < 4) return baseline
        val cue = aside.findAll(raw).filter { match ->
            val action = match.value.drop(1).dropLast(1).trim()
            val preceding = raw.getOrNull(match.range.first - 1)
            (preceding == null || preceding.isWhitespace() || preceding in "。！？…，、：.?!,:*") &&
                match.value.length + 1 <= available &&
                action.none { it.isDigit() || it in "=+*/\\:：[]{}" } &&
                gesture.containsMatchIn(action) && !body.contains(action, ignoreCase = true)
        }.maxByOrNull { match ->
            val action = match.value
            (if ("你" in action || "your" in action.lowercase()) 2 else 0) +
                (if (action.length in 5..18) 1 else 0)
        } ?: return baseline
        val room = limit - cue.value.length - 1
        val retained = if (body.length <= room) body else focusedExcerpt(source, keyword, missingNumber, room)
        if (retained != body) {
            if (matches.any { body.contains(it, true) && !retained.contains(it, true) }) return baseline
            // 数字、单位、否定或更正被挤掉时，保留未加动作的完整阅读窗口。
            if (protectedFact.findAll(body).map { it.value }.toList() !=
                protectedFact.findAll(retained).map { it.value }.toList()
            ) return baseline
        }
        val text = if (cue.range.first < raw.length / 2) cue.value + " " + retained else retained + " " + cue.value
        return Projection(text, fromSummary = useSummary)
    }

    private fun focusedExcerpt(text: String, keyword: String?, missingNumber: String?, limit: Int): String {
        if (text.length <= limit) return text
        val at = keyword?.let { text.indexOf(it, ignoreCase = true) } ?: -1
        val numeric = missingNumber ?: if (at >= 0) number.find(text)?.value else null
        val numberAt = numeric?.let { text.indexOf(it) } ?: -1
        if (keyword == null && numberAt >= limit && limit >= 120) {
            // Keep the speaker's opening and a separate verbatim window around a missing amount.
            val opening = excerpt(text, 0, minOf(48, limit / 3))
            val amount = excerpt(text, numberAt, limit - opening.length - 1)
            if (numeric != null && numeric in amount) return "$opening\n$amount"
        }
        if (keyword == null || at < 0) return excerpt(text, numberAt, limit)
        val main = excerpt(text, at, limit)
        if (numeric == null || numeric in main || limit < 120) return main
        // 关键词与数值相距较远时分别保留原文窗口，不能拼成一句新的陈述。
        val amountLimit = minOf(72, limit / 3)
        val fact = excerpt(text, numberAt, amountLimit)
        val hit = excerpt(text, at, limit - fact.length - 1)
        if (!hit.contains(keyword, ignoreCase = true)) return main
        return if (at < numberAt) "$hit\n$fact" else "$fact\n$hit"
    }

    private fun excerpt(text: String, at: Int, limit: Int): String {
        val start = (at - limit / 3).coerceIn(0, text.length - limit + 1)
        val from = if (start > 0 && text[start].isLowSurrogate()) start + 1 else start
        val room = limit - if (from > 0) 1 else 0
        var end = if (from + room >= text.length) text.length else from + room - 1
        if (end > from && text[end - 1].isHighSurrogate()) end--
        return (if (from > 0) "…" else "") + text.substring(from, end) + (if (end < text.length) "…" else "")
    }
}
