package com.simplechat.app.stickers

/** 内置贴纸的中英情绪、Emoji 与日常高频触发词（构建期一次性规范化进倒排桶）。 */
internal val BUILT_IN_KEYWORDS: Map<String, List<String>> = mapOf(
    "alie_hug" to listOf(
        "抱我", "🤗", "拥抱", "求抱抱", "求抱", "抱一下", "抱一个", "抱住", "抱紧", "贴贴", "安慰",
        "辛苦了", "辛苦啦", "别难过", "心疼", "暖心", "想抱", "来抱", "温暖", "撑不住",
        "hugs", "cuddle", "embrace", "comfort", "hold me", "there there", "🫂",
    ),
    "alie_happy" to listOf(
        "高兴", "快乐", "哈哈", "哈哈哈", "嘿嘿", "嘻嘻", "笑死", "好耶",
        "太好了", "真好", "愉快", "欢乐", "美滋滋", "元气", "大笑", "太棒",
        "早安", "你好", "哈喽", "生日快乐", "恭喜", "欢呼",
        "haha", "hahaha", "hehe", "lol", "lmao", "yay", "joy", "cheerful",
        "glad", "smile", "laugh", "hello", "hi", "hey", "awesome", "hooray",
        "😄", "😁", "😂", "🥳",
    ),
    "alie_pat" to listOf(
        "摸头", "摸摸", "拍拍", "顺毛", "乖乖", "好乖", "真乖", "安抚",
        "不哭", "没事的", "揉揉", "呼呼",
        "pat", "pat pat", "good job", "soothe", "gentle",
    ),
    "alie_cheer" to listOf(
        "加油呀", "打气", "冲鸭", "冲呀", "冲冲冲", "奥利给", "你可以", "你能行", "撑腰", "鼓励",
        "必胜", "好运", "努力", "拼了", "太棒了", "真棒", "好棒", "厉害", "绝了", "棒棒", "干巴爹",
        "cheer", "go for it", "you got this", "fighting", "awesome",
        "bravo", "good luck", "lets go", "let's go", "woohoo", "💪", "🎉",
    ),
    "alie_confused" to listOf(
        "困惑", "问号", "什么情况", "什么意思", "啥意思", "怎么回事", "不懂", "没懂", "不明白", "搞不懂",
        "奇怪", "迷茫", "懵了", "懵", "歪头", "为什么", "为啥", "真的吗", "啊这", "啥", "？？？", "???", "??",
        "confused", "huh", "what", "why", "weird", "strange", "wtf", "wait what", "question", "dunno", "idk", "❓",
    ),
    "alie_smug" to listOf(
        "骄傲", "哼哼", "厉害吧", "小意思", "洒洒水", "那必须", "那是当然", "那当然",
        "轻松", "拿捏", "稳了", "自信", "机智", "聪明", "夸我", "显摆",
        "proud", "heh", "ez", "easy", "nailed it", "cool", "flex", "boss", "clever", "genius", "😏", "😎",
    ),
    "alie_shy" to listOf(
        "脸红", "不好意思", "羞羞", "羞涩", "捂脸", "腼腆", "哎呀", "社恐",
        "讨厌啦", "过奖", "哪里哪里",
        "blush", "blushing", "bashful", "embarrassed", "flustered", "aww", "uwu", "😳", "🫣",
    ),
    "alie_sweat" to listOf(
        "尴尬", "无语", "擦汗", "冷汗", "出汗", "汗颜", "社死", "赔笑", "救命", "绷不住",
        "麻了", "离谱", "完蛋", "糟糕", "失策", "翻车", "挠头", "抱歉", "对不起", "头大", "emmm", "emm",
        "sweat", "sweating", "oops", "uh oh", "yikes", "cringe", "oof", "whew", "phew", "bruh", "sorry", "😅", "😰",
    ),
    "alie_sad" to listOf(
        "难过", "伤心", "呜呜", "呜呜呜", "想哭", "哭了", "大哭", "哭哭",
        "好惨", "太惨", "惨了", "泪目", "破防", "失落", "沮丧", "不开心", "不高兴", "心碎",
        "不太开心", "不太高兴", "不快乐", "高兴不起来", "开心不起来",
        "可怜", "emo", "难受", "求安慰", "郁闷", "酸了", "扎心", "蓝瘦", "嘤嘤",
        "sad", "cry", "crying", "sob", "upset", "lonely",
        "depressed", "pout", "tears", "sigh", "qaq", "😢", "😭", "🥺",
    ),
    "alie_shock" to listOf(
        "惊讶", "惊呆", "天呐", "天哪", "我的天", "卧槽", "我靠", "我天", "哇塞", "哇哦", "哇噻", "不会吧",
        "真的假的", "吓死了", "吓我一跳", "惊了", "离大谱", "居然", "竟然", "吃惊", "不可思议", "好家伙", "炸裂",
        "shock", "omg", "wow", "whoa", "surprised", "no way", "stunned", "jaw drop", "😱", "🤯", "😲",
    ),
    "alie_angry" to listOf(
        "好凶", "凶巴巴", "生气", "气死了", "气死", "好气", "讨厌", "火大",
        "抓狂", "暴躁", "烦死了", "好烦", "太烦", "烦躁", "愤怒", "咬你", "揍你", "不理你", "坏蛋", "过分", "炸毛",
        "angry", "mad", "grr", "hmph", "annoyed", "furious", "rage", "ugh", "pissed", "😡", "😠", "😤",
    ),
    "alie_love" to listOf(
        "想你", "爱你", "爱了", "好爱", "超爱", "最爱", "比心", "心动", "贴贴",
        "可爱", "好可爱", "太可爱", "么么哒", "么么", "亲亲", "星星眼",
        "表白", "喜欢你", "真甜", "甜甜", "心心", "谢谢", "谢谢你", "感谢", "多谢", "宝贝",
        "love you", "heart", "cute", "adorable", "crush", "xoxo", "kiss", "sweet", "lovely",
        "thanks", "thank you", "thx", "❤️", "❤", "🥰", "😍", "💕",
    ),
    "alie_sleepy" to listOf(
        "好困", "困了", "困死", "太困", "犯困", "睡觉", "想睡", "睡了",
        "去睡", "熬夜", "打哈欠", "哈欠", "好累", "累了", "累死",
        "休息", "歇会", "躺平", "早点睡", "午睡", "安安",
        "goodnight", "nighty", "gn", "sleepy", "tired", "sleep", "nap",
        "zzz", "yawn", "bedtime", "exhausted", "drowsy", "😴", "🥱", "🌙",
    ),
    "alie_thinking" to listOf(
        "想想", "想一下", "我想想", "想一想", "琢磨", "寻思", "考虑", "研究", "分析",
        "沉思", "思索", "小本本", "记下来", "让我想想", "让我想", "有道理", "原来如此", "细想",
        "think", "hmm", "hmmm", "wonder", "wondering", "ponder", "consider", "curious",
        "let me think", "interesting", "🤔",
    ),
    "alie_ok" to listOf(
        "好的", "好嘞", "好滴", "好哒", "没问题", "可以", "明白", "知道了",
        "了解", "点赞", "超赞", "太赞", "成交", "安排", "okok", "ojbk",
        "遵命", "行吧", "妥妥的", "搞定", "完成", "好的呢", "记住了",
        "ok", "okay", "okey", "roger", "copy", "sure", "deal", "alright", "noted",
        "done", "thumbs up", "nice", "yep", "yup", "👌", "👍",
    ),
    "alie_eat" to listOf(
        "吃饭", "开饭", "恰饭", "饿了", "好饿", "饿死",
        "好吃", "美味", "真香", "馋了", "好馋", "美食", "早饭", "早餐",
        "午饭", "午餐", "晚饭", "晚餐", "宵夜", "夜宵", "外卖",
        "奶茶", "咖啡", "火锅", "烧烤", "零食", "炫饭", "想吃", "吃什么", "吃啥", "投喂",
        "eat", "eating", "food", "hungry", "starving", "yummy", "yum",
        "delicious", "dinner", "lunch", "breakfast", "snack", "coffee", "foodie",
        "🍜", "🍚", "🍔", "☕",
    ),
    "alie_mischief" to listOf("坏笑", "搞怪", "捣蛋", "恶作剧", "prank", "mischievous", "😏"),
    "alie_silly" to listOf("笨蛋", "小笨蛋", "傻乎乎", "呆呆", "goofy", "silly goose", "🤪"),
    "alie_proud" to listOf("墨镜", "耍帅", "帅气", "酷酷", "sunglasses", "looking cool", "😎"),
    "alie_bashful" to listOf("扭捏", "不好意思", "对手指", "羞答答", "embarrassed", "shyly", "👉👈"),
    "alie_bonk" to listOf("敲脑袋", "敲一下", "敲敲头", "脑瓜崩", "head bonk", "boop", "🔨"),
    "alie_defeat" to listOf("输惨", "输了", "失败了", "一败涂地", "defeat", "i lost", "🌧️"),
    "alie_xmas_hug" to listOf("圣诞节", "圣诞快乐", "圣诞拥抱", "xmas hug", "christmas", "🎄"),
    "alie_xmas_heart" to listOf("圣诞爱心", "圣诞快乐", "圣诞节", "xmas heart", "christmas", "🎅"),
    "alie_delighted" to listOf("乐滋滋", "心里美", "喜滋滋", "美滋滋的", "delight", "bliss", "🥰"),
    "alie_salute" to listOf("敬礼", "遵命", "领命", "交给我", "包在我身上", "保证完成", "收到长官", "salute", "aye aye", "🫡"),
    "alie_flower" to listOf("送花", "献花", "递花", "送你花", "一朵花", "小花花", "雏菊", "谢谢你", "辛苦啦", "flower", "flowers", "daisy", "🌼", "🌷", "🌹", "💐"),
    "alie_yawn" to listOf("打哈欠", "哈欠", "打瞌睡", "抱枕", "枕头", "犯困", "好困", "困死了", "困困", "yawn", "yawning", "🥱"),
    "alie_peek" to listOf("探头", "偷看", "偷偷看", "偷瞄", "瞄一眼", "暗中观察", "冒泡", "peek", "peekaboo", "👀", "🫣"),
    "alie_tears" to listOf("委屈", "委屈巴巴", "委屈屈", "咬手帕", "手绢", "泪汪汪", "想哭", "呜呜呜", "抹眼泪", "tears", "sobbing", "🥹", "😭"),
    "alie_cake" to listOf("接蛋糕", "蛋糕", "差点掉了", "手忙脚乱", "有惊无险", "接住了", "好险", "cake", "close call", "🍰", "🎂"),
    "alie_boba" to listOf("奶茶", "喝奶茶", "珍珠奶茶", "吨吨", "下午茶", "来一杯", "喝一口", "嘬一口", "boba", "milk tea", "🧋"),
    "alie_facepalm" to listOf("捂脸", "笑哭", "笑死我了", "哭笑不得", "绷不住了", "尬住了", "扶额", "face palm", "🤦", "😂"),
    "alie_eyeroll" to listOf("无语", "摊手", "摊爪", "翻白眼", "白眼", "无话可说", "我真服了", "eye roll", "shrug", "🙄", "🤷"),
    "alie_sigh" to listOf("唉声叹气", "长叹", "心累", "好累啊", "累了", "叹口气", "叹了口气", "sighing", "😮‍💨"),
    "alie_nope" to listOf("达咩", "拒绝", "不行", "不可以", "不许", "才不要", "不要啦", "不约", "no way", "🙅", "🚫"),
    "alie_please" to listOf("拜托", "求求", "求你", "求啦", "好不好嘛", "好嘛好嘛", "please", "pretty please", "🙏"),
    "alie_kiss" to listOf("飞吻", "亲亲", "亲你", "亲一口", "么么", "么么哒", "啵啵", "啵唧", "mua", "kiss", "kisses", "😘", "💋"),
    "alie_clap" to listOf("鼓掌", "拍手", "拍爪", "掌声", "精彩", "太厉害了", "好棒啊", "clap", "clapping", "bravo", "👏"),
    "alie_party" to listOf("撒花", "庆祝", "恭喜", "成功了", "好消息", "礼炮", "礼花", "可喜可贺", "生日快乐", "party", "congrats", "🎉", "🎊"),
    "alie_melon" to listOf("吃瓜", "围观", "有瓜", "瓜来了", "看热闹", "八卦", "前排围观", "西瓜", "watermelon", "popcorn", "🍉", "🍿"),
    "alie_waiting" to listOf("敲碗", "等更", "催更", "坐等", "蹲一个", "蹲蹲", "后续呢", "然后呢", "快更新", "等不及了", "waiting", "🥣"),
    "alie_morning" to listOf("早安", "早上好", "早呀", "早啊", "早哇", "起床了", "咖啡", "醒醒", "morning", "coffee", "☀", "☕", "🌞"),
    "alie_typing" to listOf("打字", "敲键盘", "码字", "赶稿", "赶工", "忙着呢", "努力工作", "写代码", "加班", "开工", "typing", "coding", "⌨", "💻"),
)

// 自制表情只在本机借用同一动作的联想词。具体动作优先于泛义词（如奶茶优先于干饭）。
internal val relatedStickerWords by lazy {
    buildMap<String, List<String>> {
        fun connect(words: List<String>) {
            for (word in words) if (word.singleOrNull()?.isLetterOrDigit() != true) put(word, words)
        }
        for (sticker in AlieStickers.builtIn) {
            val words = BUILT_IN_KEYWORDS[sticker.id].orEmpty() + sticker.label + sticker.englishLabel.lowercase()
            connect(words)
        }
        connect(listOf("打招呼", "挥手", "招手", "你好", "嗨嗨", "hello", "wave", "👋"))
    }
}
