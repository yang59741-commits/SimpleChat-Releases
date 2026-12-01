package com.simplechat.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownWarmCandidatesTest {

    private fun assistant(id: String, streaming: Boolean = false) = UiMessage(
        id = id,
        role = MessageRole.ASSISTANT,
        content = "reply $id",
        status = if (streaming) MessageStatus.STREAMING else MessageStatus.DONE,
    )

    private fun user(id: String) = UiMessage(
        id = id,
        role = MessageRole.USER,
        content = "ask $id",
    )

    @Test
    fun `expands radially around search jump target before other messages`() {
        val messages = (0 until 30).map { i ->
            if (i % 2 == 0) user("u$i") else assistant("a$i")
        }

        val candidates = markdownWarmCandidates(messages, targetMessageId = "a5")

        assertEquals("a5", candidates.first().id)
        assertEquals(listOf("a5", "a7", "a3", "a9", "a1"), candidates.take(5).map { it.id })
        assertEquals(10, candidates.size)
    }

    @Test
    fun `falls back to tail candidates when target is null or absent`() {
        val messages = (1..20).map { assistant("a$it") }

        assertEquals(
            markdownTailCandidates(messages).map { it.id },
            markdownWarmCandidates(messages, targetMessageId = null).map { it.id },
        )
        assertEquals(
            markdownTailCandidates(messages).map { it.id },
            markdownWarmCandidates(messages, targetMessageId = "missing").map { it.id },
        )
    }

    @Test
    fun `skips streaming and user messages near target`() {
        val messages = listOf(
            user("u0"),
            assistant("a1"),
            user("u2"),
            assistant("a3", streaming = true),
            assistant("a4"),
        )

        val candidates = markdownWarmCandidates(messages, targetMessageId = "u2")

        assertEquals(listOf("a1", "a4"), candidates.map { it.id })
    }
}
