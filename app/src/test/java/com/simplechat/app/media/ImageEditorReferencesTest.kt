package com.simplechat.app.media

import com.simplechat.app.data.Attachment
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageEditorReferencesTest {
    private val selected = Attachment(Attachment.Kind.IMAGE, "edit.png", "image/png", "", path = "edit.png")
    private val anchor = selected.copy(name = "original.png", path = "original.png")
    private val dot = MarkupStroke(listOf(NormPoint(0.25f, 0.5f)))

    @Test fun implicitAnchorFollowsAllNumberedReferencesAndRespectsTheLimit() {
        assertEquals(3, additionalAnchorNumber(listOf(selected, selected.copy(path = "other.png")), anchor))
        assertNull(additionalAnchorNumber(listOf(selected, anchor.copy(name = "renamed.png")), anchor))
        assertNull(additionalAnchorNumber(List(ReferenceImages.MAX) { selected }, anchor))
        assertNull(additionalAnchorNumber(emptyList(), anchor))
    }

    @Test fun disjointMarksRequireAnExportBeforeSubmissionAndCanRetry() = runBlocking {
        val marks = listOf(dot, MarkupStroke(listOf(NormPoint(0.9f, 0.9f))))
        assertNull(prepareMarkupSubmission("变蓝", marks) { null })
        val retried = requireNotNull(prepareMarkupSubmission("变蓝", marks) { selected })
        assertEquals(selected, retried.annotatedAttachment)
        assertTrue("图2" in retried.prompt)
        val single = requireNotNull(prepareMarkupSubmission("变蓝", listOf(dot)) { error("single mark needs no export") })
        assertNull(single.annotatedAttachment)
        assertFalse("图2" in single.prompt)
    }
}
