package com.simplechat.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class MessageArrivalsTest {
    @Test fun firstSendAndLaterAppendAnimateOnceButHistoryAndBranchReplacementDoNot() {
        val arrivals = MessageArrivals()
        fun observe(id: String?, loading: Boolean = false, vararg ids: String) =
            arrivals.update(id, loading, ids.size, ids.lastOrNull(), ids::get)
        assertEquals(emptySet<String>(), observe(null))
        assertEquals(setOf("u", "a"), observe("new", false, "u", "a"))
        assertEquals(emptySet<String>(), observe("new", false, "u", "a"))
        assertEquals(emptySet<String>(), observe("other", true, "u", "a"))
        assertEquals(emptySet<String>(), observe("other", false, "old"))
        assertEquals(setOf("q"), observe("other", false, "old", "q"))
        assertEquals(emptySet<String>(), observe("other", false, "old", "alt", "downstream"))
    }
}
