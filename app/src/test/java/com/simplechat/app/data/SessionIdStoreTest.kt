package com.simplechat.app.data

import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionIdStoreTest {

    @Test
    fun `generates once and persists when storage is null`() {
        var stored: String? = null
        var generateCalls = 0
        var writeCalls = 0

        val first = SessionIdStore.resolveOrCreate(
            read = { stored },
            write = { value ->
                writeCalls++
                stored = value
            },
            generate = {
                generateCalls++
                "  session-uuid-1  "
            },
        )

        assertEquals("session-uuid-1", first)
        assertEquals("session-uuid-1", stored)
        assertEquals(1, generateCalls)
        assertEquals(1, writeCalls)

        val second = SessionIdStore.resolveOrCreate(
            read = { stored },
            write = { writeCalls++ },
            generate = {
                generateCalls++
                "unexpected-second-id"
            },
        )

        assertEquals("session-uuid-1", second)
        assertEquals(1, generateCalls)
        assertEquals(1, writeCalls)
    }

    @Test
    fun `generates and persists when storage contains blank whitespace`() {
        for (blank in listOf("", " ", "   \t\n  ")) {
            var stored: String? = blank
            var generateCalls = 0
            var writeCalls = 0

            val created = SessionIdStore.resolveOrCreate(
                read = { stored },
                write = { value ->
                    writeCalls++
                    stored = value
                },
                generate = {
                    generateCalls++
                    "fresh-session-id"
                },
            )

            assertEquals("fresh-session-id", created)
            assertEquals("fresh-session-id", stored)
            assertEquals(1, generateCalls)
            assertEquals(1, writeCalls)
        }
    }

    @Test
    fun `returns persisted trimmed id without invoking generate or write`() {
        var writeCalled = false
        var generateCalled = false

        val resolved = SessionIdStore.resolveOrCreate(
            read = { "  persisted-id-42 \n" },
            write = { writeCalled = true },
            generate = {
                generateCalled = true
                "should-not-be-used"
            },
        )

        assertEquals("persisted-id-42", resolved)
        assertFalse(writeCalled)
        assertFalse(generateCalled)
    }

    @Test
    fun `default generator creates a valid uuid once and reuses it`() {
        var stored: String? = null
        var writeCalls = 0

        val first = SessionIdStore.resolveOrCreate(
            read = { stored },
            write = { value ->
                writeCalls++
                stored = value
            },
        )
        val second = SessionIdStore.resolveOrCreate(
            read = { stored },
            write = { value ->
                writeCalls++
                stored = value
            },
        )

        assertTrue(first.isNotBlank())
        assertEquals(first, UUID.fromString(first).toString())
        assertEquals(first, second)
        assertEquals(first, stored)
        assertEquals(1, writeCalls)
    }
}
