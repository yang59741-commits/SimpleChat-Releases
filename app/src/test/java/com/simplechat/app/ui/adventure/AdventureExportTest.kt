package com.simplechat.app.ui.adventure

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdventureExportTest {
    @Test fun writesUtf8AndClosesTheStream() {
        val script = """{"title":"雨夜 🌧️"}"""
        var closed = false
        val output = object : ByteArrayOutputStream() {
            override fun close() { closed = true }
        }
        assertTrue(writeAdventureExport(script) { output })
        assertTrue(closed)
        assertEquals(script, output.toString("UTF-8"))
    }

    @Test fun unavailableOrDeniedDestinationFails() {
        assertFalse(writeAdventureExport("{}") { null })
        assertFalse(writeAdventureExport("{}") { throw SecurityException() })
    }

    @Test fun writeOrCloseFailureDoesNotReportSuccess() {
        val full = object : OutputStream() {
            override fun write(b: Int) { throw IOException("full") }
        }
        val failedClose = object : ByteArrayOutputStream() {
            override fun close() { throw IOException("failed to commit") }
        }
        assertFalse(writeAdventureExport("{}") { full })
        assertFalse(writeAdventureExport("{}") { failedClose })
    }

    @Test(expected = CancellationException::class)
    fun propagatesCancellation() {
        writeAdventureExport("{}") { throw CancellationException() }
    }
}
