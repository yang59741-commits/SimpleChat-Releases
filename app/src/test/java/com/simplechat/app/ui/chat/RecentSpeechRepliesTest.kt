package com.simplechat.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class RecentSpeechRepliesTest {
    @Test fun onlyModelRepliesCanPushOutAnEarlierNote() {
        fun reply(id: String) = UiMessage(id, MessageRole.ASSISTANT, "回答")
        fun user(id: String) = UiMessage(id, MessageRole.USER, "提问")
        val chat = listOf(reply("a"), user("u1"), reply("b"), user("u2"), reply("c"), user("u3"))
        assertEquals(setOf("a", "b", "c"), recentSpeechReplies(chat))
        assertEquals(setOf("b", "c", "d"), recentSpeechReplies(chat + reply("d")))
    }
}
