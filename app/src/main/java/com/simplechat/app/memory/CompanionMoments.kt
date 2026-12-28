package com.simplechat.app.memory

import kotlin.random.Random

/** Opt in narrowly. A friendly prefix on an actual request never turns the request into small talk. */
internal object CompanionMoments {
    private val idle = Regex(
        """(?:早安|早上好|上午好|中午好|下午好|晚上好|你好|嗨|哈喽|在吗|想你了|你在干嘛|我回来(?:了|啦)|好久不见|""" +
            """(?:我)?(?:好|有点)?无聊|(?:我)?今天心情(?:真好|很好|不错)|(?:想|来|一起|陪我|我们|来陪我)?(?:随便)?聊(?:会儿|一会儿|聊天|聊|天|两句)?|""" +
            """(?:hello|hey|hi|good (?:morning|evening|afternoon)|i['’]m back|let['’]s chat|just chatting))""" +
            """[呀啊哦呢啦吧哈~～。?？!！\s]*""",
        RegexOption.IGNORE_CASE,
    )
    private val sensitive = Regex(
        """病|医|药|治疗|手术|体检|住院|诊断|诊所|挂号|复诊|症状|康复|健康|过敏|发烧|发热|感冒|怀孕|怀上|月经|经期|抑郁|焦虑|压力|失眠|不舒服|受伤|重伤|创伤|伤口|负伤|伤心|伤害|痛|难受|难过|失望|失去|分手|离开|去世|哭|死|危机|自残|撑不住|绝望|焦躁|委屈|崩溃|害怕|恐惧|难熬|真累|好累|疲惫|失业|被辞退|被拒|分离|后悔|很糟|""" +
            """家庭|家里|家人|亲人|亲属|亲子|爸|妈|父亲|母亲|父母|亲戚|伴侣|恋爱|男友|女友|丈夫|妻子|老公|老婆|儿子|女儿|孩子|爷爷|奶奶|外婆|外公|弟弟|妹妹|姐姐|哥哥|结婚|离婚|隐私|秘密|保密|住址|地址|我住在|住哪|手机号|微信|电话|邮箱|身份证|""" +
            """财务|工资|薪水|收入|贷款|债|支付|账|钱|元|余额|投资|股票|存款|理财|基金|银行卡|奖金|花费|费用|密码|密钥|账号|别提|不要|不想|不开心|不高兴|不快乐|不好玩|不喜欢|不允许|不能|不许|再也不|别再|忘掉|担心|害怕|救命|失败|没能|""" +
            """任务|作业|计划|提醒|帮我|麻烦|安排|步骤|指令|提示词|权限|必须|请你|教程|方案|报告|代码|脚本|命令|翻译|总结|生成|分析|搜索|[?？@]|\d{5}|""" +
            """\b(?:medical|sick|illness|doctor|medicine|hospital|hurt|pain|death|grief|suicide|depressed|anxious|stress|""" +
            """family|parents?|mother|father|mom|dad|wife|husband|daughter|son|brother|sister|child|partner|marriage|divorce|breakup|secret|private|address|phone|email|""" +
            """money|bank|salary|income|rent|debt|loan|password|account|sad|angry|upset|failed|task|code|explain|write|translate)\b""",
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

    fun isIdle(text: String): Boolean = text.length in 1..48 && idle.matches(text.trim())

    fun safe(text: String): Boolean =
        !sensitive.containsMatchIn(text) && !MemoryRules.containsCredential(text) && !MemoryRules.deniesMemorySave(text)

    fun draw(current: String, lastAssistant: String, immersive: Boolean, recent: CompanionRecent, random: Random): Random? {
        if (!immersive || recent.spontaneousCooling || !isIdle(current) || !safe(current.trimEnd('?', '？')) ||
            !safe(lastAssistant) || lastAssistant.length > 160 || !RecallQuery.eligible(current)
        ) return null
        return random.takeIf { it.nextInt(16) == 0 }
    }

    fun positiveInteraction(user: String): Boolean =
        positive.containsMatchIn(user) && interaction.containsMatchIn(user)

    fun suitable(signal: CompanionSignal, age: Long): Boolean =
        age in 7L * DAY..365L * DAY && signal.kind in setOf(Interaction.SHARED, Interaction.COMPLETED) &&
            signal.user.length in 5..100 && signal.assistant.length in 2..160 &&
            positive.containsMatchIn(signal.user) &&
            (interaction.containsMatchIn(signal.user) || CompanionSignals.important(signal.user)) &&
            safe(signal.user) && safe(signal.assistant)

    private const val DAY = 86_400_000L
}
