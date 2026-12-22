package com.simplechat.app.ui.chat

import androidx.compose.ui.graphics.Color
import com.simplechat.app.ui.markdown.FormulaRenderer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownWarmCandidatesTest {

    private fun assistant(id: String, streaming: Boolean = false) = UiMessage(
        id = id,
        role = MessageRole.ASSISTANT,
        content = "reply $id",
        status = if (streaming) MessageStatus.STREAMING else MessageStatus.DONE,
    )

    @Test
    fun warmsTheVisibleFormulaVariantsEvenWhenDifferentRepliesSharePlaceholderText() = runBlocking {
        val renderer = FormulaRenderer { _, _ -> null }
        val messages = listOf(
            assistant("a").copy(content = "**\\(x^2\\)** and \\(y^2\\)"),
            assistant("b").copy(content = "**\\(z^2\\)** and \\(w^2\\)"),
        )
        assertEquals(1, warmChatMarkdown(messages, renderer = renderer, emphasizedColor = Color.Red))
        for (tex in listOf("x^2", "z^2")) {
            assertNotNull(renderer.cached(tex, display = false, inkColor = Color.Red))
            assertNull(renderer.cached(tex, display = false))
        }
        for (tex in listOf("y^2", "w^2")) assertNotNull(renderer.cached(tex, display = false))
    }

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
    fun `visible row lookup visits only the surrounding replies and handles stale anchors`() {
        val visited = mutableListOf<Int>()
        val messages = object : AbstractList<UiMessage>() {
            override val size = 1_000
            override fun get(index: Int): UiMessage {
                visited.add(index)
                return assistant("a$index")
            }
        }
        val selected = markdownWarmCandidatesAt(messages, 800)
        assertEquals(listOf("a800", "a801", "a799"), selected.take(3).map { it.id })
        assertEquals(10, selected.size)
        assertEquals(10, visited.size)
        assertEquals(markdownTailCandidates(messages), markdownWarmCandidatesAt(messages, messages.size))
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
