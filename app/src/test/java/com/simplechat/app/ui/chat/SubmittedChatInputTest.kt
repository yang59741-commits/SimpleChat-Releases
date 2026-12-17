package com.simplechat.app.ui.chat

import com.simplechat.app.data.Attachment
import com.simplechat.app.data.ChatDraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SubmittedChatInputTest {
    private val attachment = Attachment(kind = Attachment.Kind.TEXT, name = "note", data = "attached note")
    private val submitted = SubmittedChatInput("question", listOf(attachment), editingId = null)

    @Test
    fun `successful send clears the submitted form and successful edit restores the earlier draft`() {
        assertEquals("", submitted.remainingDraft(submitted, "unused"))
        val edit = submitted.copy(editingId = "old-message")
        assertEquals("my draft", edit.remainingDraft(edit, "my draft"))
    }

    @Test
    fun `late success preserves new typing attachment changes and a different edit`() {
        assertNull(submitted.remainingDraft(submitted.copy(text = "next question"), ""))
        assertNull(submitted.remainingDraft(submitted.copy(attachments = emptyList()), ""))
        assertNull(submitted.remainingDraft(submitted.copy(editingId = "another-message"), ""))
    }

    @Test
    fun `draft restoration during an edit targets only the original composer`() {
        val composer = ChatComposer("chat")
        val editing = attachment.copy(name = "old.txt")
        val received = attachment.copy(name = "shared.txt")
        composer.editing.value = UiMessage("m", MessageRole.USER, "previous")
        composer.input.value = "editing"
        composer.pending.value = listOf(editing)
        composer.beforeEditAttachments.value = listOf(received)
        composer.restore(ChatDraft("new draft", listOf(attachment)))
        assertEquals("new draft", composer.draftText)
        assertEquals(listOf(attachment, received), composer.draftAttachments)
        assertEquals(listOf(editing), composer.pending.value)
        assertEquals("editing", composer.input.value)
    }
}
