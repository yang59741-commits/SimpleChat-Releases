package com.simplechat.app.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DraftTest {

    @Test
    fun `empty draft means delete the row`() {
        assertNull(draftForStorage(""))
    }

    @Test
    fun `short draft is stored as-is`() {
        assertEquals("写一半的想法", draftForStorage("写一半的想法"))
    }

    @Test
    fun `whitespace is content, not empty`() {
        assertEquals("  ", draftForStorage("  "))
    }

    @Test
    fun `large draft is stored in full including trailing whitespace`() {
        val huge = "a".repeat(100_000) + "🌱后半段  "
        assertEquals(huge, draftForStorage(huge))
    }

    @Test
    fun `large draft restores Unicode spanning chunks and embedded NULs`() = runBlocking {
        val draft = "x".repeat(256 * 1024 - 1) + "🌱\u0000正文".repeat(230_000) + " END "
        val bytes = draft.encodeToByteArray()
        val restored = readDraftText { offset, size ->
            val start = offset - 1
            bytes.copyOfRange(start, minOf(start + size, bytes.size))
        }
        assertEquals(draft, restored)
    }

    // ── 待用标题 ─────────────────────────────────────────

    @Test
    fun `blank title means never named it`() {
        assertNull(titleForStorage(null))
        assertNull(titleForStorage(""))
        assertNull(titleForStorage("   "))
        assertNull(titleForStorage("\n\t"))
    }

    @Test
    fun `title is trimmed`() {
        assertEquals("秋夜", titleForStorage("  秋夜  "))
    }
}
