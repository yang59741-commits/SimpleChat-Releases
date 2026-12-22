package com.simplechat.app.ui.chat

import com.simplechat.app.data.Attachment
import com.simplechat.app.media.VisionDescriptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatImageImportTest {
    private fun image(name: String) = Attachment(Attachment.Kind.IMAGE, name, data = "image")

    @Test fun overflowStartsAtFourthImageAndKeepsDraftPositionsWhenFilesAndDuplicatesAreMixed() {
        val repeated = image("same.png")
        val pdf = Attachment(Attachment.Kind.ORIGINAL, "report.pdf", "application/pdf", "JVBERi0=")
        val text = Attachment(Attachment.Kind.TEXT, "notes.txt", data = "note")
        val batch = listOf(repeated, pdf, image("second"), VisionDescriptions.attachment(0, "caption"), repeated.copy())
        val three = ChatAttachmentSlots(batch)
        assertEquals(3, three.visible)
        assertEquals(0, three.remaining)
        assertEquals(listOf(0, 2, 4), three.images.map { it.index })
        assertEquals(listOf(0, 1, 2, 4), three.shelf.map { it.index })
        assertEquals(listOf(repeated, pdf, batch[2], repeated), three.shelf.map { it.value })

        val fourth = image("fourth")
        val four = ChatAttachmentSlots(batch + text + fourth)
        assertEquals(1, four.remaining)
        assertEquals(6, four.images[four.visible].index)
        assertEquals(fourth, four.images[four.visible].value)
        val twelve = ChatAttachmentSlots(batch + text + fourth + List(8) { repeated })
        assertEquals(9, twelve.remaining)
        assertEquals(14, twelve.shelf.size)
        assertEquals(listOf(pdf, text), twelve.files.map { it.value })
        assertEquals(fourth, twelve.images[twelve.visible].value)
    }

    @Test fun orderedBatchSkipsFailuresWithoutPublishingPartialResults() = runBlocking {
        val composer = ChatComposer("chat")
        val existing = listOf(image("old"))
        composer.pending.value = existing
        val failed = IllegalArgumentException("bad image")
        val progress = mutableListOf<Pair<Int, Int>>()
        val result = composer.importChatImages(listOf("b", "broken", "a", "b")) { name ->
            assertEquals(existing, composer.pending.value)
            progress += requireNotNull(composer.imageImportProgress)
            if (name == "broken") Result.failure(failed) else Result.success(image(name))
        }
        assertEquals(listOf(1 to 4, 2 to 4, 3 to 4, 4 to 4), progress)
        assertEquals(listOf("old", "b", "a", "b"), composer.pending.value.map { it.name })
        assertEquals(mapOf(2 to failed), result?.failures)
        assertFalse(composer.importingImages)
    }

    @Test fun oversizedFallbackIsBoundedBeforeLoadingAndAllowsAnotherBatch() = runBlocking {
        val composer = ChatComposer("chat")
        val loaded = mutableListOf<Int>()
        val result = composer.importChatImages((1..15).toList()) {
            loaded += it
            Result.success(image(it.toString()))
        }
        assertTrue(requireNotNull(result).truncated)
        assertEquals((1..12).toList(), loaded)
        composer.importChatImages(listOf("extra")) { Result.success(image(it)) }
        assertEquals(13, composer.pending.value.size)
    }

    @Test fun draftImportFinishesInOriginalDraftWhileEditingAnotherMessage() = runBlocking {
        val composer = ChatComposer("chat")
        val editing = listOf(image("edit"))
        composer.importChatImages(listOf("draft")) {
            composer.editing.value = UiMessage("m", MessageRole.USER, "previous")
            composer.pending.value = editing
            Result.success(image(it))
        }
        assertEquals(editing, composer.pending.value)
        assertEquals(listOf(image("draft")), composer.beforeEditAttachments.value)
    }

    @Test fun cancellingEditDoesNotLeakImagesIntoRestoredDraft() = runBlocking {
        val composer = ChatComposer("chat")
        composer.editing.value = UiMessage("m", MessageRole.USER, "previous")
        val result = composer.importChatImages(listOf("a", "b")) {
            if (it == "b") {
                composer.editing.value = null
                composer.pending.value = listOf(image("restored"))
            }
            Result.success(image(it))
        }
        assertNull(result)
        assertEquals(listOf(image("restored")), composer.pending.value)
        assertFalse(composer.importingImages)
    }

    @Test fun cancellationReleasesGuardWithoutCommittingPartOfABatch() = runBlocking {
        val composer = ChatComposer("chat")
        val cancellation = CancellationException("cancelled")
        val failure = runCatching {
            composer.importChatImages(listOf("a", "b")) {
                assertNull(composer.importChatImages(listOf("duplicate")) { error("nested import") })
                if (it == "b") Result.failure(cancellation) else Result.success(image(it))
            }
        }.exceptionOrNull()
        assertEquals(cancellation, failure)
        assertTrue(composer.pending.value.isEmpty())
        assertFalse(composer.importingImages)
    }
}
