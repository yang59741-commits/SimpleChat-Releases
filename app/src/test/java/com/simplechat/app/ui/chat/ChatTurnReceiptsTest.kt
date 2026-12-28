package com.simplechat.app.ui.chat

import com.simplechat.app.chat.isReceiptCarrierBlock
import com.simplechat.app.chat.localReferences
import com.simplechat.app.chat.memoryMutations
import com.simplechat.app.net.LocalReference
import com.simplechat.app.net.MemoryMutation
import com.simplechat.app.net.ReplyBlock
import org.junit.Assert.*
import org.junit.Test

class ChatTurnReceiptsTest {
    @Test fun continuationUpdatesCitedSourcesWithoutLosingEarlierMutations() {
        val previous = LocalReference("memory", "old", "旧主题", "原文", alias = "M1")
        val saved = MemoryMutation("saved", "old")
        val prefix = listOf(ReplyBlock.Text("", localReferences = listOf(previous), memoryMutations = listOf(saved)))
        val receipts = ChatTurnReceipts("here", prefix, listOf(saved))
        assertEquals("M2", receipts.aliases.memoryAlias("next"))
        assertTrue(receipts.recordMemoryResult("read_memories", """
            {"entries":[{"memory_id":"old","content":"已更正","ref_id":"M1","source_conversation_id":"here"}],
             "warehouse_entries":[{"memory_id":"cold","ref_id":"M2","source_conversation_id":"other"}],
             "compressed_matches":[{"matched_raw_entries":[{"memory_id":"raw","ref_id":"M3","source_conversation_id":"third"}]}]}
        """))
        assertEquals(setOf("other", "third"), receipts.memorySources)
        assertEquals("raw", receipts.resolveMemoryAlias("m3"))
        val final = receipts.withReferences(prefix, "见【记忆：M1】")
        assertEquals(listOf("已更正"), localReferences(final).map { it.preview })
        assertEquals(listOf(saved), memoryMutations(final))
        assertEquals(1, final.count(::isReceiptCarrierBlock))
    }

    @Test fun rejectedWritesCannotGrantHistoryAccess() {
        val receipts = ChatTurnReceipts("here", emptyList(), emptyList())
        val entry = """{"memory_id":"a","source_conversation_id":"other","ref_id":"M1"}"""
        assertFalse(receipts.recordMemoryResult("save_memory", """{"status":"rejected","entry":$entry}"""))
        assertTrue(receipts.isEmpty)
        assertTrue(receipts.memorySources.isEmpty())
        assertTrue(receipts.recordMemoryResult("restore_memory", """{"status":"restored","entry":$entry}"""))
        assertEquals(setOf("other"), receipts.memorySources)
    }
}
