package com.simplechat.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AlieStickersTest {
    private val hug = AlieStickers.byId.getValue("alie_hug")
    private val praise = AlieStickers.byId.getValue("alie_checkin_praise")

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

    @Test fun legacyCheckInStickerIdsUseTheCurrentCatalogAndWireTokens() {
        val old = "[[sticker:alie_med_praise]]"
        assertSame(praise, AlieStickers.byId["alie_med_praise"])
        assertEquals(listOf(praise), AlieStickers.parse(old).trailing)
        assertEquals(praise.token, AlieStickers.outgoingText(old, isUser = true, assistantStickersEnabled = true))
        assertFalse(AlieStickers.systemInstruction(true).contains("alie_med_"))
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
        val leadingOnly = "[表情：思考]\n\n我想起来了。"
        val leadingStreaming = AlieStickers.parse(leadingOnly, streaming = true, singleTrailing = true)
        assertEquals(listOf(StickerPart.Text("我想起来了。")), leadingStreaming.parts)
        assertTrue(leadingStreaming.trailing.isEmpty())

        val leadingSettled = AlieStickers.parse(leadingOnly, streaming = false, singleTrailing = true)
        assertEquals(listOf(StickerPart.Text("我想起来了。")), leadingSettled.parts)
        assertEquals(listOf(thinking), leadingSettled.trailing)
        assertEquals("我想起来了。", AlieStickers.speechText(leadingOnly))

        // 图 2：开头写了 [表情：害羞]、末尾又有 [[sticker:alie_sweat]]，只保留末尾最后一张流汗贴纸
        val bothEnds = "[表情：害羞]\n\n刚刚看错了。\n\n[[sticker:alie_sweat]]"
        val collapsed = AlieStickers.parse(bothEnds, streaming = false, singleTrailing = true)
        assertEquals(listOf(StickerPart.Text("刚刚看错了。")), collapsed.parts)
        assertEquals(listOf(sweat), collapsed.trailing)
        assertEquals("刚刚看错了。\n[表情：流汗]", AlieStickers.previewText(bothEnds, singleTrailing = true))
        assertEquals("刚刚看错了。", AlieStickers.copyText(bothEnds, singleTrailing = true))
        assertEquals("刚刚看错了。\n[[sticker:alie_sweat]]", AlieStickers.outgoingText(bothEnds, isUser = false, assistantStickersEnabled = true))
        assertEquals("刚刚看错了。", AlieStickers.outgoingText(bothEnds, isUser = false, assistantStickersEnabled = false))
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
}
