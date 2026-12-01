package com.simplechat.app.media

import com.simplechat.app.ui.chat.SpeechBlock
import com.simplechat.app.ui.chat.planSpeechBlocks
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SpeechTableSummaryCacheTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    @Test
    fun `removing a message preserves identical tables in other messages and rejects late writes`() = runBlocking {
        val owners = mutableSetOf("removed", "kept")
        val cache = SpeechTableSummaryCache(temporaryFolder.newFolder(), ownerExists = owners::contains)
        val table = planSpeechBlocks("| A | B |\n| --- | --- |\n| 1 | 2 |")
            .filterIsInstance<SpeechBlock.Table>().single()
        val removed = table.copy(messageId = "removed")
        val kept = table.copy(messageId = "kept")
        cache.put(removed, "first summary")
        cache.put(kept, "second summary")
        assertEquals("first summary", cache.get(removed))

        owners.remove("removed")
        cache.removeMessages(setOf("removed"))
        cache.put(removed, "late summary")
        assertNull(cache.get(removed))
        assertEquals("second summary", cache.get(kept))
    }
}
