package com.simplechat.app.ui.chat

import com.simplechat.app.adventure.AdventureBubbleParser
import com.simplechat.app.adventure.AdventureNodeVisit
import com.simplechat.app.adventure.AdventureSegmentKind
import com.simplechat.app.adventure.YiHuiMoment
import com.simplechat.app.adventure.YiHuiStory
import com.simplechat.app.adventure.YiHuiSuggestions

internal enum class YiHuiScene {
    READING, IN_BOOK, WISH, REUNION, TO_CAFE, CAFE, TOGETHER, TO_CREEK, CREEK, SEARCH, SHELF, INVITED,
    MOUNTAIN, SUMMIT, FINISHED,
}

internal data class YiHuiReading(
    val scene: YiHuiScene,
    val entry: Int,
    val history: AdventureReplay,
    val capGiven: Boolean,
    val moments: Map<String, YiHuiMoment>,
    val rewind: Int?,
) {
    val suggestions: YiHuiSuggestions? get() {
        val last = history.lastCompletedReply ?: return null
        moments[last.id]?.suggestions?.let { return it }
        if (scene == YiHuiScene.SUMMIT && !capGiven && history.visits.lastOrNull()?.anchorMessageId == last.id) {
            return YiHuiSuggestions("流星划过之前", listOf(YiHuiStory.GIFT))
        }
        val title = when (scene) {
            YiHuiScene.WISH -> "第一场流星雨 · 伊的心愿"
            YiHuiScene.REUNION -> "再见到荟"
            YiHuiScene.CAFE -> "咖啡厅 · 窗边的老位置"
            YiHuiScene.CREEK -> "溪边"
            YiHuiScene.SHELF -> "书架上的瓶盖"
            else -> return null
        }
        val lines = AdventureBubbleParser.controls(last.content).directions
        if (lines.isEmpty()) return null
        return YiHuiSuggestions(title, if (scene == YiHuiScene.WISH) lines.take(1) else lines)
    }

    // 荟不记得倒流前的对话。伊许下的愿望和过场留给叙述者，荟真正说过的自称仍可用于相认。
    fun bookPath(path: List<UiMessage>) = when {
        scene == YiHuiScene.READING -> path
        rewind != null -> path.drop(rewind - 1)
        else -> path.drop(entry + 1)
    }

    fun spokenByHui(path: List<UiMessage>): List<String> {
        if (scene == YiHuiScene.READING) return emptyList()
        return path.drop(entry + 1).filter { it.canAdvanceAdventure() }.flatMap { message ->
            AdventureBubbleParser.parse(message.content, yiHui = true).segments.mapNotNull { line ->
                if (line.kind == AdventureSegmentKind.DIALOGUE && line.npc == null) line.text else null
            }
        }
    }

    fun entryScene(path: List<UiMessage>, actor: String, address: String?): String {
        if (scene != YiHuiScene.IN_BOOK || path.getOrNull(entry)?.id != history.lastCompletedReply?.id) return ""
        val text = AdventureBubbleParser.stripMetaTags(path[entry].content)
        return text.lines().takeLastWhile { actor !in it && (address == null || address !in it) }.joinToString("\n").trim()
    }
}

private val enteredBook = Regex("书页把你们一起卷|被卷进了?书|[\\[［]荟|你是伊[，。]|荟.{0,10}(?:看向|望着|拉住)伊")
private val seated = Regex("咖啡[馆厅店]|咖啡杯|窗边.{0,8}(?:坐下|落座|座位)|(?:坐下|落座).{0,8}窗边")
private val atWindow = Regex("坐下|落座|坐在|拉开.{0,6}椅|杯沿|杯壁|杯子|菜单|服务生|桌上|桌边|面前的咖啡")
private val peak = Regex("山顶|山巅|寺庙|寺前|寺门|檐下|山脊|石阶")
private val sky = Regex("流星|星雨|夜空|星空|星光|夜幕|星子|天幕")
private val wish = Regex("许(?:下|了|过|完|好|个|一|什么|你的|心|的){0,4}愿|闭(?:上|起)眼.{0,8}默念")
private val falling = Regex("流星.{0,8}(?:划过|滑过|落下|掠过|拖着|来了)|(?:划过|掠过|落下).{0,6}流星|第一颗.{0,4}(?:来了|亮了)")
private val rewindAtHome = Regex("(?:家中|家里|卧室|床上|日历|日期|倒退|回到).{0,24}三天|三天前.{0,12}(?:家中|家里|卧室|床上)")
private val stranger = Regex("不认识|不记得|想不起来|不认得|[你您]是[谁哪…？]|见过[吗么]")
private val stream = Regex("溪水|溪边|小溪")
private val sympathy = Regex("(?:看见|看到|看着|见到).{0,8}(?:难过|伤心|失落).{0,16}(?:难过|伤心|心疼|难受)")
private val invitation = Regex("(?:今晚|今夜|晚上).{0,24}(?:山上|山顶|寺庙|流星雨)|(?:一起|要不要).{0,12}(?:上山|寺庙|看流星)")
private val gift = Regex("送给|送你|给你(?!看|瞧|讲|说|听|展示)|归你|你(?:收着|留着|拿着|保管)|收下|交给|递给|递过去|放[进到在].{0,6}(?:手|掌)|塞[进到给]")
private val keepCap = Regex("不想送|不送|不给|不打算|不愿|先不|别送|没有送|如果|要不要|舍不得|给你看|给你瞧")

