package com.simplechat.app.net

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class SearchKeyPoolTest {
    private class Fixture {
        var time = 0L
        val waits = mutableListOf<Long>()
        val pool = SearchKeyPool(now = { time }, pause = { waits += it; time += it })
    }

    @Test fun `successful and empty responses keep the working key and pace requests`() = runBlocking {
        assertEquals(2, SearchKeyPool.MAX_CONCURRENT)
        assertEquals(400L, SearchKeyPool.MIN_INTERVAL_MS)
        val fixture = Fixture()
        val keys = mutableListOf<String>()
        repeat(3) { fixture.pool.search(listOf("one", "two")) { keys += it; emptyList<WebSource>() } }
        assertEquals(listOf("one", "one", "one"), keys)
        assertEquals(listOf(SearchKeyPool.MIN_INTERVAL_MS, SearchKeyPool.MIN_INTERVAL_MS), fixture.waits)
    }

    @Test fun `parallel searches run concurrently up to pool limit without serializing network waits`() = runBlocking {
        var time = 0L
        val wake = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val pool = SearchKeyPool(now = { time }, pause = { wait ->
            val target = time + wait
            wake.await()
            time = maxOf(time, target)
        })
        val starts = mutableListOf<Long>()
        var active = 0
        var maxConcurrent = 0
        val jobs = (1..5).map { idx ->
            async(start = CoroutineStart.UNDISPATCHED) {
                pool.search(listOf("one")) {
                    starts += time
                    active++
                    maxConcurrent = maxOf(maxConcurrent, active)
                    finish.await()
                    active--
                    idx
                }
            }
        }
        wake.complete(Unit)
        yield()
        finish.complete(Unit)
        assertEquals(listOf(1, 2, 3, 4, 5), jobs.awaitAll())
        assertEquals(SearchKeyPool.MAX_CONCURRENT, maxConcurrent)
        assertTrue(starts.zipWithNext().all { (a, b) -> b - a >= SearchKeyPool.MIN_INTERVAL_MS })
    }

    @Test fun `queued attempts recheck provider and key cooldowns after pacing`() = runBlocking {
        for (failure in listOf(SearchRateLimited(60_000), SearchKeyRejected(401))) {
            var time = 0L
            val reject = CompletableDeferred<Unit>()
            val wake = CompletableDeferred<Unit>()
            val pool = SearchKeyPool(now = { time }, pause = { wait -> wake.await(); time += wait })
            val first = async(start = CoroutineStart.UNDISPATCHED) {
                runCatching { pool.search(listOf("one")) { reject.await(); throw failure } }
            }
            val used = mutableListOf<String>()
            val queued = async(start = CoroutineStart.UNDISPATCHED) {
                runCatching { pool.search(listOf("one", "two")) { used += it } }
            }
            reject.complete(Unit)
            yield()
            wake.complete(Unit)
            val firstError = first.await().exceptionOrNull() as AppTextException
            val result = queued.await()
            if (failure is SearchRateLimited) {
                assertEquals(R.string.web_err_rate_cooling_down, firstError.text.resId)
                assertEquals(R.string.web_err_rate_cooling_down, (result.exceptionOrNull() as AppTextException).text.resId)
                assertTrue(used.isEmpty())
            } else {
                assertEquals(R.string.web_err_keys_cooling_down, firstError.text.resId)
                result.getOrThrow()
                assertEquals(listOf("two"), used)
            }
        }
    }

    @Test fun `late success preserves a newer rejection of the same key`() = runBlocking {
        val fixture = Fixture()
        val finish = CompletableDeferred<Unit>()
        val older = async(start = CoroutineStart.UNDISPATCHED) {
            fixture.pool.search(listOf("one")) { finish.await() }
        }
        val newer = runCatching { fixture.pool.search(listOf("one")) { throw SearchKeyRejected(401) } }
        assertEquals(R.string.web_err_keys_cooling_down, (newer.exceptionOrNull() as AppTextException).text.resId)
        finish.complete(Unit)
        older.await()
        val used = mutableListOf<String>()
        fixture.pool.search(listOf("one", "two")) { used += it }
        assertEquals(listOf("two"), used)
    }

    @Test fun `fifth key can return a healthy result after sixty seconds of failover`() = runBlocking {
        val fixture = Fixture()
        val keys = listOf("one", "two", "three", "four", "five")
        val attempted = mutableListOf<String>()
        val result = fixture.pool.search(keys) { key ->
            attempted += key
            fixture.time += 11_800L
            if (key != keys.last()) throw SearchKeyRejected(401)
            "found"
        }
        assertEquals(keys, attempted)
        assertEquals("found", result)
        assertEquals(61_000L, fixture.time)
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
