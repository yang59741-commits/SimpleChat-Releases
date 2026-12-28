package com.simplechat.app.ui.chat

import com.simplechat.app.adventure.AdventureBlueprint
import com.simplechat.app.adventure.AdventureNpc
import com.simplechat.app.db.CompactionEntity
import org.junit.Assert.*
import org.junit.Test

class AdventureStoryTest {
    private val opening = UiMessage("first", MessageRole.ASSISTANT, "快看那座桥！")
    private val choice = UiMessage("choice", MessageRole.USER, "拉住你的手。", parentId = "first")
    private val reply = UiMessage("end", MessageRole.ASSISTANT, "我们回来了。\n${AdventureStory.END}  ", parentId = "choice")

    @Test fun personaSurvivesFromDepartureToReflection() {
        val role = AdventureStory.persona("阿云", "我们一直互称小船长。")
        val story = AdventureBlueprint(
            id = "island", title = "灯塔来信", hook = "一封漂过海面的信",
            background = "海岛上的灯塔突然熄灭。", goal = "找到守塔人的信。", turns = 10,
        )
        val start = AdventureStory.directorPrompt(role, "阿云", story, 0)
        val middle = AdventureStory.directorPrompt(role, "阿云", story, 5)
        val last = AdventureStory.directorPrompt(role, "阿云", story, story.turns)
        val home = AdventureStory.homePrompt(role, remember = false, storyTitle = story.title)
        for (prompt in listOf(start, middle, last)) {
            assertTrue(prompt.contains(story.background) && prompt.contains(story.goal))
            assertTrue(prompt.contains("“…”") && prompt.contains("(…)") && prompt.contains("[…]"))
        }
        for (prompt in listOf(start, middle, last, home)) {
            assertTrue(prompt.contains("小船长") && prompt.contains("阿云"))
            assertTrue(story.title in prompt)
            assertFalse("云端城堡" in prompt)
        }
        assertFalse(home.contains(story.goal))
        assertFalse(start.contains(AdventureStory.END))
        assertTrue(last.contains(AdventureStory.END))
        assertFalse(home.contains("memory"))
    }

    @Test fun directorUsesSelectedNameForActionsAndThoughtsFromOpeningThroughEnding() {
        val story = AdventureBlueprint(
            id = "bridge", title = "云桥", hook = "纸套变成车票", background = "桥边", goal = "找到站台",
        )
        for (name in listOf("阿云", "小鹿")) {
            val role = AdventureStory.persona(name, "平常自称咱。")
            for (round in listOf(0, 5, story.turns)) {
                val prompt = AdventureStory.directorPrompt(role, name, story, round)
                assertTrue("动作和心理一律用第三人称" in prompt)
                assertTrue(prompt.lineSequence().any { it.startsWith("[$name") && it.endsWith("]") })
                assertTrue(prompt.lineSequence().any { it.startsWith("($name") && it.endsWith(")") })
                assertFalse("不加角色名" in prompt || "[我" in prompt || "(我" in prompt)
                assertTrue("保留角色平时的自称" in prompt && "平常自称咱" in prompt)
                assertTrue("旁白：直接写纯文本，不加任何引号或括号" in prompt)
            }
            assertFalse("第三人称" in AdventureStory.homePrompt(role, remember = false))
        }
    }

    @Test fun namedNpcsSignEveryLineWhileCompanionKeepsTheUsualFormat() {
        val cast = listOf(AdventureNpc("灯叔", "守桥人"), AdventureNpc("蓝雀", "售票员"))
        val story = AdventureBlueprint(
            id = "bridge", title = "云桥", hook = "车票", background = "桥边", goal = "上车", npcs = cast,
        )
        val role = AdventureStory.persona("阿云", "")
        for (round in listOf(0, 5)) {
            val prompt = AdventureStory.directorPrompt(role, "阿云", story, round)
            assertTrue("灯叔：“" in prompt && "灯叔：[灯叔" in prompt && "蓝雀" in prompt)
            assertTrue("同行者和旁白不加说话人前缀" in prompt)
            assertTrue("不得替玩家说话" in prompt)
        }
        val home = AdventureStory.homePrompt(role, true, npcs = cast)
        assertTrue("灯叔" in home && "蓝雀" in home && "NPC 的话不能作为玩家选择的依据" in home)
    }