// 回忆、邀约和假设性对白都可能提到下一个地点，不能仅凭一句话替玩家换景。
private fun settingOf(text: String) = AdventureBubbleParser.parse(text, yiHui = true).segments
    .filter { it.kind == AdventureSegmentKind.NARRATION || it.kind == AdventureSegmentKind.ACTION }
    .joinToString("\n") { it.text }

/** 只读当前分支的完整来回。书签、重进、模型上下文和木牌共用同一个剧情位置。 */
internal fun readYiHui(path: List<UiMessage>): YiHuiReading {
    val book = YiHuiStory.blueprint
    val trail = mutableListOf<AdventureNodeVisit>()
    fun visit(id: String, message: UiMessage) {
        trail += requireNotNull(book.nodeById(id)).visitAt(message)
    }
    val opening = path.firstOrNull()
    if (opening?.canAdvanceAdventure() == true) visit("opening", opening)
    val oldEdition = opening?.content?.startsWith("你们手边多了一本薄薄的书。") == true
    var scene = YiHuiScene.READING
    var entry = Int.MAX_VALUE
    var firstPeak = false
    var rewind: Int? = null
    val moments = linkedMapOf<String, YiHuiMoment>()
    var capGiven = false
    var last: UiMessage? = null
    var ending: UiMessage? = null
    path.forEachExchange { index, player, reply ->
        val user = player.content.trim()
        val signals = AdventureBubbleParser.controls(reply.content).nodes
        val signal = signals.singleOrNull() ?: "wish".takeIf { signals == listOf("entered", "wish") }
        val text = AdventureBubbleParser.stripMetaTags(reply.content)
        val previous = scene
        val place by lazy(LazyThreadSafetyMode.NONE) { settingOf(text) }
        if (scene == YiHuiScene.READING && ("entered" in signals || enteredBook.containsMatchIn(text) ||
                signal == "wish" && peak.containsMatchIn(place))) {
            entry = index
            scene = YiHuiScene.IN_BOOK
        }
        // 固定轮次的旧局可能缺少落座过场，按实际选择的前一页还原咖啡厅书签。
        val route = signal?.takeIf { it == "branch_a" || it == "branch_b" }
        if (oldEdition && scene in YiHuiScene.IN_BOOK..YiHuiScene.TO_CAFE &&
            route != null && reply.model == null && last != null
        ) {
            visit("explore", requireNotNull(last))
            scene = YiHuiScene.CAFE
        }
        when (scene) {
            YiHuiScene.IN_BOOK, YiHuiScene.WISH, YiHuiScene.REUNION, YiHuiScene.TO_CAFE -> {
                // 旧局的街角重逢是本地书页，紧接的一轮结束后就有木牌，哪怕模型没写落座。
                val oldCafe = oldEdition && scene == YiHuiScene.REUNION && rewind == null && last?.model == null
                if (scene == YiHuiScene.IN_BOOK && peak.containsMatchIn(text) && peak.containsMatchIn(place)) firstPeak = true
                when {
                    scene == YiHuiScene.WISH && signal == "rewound" && reply.model == null -> {
                        rewind = index
                        scene = YiHuiScene.REUNION
                    }
                    // 旧局可能已正确演到家中或咖啡厅。不能因为早先提过许愿就把人拉回山顶。
                    oldCafe || (signal == "explore" || seated.containsMatchIn(text)) && seatedAtCafe(place, signal) -> {
                        visit("explore", reply)
                        scene = YiHuiScene.CAFE
                    }
                    scene == YiHuiScene.REUNION && (signal == "to_cafe" || stranger.containsMatchIn(text)) ->
                        scene = YiHuiScene.TO_CAFE
                    scene == YiHuiScene.IN_BOOK || scene == YiHuiScene.WISH -> {
                        if (rewindAtHome.containsMatchIn(text) && rewindAtHome.containsMatchIn(place)) scene = YiHuiScene.REUNION
                        else if (signal == "wish" || !oldEdition && firstPeak && (wish.containsMatchIn(text) ||
                                falling.containsMatchIn(text) || wish.containsMatchIn(user))) scene = YiHuiScene.WISH
                    }
                }
            }
            YiHuiScene.CAFE -> if (route != null) {
                visit(route, reply)
                scene = YiHuiScene.TOGETHER
            }
            YiHuiScene.TOGETHER, YiHuiScene.TO_CREEK, YiHuiScene.CREEK, YiHuiScene.SEARCH,
            YiHuiScene.SHELF, YiHuiScene.INVITED, YiHuiScene.MOUNTAIN -> {
                val legacy = oldEdition && "第二次约伊来到了这里" in text
                val onPeak = scene == YiHuiScene.MOUNTAIN || peak.containsMatchIn(place)
                val oldSummit = rewind == null && (signal == "core_event" || "瓶盖" in text && sky.containsMatchIn(place))
                if (legacy || onPeak && (oldSummit || falling.containsMatchIn(place) ||
                        scene == YiHuiScene.MOUNTAIN && signal == "core_event")) {
                    visit("core_event", reply)
                    scene = YiHuiScene.SUMMIT
                } else {
                    scene = nextStop(scene, signal, text, place)
                }
            }
            YiHuiScene.SUMMIT -> {
                if (gift.containsMatchIn(user) && !keepCap.containsMatchIn(user)) capGiven = true
                val outcome = when {
                    signal == "ending_a" && capGiven -> "ending_a"
                    // 只有本机确认的分支书页没有流式回复的模型标识。
                    signal == "ending_hidden" && reply.model == null -> "ending_hidden"
                    else -> null
                }
                if (outcome != null && index == path.lastIndex) {
                    visit(outcome, reply)
                    ending = reply
                    scene = YiHuiScene.FINISHED
                }
            }
            else -> Unit
        }
        if (rewind != null && scene != previous) {
            val moment = when (scene) {
                YiHuiScene.REUNION -> YiHuiStory.reunion
                YiHuiScene.TO_CAFE -> YiHuiStory.familiarPlace
                YiHuiScene.TO_CREEK -> YiHuiStory.creek
                YiHuiScene.SEARCH -> YiHuiStory.comfort
                YiHuiScene.SHELF -> YiHuiStory.bottle
                YiHuiScene.INVITED -> YiHuiStory.invitation
                else -> null
            }
            if (moment != null) moments[reply.id] = moment
        }
        last = reply
    }
    return YiHuiReading(scene, entry, AdventureReplay(trail, ending, last), capGiven, moments, rewind)
}

