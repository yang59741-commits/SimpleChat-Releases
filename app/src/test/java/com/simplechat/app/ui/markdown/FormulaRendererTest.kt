package com.simplechat.app.ui.markdown

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FormulaRendererTest {
    @Test
    fun visibleAndBackgroundRequestsShareTheSamePreparedResultIncludingFailures() = runBlocking {
        val calls = AtomicInteger()
        val reader = Thread.currentThread()
        val renderer = FormulaRenderer { _, _ ->
            assertTrue(Thread.currentThread() !== reader)
            calls.incrementAndGet()
            null
        }
        val requests = List(12) { async { renderer.prepare("x^2", display = false) } }.awaitAll()
        assertEquals(1, calls.get())
        requests.forEach { assertSame(renderer.cached("x^2", false), it) }

        renderer.warm(MathPart.Display("x^2"))
        assertEquals(2, calls.get())
        assertNotSame(requests.first(), renderer.cached("x^2", true))
        renderer.warm(MathPart.Prose("body", mapOf('a' to "x^2", 'b' to "y^2")))
        assertEquals(3, calls.get())
        assertNotNull(renderer.cached("y^2", false))
    }
}