    @Test fun returnTranscriptKeepsNpcLinesSeparateFromBothTravelers() {
        val cast = listOf(AdventureNpc("灯叔", "守桥人"), AdventureNpc("蓝雀", "售票员"))
        val scene = reply.copy(content = "灯叔：“请出示车票。”\n灯叔：[灯叔抬手。]\n“给你。”\n蓝雀: “快上车！”\n[NODE:core]")
        val text = AdventureStory.transcript(listOf(choice, scene), cast)
        assertEquals("对方：拉住你的手。\n灯叔：“请出示车票。”\n灯叔：[灯叔抬手。]\n你：“给你。”\n蓝雀：“快上车！”", text)
        val long = scene.copy(content = "“" + "慢".repeat(350) + "”\n蓝雀：“" + "快".repeat(200) + "上车！”")
        val clipped = AdventureStory.transcript(listOf(long), cast)
        assertTrue(clipped.length <= 320 && "\n蓝雀：" in clipped && clipped.endsWith("上车！”"))
    }

    @Test fun actionsThoughtsDialogueAndNarrationHaveSeparateLinesBeforeMarkdown() {
        val reply = "汽笛响了。[我展开纸套](幸好还在)“快看！”风停了。\n${AdventureStory.END}"
        val expected = "汽笛响了。\n[我展开纸套]\n(幸好还在)\n“快看！”\n风停了。"
        assertEquals(expected, adventureReplyText(reply))
        assertEquals(expected, adventureReplyText(expected))
        assertEquals("[我抬头]\n(到了吗？)\n“走吧！”", adventureReplyText("［我抬头］（到了吗？）\"走吧！\""))
        assertEquals("[我抬头]\n(会不会", adventureReplyText("[我抬头](会不会"))
        assertEquals("天色渐暗。", adventureReplyText("天色渐暗。"))
        assertEquals("[站台](https://example.org)", adventureReplyText("[站台](https://example.org)"))
    }

    @Test fun onlyCompleteEndingsCloseTheTrip() {
        assertTrue(AdventureStory.finished(1, reply))
        for (raw in listOf("正文${AdventureStory.END}", "“${AdventureStory.END}”", "${AdventureStory.END}\n天亮了。")) {
            assertFalse(AdventureStory.finished(1, reply.copy(content = raw)))
        }
        assertFalse(AdventureStory.finished(AdventureStory.TURNS, reply.copy(content = "[]\n[NODE:end]\n${AdventureStory.END}")))
        assertFalse(AdventureStory.finished(1, reply.copy(content = "${AdventureStory.END}还早呢")))
        assertTrue(AdventureStory.finished(AdventureStory.TURNS, reply.copy(content = "到家啦！")))
        for (reason in listOf(ReplyMaxTokens, "length")) {
            assertFalse(AdventureStory.finished(AdventureStory.TURNS, reply.copy(stopReason = reason)))
        }
        assertFalse(AdventureStory.finished(AdventureStory.TURNS, reply.copy(status = MessageStatus.STOPPED)))
        assertFalse(AdventureStory.finished(AdventureStory.TURNS, reply.copy(content = "")))
    }

    @Test fun leadingAssistantIsOrdinaryHistoryAndDoesNotReappearAfterCompaction() {
        for (home in listOf(false, true)) {
            val path = listOf(opening, choice)
            val request = AdventureStory.withOpening(path, home)
            val outgoing = orderedOutgoingMessages(request, null)
            assertEquals(MessageRole.USER, outgoing.first().role)
            assertEquals(path, outgoing.drop(1))
            val covered = CompactionEntity("summary", "story", "first", "已抵达", 0, 0)
            assertEquals(listOf(choice), orderedOutgoingMessages(request, covered))
            assertEquals(listOf(choice), AdventureStory.withOpening(listOf(choice), home))
        }
    }

    @Test fun returnUsesBoundedTextWithoutReasoningOrUnfinishedMessages() {
        val path = listOf(opening.copy(reasoning = "内部思考"), choice,
            reply.copy(status = MessageStatus.ERROR, content = "失败正文"), reply)
        assertEquals("旁白：快看那座桥！\n对方：拉住你的手。\n旁白：我们回来了。", AdventureStory.transcript(path))
        val long = List(40) { choice.copy(content = "云".repeat(480)) }
        val lines = AdventureStory.transcript(long).lines()
        assertEquals(AdventureStory.TURNS * 2 + 1, lines.size)
        assertTrue(lines.all { it.length <= 323 })
    }

