package com.simplechat.app.ui.chat

import com.simplechat.app.adventure.YiHuiMemory

private val clauseBoundary = Regex("""(?<=[，,。！？!?；;\n])""")
private val outsideRole = Regex(
    """(?:叫我|叫用户|叫对方|叫玩家|称我为|称对方为|称用户为|称呼|互称|昵称|爱称|姓名[:：]|名字是|用户叫|用户称呼|(?:称|叫)(?:伊|荟)为|""" +
        """恋人|情侣|爱人|夫妻|配偶|[男女]友|[男女]朋友|伴侣|老公|老婆|未婚[夫妻]|青梅竹马|相爱|热恋|""" +
        """\b(?:call me|lovers?|girlfriend|boyfriend|spouse|married)\b)""",
    RegexOption.IGNORE_CASE,
)
private val readerAffection = Regex(
    """(?:非常|特别|十分|超级|深深地?|一直|很|最)?(?:喜欢|深爱|挚爱|爱慕|暗恋|迷恋|钟情于|爱)(?:着|上了)?\s*""" +
        """(?:用户|对方|玩家|伊|我|你|他|她|TA|\{\{user\}\})(?!做的|写的|说的|们)""",
    RegexOption.IGNORE_CASE,
)
private val englishAffection = Regex(
    """\b(?:loves?|(?:is |are )?in love with|really likes?)\s+(?:the )?(?:user|me|you)\b""",
    RegexOption.IGNORE_CASE,
)

/** 人设是自由文本。逐小句处理明确的关系和称呼，保留同一段里的性格与爱好，原预设保持不变。 */
internal fun yiHuiTraits(profile: String, companion: String, addressToMask: String?): String {
    val address = addressToMask ?: YiHuiMemory.addressIn(profile)
    return profile.splitToSequence(clauseBoundary)
        .filterNot { outsideRole.containsMatchIn(it) }
        .joinToString("") { clause ->
            var text = if (companion.isBlank()) clause else clause.replace(companion, "荟")
            if (address != null) text = text.replace(address, "伊")
            text.replace(readerAffection, "对伊天然有较高的好感")
                .replace(englishAffection, "feels a natural affinity for 伊")
        }.trim()
}
