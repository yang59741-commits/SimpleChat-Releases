package com.simplechat.app.net

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SearchKeyPoolTest {
    private class Fixture {
        var time = 0L
        val waits = mutableListOf<Long>()
        val pool = SearchKeyPool(now = { time }, pause = { waits += it; time += it })
    }

    @Test fun `successful and empty responses keep the working key and pace requests`() = runBlocking {
        val fixture = Fixture()
        val keys = mutableListOf<String>()
        repeat(3) { fixture.pool.search(listOf("one", "two")) { keys += it; emptyList<WebSource>() } }
        assertEquals(listOf("one", "one", "one"), keys)
        assertEquals(listOf(10_000L, 10_000L), fixture.waits)
    }

    @Test fun `rejected key is skipped for six hours while next healthy key remains sticky`() = runBlocking {
        val fixture = Fixture()
        val keys = mutableListOf<String>()
        fixture.pool.search(listOf("one", "two")) { keys += it; if (it == "one") throw SearchKeyRejected(401); "ok" }
        fixture.pool.search(listOf("one", "two")) { keys += it; "ok" }
        assertEquals(listOf("one", "two", "two"), keys)
        fixture.time += 6 * 60 * 60 * 1000L
        fixture.pool.search(listOf("one", "two")) { keys += it; if (it == "two") throw SearchKeyRejected(433); "ok" }
        assertEquals(listOf("one", "two", "two", "two", "one"), keys)
    }

    @Test fun `rate limit pauses entire provider without switching and resumes same key`() = runBlocking {
        val fixture = Fixture()
        val keys = mutableListOf<String>()
        try { fixture.pool.search(listOf("one", "two")) { keys += it; throw SearchRateLimited(60_000) }; fail("Expected limit") }
        catch (error: AppTextException) { assertEquals(R.string.web_err_rate_cooling_down, error.text.resId) }
        try { fixture.pool.search(listOf("one", "two")) { keys += it }; fail("Expected cooldown") }
        catch (error: AppTextException) { assertEquals(R.string.web_err_rate_cooling_down, error.text.resId) }
        assertEquals(listOf("one"), keys)
        fixture.time = 60_000
        fixture.pool.search(listOf("one", "two")) { keys += it }
        assertEquals(listOf("one", "one"), keys)
    }

    @Test fun `all rejected keys fail fast next time then recover or accept replacement`() = runBlocking {
        val fixture = Fixture()
        var attempts = 0
        repeat(2) {
            try { fixture.pool.search(listOf("one", "two")) { attempts++; throw SearchKeyRejected(403) }; fail("Expected no healthy key") }
            catch (error: AppTextException) { assertEquals(R.string.web_err_keys_cooling_down, error.text.resId) }
        }
        assertEquals(2, attempts)
        fixture.time += 6 * 60 * 60 * 1000L
        fixture.pool.search(listOf("one", "two")) { attempts++; "recovered" }
        assertEquals(3, attempts)
        fixture.pool.search(listOf("replacement")) { assertEquals("replacement", it); attempts++ }
        assertEquals(4, attempts)
    }

    @Test fun `network failure and cancellation never cool or switch keys`() = runBlocking {
        for (failure in listOf(IOException("offline"), CancellationException("stopped"))) {
            val fixture = Fixture()
            val keys = mutableListOf<String>()
            try { fixture.pool.search(listOf("one", "two")) { keys += it; throw failure }; fail("Expected failure") }
            catch (error: Exception) { assertSame(failure, error) }
            fixture.pool.search(listOf("one", "two")) { keys += it }
            assertEquals(listOf("one", "one"), keys)
        }
    }

    @Test fun `rate status is separate from invalid key statuses and retry after defaults safely`() {
        for (provider in WebSearchProvider.entries) {
            listOf(401, 402, 403).forEach { assertTrue(WebSearchApi.isKeyRejected(it, provider)) }
            listOf(400, 404, 408, 429, 500, 503).forEach { assertFalse(WebSearchApi.isKeyRejected(it, provider)) }
        }
        assertTrue(WebSearchApi.isKeyRejected(432, WebSearchProvider.TAVILY))
        assertFalse(WebSearchApi.isKeyRejected(432, WebSearchProvider.BOCHA))
        assertEquals(5000L, WebSearchApi.retryAfterMillis("5"))
        assertEquals(60_000L, WebSearchApi.retryAfterMillis("invalid"))
        assertEquals(60_000L, WebSearchApi.retryAfterMillis("NaN"))
    }
}
