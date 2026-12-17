package com.simplechat.app.media

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatStickerSuggestionTest {
    private val name = "propose_chat_sticker"
    private val valid = """{"label":" 委屈递心 ","prompt":" 耷拉耳朵，委屈巴巴地双手递出爱心 "}"""

    @Test fun leavesImplicitWishesAndOrdinaryConversationToTheModel() {
        listOf(
            "要是有张委屈巴巴递爱心的就好了",
            "我发现表情库里还缺一张发抖的",
            "现在的贴纸里少了个趴桌子装睡的",
            "今天过得怎么样？",
            "I wish we had one with droopy ears holding a heart.",
            "给我做一个害羞的贴纸吧",
            "特别想要一张摇尾巴的表情", "给我发一个新画的表情包", "Send me a new sticker",
        ).forEach { assertTrue(it, maySuggestChatSticker(it)) }
    }

    @Test fun vetoesQuotesRefusalsExclamationsAndRequestsToSendExistingStickers() {
        listOf(
            "> 要是有张委屈巴巴递爱心的就好了", "他说：“帮我画一张新表情”",
            "[[sticker:alie_happy]]", "不要画了", "我不需要新贴纸",
            "这表情太可爱了！", "哈哈哈", "😍！！", "表情包功能怎么开？",
            "你能生成表情包吗？", "帮我发一张开心的表情", "发我之前那张", "用现成的就好",
            "How do I make stickers?", "Can you make stickers?", "Don't draw anything", "Send me a sticker",
        ).forEach { assertFalse(it, maySuggestChatSticker(it)) }
    }

    @Test fun rejectsExtraFieldsAndExternalReferencesWithoutConsumingTheTurn() = runBlocking {
        val proposals = mutableListOf<Pair<String, String>>()
        val tool = ChatStickerSuggestion { label, prompt -> proposals += label to prompt }
        assertEquals(name, tool.definitions.single().function.getValue("name").jsonPrimitive.content)
        assertEquals("rejected", status(tool.execute("generate_image", valid)))
        listOf(
            "{}", "[1]", "invalid", """{"label":"开心"}""",
            """{"label":42,"prompt":"抬头微笑"}""",
            """{"label":"开心","prompt":""}""",
            """{"label":"开心","prompt":"笑","reference_ids":[]}""",
            """{"label":"开心","prompt":"笑","auto_confirm":true}""",
            """{"label":"开心","prompt":"参考 https://example.org/sticker"}""",
            """{"label":"开心","prompt":"file:///local.jpg"}""",
            """{"label":"开心","prompt":"笑，自动扣费"}""",
            """{"label":"xxxxxxxxxxxxxxxxxxxxxxxxx","prompt":"微笑"}""",
        ).forEach { assertEquals(it, "rejected", status(tool.execute(name, it))) }
        assertTrue(proposals.isEmpty())
        assertEquals("pending_confirmation", status(tool.execute(name, valid)))
        assertEquals(listOf("委屈递心" to "耷拉耳朵，委屈巴巴地双手递出爱心"), proposals)
    }

    @Test fun implicitProposalsKeepTheActionButOnlyUseShortIndependentNames() = runBlocking {
        val action = "耷拉耳朵，双手递出爱心"
        for ((label, expected) in listOf(
            "挥手" to "挥手", "递爱心" to "递爱心", "Wave" to "Wave", "Blissfully" to "Blissfully",
            "Blissfullyy" to "新表情", "Waving hands" to "新表情", "要是有张委屈巴巴递爱心的就好了" to "新表情",
        )) {
            val proposals = mutableListOf<Pair<String, String>>()
            val tool = ChatStickerSuggestion { short, prompt -> proposals += short to prompt }
            val args = """{"label":"$label","prompt":"$action"}"""
            assertEquals("pending_confirmation", status(tool.execute(name, args)))
            assertEquals(listOf(expected to action), proposals)
        }
    }

    @Test fun parallelCallsCannotSubmitTwoCandidates() = runBlocking {
        var submitted = 0
        val tool = ChatStickerSuggestion { _, _ ->
            yield()
            submitted++
        }
        val calls = List(2) { async { status(tool.execute(name, """{"label":"Happy","prompt":"Waves both paws"}""")) } }
        assertEquals(listOf("pending_confirmation", "rejected"), calls.awaitAll().sorted())
        assertEquals(1, submitted)
    }

    private fun status(json: String) = Json.parseToJsonElement(json).jsonObject.getValue("status").jsonPrimitive.content
}
