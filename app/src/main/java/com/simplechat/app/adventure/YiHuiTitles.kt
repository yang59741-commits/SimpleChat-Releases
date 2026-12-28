package com.simplechat.app.adventure

import com.simplechat.app.memory.MemoryRules

/** 只解析有明确方向的称呼。用户称呼同行者、用户自己的自称都不能反过来用。 */
internal class YiHuiTitles(actor: String) {
    private val companion = if (actor.isBlank()) "(?:你|助手|AI)" else "(?:你|助手|AI|${Regex.escape(actor)})"
    private val request = "(?:(?:用户|我)(?:希望|要求|让|请|约定|规定)|请)"
    private val habit = "(?:平时|以后|今后|一直|通常|习惯|习惯于|日常|专门|可以|要|都|会|只)"
    private val name = """\s*[「“‘"']?([\p{L}\d·_-]{1,12}?)[」”’"']?\s*(?:就好|即可|吧)?"""
    private val address = Regex(
        "(?:(?:$request)?(?:$companion)?$habit{0,2}(?:叫|称呼?)(?:我|用户)为?|" +
            "用户希望被称呼?为|用户的?(?:名字|称呼|昵称|姓名)[：:是为])$name",
    )
    private val context = "(?:在(?:用户|我)面前|对(?:用户|我)|(?:在)?[跟和与](?:用户|我)(?:聊天|对话|交流|说话)时)"
    private val agreement = "(?:$request$companion|请|(?:用户[和与]$companion|$companion[和与]用户|我们)(?:约定|说好)由?$companion|" +
        "$companion$context|(?:以后|今后)你|你(?:以后|今后|要))$habit{0,2}$context?(?:改为|统一)?"
    private val self = Regex("${agreement}(?:自称[是为：:]?|称呼?自己为|的自称[是为：:])$name")
    private val assigned = Regex("(?:用户|我)(?:给|为)$companion(?:指定|取|定|规定)?的(?:专属)?自称[是为：:]$name")
    private val useAsSelf = Regex(
        "${agreement}(?:使用|用|以)" +
            """[「“‘"']?([\p{L}\d·_-]{1,12})[」”’"']?(?:作?为|当作|来)?自称""",
    )

    fun addressIn(text: String): String? {
        if (text.none { it in "称叫名" }) return null
        return clauses(text).firstNotNullOfOrNull { match(address, it) }
    }

    fun disqualifies(text: String): Boolean = "自称" in text && unsuitable.containsMatchIn(text)

    fun selfIn(text: String): String? {
        if ("自称" !in text && "称自己" !in text && "称呼自己" !in text) return null
        return clauses(text).firstNotNullOfOrNull {
            match(self, it) ?: match(useAsSelf, it) ?: match(assigned, it)
        }
    }

    private fun match(pattern: Regex, clause: String): String? =
        pattern.matchEntire(clause)?.groupValues?.get(1)?.takeUnless {
            it in generic || MemoryRules.containsCredential(it)
        }

    private fun clauses(text: String) = text.splitToSequence(sentenceBreak)
        .filterNot { unsuitable.containsMatchIn(it) }
        .flatMap { it.splitToSequence('，', ',', '、') }.map { it.trim() }

    companion object {
        private val generic = setOf("自己", "用户", "对方", "你", "我", "他", "她", "它", "我们", "本人", "伊", "荟", "助手", "AI")
        private val sentenceBreak = Regex("""[。！!；;\r\n]""")
        private val unsuitable = Regex("临时|这次|本次|今天|仅限|偶尔|玩笑|假如|如果|扮演|奇遇|剧情|台词|例子|例如|不要|不再|不用|取消|否认|没有|从未|禁止|别再|[？?]")

        // 必须实际拿它作主语，排除转述、引用、称呼对方及普通词的子串。
        private val speechBreak = Regex("""[，,。！？!?；;、\s]+""")
        private val predicate = Regex("^(?:来|去|先|陪|替|帮|给|带|想|会|能|愿|要|可以|可没|还|也|就|正|刚才|刚刚|已经|一直|在|是|有|不|没|记得|知道|明白|答应|保证|相信|觉得|看|听|说|读|等|请|可否|的)")
        fun usedIn(title: String, spoken: List<String>): Boolean = spoken.any { line ->
            title in line && line.none { it in "“”「」‘’\"【】[]" } &&
                line.splitToSequence(speechBreak).any {
                    it.startsWith(title) && predicate.containsMatchIn(it.drop(title.length).trimStart('…', '.'))
                }
        }
    }
}
