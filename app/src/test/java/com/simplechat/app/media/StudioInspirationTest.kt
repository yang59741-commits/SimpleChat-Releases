package com.simplechat.app.media

import org.junit.Assert.assertEquals
import org.junit.Test

class StudioInspirationTest {
    private val card = StudioInspiration("一束阳光", ImageAspectPreset.PORTRAIT_3_4, PostcardScene.Forest)

    @Test fun picksSuggestedRatioOnlyForNewDraft() {
        val draft = ImageComposerDraft()
        draft.appendInspiration(card)
        assertEquals(card.prompt, draft.prompt.value.text)
        assertEquals(card.preset, draft.aspectPreset.value)
        val framed = ImageComposerDraft(aspectPreset = ImageAspectPreset.SQUARE_1_1)
        framed.appendInspiration(card)
        assertEquals(ImageAspectPreset.SQUARE_1_1, framed.aspectPreset.value)
    }

    @Test fun keepsExistingDraftTextAndRatio() {
        for (text in listOf("林间小屋", "林间小屋\n")) {
            val draft = ImageComposerDraft(prompt = text)
            draft.appendInspiration(card)
            assertEquals("林间小屋\n一束阳光", draft.prompt.value.text)
            assertEquals(draft.prompt.value.text.length, draft.prompt.value.selection.start)
            assertEquals(ImageAspectPreset.AUTO, draft.aspectPreset.value)
        }
    }
}
