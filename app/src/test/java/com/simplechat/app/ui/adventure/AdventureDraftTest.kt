package com.simplechat.app.ui.adventure

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdventureDraftTest {
    private fun draft(text: String = "") = AdventureDraft(
        mutableStateOf(TextFieldValue(text)), mutableStateOf(null),
    )

    @Test
    fun insertsPairAtCursorIncludingEmptyInput() {
        val blank = TextFieldValue().wrapAdventureSelection('(', ')')
        assertEquals("()", blank.text)
        assertEquals(TextRange(1), blank.selection)

        val middle = TextFieldValue("云桥", TextRange(1)).wrapAdventureSelection('[', ']')
        assertEquals("云[]桥", middle.text)
        assertEquals(TextRange(2), middle.selection)
    }

    @Test
    fun wrapsEitherSelectionDirectionWithoutDisturbingDraftSticker() {
        val draft = draft()
        draft.stickerId = "alie_hug"
        for (selection in listOf(TextRange(1, 4), TextRange(4, 1))) {
            draft.field = TextFieldValue("你看着我。", selection).wrapAdventureSelection('[', ']')
            assertEquals("你[看着我]。", draft.field.text)
            assertEquals(TextRange(5), draft.field.selection)
            assertEquals("alie_hug", draft.stickerId)
        }
    }

    @Test
    fun stickerOnlyIsSentOnSubmitAndRememberedOnlyAfterStorage() {
        val draft = draft("  ")
        val recent = mutableListOf<String>()
        draft.stickerId = "alie_hug"
        draft.stickerId = "alie_happy"
        var stored: (() -> Unit)? = null
        draft.submit({ payload, onStored, _ ->
            assertEquals("[[sticker:alie_happy]]", payload)
            stored = onStored
        }, { recent.add(it) })
        assertTrue(recent.isEmpty())
        assertNull(draft.stickerId)
        checkNotNull(stored).invoke()
        assertEquals(listOf("alie_happy"), recent)
        assertNull(draft.stickerId)
        assertEquals("", draft.field.text)
    }

    @Test
    fun failedSendRetainsDraftAndDelayedStorageKeepsNewInput() {
        val draft = draft("一起走吧")
        draft.stickerId = "alie_hug"
        draft.submit({ payload, _, onFailure ->
            assertEquals("一起走吧\n[[sticker:alie_hug]]", payload)
            onFailure()
        }, { error("Unstored sticker must not enter recents") })
        assertEquals("一起走吧", draft.field.text)
        assertEquals("alie_hug", draft.stickerId)

        draft.submit({ _, onStored, _ ->
            draft.field = TextFieldValue("慢一点")
            draft.stickerId = "alie_happy"
            onStored()
        }, { assertEquals("alie_hug", it) })
        assertEquals("慢一点", draft.field.text)
        assertEquals("alie_happy", draft.stickerId)
    }

    @Test
    fun removingOnlyAttachmentLeavesNothingToSend() {
        val draft = draft()
        draft.stickerId = "alie_hug"
        draft.stickerId = null
        draft.submit({ _, _, _ -> error("Empty draft") }, { error("Removed sticker") })
    }

    @Test
    fun appendedTextAndReselectedStickerBelongToTheNextSend() {
        val draft = draft("一起走。")
        draft.stickerId = "alie_happy"
        val sent = mutableListOf<String>()
        draft.submit({ payload, stored, _ ->
            sent += payload
            draft.field = TextFieldValue(draft.field.text + "等等。")
            draft.stickerId = "alie_happy"
            stored()
        }, {})
        draft.submit({ payload, stored, _ -> sent += payload; stored() }, {})
        assertEquals(listOf("一起走。\n[[sticker:alie_happy]]", "等等。\n[[sticker:alie_happy]]"), sent)
    }

    @Test
    fun interruptedSubmissionKeepsBothDraftsAndCursor() {
        val draft = draft("上车")
        draft.stickerId = "alie_hug"
        draft.submit({ _, _, failed ->
            draft.field = TextFieldValue("等等", selection = TextRange(1))
            draft.stickerId = "alie_happy"
            failed()
        }, { error("not stored") })
        assertEquals("上车\n[[sticker:alie_hug]]\n等等", draft.field.text)
        assertEquals(TextRange(draft.field.text.length - 1), draft.field.selection)
        assertEquals("alie_happy", draft.stickerId)
    }
}
