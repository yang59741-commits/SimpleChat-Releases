package com.simplechat.app.ui.chat

import com.simplechat.app.memory.MemoryRules

private const val REQUEST_WEB_LOOKUP =
    """(?:请|麻烦|能否|能不能|可以)?\s*(?:帮我|替我|为我|给我)?\s*(?:使用|用|通过)?\s*""" +
        """(?:联网|上网|在?网上|网络|在线|网页)\s*(?:搜索(?:查(?:询)?(?=一下|下))?|检索|查一查|查询|查查?|搜一搜|搜搜?)(?:一下|下)?"""
private val lookupAtStart = Regex(
    """^(?:$REQUEST_WEB_LOOKUP\s*[：:，,]?|(?:(?:would|can|could) you )?(?:please )?search (?:online|the web|the internet) for )""",
    RegexOption.IGNORE_CASE,
)
private val lookupAtEnd = Regex("""[，,。？?！!]\s*$REQUEST_WEB_LOOKUP(?:吗|吧)?$""")

private val privateOrCompoundQuery = Regex(
    """[，,；;。?!！？“”‘’「」『』"`@]|^'|'$|\.\s|://|www\.|[a-z0-9-]+\.[a-z]{2,}|(?:\d[ -]?){10,}|""" +
        """身份证|住址|账号|银行卡|手机号|验证码|密码|密钥|我(?:的|们|刚才|之前|和你)|(?:历史|聊天|对话)(?:消息|记录)|记忆[中库里]|""" +
        """\b(?:my|chat history|password|api[ _-]?key|token)\b""",
    RegexOption.IGNORE_CASE,
)
private val ambiguousLookup = Regex(
    """^(?:的?(?:功能|设置|开关|配置|原理|意思|收费|费用|报错|失败)|是(?:什么|啥|不是)|""" +
        """(?:如何|为什么|怎么)(?:用|使用|开启|关闭|配置|失败|不能|没有|报错)|(?:禁止|别|不要|不用|无需).*(?:联网|查|搜)|""" +
        """(?:上面|刚才|这个?|那个?)的?(?:内容|问题|消息|件事)?[吗吧呢]?$|(?:试试|看看|可以吗|[啊呢吧吗]+|this|that|it)$)""",
    RegexOption.IGNORE_CASE,
)

/** 只接受能从单行命令直接分离出的短主题，不把对话或引用当作外部检索词。 */
internal fun explicitWebSearchQuery(text: String): String? {
    if (text.length > 160 || text.any { it.isISOControl() || it == '\u2028' || it == '\u2029' }) return null
    val line = text.trim().trimEnd { it in ".。！？!?" }.trimEnd()
    val command = lookupAtStart.find(line) ?: lookupAtEnd.find(line) ?: return null
    val query = line.removeRange(command.range).trim()
    if (query.length !in 2..96 || query.none(Char::isLetterOrDigit)) return null
    if (privateOrCompoundQuery.containsMatchIn(query) || ambiguousLookup.containsMatchIn(query)) return null
    return query.takeUnless(MemoryRules::containsCredential)
}
