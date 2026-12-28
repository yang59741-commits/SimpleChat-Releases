package com.simplechat.app.ui.chat

import com.simplechat.app.adventure.AdventureBubbleParser
import com.simplechat.app.adventure.AdventureOption
import com.simplechat.app.adventure.YiHuiMemory
import com.simplechat.app.adventure.YiHuiStory
import com.simplechat.app.db.CompactionEntity
import com.simplechat.app.memory.MemoryEntry
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.memory.WarehouseEntry
import com.simplechat.app.net.ModelInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YiHuiPlayTest {
    private val book = YiHuiStory.blueprint
    private val actor = "小鹿"
    private val clue = YiHuiMemory("阿沐", "“还记得吗？我们那晚一起在桥边放过一盏小船灯。”", "在下")
    private val path = mutableListOf(UiMessage("opening", MessageRole.ASSISTANT, "[小鹿捧着《回忆》。]\n“阿沐，来看。”"))
    private val reading get() = readYiHui(path)

    private fun answer(text: String, reply: String, status: MessageStatus = MessageStatus.DONE) {
        val user = UiMessage("u${path.size}", MessageRole.USER, text, parentId = path.last().id)
        path += user
        path += UiMessage("a${path.size}", MessageRole.ASSISTANT, reply, status = status, parentId = user.id)
    }

    private fun enter() = answer("一起翻页吧。", "字迹漾开。你是伊，荟站在操场边。\n[NODE:entered]")
    private fun seat() = answer("去窗边吧。", "你们在咖啡馆的老位置坐下。\n[NODE:explore]")
    private fun pick(option: AdventureOption) = answer(option.text, "“在下愿意。”\n[NODE:${option.nodeId}]")
    private fun peak() = answer("去看星星吧。", "山顶的风吹过，夜空划过一道流星。伊手心的瓶盖还有余温。\n[NODE:core_event]")

    private fun firstMeteor() {
        answer("翻过去。", "旁白：山顶寺庙的檐下，荟的手暖暖的。\n伊，你的手怎么这么凉。\n[NODE:entered]")
        assertNull(reading.suggestions)
        answer("看到星星了。", "[荟抬手指向第一颗流星。]\n伊，许个愿吧！\n【伊选：要是从这次牵手重新开始，荟还会喜欢我吗？】\n[NODE:wish]")
    }

    private fun makeWish() {
        firstMeteor()
        val line = requireNotNull(reading.suggestions).lines.single()
        assertTrue("牵手" in line)
        assertNull(reading.choice(clue))
        val option = requireNotNull(reading.pageForInput(line))
        val page = requireNotNull(yiHuiPageText(option, "请问您是哪位？\n【伊选：是伊啊，你看看我。】\n[NODE:ending_hidden]"))
        answer(line, page)
        assertEquals(YiHuiScene.REUNION, reading.scene)
        assertEquals(listOf("是伊啊，你看看我。"), reading.suggestions?.lines)
        assertNull(reading.history.terminalReply)
        assertEquals(listOf("rewound"), AdventureBubbleParser.controls(page).nodes)
        assertEquals(listOf(line, page), reading.bookPath(path).map { it.content })
    }

    @Test fun theWishRewindsAsYiBeforeHuiMeetsAStrangerAndNeverBecomesHisSpeech() {
        makeWish()
        val page = AdventureBubbleParser.parse(path.last().content, yiHui = true).segments
        val scene = page.first().text
        val order = listOf("我爱你", "情感伊始，回忆之初。", "自家", "三天", "陌生人").map { scene.indexOf(it) }
        assertTrue(order.all { it >= 0 } && order.zipWithNext().all { (a, b) -> a < b })
        assertEquals("请问您是哪位？", page.last().text)
        assertEquals(listOf("伊，许个愿吧！", "请问您是哪位？"), reading.spokenByHui(path))
        assertFalse(AdventureBubbleParser.stripMetaTags(path.last().content).contains("看看我"))
        val prompt = yiHuiPrompt(actor, "", reading, clue)
        assertTrue("倒流已经发生" in prompt && reading.moments.getValue(path.last().id).thought in prompt)
    }

    @Test fun unmarkedMountainWishFromOldRunCanStillRejoinTheStoryWithoutRewritingHistory() {
        answer("接着读。", "[再睁眼，是山顶。寺庙檐下的风铃轻轻响。]\n伊，你的手怎么这么凉。\n流星雨还要一会儿才到。在下刚才许了个愿。\n[NODE:entered]")
        answer("我也许了。", "[山风和流星都还在。]\n您是哪位？")
        assertEquals(YiHuiScene.WISH, reading.scene)
        assertNull(reading.choice(clue))
        assertNull(reading.pageForInput("先不许愿，陪我看看星星。"))
        assertNull(reading.pageForInput("你许了什么愿？"))
        assertEquals("rewound", reading.pageForInput("我已经许完了，以后要和你一直在一起。")?.nodeId)
        answer("怎么了？", "旁白：我在家中醒来，日历倒退了三天。")
        assertEquals(YiHuiScene.REUNION, reading.scene)
        assertNull(reading.pageForInput(YiHuiStory.WISH))
        seat()
        assertEquals(YiHuiStory.cafe, reading.choice(clue))
    }

    @Test fun aFreeRunConnectsTheCluesAndTheSecondInvitationBeforeTheFinalDecision() {
        makeWish()
        answer("我是伊。", "在下不记得了。你愿意讲讲吗？\n[NODE:to_cafe]")
        assertTrue("咖啡厅" in requireNotNull(reading.suggestions).lines.single())
        assertNull(reading.choice(clue))
        answer("再等等。", "“那就慢慢走。”\n[NODE:to_cafe]")
        assertNull(reading.suggestions)
        answer("去咖啡厅吧。", "旁白：我们在咖啡厅窗边坐下。\n【伊选：以前你总点热可可。】\n【伊选：现在想喝点什么？】\n[NODE:explore]")
        assertEquals(YiHuiScene.CAFE, reading.scene)
        assertNull(reading.choice(clue))
        assertEquals("branch_a", reading.pageForInput("以前你总点热可可。")?.nodeId)
        assertEquals("branch_b", reading.pageForInput("现在想喝点什么？")?.nodeId)
        assertNull(reading.pageForInput("我想知道今天的你想吃什么。"))
        answer("我想知道今天的你想吃什么。", "“我想吃蛋糕。”\n[NODE:branch_b]")
        path[path.lastIndex] = path.last().copy(model = "fixture")
        assertEquals("branch_b", reading.history.visits.last().nodeId)
        answer("这里熟悉吗？", "在下还是想不起来。明天可以再见吗？\n[NODE:to_creek]")
        assertEquals(YiHuiStory.creek, reading.moments[path.last().id])
        answer("好，去小溪边。", "旁白：第二天，我们站在溪边。\n【伊选：这次，换我先说喜欢你。】\n[NODE:creek]")
        assertEquals("这次，换我先说喜欢你。", reading.suggestions?.lines?.single())
        answer("你想起来了？", "“没有。只是你难过，我也会难过。”\n[NODE:comfort]")
        answer("再找找。", "旁白：第三天，我睡迟了，瞥见书架上的瓶盖。\n【伊选：你看，背面还有字。】\n[NODE:shelf]")
        assertEquals("你看，背面还有字。", reading.suggestions?.lines?.single())
        answer("有印象吗？", "[荟抱紧了伊。]\n今晚一起去山顶看流星雨，好吗？\n[NODE:invite]")
        assertEquals(YiHuiScene.INVITED, reading.scene)
        assertEquals(listOf(YiHuiStory.reunion, YiHuiStory.familiarPlace, YiHuiStory.creek,
            YiHuiStory.comfort, YiHuiStory.bottle, YiHuiStory.invitation), reading.moments.values.toList())
        assertTrue("答案" in reading.moments.values.last().thought)
        answer("走吧。", "旁白：夜色渐深，到了山顶，瓶盖在我手里。\n“以前的我，是什么样的？”")
        assertEquals(YiHuiScene.MOUNTAIN, reading.scene)
        assertNull(reading.choice(clue))
        answer("你总说自己不爱甜食。", "旁白：一颗流星划过天边。\n[NODE:core_event]")
        assertEquals(YiHuiStory.summit(clue), reading.choice(clue))
        assertEquals(listOf(YiHuiStory.GIFT), reading.suggestions?.lines)
        assertEquals(listOf("opening", "explore", "branch_b", "core_event"), reading.history.visits.map { it.nodeId })
        assertEquals(reading, readYiHui(path.toList()))
    }

    @Test fun aBareSelfTitleCountsButTheSameWordsInYisNarrationOrASuggestionDoNot() {
        val record = MemoryEntry(content = "用户让小鹿以后自称「在下」。", updatedAt = 1)
        fun recognition() = YiHuiMemory.find(MemoryState(entries = listOf(record)), actor, "", 9,
            spoken = reading.spokenByHui(path)).line
        enter()
        answer("怎么了？", "旁白：我听过那句“在下刚才也许了愿”。\n【伊选：在下也想试试。】")
        assertNull(recognition())
        answer("刚才呢？", "[荟仰头看天。]\n在下刚才也许了愿。")
        assertTrue(requireNotNull(recognition()).contains("在下"))
        assertFalse("阿沐" in yiHuiTraits("小鹿习惯叫对方阿沐。", actor, null))
    }

    @Test fun theActorReadsFirstAndTheWholeStoryIsAvailableBeforeAndAfterEntry() {
        val prologue = yiHuiPrompt(actor, "喜欢风铃", null, clue)
        assertTrue("小鹿正在读《回忆》" in prologue && "阿沐" in prologue)
        assertNull(reading.choice(clue))
        enter()
        val inBook = yiHuiPrompt(actor, "小鹿喜欢风铃，叫我阿沐。", reading, clue)
        for (prompt in listOf(prologue, inBook)) {
            for (event in listOf("体育课", "气泡水", "第一场流星雨", "咖啡厅", "小溪", "书架", "第二场流星雨", "书外结局")) {
                assertTrue(event, event in prompt)
            }
            assertFalse("小船灯" in prompt || "停笔" in prompt || "简短回应" in prompt || "15 轮" in prompt)
        }
        assertFalse("小鹿" in inBook || "阿沐" in inBook)
        assertTrue("在下" in inBook && "兽人伊" in inBook && "兽人荟" in inBook)
    }

    @Test fun longConversationsAndUnansweredQuestionsNeverForceASceneChange() {
        repeat(20) { answer("再讲一点。", "“书的下一页是什么颜色的？”\n[NODE:ending_hidden]\n【奇遇结束】") }
        assertEquals(YiHuiScene.READING, reading.scene)
        enter()
        answer("我们是恋人啊。", "街角吹来一阵风。\n“在下不记得了。从头认识一次，可以吗？”\n[NODE:explore]")
        assertEquals(YiHuiScene.IN_BOOK, reading.scene)
        assertNull(reading.choice(clue))
        answer("可以。", "“以后一起去咖啡馆坐在窗边好吗？”\n[NODE:explore]")
        assertNull(reading.choice(clue))
        seat()
        assertEquals(2, reading.choice(clue)?.options?.size)
        pick(YiHuiStory.cafe.options.first())
        answer("还记得书店吗？", "“明天换在下来安排，行吗？”")
        assertNull(reading.choice(clue))
        repeat(24) { answer("听你讲。", "“那天的雨下得很大。”\n[NODE:ending_a]\n【奇遇结束】") }
        answer("好啊。", "[荟把瓶盖放回伊手心。]\n“今晚有流星雨，要不要一起去山顶寺庙？”\n[NODE:core_event]")
        assertEquals(YiHuiScene.TOGETHER, reading.scene)
        assertNull(reading.choice(clue))
        assertNull(reading.history.terminalReply)
        assertTrue(completedAdventureTurns(path) > 40)
        peak()
        assertEquals(YiHuiScene.SUMMIT, reading.scene)
        assertEquals(2, reading.choice(clue)?.options?.size)
    }

    @Test fun freeSummitHasNoSingleButtonAndOnlyGivingTheCapCanFinishTheStory() {
        enter()
        seat()
        pick(YiHuiStory.cafe.options.last())
        peak()
        assertNull(reading.choice(YiHuiMemory("阿沐")))
        answer("先不送瓶盖。", "“那就再坐一会。”\n[NODE:ending_a]")
        assertNull(reading.history.terminalReply)
        answer("这个送给你。", "“你一直这么宝贝它，怎么舍得了？”")
        assertNull(reading.history.terminalReply)
        assertNull(reading.choice(clue))
        assertTrue("已经送出" in yiHuiPrompt(actor, "", reading, clue))
        answer("本来就是因为你才留着的。", "“在下还等着那瓶气泡水呢。”\n[NODE:ending_a]")
        assertEquals(path.last(), reading.history.terminalReply)
        assertEquals("ending_a", reading.history.visits.last().nodeId)
    }

    @Test fun theFirstInBookResponseCanAnswerTheLastLineWithoutTakingDailyNamesAlong() {
        answer("翻开吧。", "[小鹿牵住阿沐。]\n[荟眨眨眼。]\n“伊，你许了什么愿？”\n[NODE:entered]")
        val scene = reading.entryScene(path, actor, "阿沐")
        assertEquals("[荟眨眨眼。]\n“伊，你许了什么愿？”", scene)
        assertTrue(scene in yiHuiPrompt(actor, "", reading, clue, arrival = scene))
        answer("我想再认识你。", "“好啊。”")
        assertEquals("", reading.entryScene(path, actor, "阿沐"))
    }

    @Test fun aFreeReplyCannotGrantTheHiddenEnding() {
        enter()
        seat()
        pick(YiHuiStory.cafe.options.first())
        peak()
        answer("“还记得吗？我们一起约好了。”", "“我记得。”\n[NODE:ending_hidden]")
        path[path.lastIndex] = path.last().copy(model = "fixture")
        assertEquals(YiHuiScene.SUMMIT, reading.scene)
        assertNull(reading.history.terminalReply)
    }

    @Test fun aGiftCanBeSpokenOrActedAndShowingItDoesNotCount() {
        enter()
        seat()
        pick(YiHuiStory.cafe.options.last())
        peak()
        val summit = path.toList()
        val end = "“那瓶气泡水呢？”\n[NODE:ending_a]"
        for (line in listOf("这个给你。", "以后归你啦", "你留着吧。", "[把那枚瓶盖轻轻放进荟的掌心]")) {
            answer(line, end)
            assertEquals(line, YiHuiScene.FINISHED, reading.scene)
            path.clear()
            path.addAll(summit)
        }
        for (line in listOf("给你看一眼。", "我还不想送给你。", "你记得这个瓶盖吗？")) {
            answer(line, end)
            assertEquals(line, YiHuiScene.SUMMIT, reading.scene)
            assertFalse(reading.capGiven)
        }
    }

    @Test fun aConfirmedSelfTitleInTheArchiveCountsOnlyIfHuiActuallySaidItInTheBook() {
        val record = MemoryEntry(content = "用户让小鹿以后自称「在下」。", updatedAt = 1)
        fun match() = YiHuiMemory.find(MemoryState(), actor, "", 9,
            warehouse = listOf(WarehouseEntry(record, 3)), spoken = reading.spokenByHui(path))
        answer("一起读吗？", "“在下当然愿意。”")
        enter()
        answer("在下知道。", "(在下也很难过。)\n[荟低下头。]")
        assertNull(match().line)
        answer("没关系。", "“在下想听你说。”", MessageStatus.STOPPED)
        assertNull(match().line)
        answer("没关系。", "“在下知道你不会编这种话。”")
        assertTrue(requireNotNull(match().line).contains("在下"))
        assertNull(match().address)
        seat()
        pick(YiHuiStory.cafe.options.last())
        peak()
        val option = requireNotNull(reading.choice(match())).options.last()
        assertFalse("隐藏" in option.text)
        val prompt = yiHuiPrompt(actor, "", reading, match(), option)
        assertTrue(actor in prompt && "不臆造昵称" in prompt)
        pick(option)
        assertEquals("ending_hidden", reading.history.visits.last().nodeId)
    }

    @Test fun bothRoutesCanBeReplayedAndOnlyTheChosenRecognitionRestoresNames() {
        enter()
        seat()
        val fork = path.toList()
        for (branch in YiHuiStory.cafe.options) {
            path.clear()
            path.addAll(fork)
            pick(branch)
            peak()
            val summit = path.toList()
            for (choice in requireNotNull(reading.choice(clue)).options) {
                val prompt = yiHuiPrompt(actor, "叫我阿沐。", reading, clue, choice)
                assertEquals(choice.nodeId == "ending_hidden", actor in prompt && "阿沐" in prompt)
                pick(choice)
                val result = replayAdventure(book, path)
                assertEquals(listOf("opening", "explore", branch.nodeId, "core_event", choice.nodeId), result.visits.map { it.nodeId })
                assertEquals(path.last(), result.terminalReply)
                assertFalse("NODE:" in AdventureBubbleParser.stripMetaTags(path.last().content))
                path.clear()
                path.addAll(summit)
            }
        }
    }

    @Test fun oldBookWithoutACafeTransitionKeepsItsRealBranchAndEnding() {
        path[0] = path[0].copy(content = "你们手边多了一本薄薄的书。")
        answer("和身边的人一起翻页", "一阵失重。书页把你们一起卷了进去。")
        answer("我们是情侣啊。", "“从头认识一次，可以吗？”")
        val anchor = path.last().id
        answer("“荟，先说说你现在怎么想吧。”", "“明天也见面，好吗？”\n[NODE:branch_b]")
        answer("趁天还亮，和荟慢慢走上去", "荟还没想起来，却已经第二次约伊来到了这里。")
        assertEquals(anchor, reading.history.visits[1].anchorMessageId)
        answer(YiHuiStory.GIFT, "“你还是那个伊，我还是那个荟。”\n[NODE:ending_a]")
        assertEquals(listOf("opening", "explore", "branch_b", "core_event", "ending_a"), reading.history.visits.map { it.nodeId })
        assertEquals(path.last(), reading.history.terminalReply)
    }

    @Test fun fixedEditionCafeBookmarkSurvivesAnImplicitArrivalAfterTheOldRewindPage() {
        path[0] = path[0].copy(content = "你们手边多了一本薄薄的书。封面上只有两个烫银的小字，回忆。")
        answer("和身边的人一起翻页", "一阵失重。书页把你们一起卷了进去。\n[荟轻轻碰了碰伊的手。]\n“伊，快许愿。”")
        answer("牵住荟的手，说「我爱你」",
            "再睁眼，伊已经回到家中。日历往回翻了三天。\n第一天，熟悉的街角。\n“对，我叫荟。请问……我们见过吗？”")
        assertEquals(YiHuiScene.REUNION, reading.scene)
        answer("走吧。", "“我还是想不起来。我们坐下来慢慢聊，好吗？”")
        val bookmark = path.last().id
        assertEquals(YiHuiStory.cafe, reading.choice(clue))
        answer("说起从前两人在这里的经历", "“可我还想跟你多待一会儿。明天也见面，好吗？”\n[NODE:branch_a]")
        answer("入夜再走，沿着石灯上山", "荟还没想起来，却已经第二次约伊来到了这里。")
        answer(YiHuiStory.GIFT, "“那瓶气泡水呢？”\n[NODE:ending_a]")
        val replay = replayAdventure(book, path)
        assertEquals(bookmark, replay.visits.single { it.nodeId == "explore" }.anchorMessageId)
        assertEquals(listOf("opening", "explore", "branch_a", "core_event", "ending_a"), replay.visits.map { it.nodeId })
        assertEquals(path.last(), replay.terminalReply)
    }

    @Test fun failedRepliesDontShiftTheEntryOrExposeThePrologueInRecaps() {
        answer("再读一段。", "[荟回头。]\n[NODE:entered]", MessageStatus.ERROR)
        assertEquals(YiHuiScene.READING, reading.scene)
        val before = path.last().id
        enter()
        answer("等等我。", "“好。”")
        val history = ReplyHistory("story", reading.bookPath(path), "next")
        assertEquals("等等我。", history.ancestors.first().content)
        assertFalse(history.ancestors.any { actor in it.content || "阿沐" in it.content })
        val old = CompactionEntity("before", "story", before, "小鹿和阿沐在看书", 1, 1)
        assertNull(history.activeCompaction(listOf(old)))
        val later = old.copy(throughMessageId = path.last().id, summary = "伊许了愿。")
        assertEquals(later, history.activeCompaction(listOf(old, later)))
    }

    @Test fun bookKeepsPersonalityFromEveryActiveSourceButSoftensLoveOnlyInsideTheBook() {
        val settings = ConversationSettings(
            model = ModelInfo("test"),
            globalSystemPrompt = "你是小鹿，心思细腻，非常喜欢用户。叫我阿沐。",
            defaultPreferences = "用短句回答，喜欢开玩笑。",
            enabledPresetIds = listOf("active"),
            systemPrompt = "紧张时会转笔。你是用户的恋人，深爱着阿沐。",
        )
        val presets = listOf(
            Preset("active", "性格", "说话慢半拍，热爱音乐，爱用户。"),
            Preset("inactive", "其他", "说话像播音员。"),
        )
        val original = settings.composedSystemPrompt(presets)
        val persona = AdventureStory.persona(actor, original)
        enter()
        for (stage in listOf(YiHuiScene.IN_BOOK, YiHuiScene.REUNION, YiHuiScene.SUMMIT)) {
            val prompt = yiHuiPrompt(actor, original, reading.copy(scene = stage), clue)
            for (trait in listOf("心思细腻", "用短句回答", "喜欢开玩笑", "说话慢半拍", "热爱音乐", "紧张时会转笔")) {
                assertTrue(trait, trait in prompt)
            }
            for (daily in listOf("小鹿", "阿沐", "叫我", "用户的恋人", "非常喜欢用户", "爱用户", "深爱着伊", "播音员")) {
                assertFalse(daily, daily in prompt)
            }
            assertTrue("天然对伊有比较高的好感" in prompt)
            assertTrue("不能默认已经相爱" in prompt)
        }
        val before = yiHuiPrompt(actor, original, null, clue)
        val home = AdventureStory.homePrompt(persona, false, book.title)
        assertTrue(original in before && original in home)
        assertEquals(original, settings.composedSystemPrompt(presets))
    }

    @Test fun aNameKnownOnlyFromMemoryIsMaskedEvenWhenUsedInsideAnotherTrait() {
        val profile = "小鹿很爱阿沐。阿沐伤心时，小鹿会默默递上一颗糖。"
        enter()
        val bookPrompt = yiHuiPrompt(actor, profile, reading, clue)
        assertFalse("阿沐" in bookPrompt || "小鹿" in bookPrompt || "爱伊" in bookPrompt)
        assertTrue("伊伤心时，荟会默默递上一颗糖" in bookPrompt)
    }

    @Test fun interruptedPagesAndUnusedSuggestionsDoNotEnterTheReturnTrip() {
        makeWish()
        val active = path.toList()
        val excerpt = AdventureStory.transcript(path, yiHui = true)
        assertTrue("你：“请问您是哪位？”" in excerpt)
        assertTrue("旁白：一阵天旋地转" in excerpt)
        assertFalse("看看我" in excerpt || "伊选" in excerpt || "NODE" in excerpt)
        for (status in listOf(MessageStatus.STOPPED, MessageStatus.ERROR, MessageStatus.STREAMING)) {
            path[path.lastIndex] = active.last().copy(status = status)
            assertEquals(YiHuiScene.WISH, reading.scene)
            assertTrue(reading.moments.isEmpty())
            assertNull(reading.history.terminalReply)
        }
    }
}
