package com.simplechat.app.media

import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechNoteStoreTest {
    private var persisted: String? = null
    private var now = Instant.parse("2026-12-20T04:00:00Z").toEpochMilli()

    private fun open() = SpeechNoteStore(
        read = { persisted },
        write = { persisted = it },
        clock = { now },
        zone = { ZoneId.of("Asia/Shanghai") }
    )

    private fun SpeechNoteStore.assertMessages(vararg expected: String) {
        assertEquals(expected.sorted(), notes.value.map { it.messageId }.sorted())
    }

    @Test
    fun `trimming one chat keeps other chats and only restores recent saved cursors`() {
        val store = open()
        val cursor = SpeechCursor(block = 2, part = 3, offsetMs = 1_234)
        store.save("a", "a1", SpeechCursor())
        store.save("a", "a2", cursor)
        store.save("b", "b1", SpeechCursor())
        store.retainRecent("a", setOf("a2", "a3", "a4"))
        store.assertMessages("a2", "b1")

        val restored = open()
        restored.assertMessages("a2", "b1")
        val note = restored.notes.value.single { it.messageId == "a2" }
        assertEquals("a", note.conversationId)
        assertEquals(cursor, note.cursor)
        restored.retainRecent("b", emptySet())
        open().assertMessages("a2")
    }

    @Test
    fun `pausing again updates the cursor and makes the next oldest pause eligible for eviction globally`() {
        val store = open()
        store.save("a", "a1", SpeechCursor())
        now += 1_000
        store.save("b", "b1", SpeechCursor())
        now += 1_000
        store.save("a", "a2", SpeechCursor())
        now += 1_000
        val updated = SpeechCursor(part = 1, offsetMs = 9_000)
        store.save("a", "a1", updated)
        store.assertMessages("a1", "a2", "b1")

        val restored = open()
        now += 1_000
        restored.save("c", "c1", SpeechCursor())
        restored.assertMessages("a1", "a2", "c1")
        val reopened = open()
        reopened.assertMessages("a1", "a2", "c1")
        assertEquals(updated, reopened.notes.value.single { it.messageId == "a1" }.cursor)
    }

    @Test
    fun `each note expires exactly one hour after its last pause even across restarts`() {
        val store = open()
        store.save("a", "a1", SpeechCursor())
        store.save("b", "b1", SpeechCursor())
        now += 60_000
        store.save("b", "b1", SpeechCursor(offsetMs = 500))
        now += 3_539_999
        val restored = open()
        restored.assertMessages("a1", "b1")
        now++
        restored.prune()
        restored.assertMessages("b1")
        now += 59_999
        open().assertMessages("b1")
        now++
        open().assertMessages()
    }

    @Test
    fun `local midnight expires a recent pause before an hour elapses`() {
        val midnight = Instant.parse("2026-12-20T16:00:00Z").toEpochMilli()
        now = midnight - 30_000
        open().save("a", "a1", SpeechCursor())
        now = midnight - 1
        open().assertMessages("a1")
        now = midnight
        open().assertMessages()
    }

    @Test
    fun `expiry watcher clears a due note without losing a newer pause on resume`() = runBlocking {
        val store = open()
        store.save("a", "a1", SpeechCursor())
        val resuming = store.notes.value.single()
        now += 1_000
        store.save("a", "a1", SpeechCursor(offsetMs = 800))
        store.consume(resuming)
        open().assertMessages("a1")
        now += 3_600_000
        val watcher = launch { store.watchExpiry() }
        try {
            withTimeout(2_000) { store.notes.first { it.isEmpty() } }
            open().assertMessages()
        } finally {
            watcher.cancelAndJoin()
        }
    }

    @Test
    fun `manual removal and clearing survive reopening`() {
        val store = open()
        store.save("a", "a1", SpeechCursor())
        store.save("b", "b1", SpeechCursor())
        store.remove("a1")
        store.assertMessages("b1")
        val restored = open()
        restored.assertMessages("b1")
        restored.clear()
        restored.assertMessages()
        open().assertMessages()
    }
}
