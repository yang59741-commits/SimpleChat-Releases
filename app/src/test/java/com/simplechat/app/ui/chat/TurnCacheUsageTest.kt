package com.simplechat.app.ui.chat

import com.simplechat.app.net.StreamEvent.RequestCacheUsage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TurnCacheUsageTest {
    @Test fun `tool requests contribute their actual input token counts`() {
        val requests = listOf(RequestCacheUsage(100, 75), RequestCacheUsage(900, 0))
        assertEquals(TurnCacheUsage(75, 1000), requests.turnCacheUsage())
        assertEquals(TurnCacheUsage(0, 100), listOf(RequestCacheUsage(100, 0)).turnCacheUsage())
    }

    @Test fun `a partial or inconsistent report has no turn rate`() {
        val known = RequestCacheUsage(100, 50)
        for (missing in listOf(RequestCacheUsage(100, null), RequestCacheUsage(null, 12), RequestCacheUsage(9, 10))) {
            assertNull(listOf(known, missing).turnCacheUsage())
        }
        assertNull(listOf(RequestCacheUsage(0, 0)).turnCacheUsage())
        assertNull(emptyList<RequestCacheUsage>().turnCacheUsage())
    }
}
