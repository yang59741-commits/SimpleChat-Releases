package com.simplechat.app.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ExternalShareParserTest {

    @Test
    fun combineTextDeduplicatesSubjectAlreadyInsideBody() {
        assertEquals(
            "Android 16 Live Updates https://developer.android.com",
            ExternalShareParser.combineText(
                subject = "android 16 live updates",
                body = "  Android 16 Live Updates https://developer.android.com  ",
            ),
        )
        assertEquals(
            "Title\nhttps://example.com",
            ExternalShareParser.combineText(subject = "Title", body = "https://example.com"),
        )
        assertEquals("Only subject", ExternalShareParser.combineText("Only subject", "   "))
        assertEquals("", ExternalShareParser.combineText("  ", null))
    }

    @Test
    fun mergeIntoDraftPreservesExistingDraftWithBlankLine() {
        assertEquals("new text", ExternalShareParser.mergeIntoDraft("", "  new text  "))
        assertEquals("draft  \n\nnew text", ExternalShareParser.mergeIntoDraft("draft  ", "new text"))
        assertEquals("keep me", ExternalShareParser.mergeIntoDraft("keep me", "   "))
        val longDraft = "12345678 "
        assertEquals(longDraft + "\n\n456", ExternalShareParser.mergeIntoDraft(longDraft, "456789", maxChars = 3))
    }

    @Test
    fun onlyContentFromExternalAuthoritiesQualifiesForPermissionCheck() {
        val own = setOf("example.private.files")
        assertEquals(true, ExternalShare.isExternalContent("content", "other.files", own))
        assertEquals(false, ExternalShare.isExternalContent("file", null, own))
        assertEquals(false, ExternalShare.isExternalContent("android.resource", "other.files", own))
        assertEquals(false, ExternalShare.isExternalContent("content", null, own))
        assertEquals(false, ExternalShare.isExternalContent("content", "example.private.files", own))
        assertEquals(false, ExternalShare.isExternalContent("content", "10@example.private.files", own))
    }

    @Test
    fun buildQuickPromptFormatsPrefixAndBody() {
        assertEquals(
            "Explain:\n\nQuantum entanglement",
            ExternalShareParser.buildQuickPrompt(
                ShareQuickAction.EXPLAIN,
                "  Quantum entanglement  ",
                "Explain:",
            ),
        )
    }

    @Test
    fun buildRequestDeduplicatesAndCapsStreams() {
        val raw = (1..15).map { SharedStreamRef("content://doc/$it", "image/png") } +
            SharedStreamRef("content://doc/1", "image/png") +
            SharedStreamRef("   ", "image/png")

        val request = ExternalShareParser.buildRequest(
            origin = ShareOrigin.SHARE,
            subject = null,
            text = "  Check these  ",
            rawStreams = raw,
        )
        assertNotNull(request)
        requireNotNull(request)
        assertEquals("Check these", request.text)
        assertEquals(ExternalShareParser.MAX_SHARED_STREAMS, request.streams.size)
        assertEquals(3, request.truncatedCount)
    }

    @Test
    fun buildRequestReturnsNullWhenCompletelyEmpty() {
        assertNull(
            ExternalShareParser.buildRequest(
                origin = ShareOrigin.PROCESS_TEXT,
                subject = " ",
                text = "\n\t",
                rawStreams = emptyList(),
            ),
        )
    }
}
