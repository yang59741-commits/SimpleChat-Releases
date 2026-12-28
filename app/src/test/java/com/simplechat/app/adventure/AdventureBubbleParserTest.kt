package com.simplechat.app.adventure

import com.simplechat.app.ui.chat.AdventureStory
import com.simplechat.app.ui.chat.AlieStickers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdventureBubbleParserTest {
    @Test fun yiHuiSuggestionsNeverFlashInDialogueAndOnlyTailSignalsCount() {
        val spoken = "“我带了两杯热可可。”"
        val tags = "\n【伊选：以前你总点这杯。】\n【伊选:你现在也喜欢吗？】\n[NODE：explore]"
        val parser = AdventureBubbleParser
        val expected = parser.parse(spoken, yiHui = true).segments
        for (cut in 0..tags.length) {
            val live = parser.parse(spoken + tags.take(cut), streaming = true, wholeRoles = true, yiHui = true)
            assertEquals("cut $cut", expected, live.segments)
            assertTrue(live.triggeredNodeIds.isEmpty())
        }
        val raw = spoken + tags
        assertEquals(listOf("explore"), parser.controls(raw).nodes)
        assertEquals(listOf("以前你总点这杯。", "你现在也喜欢吗？"), parser.controls(raw).directions)
        assertEquals(spoken, parser.stripMetaTags(raw))
        assertFalse(parser.hasVisibleContent(tags))
        assertTrue(parser.controls("$raw\n咖啡凉了。").directions.isEmpty())
        assertTrue(parser.controls("“【伊选：并没有说过】”").directions.isEmpty())
        assertEquals(listOf("等一下。"), parser.controls(
            "【伊选：等一下。】\n【伊选：等一下。】\n【伊选：[NODE:ending_a]】\n【伊选：[[sticker:abc]]】",
        ).directions)
    }

    private fun live(raw: String, cast: List<AdventureNpc> = emptyList()) =
        AdventureBubbleParser.parse(raw, streaming = true, npcs = cast, wholeRoles = true)

    @Test
    fun wholeRolesStreamOnlyNarrationUntilEachOuterDelimiterCloses() {
        var text = "月台起了雾。"
        for (length in 1..text.length) {
            val scene = text.take(length)
            assertEquals(AdventureSegment(AdventureSegmentKind.NARRATION, scene), live(scene).segments.single())
        }
        val sticker = AlieStickers.byId.getValue("alie_hug").token
        for (token in listOf("[挥手]", "(快到了)", "“把[车票]收好 $sticker”", "［扶住门］", "（糟了）", "\"等我\"", sticker)) {
            val previous = AdventureBubbleParser.parse(text)
            for (length in 1 until token.length) {
                assertEquals(token.take(length), previous, live(text + token.take(length)))
            }
            text += token
            assertEquals(AdventureBubbleParser.parse(text), live(text))
        }
        assertEquals(AdventureSegment(AdventureSegmentKind.NARRATION, "远处"), live(text + "远处[抬").segments.last())
    }

    @Test
    fun wholeRolesWaitForSpeakerCreditsAndUnquotedNpcLines() {
        val cast = listOf(AdventureNpc("苏姐", "鉴定师"), AdventureNpc("小川", "买家"))
        var text = "雨停了。\n"
        for (line in listOf("苏姐说道：“别动。”", "小川 说: [我点头]")) {
            val previous = live(text, cast)
            for (length in 1 until line.length) assertEquals(previous, live(text + line.take(length), cast))
            text += line
        }
        val spoken = live(text, cast)
        assertEquals(cast, spoken.segments.drop(1).map { it.npc })
        val plain = "小川：收到。"
        text += "\n"
        for (length in 1..plain.length) assertEquals(spoken, live(text + plain.take(length), cast))
        val closed = live(text + plain + "\r\n", cast)
        assertEquals(AdventureSegment(AdventureSegmentKind.DIALOGUE, "收到。", cast.last()), closed.segments.last())
        assertEquals(closed, live(text + plain + "\n[NODE:core]\n【奇遇", cast))
        assertEquals(closed, AdventureBubbleParser.parse(text + plain, npcs = cast, wholeRoles = true))
        assertEquals(AdventureSegment(AdventureSegmentKind.NARRATION, "小川边"), live("小川边", cast).segments.single())
    }

    @Test
    fun wholeRolesLeaveQuotedSignalsAloneAndCommitControlsOnlyAfterStreaming() {
        val quote = "“[NODE:wrong] 和【奇遇结束】都写在车票上。”"
        for (length in 1 until quote.length) assertTrue(live(quote.take(length)).segments.isEmpty())
        val markers = "\n[NODE:ending_a]\n【奇遇结束】"
        val shown = AdventureBubbleParser.parse(quote)
        for (length in 0..markers.length) assertEquals(shown, live(quote + markers.take(length)))
        val settled = AdventureBubbleParser.parse(quote + markers, wholeRoles = true)
        assertEquals(shown.segments, settled.segments)
        assertEquals(listOf("ending_a"), settled.triggeredNodeIds)
        assertTrue(settled.ended)
        val interrupted = "清晨。“刚想说"
        assertEquals(AdventureBubbleParser.parse(interrupted), AdventureBubbleParser.parse(interrupted, wholeRoles = true))
    }

    @Test
    fun separatesNarrationDialogueActionAndThoughtInOriginalOrder() {
        val raw = """
            一阵晚风掠过空荡荡的月台。
            [他赶紧伸手按住被风吹起的车票]
            (还好差一点就飞走了。)
            “你看，背面多了一行烫金小字。”
            远处传来第一声汽笛。
            ［她踮起脚往雾里望了一眼］（站台好像就在前面）"走吧，别错过了！"
        """.trimIndent()

        val parsed = AdventureBubbleParser.parse(raw)
        assertFalse(parsed.ended)
        assertTrue(parsed.triggeredNodeIds.isEmpty())
        assertEquals(
            listOf(
                AdventureSegment(AdventureSegmentKind.NARRATION, "一阵晚风掠过空荡荡的月台。"),
                AdventureSegment(AdventureSegmentKind.ACTION, "他赶紧伸手按住被风吹起的车票"),
                AdventureSegment(AdventureSegmentKind.THOUGHT, "还好差一点就飞走了。"),
                AdventureSegment(AdventureSegmentKind.DIALOGUE, "你看，背面多了一行烫金小字。"),
                AdventureSegment(AdventureSegmentKind.NARRATION, "远处传来第一声汽笛。"),
                AdventureSegment(AdventureSegmentKind.ACTION, "她踮起脚往雾里望了一眼"),
                AdventureSegment(AdventureSegmentKind.THOUGHT, "站台好像就在前面"),
                AdventureSegment(AdventureSegmentKind.DIALOGUE, "走吧，别错过了！"),
            ),
            parsed.segments,
        )
    }

    @Test
    fun mergesConsecutiveNarrationLinesAndSkipsBlankInput() {
        val blank = AdventureBubbleParser.parse("   \n\t  ")
        assertTrue(blank.segments.isEmpty())
        assertTrue(blank.triggeredNodeIds.isEmpty())
        assertFalse(blank.ended)

        val multiNarration = AdventureBubbleParser.parse("雨点轻轻敲在玻璃上。\n街灯一盏接一盏亮了起来。")
        assertEquals(
            listOf(
                AdventureSegment(
                    AdventureSegmentKind.NARRATION,
                    "雨点轻轻敲在玻璃上。\n街灯一盏接一盏亮了起来。",
                ),
            ),
            multiNarration.segments,
        )
    }

    @Test
    fun neverMergesActionAndThoughtIntoSameSegment() {
        // Adjacent on the same line: action then thought
        val sameLine = AdventureBubbleParser.parse("[他放慢脚步假装僵硬地走过门岗](老周千万别注意到我红润的脸)")
        assertEquals(
            listOf(
                AdventureSegment(AdventureSegmentKind.ACTION, "他放慢脚步假装僵硬地走过门岗"),
                AdventureSegment(AdventureSegmentKind.THOUGHT, "老周千万别注意到我红润的脸"),
            ),
            sameLine.segments,
        )

        // Adjacent on the same line in reverse order: thought then action
        val reverseSameLine = AdventureBubbleParser.parse("(先稳住表情)[她镇定地接过冰镇饭团]")
        assertEquals(
            listOf(
                AdventureSegment(AdventureSegmentKind.THOUGHT, "先稳住表情"),
                AdventureSegment(AdventureSegmentKind.ACTION, "她镇定地接过冰镇饭团"),
            ),
            reverseSameLine.segments,
        )

        // Adjacent on separate lines
        val separateLines = AdventureBubbleParser.parse(
            "[把保温杯悄悄塞进背包]\n(这个温度被测出来就露馅了)",
        )
        assertEquals(
            listOf(
                AdventureSegment(AdventureSegmentKind.ACTION, "把保温杯悄悄塞进背包"),
                AdventureSegment(AdventureSegmentKind.THOUGHT, "这个温度被测出来就露馅了"),
            ),
            separateLines.segments,
        )

        // Full-width adjacent action and thought
        val fullWidth = AdventureBubbleParser.parse("［轻轻推开木门］（门轴居然一点声音都没有）")
        assertEquals(
            listOf(
                AdventureSegment(AdventureSegmentKind.ACTION, "轻轻推开木门"),
                AdventureSegment(AdventureSegmentKind.THOUGHT, "门轴居然一点声音都没有"),
            ),
            fullWidth.segments,
        )

        // Even back-to-back actions or back-to-back thoughts stay separate bubbles
        val repeated = AdventureBubbleParser.parse("[蹲下身][捡起纸条]\n(字迹很眼熟)(难道还有第三个活人？)")
        assertEquals(
            listOf(
                AdventureSegment(AdventureSegmentKind.ACTION, "蹲下身"),
                AdventureSegment(AdventureSegmentKind.ACTION, "捡起纸条"),
                AdventureSegment(AdventureSegmentKind.THOUGHT, "字迹很眼熟"),
                AdventureSegment(AdventureSegmentKind.THOUGHT, "难道还有第三个活人？"),
            ),
            repeated.segments,
        )
    }

    @Test
    fun extractsNodeTriggerTagsAndStripsThemCompletelyFromDisplayText() {
        val raw = """
            走廊尽头的广播突然响了起来。
            [他拉住你的袖口往侧门退了一步]
            (看来得先选一条路了。)
            “咱们往哪边走？”
            [NODE:branch_a]
            [node:Core]
            [ NODE ： ending_hidden ]
            [NODE:branch_a]
        """.trimIndent()

        val parsed = AdventureBubbleParser.parse(raw)
        assertFalse(parsed.ended)
        assertEquals(listOf("branch_a", "core", "ending_hidden"), parsed.triggeredNodeIds)
        assertEquals(
            listOf(
                AdventureSegment(AdventureSegmentKind.NARRATION, "走廊尽头的广播突然响了起来。"),
                AdventureSegment(AdventureSegmentKind.ACTION, "他拉住你的袖口往侧门退了一步"),
                AdventureSegment(AdventureSegmentKind.THOUGHT, "看来得先选一条路了。"),
                AdventureSegment(AdventureSegmentKind.DIALOGUE, "咱们往哪边走？"),
            ),
            parsed.segments,
        )
        for (segment in parsed.segments) {
            assertFalse("NODE tag leaked into displayed segment: ${segment.text}", segment.text.contains("NODE", ignoreCase = true))
            assertFalse("Node id leaked into displayed segment: ${segment.text}", segment.text.contains("branch_a"))
            assertFalse("Node id leaked into displayed segment: ${segment.text}", segment.text.contains("ending_hidden"))
        }
    }

    @Test
    fun extractsEndMarkerAndStripsItFromDisplayText() {
        val trailingEnd = """
            星光落回便利店门口。
            “这趟旅程真值。”
            [NODE:ending_a]
            ${AdventureStory.END}
        """.trimIndent() + "   "

        val parsedTrailing = AdventureBubbleParser.parse(trailingEnd)
        assertTrue(parsedTrailing.ended)
        assertEquals(listOf("ending_a"), parsedTrailing.triggeredNodeIds)
        assertEquals(
            listOf(
                AdventureSegment(AdventureSegmentKind.NARRATION, "星光落回便利店门口。"),
                AdventureSegment(AdventureSegmentKind.DIALOGUE, "这趟旅程真值。"),
            ),
            parsedTrailing.segments,
        )
        assertTrue(parsedTrailing.segments.none { it.text.contains(AdventureStory.END) })

        val inlineEnd = "“回去吃顿热饭吧！”\n${AdventureStory.END}\n晚风轻柔。"
        val parsedInline = AdventureBubbleParser.parse(inlineEnd)
        assertFalse(parsedInline.ended)
        assertTrue(parsedInline.segments.none { it.text.contains(AdventureStory.END) })
        assertEquals(
            listOf(
                AdventureSegment(AdventureSegmentKind.DIALOGUE, "回去吃顿热饭吧！"),
                AdventureSegment(AdventureSegmentKind.NARRATION, "晚风轻柔。"),
            ),
            parsedInline.segments,
        )
    }

    @Test
    fun quotedExamplesAndEarlierLinesCannotUnlockOrEndTheStory() {
        val quote = "“[NODE:ending_hidden] 和【奇遇结束】是什么意思？”"
        val parsed = AdventureBubbleParser.parse(quote)
        assertEquals("[NODE:ending_hidden] 和【奇遇结束】是什么意思？", parsed.segments.single().text)
        assertEquals(quote, AdventureBubbleParser.stripMetaTags(quote))
        assertTrue(parsed.triggeredNodeIds.isEmpty())
        assertFalse(parsed.ended)
        val tail = AdventureBubbleParser.parse(
            "示例\n[NODE:ending_hidden]\n【奇遇结束】\n还没到家。\n[NODE:core]\n",
        )
        assertEquals(listOf("core"), tail.triggeredNodeIds)
        assertFalse(tail.ended)
        val streaming = AdventureBubbleParser.parse("“回来了。”\n[NODE:ending_hidden]\n【奇遇结束】", streaming = true)
        assertFalse(streaming.ended)
        assertTrue(streaming.triggeredNodeIds.isEmpty())
    }

    @Test
    fun visibleReplyNeedsMoreThanControlsOrEmptyWrappers() {
        for (raw in listOf("[]（）［ ］( )“ ”", "[NODE:opening]", "【奇遇结束】", "“[NODE:end]”\n【奇遇结束】")) {
            assertFalse(raw, AdventureBubbleParser.hasVisibleContent(raw))
        }
        assertTrue(AdventureBubbleParser.hasVisibleContent("“走吧。”\n[NODE:opening]"))
    }

    @Test
    fun secondInlineSpeakerOwnsTheirUnclosedDialogueAndAction() {
        val su = AdventureNpc("苏姐", "鉴定师")
        val chuan = AdventureNpc("小川", "买家")
        for (tail in listOf("“好", "“好。”", "[我点头", "[我点头]")) {
            val parsed = AdventureBubbleParser.parse(
                "苏姐说道：“别动。”小川说：$tail", streaming = true, npcs = listOf(su, chuan),
            )
            assertEquals(listOf(su, chuan), parsed.segments.map { it.npc })
        }
    }

    @Test
    fun streamingModeHidesTrailingIncompleteMetaTags() {
        val partialNode = AdventureBubbleParser.parse(
            "“我们顺着纸条去找吧。”\n[NODE:br",
            streaming = true,
        )
        assertEquals(
            listOf(AdventureSegment(AdventureSegmentKind.DIALOGUE, "我们顺着纸条去找吧。")),
            partialNode.segments,
        )
        assertTrue(partialNode.triggeredNodeIds.isEmpty())
        assertFalse(partialNode.ended)

        val partialNodeHeaderOnly = AdventureBubbleParser.parse(
            "走廊灯闪烁了一下。\n[NODE",
            streaming = true,
        )
        assertEquals(
            listOf(AdventureSegment(AdventureSegmentKind.NARRATION, "走廊灯闪烁了一下。")),
            partialNodeHeaderOnly.segments,
        )

        val completePlusPartial = AdventureBubbleParser.parse(
            "“快看前面！”\n[NODE:branch_a]\n[node:core_ev",
            streaming = true,
        )
        assertTrue(completePlusPartial.triggeredNodeIds.isEmpty())
        assertEquals(
            listOf(AdventureSegment(AdventureSegmentKind.DIALOGUE, "快看前面！")),
            completePlusPartial.segments,
        )

        for (partialEnd in listOf("【", "【奇", "【奇遇", "【奇遇结", "【奇遇结束", "[N", "[NO", "[[sticker:al")) {
            val streamingEnd = AdventureBubbleParser.parse(
                "“明天见。”\n$partialEnd",
                streaming = true,
            )
            assertFalse(streamingEnd.ended)
            assertEquals(
                listOf(AdventureSegment(AdventureSegmentKind.DIALOGUE, "明天见。")),
                streamingEnd.segments,
            )
        }

        // Streaming unclosed dialogue / action / thought should immediately enter the right bubble kind
        val streamingUnclosed = AdventureBubbleParser.parse(
            "风停了。\n[他伸手按住帽檐\n",
            streaming = true,
        )
        assertEquals(
            listOf(
                AdventureSegment(AdventureSegmentKind.NARRATION, "风停了。"),
                AdventureSegment(AdventureSegmentKind.ACTION, "他伸手按住帽檐"),
            ),
            streamingUnclosed.segments,
        )
        val streamingDialogue = AdventureBubbleParser.parse("“别回头，快看前面", streaming = true)
        assertEquals(
            listOf(AdventureSegment(AdventureSegmentKind.DIALOGUE, "别回头，快看前面")),
            streamingDialogue.segments,
        )
        val streamingThought = AdventureBubbleParser.parse("(怎么会有第十三只杯子", streaming = true)
        assertEquals(
            listOf(AdventureSegment(AdventureSegmentKind.THOUGHT, "怎么会有第十三只杯子")),
            streamingThought.segments,
        )
    }

    @Test
    fun stripMetaTagsRemovesNodeAndEndTagsCleanlyForClipboardCopy() {
        val raw = """
            一阵清风吹过。
            [他笑着举起票根]
            (真想再坐一次。)
            “回家吧！”
            [NODE:core_event]
            [node : ending_hidden]
            ${AdventureStory.END}
        """.trimIndent()

        val cleaned = AdventureBubbleParser.stripMetaTags(raw)
        assertFalse(cleaned.contains("NODE", ignoreCase = true))
        assertFalse(cleaned.contains("core_event"))
        assertFalse(cleaned.contains("ending_hidden"))
        assertFalse(cleaned.contains(AdventureStory.END))
        assertEquals(
            "一阵清风吹过。\n[他笑着举起票根]\n(真想再坐一次。)\n“回家吧！”",
            cleaned,
        )
    }

    @Test
    fun keepsStickerTokensIntactInsideAndAlongsideDialogueAndPreservesMarkdownLinks() {
        val hugToken = AlieStickers.byId.getValue("alie_hug").token
        val happyToken = AlieStickers.byId.getValue("alie_happy").token
        assertEquals("[[sticker:alie_hug]]", hugToken)

        // Sticker inside quoted dialogue must stay untouched inside the dialogue segment
        val inlineSticker = AdventureBubbleParser.parse("“别担心，我们一定能过关 $hugToken”")
        assertEquals(
            listOf(
                AdventureSegment(AdventureSegmentKind.DIALOGUE, "别担心，我们一定能过关 $hugToken"),
            ),
            inlineSticker.segments,
        )

        // Standalone sticker line must be emitted as DIALOGUE (never misclassified as ACTION)
        val standaloneSticker = AdventureBubbleParser.parse(
            "[她长舒了一口气]\n“终于搞定啦！”\n$happyToken\n[NODE:ending_a]",
        )
        assertEquals(listOf("ending_a"), standaloneSticker.triggeredNodeIds)
        assertEquals(
            listOf(
                AdventureSegment(AdventureSegmentKind.ACTION, "她长舒了一口气"),
                AdventureSegment(AdventureSegmentKind.DIALOGUE, "终于搞定啦！"),
                AdventureSegment(AdventureSegmentKind.DIALOGUE, happyToken),
            ),
            standaloneSticker.segments,
        )

        // Sticker after narration on the same line stays intact as DIALOGUE
        val narrationThenSticker = AdventureBubbleParser.parse("街角飘来刚出炉的面包香。$hugToken")
        assertEquals(
            listOf(
                AdventureSegment(AdventureSegmentKind.NARRATION, "街角飘来刚出炉的面包香。"),
                AdventureSegment(AdventureSegmentKind.DIALOGUE, hugToken),
            ),
            narrationThenSticker.segments,
        )

        // Markdown link must remain NARRATION rather than splitting into ACTION + THOUGHT
        val markdownLink = AdventureBubbleParser.parse("线索见[站台地图](https://example.org/map)。")
        assertEquals(
            listOf(
                AdventureSegment(
                    AdventureSegmentKind.NARRATION,
                    "线索见\n[站台地图](https://example.org/map)\n。",
                ),
            ),
            markdownLink.segments,
        )
    }
}
