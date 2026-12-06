package com.simplechat.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReferenceSourcesTest {
    @Test
    fun `pending search remains visible when thinking follows it and preamble content exists`() {
        val view = TimelineView(
            steps = listOf(
                TimelineStep.Search("search", "web_search", listOf("news"), emptyList(), ToolStatus.WIP),
                TimelineStep.Thinking("thinking", "Selecting sources", active = true),
            ),
            answer = "Let me check that.",
            sources = emptyList(),
        )
        assertTrue(view.hasAnswer)
        assertTrue(view.hasPendingSearch)
        assertFalse(view.needsSearchFallback)
    }

    @Test
    fun `failed and empty searches request fallback even when thinking is last`() {
        listOf(ToolStatus.FAILED, ToolStatus.DONE).forEach { status ->
            val view = TimelineView(
                steps = listOf(
                    TimelineStep.Search("search", "web_search", listOf("news"), emptyList(), status),
                    TimelineStep.Thinking("thinking", "Answering carefully", active = true),
                ),
                answer = "",
                sources = emptyList(),
            )
            assertFalse(view.hasPendingSearch)
            assertTrue(view.needsSearchFallback)
        }
    }

    @Test
    fun `source links accept web pages with either web scheme`() {
        assertTrue(isWebSourceUrl("https://example.com/report?q=latest"))
        assertTrue(isWebSourceUrl("http://example.com/report"))
        assertTrue(isWebSourceUrl("https://example.com/search?filter=a|b&arr[0]=1"))
        assertTrue(isWebSourceUrl("https://zh.wikipedia.org/wiki/杭州"))
    }

    @Test
    fun `source links reject app intents local files malformed URLs and embedded credentials`() {
        listOf(
            "javascript:alert(1)",
            "intent://example.com#Intent;scheme=test;end",
            "file:///sdcard/private.txt",
            "https:///missing-host",
            "https://user:password@example.com/",
            "https://@example.com/",
            "https://example.com\\other/path",
            "https://example.com/broken path",
        ).forEach { assertFalse(it, isWebSourceUrl(it)) }
    }

    @Test
    fun `inline reference sources cap at InlineSourceCap when full sheet handler is available`() {
        val ten = (1..10).map { i ->
            SourceRef(i, "https://example.com/$i", "Title $i", "example.com", null, null, null)
        }
        val (capped, hasOverflow) = inlineReferenceSources(ten, hasOpenAll = true)
        assertTrue(hasOverflow)
        assertEquals(InlineSourceCap, capped.size)

        val (uncapped, noOverflowWhenNoHandler) = inlineReferenceSources(ten, hasOpenAll = false)
        assertFalse(noOverflowWhenNoHandler)
        assertEquals(10, uncapped.size)

        val (small, smallOverflow) = inlineReferenceSources(ten.take(InlineSourceCap), hasOpenAll = true)
        assertFalse(smallOverflow)
        assertEquals(InlineSourceCap, small.size)
    }
}
