package com.simplechat.app.media

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatImageIntentTest {
    @Test fun explicitCreationAcceptsConversationalWording() {
        listOf(
            "帮我做个委屈的表情包", "能否帮我画一张开心的表情吗？", "阿烈，给我画个晚安表情呗",
            "画个害羞的表情发给我", "照着原生表情的画风画张抱抱贴纸", "请生成一个大笑的表情图", "Could you make me a sleepy sticker?", "Create a happy emoji",
        ).forEach {
            assertTrue(it, requestsChatSticker(unquotedImageRequest(it)))
            assertTrue(it, permitsImageGeneration(it))
            assertFalse(it, requestsImageEdit(it))
        }
    }

    @Test fun convertingAPhotoRequiresAnActualSource() = runBlocking {
        for (text in listOf("把这张图做成表情包", "照着这张图画个委屈的表情包", "Turn this photo into a sticker")) {
            assertTrue(text, permitsImageGeneration(text))
            assertTrue(text, requestsImageEdit(text))
            val tools = ChatImageTools.enhanced(
                text, emptyMap(), hasRecentImage = false,
                generate = { error("Missing source") },
            )
            assertTrue(tools.execute("generate_image", """{"prompt":"smile"}""").contains("needs_reference"))
        }
    }

    @Test fun informalSuggestionsOnlyOfferConfirmation() = runBlocking {
        for (text in listOf("来张阿烈贴纸", "想要一个抱抱表情", "整一个委屈的表情包", "做张贴纸", "Make a sleepy sticker")) {
            assertFalse(text, permitsImageGeneration(text))
            assertTrue(text, hasSoftImageCue(text))
            var proposals = 0
            val tools = ChatImageTools.enhanced(
                text, emptyMap(), hasRecentImage = false,
                generate = { error("No payment before confirmation") },
                onPendingProposal = { proposals++ },
            )
            tools.execute("generate_image", """{"prompt":"smile"}""")
            assertEquals(text, 1, proposals)
        }
    }

    @Test fun discussionAndExistingStickersNeverOfferGeneration() {
        listOf(
            "别做成贴纸", "不要做成贴纸", "生成表情包用什么模型？", "不要帮我做个表情包", "怎么制作表情包", "如何生成表情包？", "生成表情包多少钱？",
            "生成表情包的限制太严格了", "制作表情包的功能在哪", "我昨天制作了表情包", "生成表情包一直失败", "发一张已有的透明贴纸",
            "生成表情包要钱吗", "给我来张现有的表情包", "画一张贴纸的费用是多少？",
            "给我发个表情包", "“帮我画一张贴纸”", "'create a sticker'", "How do I make a sticker?",
            "Don't make me a sticker", "Send a sticker", "[[sticker:alie_happy]]",
        ).forEach {
            assertFalse(it, permitsImageGeneration(it, hasReference = true))
            assertFalse(it, hasSoftImageCue(it, hasRecentImage = true))
        }
    }

    @Test fun portraitsAreStillOrdinaryImageRequests() {
        val request = "画一张表情自然的头像"
        assertTrue(permitsImageGeneration(request))
        assertFalse(requestsChatSticker(request))
    }
}
