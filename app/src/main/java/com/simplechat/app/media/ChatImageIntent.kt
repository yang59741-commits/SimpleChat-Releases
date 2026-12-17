package com.simplechat.app.media

internal fun unquotedImageRequest(text: String): String = text
    .replace(Regex("```[\\s\\S]*?```"), "")
    .replace(Regex("(?m)^\\s*>.*$"), "")
    .replace(Regex("""(?<!\w)['‘][^'’\n]+['’](?!\w)|\x60[^\x60\n]*\x60|\[\[sticker:[^]]+]]"""), " ")
    .replace(Regex("[\"“「『][^\"”」』]*[\"”」』]"), "")
    .trim()
    .replaceFirst(Regex("^(?:你好|您好|嗨|哈喽|早上好|晚上好|小狼|助手)[！!，,、：:\\s]+"), "")

private fun deniesImageAction(request: String): Boolean = Regex(
    "(?:不要|别|不用|先不|不想|不需要|禁止)(?:再|帮我|给我|为我|直接)*(?:画|生图|生成|制作|做成|绘制|修改|改图|重画)|do(?:n't| not)\\s+(?:draw|generate|create|edit|modify|redraw)|without\\s+(?:generating|drawing)",
    RegexOption.IGNORE_CASE,
).containsMatchIn(request)

private fun discussesImageAction(request: String): Boolean = Regex(
    "(?:如何|怎么|怎样|能否|是否|讲解|解释|分析|讨论).{0,12}(?:画|生图|生成.{0,8}(?:图|贴纸)|绘图|修改|改图|背景)|(?:生图|生成图片|画图).{0,12}(?:功能|原理|方法|流程|教程|区别|是什么意思)|(?:how (?:to|do|can)|explain|discuss).{0,25}(?:draw|generat|creat|edit|chang)",
    RegexOption.IGNORE_CASE,
).containsMatchIn(request)

/** Whether a request refers to editing local picture content rather than a fresh generation. */
fun requestsImageEdit(text: String): Boolean {
    val request = unquotedImageRequest(text)
    if (requestsChatSticker(request)) return stickerIntent(request) == StickerIntent.EDIT
    if (deniesImageAction(request) || discussesImageAction(request)) return false
    return Regex(
        "(?:修改|改一改|重画|改图|编辑)(?:这|那|刚才|上面|图片|图像|图)|(?:把|将)(?:这张|那张|刚才的|上面的|图片|图像|图).{0,30}(?:改|换|变)|(?:参考|基于|按照|沿用)(?:这|那|刚才|上面)|(?:背景|人物|服装|风格|颜色).{0,8}(?:换成|改成|改为|换为|调整|修改)|(?:change|replace|modify|edit)\\s+(?:(?:the|this|that)\\s+)?(?:background|character|clothes|style|colou?r)|\\b(?:edit|modify|redraw)\\s+(?:this|that|the|previous)\\s+(?:image|picture|photo)",
        RegexOption.IGNORE_CASE,
    ).containsMatchIn(request)
}

/** Quoted examples and instructions to discuss a picture do not authorize a paid generation. */
fun permitsImageGeneration(text: String, hasReference: Boolean = false): Boolean {
    val request = unquotedImageRequest(text)
    if (requestsChatSticker(request)) return when (stickerIntent(request)) {
        StickerIntent.DRAW, StickerIntent.EDIT -> true
        else -> false
    }
    if (request.isBlank() || deniesImageAction(request)) return false
    if (Regex("^(?:请|帮我)?(?:按|根据|基于).{0,60}[，,：:]?\\s*(?:帮我|请|给我)?(?:画|绘制)(?:一|张|幅|个|只).+").containsMatchIn(request)) return true
    if (discussesImageAction(request)) return false
    if (hasReference && requestsImageEdit(request)) return true
    return Regex("^(?:帮我|请|给我|为我|直接|现在|再|重新)*(?:画|绘制|重画).+|^(?:please\\s+)?(?:draw|paint|render)\\s+.+|(?:帮我|请|给我|为我|直接|现在|再|重新)?(?:生成|制作).{0,16}(?:图片|图像|图|照片|海报|插画|头像|壁纸|立绘|贴纸|表情包)|(?:修改|改一改|重画|改图|编辑)(?:这|那|刚才|上面|图片|图像|图)|(?:把|将)(?:这张|那张|刚才的|上面的|图片|图像|图).{0,30}(?:改|换|变)|\\b(?:draw|paint|generate|create|render)\\s+(?:(?:me|an?|the|another)\\s+)?(?:image|picture|photo|portrait|illustration|poster|wallpaper|drawing|sticker|cat|dog)|\\b(?:edit|modify|redraw)\\s+(?:this|that|the|previous)\\s+(?:image|picture|photo)", RegexOption.IGNORE_CASE).containsMatchIn(request)
}

/**
 * 较宽松的自然对话生图/改图线索（用于非阻塞「手账确认便签卡」模式）：
 * 例：“好呀，画暖一点”、“来一张拍立得”、“做个透明贴纸”、“换个水彩画风试试”。
 * 仍严格遵守否定词拦截与讨论/教学拦截，绝不误触发。
 */
