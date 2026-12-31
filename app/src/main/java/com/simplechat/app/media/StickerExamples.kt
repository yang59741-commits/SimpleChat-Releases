package com.simplechat.app.media

import com.simplechat.app.ui.chat.AlieStickers

internal val nativeStickers = AlieStickers.builtIn
internal val stickerStyleIds = listOf("alie_confused", "alie_happy", "alie_cheer")

private data class Example(val id: String, val pattern: Regex, val related: List<String>)

private fun example(name: String, chinese: String, english: String, vararg related: String): Example {
    val sticker = nativeStickers.first { it.id == "alie_$name" }
    val pattern = """${sticker.label}|$chinese|(?<![a-z])(?:${sticker.englishLabel}|$english)(?![a-z])"""
    return Example(sticker.id, Regex(pattern, RegexOption.IGNORE_CASE), related.map { "alie_$it" })
}

private val examples = listOf(
    // 同一位置的命中按声明顺序保留，组合动作放在「委屈」「眨眼」等通用词之前。
    example("xmas_hug", "圣诞节拥抱", "Christmas embrace", "hug"),
    example("xmas_heart", "圣诞节比心", "Christmas love", "love"),
    example("mischief", "恶作剧", "prank", "smug"),
    example("silly", "傻乎乎", "goofy", "sweat"),
    example("proud", "墨镜", "sunglasses", "smug"),
    example("bashful", "不好意思", "embarrassed", "shy"),
    example("bonk", "敲脑袋", "head bonk", "angry"),
    example("defeat", "败北", "defeat", "sad"),
    example("delighted", "美滋滋", "delight", "love"),
    example("salute", "(?:眨眼睛?[并再地]?)?敬礼", "salut(?:e[sd]?|ing)", "ok"),
    example("flower", "送花|献花|递花|送你花|送你一束花", "(?:give|giving|offer|offering) (?:a )?flowers?", "love"),
    example("yawn", "抱[着住]?(?:抱枕|枕头|枕)打了?个?哈欠", "yawn(?:s|ing)? (?:while )?hugging a pillow", "sleepy"),
    example("peek", "探头|偷看|偷偷看", "peek(?:s|ed)?", "shy"),
    example("tears", "(?:委屈地?)?咬着?手帕", "bit(?:e|ing) (?:a |the )?handkerchief", "sad"),
    example("cake", "接住?了?(?:一块|一个|掉下来的)?蛋糕", "catch(?:es|ing)? (?:a |the )?cake", "eat"),
    example("boba", "奶茶", "boba|milk tea", "eat"),
    example("facepalm", "捂着?脸笑哭|捂脸大笑|扶额", "face[- ]?palm(?:s|ing)?", "shy"),
    example("eyeroll", "翻白眼|摊爪|摊手", "eye[- ]?rolling|roll(?:s|ing)? (?:his|her|their) eyes", "sweat"),
    example("sigh", "叹了?口气|唉声叹气", "sigh(?:s|ed|ing)", "sad"),
    example("nope", "双爪交叉|交叉双爪|摆手拒绝", "cross(?:es|ing)? (?:both )?paws in an x", "angry"),
    example("please", "合爪|双爪合十|双手合十", "pleading|paws pressed together", "tears"),
    example("kiss", "飞吻", "blow(?:s|ing)? (?:a kiss|kisses)", "love"),
    example("clap", "拍手|拍爪", "clap(?:s|ping|ped)?|applaud(?:s|ing)?", "ok"),
    example("party", "撒花|撒彩纸|抛彩纸", "throw(?:s|ing)? streamers", "clap"),
    example("melon", "吃瓜|吃西瓜", "eat(?:s|ing)? (?:a )?(?:water)?melon", "eat"),
    example("waiting", "敲碗|催更", "waiting eagerly|tapping (?:a|the) bowl", "thinking"),
    example("morning", "早安|早上好|喝咖啡", "morning coffee|sipping coffee", "yawn"),
    example("typing", "打字|敲键盘", "typing|typ(?:e|es) (?:on )?a keyboard", "thinking"),
    example("hug", "拥抱|抱一抱|抱住|抱一下|贴贴", "hugs|hugging|embrace", "pat"),
    example("happy", "高兴|大笑|挥手|招手|打招呼", "wave[sd]?|waving|laughing", "ok", "hug"),
    example("pat", "摸头|顺毛|安抚", "pat|patting", "hug"),
    example("cheer", "打气|鼓励|举爪", "cheer|encourage", "ok", "smug"),
    example("confused", "困惑|疑问|歪头", "confused|confusion", "thinking", "sweat"),
    example("smug", "骄傲|抱臂", "proud", "ok"),
    example("shy", "脸红|害臊|捂脸", "blush(?:ing|es)?", "sweat"),
    example("sweat", "尴尬|挠头", "sweat(?:ing)?", "shy"),
    example("sad", "难过|伤心|哭|泪|不开心", "sad(?:ness)?|unhappy|cry(?:ing)?|cries", "hug"),
    example("shock", "惊讶|惊呆|吓一跳", "shock|surpris(?:e[sd]?|ing)", "sweat"),
    example("angry", "生气|气鼓鼓|愤怒|鼓腮", "angry|furious", "shock"),
    example("love", "比心|爱心|爱你|心心", "heart[s]?|loving", "shy"),
    example("sleepy", "困(?!惑|难)|睡|哈欠", "sleep(?:y|ing)?|yawn(?:s|ing)?", "thinking"),
    example("thinking", "琢磨|托腮", "think|pondering", "sweat"),
    example("ok", "点赞|眨眼|竖起大拇指", "ok(?:ay)?|thumbs up|wink(?:ing)?", "smug"),
    example("eat", "吃饭|好饿|饿了|捧碗", "hungry|eat(?:ing)?", "love"),
)

internal fun stickerExampleIds(request: String, room: Int): List<String> {
    if (room <= 1) return stickerStyleIds.take(room)
    val hits = examples.mapNotNull { example ->
        example.pattern.find(request)?.let { it.range.first to example }
    }.sortedBy { it.first }.map { it.second }
    // 仅够两三张时也要保留清晰的睁眼正脸和最匹配的动作。
    if (room <= stickerStyleIds.size) {
        val closest = hits.firstOrNull()?.id
        return (listOfNotNull(stickerStyleIds.first(), closest) + stickerStyleIds).distinct().take(room)
    }
    val candidates = hits.map { it.id } + hits.flatMap { it.related } + listOf("alie_thinking", "alie_hug")
    return (stickerStyleIds + candidates).distinct().take(minOf(room, stickerStyleIds.size + 2))
}
