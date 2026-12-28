package com.simplechat.app.ui.adventure

import com.simplechat.app.adventure.AdventureBubbleParser
import com.simplechat.app.adventure.AdventureNpc
import org.junit.Assert.assertEquals
import org.junit.Test

class AdventureReplyLayoutTest {
    private fun yiHui(body: String, streaming: Boolean = false) =
        AdventureBubbleParser.parse(body, streaming = streaming, wholeRoles = true, yiHui = true)
            .passages("荟", separateRoles = true)

    @Test fun yisThoughtStaysVisibleAfterHuisReplyWithoutBecomingHisDialogue() {
        val thought = "情感伊始……难道指的是那条小溪？"
        val answer = AdventureBubbleParser.parse("在下还是不记得。", yiHui = true)
        assertEquals(listOf(
            AdventurePassage("“在下还是不记得。”", false),
            AdventurePassage(thought, true),
        ), answer.passages("荟", separateRoles = true, yiThought = thought))
    }

    @Test fun yiHuiKeepsUnquotedSpeechWithHuiAroundActions() {
        val body = "伊，等一下！[我翻开口袋]在下有件东西给你。\n放哪儿了呢？\n荟：找到了！\n「送你的。」"
        assertEquals(listOf(
            AdventurePassage("“伊，等一下！”", false),
            AdventurePassage("[荟翻开口袋]", false),
            AdventurePassage("“在下有件东西给你。”", false),
            AdventurePassage("“放哪儿了呢？”", false),
            AdventurePassage("“找到了！”", false),
            AdventurePassage("“送你的。”", false),
        ), yiHui(body))
    }

    @Test fun yiHuiKeepsQuotedMemoriesInYiNarrationAndRecognizesLegacyScenery() {
        val memory = "我忽然想起他那句“明天见”，指尖碰到了旧车票。"
        for (line in listOf("旁白：$memory", "两人在咖啡厅窗边坐下。", "山顶的夜色渐渐深了。")) {
            assertEquals(listOf(
                AdventurePassage(line.removePrefix("旁白："), true),
                AdventurePassage("“伊，冷吗？”", false),
            ), yiHui("$line\n伊，冷吗？"))
        }
    }

    @Test fun yiHuiWaitsForLineBreakOrCompletionBeforePublishingBareSpeech() {
        val first = "伊，你看。"
        val second = "在下也会折纸船了！"
        val script = "$first\n$second"
        val spoken = AdventurePassage("“$first”", false)
        for (size in 1..script.length) {
            val expected = if (size <= first.length) emptyList() else listOf(spoken)
            assertEquals("prefix $size", expected, yiHui(script.take(size), streaming = true))
        }
        assertEquals(listOf(spoken, AdventurePassage("“$second”", false)), yiHui(script))
    }

    @Test fun customScriptsKeepBareTextAsNarrationAndRespectTheirOwnHuiCharacter() {
        val hui = AdventureNpc("荟", "旅客")
        val body = "伊，等一下！\n荟：车要开了。"
        assertEquals(listOf(
            AdventurePassage("伊，等一下！", true),
            AdventurePassage("“车要开了。”", false, hui),
        ), AdventureBubbleParser.parse(body, npcs = listOf(hui)).passages("小云", separateRoles = true))
    }

    @Test fun contiguousRoleLinesShareOneBubbleAndKeepBlankLines() {
        val raw = "相册发出轻响。\n[我靠近了照片。](记得那天……我怎么想不起来？)“我记得你。”\n[我翻到背面。]\n[NODE:explore]"
        assertEquals(
            listOf(
                AdventurePassage("相册发出轻响。", true),
                AdventurePassage("[小云靠近了照片。]\n\n(记得那天……小云怎么想不起来？)\n\n“我记得你。”\n\n[小云翻到背面。]", false),
            ),
            AdventureBubbleParser.parse(raw).passages("小云"),
        )
    }

    @Test fun narrationRetainsPositionAndStickerMarkersAndPluralPronounsSurvive() {
        val raw = "[我们一起抬头。]\n灯亮了。\n(我们赶上了。)\n[[sticker:wave]]"
        assertEquals(
            listOf(
                AdventurePassage("[我们一起抬头。]", false),
                AdventurePassage("灯亮了。", true),
                AdventurePassage("(我们赶上了。)\n\n[[sticker:wave]]", false),
            ),
            AdventureBubbleParser.parse(raw).passages("小云"),
        )
    }

    @Test fun unfinishedThoughtDoesNotCreateAnotherBubble() {
        val parts = AdventureBubbleParser.parse("“等一下。”\n(我记得", streaming = true).passages("阿星")
        assertEquals(AdventurePassage("“等一下。”\n\n(阿星记得)", false), parts.single())
    }

    private val su = AdventureNpc("苏姐", "鉴定师")
    private val chuan = AdventureNpc("小川", "买家")
    private val cast = listOf(su, chuan)

    @Test fun completeRoleBubblesKeepTheirOrderAndSpeakerAcrossEveryStreamingPrefix() {
        val scene = "起风了。"
        val raw = "$scene\n[我抬头](我们到了)“看。”\n苏姐：[我点头]“请进。”[[sticker:wave]]"
        val expected = listOf(
            AdventurePassage(scene, true),
            AdventurePassage("[阿星抬头]", false),
            AdventurePassage("(我们到了)", false),
            AdventurePassage("“看。”", false),
            AdventurePassage("[苏姐点头]", false, su),
            AdventurePassage("“请进。”", false, su),
            AdventurePassage("[[sticker:wave]]", false, su),
        )
        fun show(text: String, streaming: Boolean) =
            AdventureBubbleParser.parse(text, streaming, cast, wholeRoles = true)
                .passages("阿星", separateRoles = true)
        var visible = emptyList<AdventurePassage>()
        for (size in scene.length..raw.length) {
            val next = show(raw.take(size), streaming = true)
            assertEquals(visible, next.take(visible.size))
            assertEquals(expected.take(next.size), next)
            visible = next
        }
        assertEquals(expected, visible)
        assertEquals(expected, show(raw, streaming = false))
    }

    @Test fun speakersUseTheirOwnBubblesInScriptOrderWithoutTakingOverTheCompanion() {
        val raw = "“小川，你怎么看？”\n苏姐：[苏姐翻开账本。]\n苏姐：“先看这里。”\n小川: “我看过了。”\n[我接过账本。]\n[NODE:core]"
        val parsed = AdventureBubbleParser.parse(raw, npcs = cast)
        assertEquals(listOf("core"), parsed.triggeredNodeIds)
        assertEquals(
            listOf(
                AdventurePassage("“小川，你怎么看？”", false),
                AdventurePassage("[苏姐翻开账本。]\n\n“先看这里。”", false, su),
                AdventurePassage("“我看过了。”", false, chuan),
                AdventurePassage("[阿星接过账本。]", false),
            ),
            parsed.passages("阿星"),
        )
    }

    @Test fun npcPrefixCanStreamAndDoesNotFlashAsTheCompanion() {
        fun shown(body: String) = AdventureBubbleParser.parse(body, streaming = true, npcs = cast).passages("阿星")
        for (piece in listOf("苏", "苏姐", "苏姐：", "苏姐：“")) assertEquals(emptyList<AdventurePassage>(), shown(piece))
        assertEquals(AdventurePassage("“你好”", false, su), shown("苏姐：“你好").single())
        assertEquals(listOf(su, chuan), shown("苏姐：“别动。”小川：“好。”").map { it.npc })
        assertEquals(null, shown("“我问过苏姐了。”").single().npc)
    }
}