fun hasSoftImageCue(text: String, hasRecentImage: Boolean = false): Boolean {
    val request = unquotedImageRequest(text)
    if (requestsChatSticker(request)) return stickerIntent(request) != null
    if (request.isBlank() || deniesImageAction(request) || discussesImageAction(request)) return false
    if (permitsImageGeneration(text, hasRecentImage)) return true
    val generalCue = Regex(
        "(?:来一张|配一张|配张图|画出来|画一张|画一幅|绘制|画个|画成|做成贴纸|做张贴纸|透明贴纸|换张头像|新头像|手绘地图|画风试试|给几个.*(?:构图|画风|方向))|(?:make\\s+(?:a\\s+)?sticker|illustrate\\s+this|sketch\\s+this|try\\s+a\\s+different\\s+style)",
        RegexOption.IGNORE_CASE,
    ).containsMatchIn(request)
    if (generalCue) return true
    if (!hasRecentImage) return false
    return Regex(
        "(?:好呀|好的|可以|行|嗯).{0,8}(?:画|改|换|暖|亮|暗|加|去)|(?:再|稍微|把).{0,12}(?:暖一点|亮一点|暗一点|柔和|可爱|放大|换个|加上|去掉)",
        RegexOption.IGNORE_CASE,
    ).containsMatchIn(request)
}

// 只看本轮去掉引用后的用户请求。透明背景、模型自己补的提示词和已发送的 [[sticker:…]] 都不算。
private val stickerSubject = Regex(
    """表情包|贴纸|表情图|(?<!\[)\b(?:stickers?|emojis?|emotes?|emoticons?)\b(?!:)""",
    RegexOption.IGNORE_CASE,
)
private val excludedSticker = Regex(
    """(?:不要|不用|别用|无需|去掉|不含|不是|不做|取消|删除)(?:画|用|加|做成|制作|生成|原生|透明)*(?:表情|贴纸)|\b(?:no|without|remove)\s+(?:stickers?|emojis?)\b""",
    RegexOption.IGNORE_CASE,
)
private val plainExpression = Regex("""表情(?:发?给我(?:看看)?)?[吧呀哦呢吗呗啊啦嘛]*(?=$|[，。！？、,.!?：:~～\s])""")
private val otherSubject = Regex("""肖像|海报|头像|写真|照片|插画|壁纸|立绘|背景图|保持.{0,4}表情""")

internal fun requestsChatSticker(request: String): Boolean =
    !excludedSticker.containsMatchIn(request) && (stickerSubject.containsMatchIn(request) ||
        (plainExpression.containsMatchIn(request) && !otherSubject.containsMatchIn(request)))

private enum class StickerIntent { DRAW, EDIT, CONFIRM }

private val stickerDiscussion = Regex(
    """如何|怎么|怎样|教程|功能|原理|流程|多少|价格|费用|[收扣付免]费|要钱|失败|报错|没反应|触发|限制|是什么意思|提示词|""" +
        """(?:生成|画|制作|做)(?:过|了|的)|(?:表情包|贴纸|表情图).{0,8}(?:模型|用什么|在哪|要多久|支持吗|有几种)|需要什么|不成功|有问题|发(?:给我)?(?:个|一|张)|已有|现有|""" +
        """\b(?:how|tutorial|costs?|price|failed|error|feature|prompt|existing)\b""",
    RegexOption.IGNORE_CASE,
)
private val stickerEdit = Regex(
    """^(?:把|将|用|参考|基于|按照|照着|沿用)?(?:这张|那张|刚才的|上面的|图片|照片|图|这幅|这图).{0,24}(?:改|换|变|做|制|画|转|生成)|""" +
        """^(?:修改|编辑|重画)(?:这|那|刚才|上面|图)|""" +
        """^(?:turn|convert|make)\s+(?:this|that|the previous)\b.{0,25}\binto\b""",
)

/** 只接受本轮的请求句，避免把“昨天制作了表情包”等陈述交给通用生图规则。 */
private fun stickerIntent(request: String): StickerIntent? {
    if (deniesImageAction(request) || stickerDiscussion.containsMatchIn(request)) return null
    val action = request.lowercase()
        .replaceFirst(Regex("""^(?:阿烈|小狼|助手)[，,！!\s]*"""), "")
        .replaceFirst(Regex("""^(?:能否|能不能|可以|可不可以|麻烦|请问|please\s+|(?:can|could|would) you\s+)+\s*"""), "")
    val verb = action.replaceFirst(Regex("""^(?:请|帮我|给我|为我|直接|现在|再|重新|please\s+)+\s*"""), "")
    return when {
        stickerEdit.containsMatchIn(verb) -> StickerIntent.EDIT
        Regex("""^(?:按|根据|基于|照着|参考|用).{0,60}(?:画(?!风|面)|绘制|生成|制作)""").containsMatchIn(verb) -> StickerIntent.DRAW
        verb.startsWith("做") && verb != action -> StickerIntent.DRAW
        Regex("""^(?:画(?!风|面)|绘制|重画|生成|制作|(?:draw|paint|render|generate|create|make me)\b)""").containsMatchIn(verb) ->
            StickerIntent.DRAW
        Regex("""^(?:来|想要|我想(?:要|来|做|画)|整|做|出|配|换|弄|搞|(?:make|i want|i['’]d like|give me)\b)""").containsMatchIn(verb) ->
            StickerIntent.CONFIRM
        else -> null
    }
}