private fun seatedAtCafe(place: String, signal: String?): Boolean {
    val cafe = seated.containsMatchIn(place)
    val table = atWindow.containsMatchIn(place)
    return cafe && table || signal == "explore" && (cafe || table)
}

// 这些节点只给伊接上心声与可选说法，不占分支、收集进度，也不限制玩家聊多久。
private fun nextStop(scene: YiHuiScene, signal: String?, text: String, place: String): YiHuiScene = when {
    scene == YiHuiScene.INVITED && peak.containsMatchIn(place) -> YiHuiScene.MOUNTAIN
    scene == YiHuiScene.SHELF && (signal == "invite" || invitation.containsMatchIn(text)) -> YiHuiScene.INVITED
    scene < YiHuiScene.SHELF && (signal == "shelf" || "书架" in place && "瓶盖" in place) -> YiHuiScene.SHELF
    scene == YiHuiScene.CREEK && (signal == "comfort" || sympathy.containsMatchIn(text)) -> YiHuiScene.SEARCH
    scene == YiHuiScene.TOGETHER && (signal == "to_creek" || stranger.containsMatchIn(text)) -> YiHuiScene.TO_CREEK
    scene <= YiHuiScene.TO_CREEK && (signal == "creek" || stream.containsMatchIn(place)) -> YiHuiScene.CREEK
    else -> scene
}
