package com.simplechat.app.net

import com.simplechat.app.data.GatewayKeyStrategy
import com.simplechat.app.net.GatewayKeyFixtures.Fixture
import com.simplechat.app.net.GatewayKeyFixtures.creds
import java.io.IOException
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class GatewayKeyRetryTest {

    @Test
    fun `429 defaults to five minutes and honors a shorter server retry interval`() = runBlocking {
        assertEquals(300_000L, GatewayKeyPool.RATE_LIMIT_COOLDOWN_MS)
        assertEquals(600_000L, GatewayKeyPool.MAX_RATE_LIMIT_COOLDOWN_MS)

        // Case A: no Retry-After -> exact 5m (300_000 ms)
        run {
            val f = Fixture(initialTime = 10_000L)
            val c = creds(GatewayKeyStrategy.PRIORITY_FAILOVER, "pA", "k1" to "s1", "k2" to "s2")
            f.pool.executeStream(c) { key, onFail ->
                flow {
                    if (key == "s1") {
                        onFail(GatewayKeyPool.StreamAttemptFailure(StreamEvent.Error("429", code = 429), httpCode = 429, retryAfterMs = null))
                    } else {
                        emit(StreamEvent.Done)
                    }
                }
            }.toList()
            val health = f.pool.healthFlow.value["pA"]?.get("k1")!!
            assertEquals(GatewayKeyHealthStatus.COOLING_RATE_LIMIT, health.status)
            assertEquals(10_000L + 300_000L, health.cooldownUntilEpochMs)
            assertTrue(health.isCoolingAt(10_000L + 299_999L))
            assertFalse(health.isCoolingAt(10_000L + 300_000L))
        }

        // Case B: Retry-After: 420 (7m) -> respects 7m (420_000 ms)
        run {
            val f = Fixture(initialTime = 10_000L)
            val c = creds(GatewayKeyStrategy.PRIORITY_FAILOVER, "pB", "k1" to "s1", "k2" to "s2")
            val retryMs = GatewayKeyPool.parseRetryAfterMs("420")
            assertEquals(420_000L, retryMs)
            f.pool.executeStream(c) { key, onFail ->
                flow {
                    if (key == "s1") {
                        onFail(GatewayKeyPool.StreamAttemptFailure(StreamEvent.Error("429", code = 429), httpCode = 429, retryAfterMs = retryMs))
                    } else {
                        emit(StreamEvent.Done)
                    }
                }
            }.toList()
            val health = f.pool.healthFlow.value["pB"]?.get("k1")!!
            assertEquals(10_000L + 420_000L, health.cooldownUntilEpochMs)
        }

        // A thirty-second limit recovers at the advertised time.
        run {
            val f = Fixture(initialTime = 10_000L)
            val c = creds(GatewayKeyStrategy.PRIORITY_FAILOVER, "pC", "k1" to "s1", "k2" to "s2")
            val retryMs = GatewayKeyPool.parseRetryAfterMs("30")
            assertEquals(30_000L, retryMs)
            f.pool.executeStream(c) { key, onFail ->
                flow {
                    if (key == "s1") {
                        onFail(GatewayKeyPool.StreamAttemptFailure(StreamEvent.Error("429", code = 429), httpCode = 429, retryAfterMs = retryMs))
                    } else {
                        emit(StreamEvent.Done)
                    }
                }
            }.toList()
            val health = f.pool.healthFlow.value["pC"]?.get("k1")!!
            assertEquals(40_000L, health.cooldownUntilEpochMs)
            assertTrue(health.isCoolingAt(39_999L))
            assertFalse(health.isCoolingAt(40_000L))
        }

        // Case D: Retry-After: 900 (15m) -> clamped DOWN to 10m max (600_000 ms)
        run {
            val f = Fixture(initialTime = 10_000L)
            val c = creds(GatewayKeyStrategy.PRIORITY_FAILOVER, "pD", "k1" to "s1", "k2" to "s2")
            val retryMs = GatewayKeyPool.parseRetryAfterMs("900")
            assertEquals(900_000L, retryMs)
            f.pool.executeStream(c) { key, onFail ->
                flow {
                    if (key == "s1") {
                        onFail(GatewayKeyPool.StreamAttemptFailure(StreamEvent.Error("429", code = 429), httpCode = 429, retryAfterMs = retryMs))
                    } else {
                        emit(StreamEvent.Done)
                    }
                }
            }.toList()
            val health = f.pool.healthFlow.value["pD"]?.get("k1")!!
            assertEquals(10_000L + 600_000L, health.cooldownUntilEpochMs)
        }
    }

    @Test
    fun `parseRetryAfterMs handles integers, HTTP-date, and invalid headers`() {
        assertEquals(5_000L, GatewayKeyPool.parseRetryAfterMs("5"))
        assertEquals(0L, GatewayKeyPool.parseRetryAfterMs("0"))
        assertNull(GatewayKeyPool.parseRetryAfterMs("-5"))
        assertNull(GatewayKeyPool.parseRetryAfterMs(""))
        assertNull(GatewayKeyPool.parseRetryAfterMs("   "))
        assertNull(GatewayKeyPool.parseRetryAfterMs("NaN"))
        assertNull(GatewayKeyPool.parseRetryAfterMs("invalid"))

        val baseEpoch = 1_700_000_000_000L
        val futureHttpDate = DateTimeFormatter.RFC_1123_DATE_TIME
            .withZone(ZoneOffset.UTC)
            .format(Instant.ofEpochMilli(baseEpoch + 420_000L))
        assertEquals(420_000L, GatewayKeyPool.parseRetryAfterMs(futureHttpDate, nowEpochMs = baseEpoch))

        val pastHttpDate = DateTimeFormatter.RFC_1123_DATE_TIME
            .withZone(ZoneOffset.UTC)
            .format(Instant.ofEpochMilli(baseEpoch - 10_000L))
        assertEquals(0L, GatewayKeyPool.parseRetryAfterMs(pastHttpDate, nowEpochMs = baseEpoch))
    }

    @Test
    fun `HTTP error classification does not rotate 400 413 422 plain 404, rotates 404 ModelNotOpen and 429 quota`() = runBlocking {
        assertEquals(GatewayKeyFailureAction.NO_ROTATE, GatewayKeyPool.classifyHttpFailure(400, "bad request"))
        assertEquals(GatewayKeyFailureAction.NO_ROTATE, GatewayKeyPool.classifyHttpFailure(413, "payload too large"))
        assertEquals(GatewayKeyFailureAction.NO_ROTATE, GatewayKeyPool.classifyHttpFailure(422, "unprocessable"))
        assertEquals(GatewayKeyFailureAction.NO_ROTATE, GatewayKeyPool.classifyHttpFailure(404, "not found"))
        assertEquals(GatewayKeyFailureAction.ROTATE_AUTH_OR_QUOTA, GatewayKeyPool.classifyHttpFailure(404, "ModelNotOpen"))
        assertEquals(GatewayKeyFailureAction.ROTATE_AUTH_OR_QUOTA, GatewayKeyPool.classifyHttpFailure(404, "model_not_open"))
        assertEquals(GatewayKeyFailureAction.ROTATE_AUTH_OR_QUOTA, GatewayKeyPool.classifyHttpFailure(404, "not authorized"))
        assertEquals(GatewayKeyFailureAction.ROTATE_AUTH_OR_QUOTA, GatewayKeyPool.classifyHttpFailure(404, "该账号未开通此模型"))
        assertEquals(GatewayKeyFailureAction.ROTATE_AUTH_OR_QUOTA, GatewayKeyPool.classifyHttpFailure(401, null))
        assertEquals(GatewayKeyFailureAction.ROTATE_AUTH_OR_QUOTA, GatewayKeyPool.classifyHttpFailure(402, null))
        assertEquals(GatewayKeyFailureAction.ROTATE_AUTH_OR_QUOTA, GatewayKeyPool.classifyHttpFailure(403, null))
        assertEquals(GatewayKeyFailureAction.ROTATE_RATE_LIMIT, GatewayKeyPool.classifyHttpFailure(429, "Too many requests"))
        assertEquals(GatewayKeyFailureAction.ROTATE_AUTH_OR_QUOTA, GatewayKeyPool.classifyHttpFailure(429, "You exceeded your current quota"))
        assertEquals(GatewayKeyFailureAction.ROTATE_AUTH_OR_QUOTA, GatewayKeyPool.classifyHttpFailure(429, "insufficient_quota"))
        assertEquals(GatewayKeyFailureAction.ROTATE_AUTH_OR_QUOTA, GatewayKeyPool.classifyHttpFailure(429, "余额不足"))
        assertEquals(GatewayKeyFailureAction.ROTATE_TRANSIENT, GatewayKeyPool.classifyHttpFailure(500, null))
        assertEquals(GatewayKeyFailureAction.ROTATE_TRANSIENT, GatewayKeyPool.classifyHttpFailure(502, null))
        assertEquals(GatewayKeyFailureAction.ROTATE_TRANSIENT, GatewayKeyPool.classifyHttpFailure(503, null))
        assertEquals(GatewayKeyFailureAction.ROTATE_TRANSIENT, GatewayKeyPool.classifyHttpFailure(529, null))
        assertEquals(GatewayKeyFailureAction.ROTATE_AUTH_OR_QUOTA, GatewayKeyPool.classifyHttpFailure(418, "invalid_api_key"))
        assertEquals(GatewayKeyFailureAction.NO_ROTATE, GatewayKeyPool.classifyHttpFailure(418, "teapot"))

        // Verify 400/413/422/plain 404 do NOT rotate to key #2
        for (code in listOf(400, 413, 422, 404)) {
            val f = Fixture()
            val c = creds(GatewayKeyStrategy.PRIORITY_FAILOVER, "p-$code", "k1" to "s1", "k2" to "s2")
            val used = mutableListOf<String>()
            val events = f.pool.executeStream(c) { key, onFail ->
                used += key
                flow {
                    onFail(
                        GatewayKeyPool.StreamAttemptFailure(
                            event = StreamEvent.Error("HTTP $code", code = code),
                            httpCode = code,
                            serverMessage = "ordinary error",
                        ),
                    )
                }
            }.toList()
            assertEquals("code=$code must not rotate", listOf("s1"), used)
            assertTrue(f.waits.isEmpty())
            assertTrue(events.single() is StreamEvent.Error)
            assertNull(f.pool.healthFlow.value["p-$code"])
        }

        // Verify 404 with ModelNotOpen DOES rotate to key #2 and cools key #1 for 2 hours
        val f = Fixture(initialTime = 50_000L)
        val c = creds(GatewayKeyStrategy.PRIORITY_FAILOVER, "p-mno", "k1" to "s1", "k2" to "s2")
        val used = mutableListOf<String>()
        val events = f.pool.executeStream(c) { key, onFail ->
            used += key
            flow {
                if (key == "s1") {
                    onFail(
                        GatewayKeyPool.StreamAttemptFailure(
                            event = StreamEvent.Error("not found", code = 404),
                            httpCode = 404,
                            serverMessage = "ModelNotOpen: account does not have access",
                        ),
                    )
                } else {
                    emit(StreamEvent.Content("recovered"))
                    emit(StreamEvent.Done)
                }
            }
        }.toList()
        assertEquals(listOf("s1", "s2"), used)
        assertTrue(events.any { it is StreamEvent.Content && it.text == "recovered" })
        val health = f.pool.healthFlow.value["p-mno"]?.get("k1")!!
        assertEquals(GatewayKeyHealthStatus.COOLING_AUTH_OR_QUOTA, health.status)
        assertEquals(50_000L + GatewayKeyPool.AUTH_OR_QUOTA_COOLDOWN_MS, health.cooldownUntilEpochMs)
    }

    @Test
    fun `mid-stream protection never switches keys after any output event even on 500 or IOException`() = runBlocking {
        // Case 1: StreamEvent.Error(code = 500) after StreamEvent.Content
        run {
            val f = Fixture()
            val c = creds(GatewayKeyStrategy.PRIORITY_FAILOVER, "p-mid1", "k1" to "s1", "k2" to "s2")
            val used = mutableListOf<String>()
            val events = f.pool.executeStream(c) { key, _ ->
                used += key
                flow {
                    emit(StreamEvent.Content("partial text"))
                    emit(StreamEvent.Error("upstream 500", code = 500))
                }
            }.toList()
            assertEquals(listOf("s1"), used)
            assertTrue(f.waits.isEmpty())
            assertEquals(2, events.size)
            assertEquals(StreamEvent.Content("partial text"), events[0])
            assertTrue(events[1] is StreamEvent.Error)
        }

        // Case 2: IOException thrown after StreamEvent.Content
        run {
            val f = Fixture()
            val c = creds(GatewayKeyStrategy.PRIORITY_FAILOVER, "p-mid2", "k1" to "s1", "k2" to "s2")
            val used = mutableListOf<String>()
            val collected = mutableListOf<StreamEvent>()
            try {
                f.pool.executeStream(c) { key, _ ->
                    used += key
                    flow {
                        emit(StreamEvent.Content("halfway"))
                        throw IOException("stream reset mid-flight")
                    }
                }.collect { collected += it }
                fail("Expected IOException")
            } catch (e: IOException) {
                assertEquals("stream reset mid-flight", e.message)
            }
            assertEquals(listOf("s1"), used)
            assertEquals(listOf(StreamEvent.Content("halfway")), collected)
            assertTrue(f.waits.isEmpty())
        }
    }

    @Test
    fun `executeStream emits last failure when concurrent cooldown exhausts remaining keys during switch pause`() = runBlocking {
        var time = 1_000L
        lateinit var pool: GatewayKeyPool
        val c = creds(GatewayKeyStrategy.PRIORITY_FAILOVER, "p-race", "k1" to "s1", "k2" to "s2")
        pool = GatewayKeyPool(
            now = { time },
            wallClock = { time },
            pause = { ms ->
                time += ms
                // Simulate a concurrent request cooling k2 while this request pauses before switching
                pool.recordSingleKeyTestFailure("p-race", "k2", httpCode = 429, errorMessage = "rate limited")
            },
        )
        val events = pool.executeStream(c) { key, onFail ->
            flow {
                onFail(GatewayKeyPool.StreamAttemptFailure(StreamEvent.Error("429 on $key", code = 429), httpCode = 429))
            }
        }.toList()

        assertEquals(1, events.size)
        val err = events.single() as StreamEvent.Error
        assertEquals(429, err.code)
        assertEquals("429 on s1", err.message)
    }

    @Test
    fun `single-key upstream 502 retries once before the first content`() = runBlocking {
        for (recovers in listOf(false, true)) {
            val fixture = Fixture()
            val c = creds(GatewayKeyStrategy.PRIORITY_FAILOVER, "one", "id" to "fixture")
            var count = 0
            val events = fixture.pool.executeStream(c) { key, failAttempt ->
                assertEquals("fixture", key)
                flow {
                    count++
                    if (count == 1 || !recovers) failAttempt(GatewayKeyPool.StreamAttemptFailure(StreamEvent.Error("upstream", code = 502), httpCode = 502))
                    else { emit(StreamEvent.Content("ok")); emit(StreamEvent.Done) }
                }
            }.toList()
            assertEquals(2, count)
            assertEquals(1, fixture.waits.size)
            if (recovers) assertEquals(listOf(StreamEvent.Content("ok"), StreamEvent.Done), events)
            else assertEquals(502, (events.single() as StreamEvent.Error).code)
        }
    }

    @Test
    fun `gateway timeout and slow transient errors preserve failure without replaying on the same gateway`() = runBlocking {
        for (keys in listOf(arrayOf("a" to "first"), arrayOf("a" to "first", "b" to "second"))) {
            val c = creds(keys = keys)
            for ((code, elapsed) in listOf(504 to 0L, 502 to 15_000L, 503 to 40_000L, 529 to 14_999L)) {
                val f = Fixture()
                val error = StreamEvent.Error("upstream", code = code, retryable = true)
                val usage = StreamEvent.RequestCacheUsage(promptTokens = 17)
                var calls = 0
                val events = f.pool.executeStream(c) { _, failAttempt ->
                    flow {
                        calls++
                        f.time += elapsed
                        failAttempt(GatewayKeyPool.StreamAttemptFailure(error, requestCacheUsage = usage))
                    }
                }.toList()
                assertEquals(1, calls)
                assertEquals(listOf(usage, error), events)
                assertEquals(GatewayKeyHealthStatus.COOLING_TRANSIENT, f.pool.healthFlow.value["gw-1"]?.get("a")?.status)
            }
        }
    }

    @Test
    fun `inline 504 does not replay or rotate even on immediate failure`() = runBlocking {
        val error = StreamEvent.Error("timeout", code = 504)
        for (keys in listOf(arrayOf("a" to "first"), arrayOf("a" to "first", "b" to "second"))) {
            val f = Fixture()
            val events = f.pool.executeStream(creds(keys = keys)) { _, _ ->
                flow { emit(error); emit(StreamEvent.Done) }
            }.toList()
            assertEquals(listOf(error, StreamEvent.Done), events)
            assertTrue(f.waits.isEmpty())
        }
    }

    @Test
    fun `transient retry window spans key switches but does not block quota failover`() = runBlocking {
        val c = creds(keys = arrayOf("a" to "first", "b" to "second", "c" to "third"))
        for (status in listOf(503, 429)) {
            val f = Fixture()
            val used = mutableListOf<String>()
            val events = f.pool.executeStream(c) { key, failAttempt ->
                used += key
                flow {
                    f.time += 8_000L
                    if (key == "third") emit(StreamEvent.Content("ok"))
                    else failAttempt(GatewayKeyPool.StreamAttemptFailure(StreamEvent.Error(key, code = status)))
                }
            }.toList()
            if (status == 503) {
                assertEquals(listOf("first", "second"), used)
                assertEquals(StreamEvent.Error("second", code = 503), events.last())
            } else {
                assertEquals(listOf("first", "second", "third"), used)
                assertEquals(StreamEvent.Content("ok"), events.last())
            }
        }
    }

    @Test
    fun `inline error type without HTTP status rotates the key before content`() = runBlocking {
        val fixture = Fixture()
        val c = creds(GatewayKeyStrategy.PRIORITY_FAILOVER, "inline", "a" to "first", "b" to "second")
        val used = mutableListOf<String>()
        val events = fixture.pool.executeStream(c) { key, _ ->
            used += key
            flow {
                if (key == "first") {
                    val parsed = SseLineParser(ChatApi.defaultJson()).parse("""data: {"error":{"type":"rate_limit_error","message":"try later"}}""")
                    val error = (parsed as SseLineParser.Result.Events).events.single() as StreamEvent.Error
                    assertEquals(429, error.code)
                    emit(error)
                } else emit(StreamEvent.Content("ok"))
                emit(StreamEvent.Done)
            }
        }.toList()
        assertEquals(listOf("first", "second"), used)
        assertEquals(listOf(StreamEvent.KeyRotated, StreamEvent.Content("ok"), StreamEvent.Done), events)
    }

    @Test
    fun `executeStream preserves Error before Done order on immediate inline SSE error`() = runBlocking {
        val f = Fixture()
        // Single-key
        val singleCreds = creds(GatewayKeyStrategy.PRIORITY_FAILOVER, "p-inline-1", "k1" to "s1")
        val singleEvents = f.pool.executeStream(singleCreds) { _, _ ->
            flow {
                emit(StreamEvent.Error("overloaded", code = null))
                emit(StreamEvent.RequestCacheUsage(promptTokens = 10, cacheHitTokens = 0))
                emit(StreamEvent.Done)
            }
        }.toList()
        val singleErrorIdx = singleEvents.indexOfFirst { it is StreamEvent.Error }
        val singleDoneIdx = singleEvents.indexOfFirst { it is StreamEvent.Done }
        assertTrue("Expected Error event", singleErrorIdx >= 0)
        assertTrue("Expected Error before Done, got $singleEvents", singleDoneIdx > singleErrorIdx)

        // Multi-key
        val multiCreds = creds(GatewayKeyStrategy.PRIORITY_FAILOVER, "p-inline-2", "k1" to "s1", "k2" to "s2")
        val multiEvents = f.pool.executeStream(multiCreds) { _, _ ->
            flow {
                emit(StreamEvent.Error("overloaded", code = null))
                emit(StreamEvent.RequestCacheUsage(promptTokens = 10, cacheHitTokens = 0))
                emit(StreamEvent.Done)
            }
        }.toList()
        val multiErrorIdx = multiEvents.indexOfFirst { it is StreamEvent.Error }
        val multiDoneIdx = multiEvents.indexOfFirst { it is StreamEvent.Done }
        assertTrue("Expected Error event", multiErrorIdx >= 0)
        assertTrue("Expected Error before Done, got $multiEvents", multiDoneIdx > multiErrorIdx)
    }
}