    @Test fun reflectionAcceptsAMessageWithoutRequiringAMemory() {
        val raw = "```json\n" + """{"message":"我还记得你伸出的手。","memory":"在故事里一起过桥。","quote":"拉住你的手"}""" + "\n```"
        val saved = AdventureStory.readReturn(raw, true, listOf(choice))
        assertEquals("在故事里一起过桥。", saved?.memory)
        assertEquals("我还记得你伸出的手。", saved?.message)
        assertEquals(AdventureStory.Return("好险！", null), AdventureStory.readReturn(" 好险！ ", false))
        assertNull(AdventureStory.readReturn(" ", false))
        assertNull(AdventureStory.readReturn("{{", true))
        assertEquals(AdventureStory.Return("好险！", null),
            AdventureStory.readReturn("""{"message":"好险！","memory":null}""", true))
        assertNull(AdventureStory.readReturn("""{"message":" ","memory":"故事"}""", true))
    }

    @Test fun longRunKeepsOpeningChoicesAndActualLastSceneOnly() {
        val path = buildList {
            add(opening)
            repeat(24) { index ->
                add(choice.copy(id = "choice-$index", content = "往第${index}站走。"))
                add(reply.copy(id = "reply-$index", content = "到达站台$index。\n[NODE:explore]"))
            }
            add(reply.copy(id = "cut", content = "未完成的结局", stopReason = ReplyMaxTokens))
            add(reply.copy(id = "meta", content = "[NODE:ending_a]\n${AdventureStory.END}"))
        }
        val text = AdventureStory.transcript(path)
        assertTrue(text.startsWith("旁白：快看那座桥！"))
        repeat(24) { assertTrue("往第${it}站走。" in text) }
        assertTrue(text.endsWith("到达站台23。"))
        assertFalse("NODE" in text || "未完成的结局" in text)
        assertEquals("reply-23", AdventureStory.lastTranscriptMessageId(path))
    }

    @Test fun directSpeechAndNarrationShareTheSameAttributionAsTheChat() {
        val cast = listOf(AdventureNpc("苏姐", "鉴定师"), AdventureNpc("小川", "买家"))
        val text = "风停了。\n苏姐说道：“别动。”小川说：“好。”\n[我接过账本。]"
        assertEquals(
            "旁白：风停了。\n苏姐：“别动。”\n小川：“好。”\n你：[我接过账本。]",
            AdventureStory.transcript(listOf(reply.copy(content = text)), cast),
        )
    }

    @Test fun absentOrEmptyEvidenceSkipsMemoryButNeverBlocksAValidGreeting() {
        val greeting = AdventureStory.Return("真险。", null)
        for (quote in listOf(null, "", "  ", "。")) {
            val extra = if (quote == null) "" else ",\"quote\":\"$quote\""
            val raw = """{"message":"真险。","memory":"我们向右走了。"$extra}"""
            assertEquals(greeting, AdventureStory.readReturn(raw, true, listOf(choice)))
        }
        val raw = """{"message":"真险。","memory":"我们过桥了。","quote":"拉住你的手"}"""
        assertEquals(greeting, AdventureStory.readReturn(raw, true, listOf(opening)))
        assertEquals(greeting, AdventureStory.readReturn(raw, true, listOf(choice.copy(status = MessageStatus.ERROR))))
        assertEquals(greeting, AdventureStory.readReturn("""{"message":"真险。"}""", true, listOf(choice)))
        assertNull(AdventureStory.readReturn("""{"message":"[NODE:opening]"}""", true, listOf(choice)))
        assertNull(AdventureStory.readReturn("“”\n【奇遇结束】", false))
    }

    @Test fun inventedOrWrongSpeakerQuoteCannotBecomeMemoryOrBlockHomecoming() {
        fun parse(quote: String) = AdventureStory.readReturn(
            """{"message":"还好我们一起走回来了。","memory":"一起折返。","quote":"$quote"}""",
            true, listOf(opening, choice, reply),
        )
        assertEquals("一起折返。", parse("拉住你的手")?.memory)
        for (quote in listOf("我们乘车进城堡", opening.content)) {
            assertEquals(AdventureStory.Return("还好我们一起走回来了。", null), parse(quote))
        }
    }
}
