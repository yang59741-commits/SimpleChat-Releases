package com.simplechat.app.ui.chat

import com.simplechat.app.stickers.StickerPart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AlieStickersTest {
    private val hug = AlieStickers.byId.getValue("alie_hug")
    private val praise = AlieStickers.byId.getValue("alie_cheer")

    @Test fun publicCatalogContainsOnlyGeneralStickers() {
        val prompt = AlieStickers.systemInstruction(enabled = true, privacyEnabled = true)
        assertTrue(prompt.contains(hug.id))
        for (sticker in AlieStickers.builtIn) {
            assertTrue(prompt.contains("${sticker.id}=${sticker.label}"))
            assertSame(sticker, AlieStickers.parse(sticker.token).trailing.single())
        }
        assertFalse(prompt.contains("alie_med_"))
        assertFalse(AlieStickers.systemInstruction(enabled = true).contains("alie_med_"))
        assertFalse(prompt.contains("药"))
        assertFalse(AlieStickers.systemInstruction(enabled = false, privacyEnabled = true).contains("药"))
        assertSame(praise, AlieStickers.parse(praise.token).trailing.single())
        assertTrue(AlieStickers.systemInstruction(enabled = true).contains(praise.id))
    }

    @Test fun pureInlineAndTrailing() {
        val pure = AlieStickers.parse("  ${hug.token}\n${praise.token}\n")
        assertTrue(pure.pure)
        assertTrue(pure.parts.isEmpty())
        assertEquals(listOf(hug, praise), pure.trailing)

        val mixed = AlieStickers.parse("hello ${hug.token} there\n\n${praise.token}")
        assertFalse(mixed.pure)
        assertEquals(listOf(StickerPart.Text("hello "), StickerPart.Art(hug), StickerPart.Text(" there")), mixed.parts)
        assertEquals(listOf(praise), mixed.trailing)
    }

    @Test fun copySpeechAndModelUseOnlyKnownIds() {
        val mixed = "抱一下\n${hug.token}"
        assertEquals("抱一下", AlieStickers.copyText(mixed))
        assertEquals("[表情：抱抱]", AlieStickers.copyText(hug.token))
        assertEquals("", AlieStickers.speechText(hug.token))
        assertEquals("抱一下\n[表情：抱抱]", AlieStickers.modelText(mixed))
        assertEquals("ab", AlieStickers.previewText("a[[sticker:unknown]]b"))
    }

    @Test fun preservesMarkdownCodeAndWhitespace() {
        val code = "  行内 ``${hug.token}``  \n\n~~~text\n${praise.token}\n~~~\n\n    [[sticker:unknown]]\n"
        assertEquals(code, AlieStickers.copyText(code))
        assertEquals(code, AlieStickers.withoutStickers(code))
        assertEquals(code + "[表情：抱抱]", AlieStickers.modelText(code + hug.token))
        val untouched = "\n  simple  \n\n\n"
        assertSame(untouched, AlieStickers.modelText(untouched))
        assertEquals(listOf(StickerPart.Text(untouched)), AlieStickers.parse(untouched).parts)
    }

    @Test fun streamingHidesEveryIncompleteSuffixUntilTheTokenCloses() {
        for (length in 1 until hug.token.length) {
            val raw = "abc" + hug.token.take(length)
            assertEquals("abc", AlieStickers.withoutStickers(raw, streaming = true))
            assertEquals(listOf(StickerPart.Text("abc")), AlieStickers.parse(raw, streaming = true).parts)
            assertEquals(raw, AlieStickers.withoutStickers(raw))
        }
        assertEquals(listOf(hug), AlieStickers.parse(hug.token, streaming = true).trailing)
        val incompleteInFence = "```txt\n[[sticker:alie_"
        assertEquals(incompleteInFence, AlieStickers.withoutStickers(incompleteInFence, streaming = true))
        assertEquals("see [next]", AlieStickers.withoutStickers("see [next]", streaming = true))
    }

    @Test fun interruptionHidesOnlyRecognisableUnfinishedStickerOutsideCode() {
        val prefix = "Hello ${hug.token}\n"
        for (suffix in listOf("[[s", "[[sticker:", "[[sticker:alie_pat]")) {
            assertEquals(prefix, AlieStickers.interruptedText(prefix + suffix))
        }
        for (suffix in listOf("[", "[[", "[[sample", praise.token, "`[[stick`", "```txt\n[[sticker:alie_")) {
            val raw = prefix + suffix
            assertSame(raw, AlieStickers.interruptedText(raw))
        }
    }

    @Test fun continuationKeepsEarlierStickerAndCodeFenceContextAcrossBlocks() {
        val prefix = "${hug.token}\n```\n"
        val blocks = listOf(prefix, "[[stick", "er:alie_smug]]\n```\nnew [[", "", "sticker:alie_hug]] text", "[[sti")
        val expected = listOf(prefix, "[[stick", "er:alie_smug]]\n```\nnew ", "", " text", "")
        assertEquals(expected, AlieStickers.withoutStickersInBlocks(blocks, true, prefix.length))
        assertEquals(expected.joinToString(""), AlieStickers.withoutStickers(blocks.joinToString(""), true, prefix.length))
        val plain = listOf("literal ", "`${hug.token}`")
        assertSame(plain, AlieStickers.withoutStickersInBlocks(plain))
    }

    @Test fun assistantSingleTrailingHandlesLabelTagsAndKeepsOnlyFinalSticker() {
        val thinking = AlieStickers.byId.getValue("alie_thinking")
        val sweat = AlieStickers.byId.getValue("alie_sweat")

        // 图 1：仅开头写了 [表情：思考]，展示时剥掉开头标签并收敛为末尾单张贴纸；流式未完时不提前挂到底部
        val leadingOnly = "[表情：思考]\n\n哦哦，是发表情和端到端语音通话这两块！"
        val leadingStreaming = AlieStickers.parse(leadingOnly, streaming = true, singleTrailing = true)
        assertEquals(listOf(StickerPart.Text("哦哦，是发表情和端到端语音通话这两块！")), leadingStreaming.parts)
        assertTrue(leadingStreaming.trailing.isEmpty())

        val leadingSettled = AlieStickers.parse(leadingOnly, streaming = false, singleTrailing = true)
        assertEquals(listOf(StickerPart.Text("哦哦，是发表情和端到端语音通话这两块！")), leadingSettled.parts)
        assertEquals(listOf(thinking), leadingSettled.trailing)
        assertEquals("哦哦，是发表情和端到端语音通话这两块！", AlieStickers.speechText(leadingOnly))

        // 图 2：开头写了 [表情：害羞]、末尾又有 [[sticker:alie_sweat]]，只保留末尾最后一张流汗贴纸
        val bothEnds = "[表情：害羞]\n\n呜……被主人抓包了。\n\n[[sticker:alie_sweat]]"
        val collapsed = AlieStickers.parse(bothEnds, streaming = false, singleTrailing = true)
        assertEquals(listOf(StickerPart.Text("呜……被主人抓包了。")), collapsed.parts)
        assertEquals(listOf(sweat), collapsed.trailing)
        assertEquals("呜……被主人抓包了。\n[表情：流汗]", AlieStickers.previewText(bothEnds, singleTrailing = true))
        assertEquals("呜……被主人抓包了。", AlieStickers.copyText(bothEnds, singleTrailing = true))
        assertEquals("呜……被主人抓包了。\n[[sticker:alie_sweat]]", AlieStickers.outgoingText(bothEnds, isUser = false, assistantStickersEnabled = true))
        assertEquals("呜……被主人抓包了。", AlieStickers.outgoingText(bothEnds, isUser = false, assistantStickersEnabled = false))
    }

    @Test fun labelTagVariantsStreamingLinksAndOutgoingWireFormat() {
        val shy = AlieStickers.byId.getValue("alie_shy")
        for (tag in listOf("[表情: 害羞]", "【表情：害羞】", "[贴纸：害羞]", "[sticker: alie_shy]")) {
            val parsed = AlieStickers.parse("$tag\n你好", singleTrailing = true)
            assertEquals(listOf(StickerPart.Text("你好")), parsed.parts)
            assertEquals(listOf(shy), parsed.trailing)
        }

        // Markdown 链接与行内代码中的 [表情：…] 绝不能被当成贴纸吞掉
        val linkAndCode = "见 [表情：说明](https://example.com) 与 `[表情：思考]`。"
        assertFalse(AlieStickers.parse(linkAndCode, singleTrailing = true).trailing.isNotEmpty())
        assertEquals(listOf(StickerPart.Text(linkAndCode)), AlieStickers.parse(linkAndCode, singleTrailing = true).parts)

        // 流式半截 [表情：… 与中断收尾都能隐藏，不会闪出半截中括号
        val partialTag = "[表情：害羞"
        for (len in 1..partialTag.length) {
            val raw = "正文" + partialTag.take(len)
            assertEquals("正文", AlieStickers.withoutStickers(raw, streaming = true))
        }
        assertEquals("正文", AlieStickers.interruptedText("正文[表情：害"))

        // 开启表情时用户与助手历史统一发 [[sticker:id]]；关闭表情时不泄露 id 也不发 [表情：…] 方括号语法
        assertEquals("抱一下\n[[sticker:alie_hug]]", AlieStickers.outgoingText("抱一下\n[表情：抱抱]", isUser = true, assistantStickersEnabled = true))
        assertEquals("抱一下\n（发送了「抱抱」表情）", AlieStickers.outgoingText("抱一下\n[[sticker:alie_hug]]", isUser = true, assistantStickersEnabled = false))
        assertFalse("[表情：" in AlieStickers.outgoingText("[[sticker:alie_hug]]", isUser = true, assistantStickersEnabled = true))
        assertFalse("[表情：" in AlieStickers.outgoingText("[[sticker:alie_hug]]", isUser = true, assistantStickersEnabled = false))
    }

    @Test fun toleratesMalformedDoubleBracketVariantsWithoutLeakingLiteralTokens() {
        val sleepy = AlieStickers.byId.getValue("alie_sleepy")
        val remind = AlieStickers.byId.getValue("alie_ok")

        val hugVariants = listOf(
            "[[表情：抱抱]]",
            "[[贴纸：抱抱]]",
            "[[alie_hug]]",
            "[[抱抱]]",
            "[[sticker=alie_hug]]",
            "[[sticker alie_hug]]",
            "[[sticker-alie_hug]]",
            """\[\[sticker:alie_hug\]\]""",
            """\[[sticker:alie_hug]]""",
            """[[sticker:alie\_hug]]""",
            "[[sticker:alie_hug=抱抱]]",
            "[[sticker:alie_hug（抱抱）]]",
            "[sticker:alie_hug]]",
            "【【sticker:alie_hug】】",
            "[[sticker:alie_hug】】",
            "[[sticker:alie-hug]]",
        )
        for (variant in hugVariants) {
            val parsed = AlieStickers.parse("辛苦啦！\n$variant", singleTrailing = true)
            assertEquals("Variant failed body cleanup: $variant", listOf(StickerPart.Text("辛苦啦！")), parsed.parts)
            assertEquals("Variant failed sticker resolve: $variant", listOf(hug), parsed.trailing)
        }

        // 短英文别名与带中文说明的贴纸同样可正常解析
        assertEquals(listOf(sleepy), AlieStickers.parse("晚安\n[[sticker:sleepy]]", singleTrailing = true).trailing)
        assertEquals(
            listOf(remind),
            AlieStickers.parse("别忘了\n[[sticker:alie_ok=收到]]", singleTrailing = true).trailing,
        )

        // 模型编造的 alie_xxx 未知贴纸应静默剔除，不把 [[alie_wink]] 裸露在正文中
        val hallucinated = AlieStickers.parse("哈哈\n[[alie_wink]]", singleTrailing = true)
        assertEquals(listOf(StickerPart.Text("哈哈")), hallucinated.parts)
        assertTrue(hallucinated.trailing.isEmpty())

        // 普通双括号文本（非贴纸）必须原样保留
        for (plain in listOf("参考 [[sample]] 说明", "编号 [[1]]", "词条 [[Wiki Page]]")) {
            val parsed = AlieStickers.parse(plain, singleTrailing = true)
            assertEquals(listOf(StickerPart.Text(plain)), parsed.parts)
            assertTrue(parsed.trailing.isEmpty())
        }

        // 流式输出中的变体半截标签也不闪出 [[...
        for (partial in listOf("[[表情：抱", "[[alie_hu", "[[抱", """\[\[sticker:alie_h""")) {
            assertEquals("正文", AlieStickers.withoutStickers("正文$partial", streaming = true))
        }
    }

    @Test fun ordinaryBracketedTextSurvivesDisplayAndOutgoingMessages() {
        for (text in listOf(
            "[[Love Story]]", "[[项目笔记|思考]]", "[[alie_hug notes]]", "[[sticker price]]",
            "[sticker price]", "[sticker Love Story]", "[sticker price]: https://example.com",
            "[sticker hug]: https://example.com", "[sticker hug](https://example.com)",
        )) {
            assertEquals(text, listOf(StickerPart.Text(text)), AlieStickers.parse(text).parts)
            assertEquals(text, text, AlieStickers.withoutStickers(text, streaming = true))
            for (enabled in listOf(false, true)) {
                assertEquals(text, text, AlieStickers.outgoingText(text, isUser = true, assistantStickersEnabled = enabled))
            }
        }
        for (text in listOf("[sticker price", "[[Love Story", "[[项目笔记|思考")) {
            assertEquals(text, text, AlieStickers.withoutStickers(text, streaming = true))
            assertEquals(text, text, AlieStickers.interruptedText(text))
        }
    }

    @Test fun fullWidthAndSpacedMarkersStayHiddenUntilCompleteOrStopped() {
        for (tag in listOf("【【贴纸：抱抱】】", "[sticker alie_hug]", "【sticker alie_hug】", "[[sticker:alie_hug】】")) {
            for (length in 1 until tag.length) {
                val partial = "正文" + tag.take(length)
                assertEquals(partial, "正文", AlieStickers.withoutStickers(partial, streaming = true))
            }
            val partial = "正文" + tag.dropLast(1)
            assertEquals(partial, "正文", AlieStickers.interruptedText(partial))
            assertEquals(tag, hug.token, AlieStickers.outgoingText(tag, isUser = true, assistantStickersEnabled = true))
        }
        for (partial in listOf("[sticker alie_h", "【【贴纸：抱抱】", """\[\[sticker:alie_hug\]""")) {
            assertEquals(partial, "正文", AlieStickers.interruptedText("正文$partial"))
        }
    }
}
