package com.simplechat.app.net

import com.simplechat.app.data.GatewayCredentials
import com.simplechat.app.data.GatewayKeyEntry
import com.simplechat.app.data.GatewayKeyStrategy
import com.simplechat.app.net.anthropic.AnthropicApi
import com.simplechat.app.net.anthropic.AnthropicMessageParam
import com.simplechat.app.net.anthropic.AnthropicRequest
import com.simplechat.app.net.anthropic.AnthropicThinking
import java.io.IOException
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class GatewayKeyPoolTest {

    private class Fixture(initialTime: Long = 1_000_000L) {
        var time: Long = initialTime
        val waits = mutableListOf<Long>()
        val pool = GatewayKeyPool(
            now = { time },
            wallClock = { time },
            pause = { ms -> waits += ms; time += ms },
        )
    }

    private fun creds(
        strategy: GatewayKeyStrategy = GatewayKeyStrategy.PRIORITY_FAILOVER,
        profileId: String = "gw-1",
        vararg keys: Pair<String, String>,
    ): GatewayCredentials = GatewayCredentials(
        profileId = profileId,
        keys = keys.map { (id, secret) -> GatewayKeyEntry(id = id, key = secret, enabled = true) },
        strategy = strategy,
    )

    @Test
    fun `PRIORITY_FAILOVER switches on 401 and returns to primary key after 2h cooldown expires`() = runBlocking {
        val f = Fixture()
        val c = creds(GatewayKeyStrategy.PRIORITY_FAILOVER, "gw", "k1" to "secret-1", "k2" to "secret-2")
        val used = mutableListOf<String>()

        // Request 1: k1 returns 401 -> switches to k2 -> succeeds
        val r1 = f.pool.executeStream(c) { key, onFail ->
            used += key
            flow {
                if (key == "secret-1") {
                    onFail(GatewayKeyPool.StreamAttemptFailure(StreamEvent.Error("401", code = 401), httpCode = 401))
                } else {
                    emit(StreamEvent.Content("ok"))
                    emit(StreamEvent.Done)
                }
            }
        }.toList()
        assertEquals(listOf("secret-1", "secret-2"), used)
        assertEquals(listOf(GatewayKeyPool.SWITCH_DELAY_MS), f.waits)
        assertTrue(r1.any { it is StreamEvent.Content && it.text == "ok" })
        assertTrue(r1.none { it is StreamEvent.Error })

        // Request 2 (while k1 is still cooling): directly uses k2 with no switch wait
        f.time += GatewayKeyPool.AUTH_OR_QUOTA_COOLDOWN_MS - GatewayKeyPool.SWITCH_DELAY_MS - 1L
        val r2 = f.pool.executeStream(c) { key, _ ->
            used += key
            flow { emit(StreamEvent.Content("still-k2")); emit(StreamEvent.Done) }
        }.toList()
        assertEquals(listOf("secret-1", "secret-2", "secret-2"), used)
        assertEquals(1, f.waits.size)
        assertTrue(r2.any { it is StreamEvent.Content && it.text == "still-k2" })

        // Advance past 2h cooldown: PRIORITY_FAILOVER automatically returns to k1
        f.time += 1L
        f.pool.executeStream(c) { key, _ ->
            used += key
            flow { emit(StreamEvent.Content("back-to-k1")); emit(StreamEvent.Done) }
        }.toList()
        assertEquals(listOf("secret-1", "secret-2", "secret-2", "secret-1"), used)
    }

    @Test
    fun `STICKY_FAILOVER stays on backup key even after primary cooldown expires`() = runBlocking {
        val f = Fixture()
        val c = creds(GatewayKeyStrategy.STICKY_FAILOVER, "gw", "k1" to "secret-1", "k2" to "secret-2")
        val used = mutableListOf<String>()

        // Request 1: k1 fails 401 -> k2 succeeds and becomes sticky
        f.pool.executeStream(c) { key, onFail ->
            used += key
            flow {
                if (key == "secret-1") {
                    onFail(GatewayKeyPool.StreamAttemptFailure(StreamEvent.Error("401", code = 401), httpCode = 401))
                } else {
                    emit(StreamEvent.Content("ok"))
                    emit(StreamEvent.Done)
                }
            }
        }.toList()
        assertEquals(listOf("secret-1", "secret-2"), used)

        // Advance way past 2h cooldown -> k1 is healthy again, yet STICKY_FAILOVER keeps k2
        f.time += GatewayKeyPool.AUTH_OR_QUOTA_COOLDOWN_MS + 60_000L
        f.pool.executeStream(c) { key, _ ->
            used += key
            flow { emit(StreamEvent.Content("sticky")); emit(StreamEvent.Done) }
        }.toList()
        assertEquals(listOf("secret-1", "secret-2", "secret-2"), used)

        // When k2 later fails 401 -> rotates back to k1 and sticks to k1
        f.pool.executeStream(c) { key, onFail ->
            used += key
            flow {
                if (key == "secret-2") {
                    onFail(GatewayKeyPool.StreamAttemptFailure(StreamEvent.Error("401", code = 401), httpCode = 401))
                } else {
                    emit(StreamEvent.Content("back")); emit(StreamEvent.Done)
                }
            }
        }.toList()
        f.time += GatewayKeyPool.AUTH_OR_QUOTA_COOLDOWN_MS + 60_000L
        f.pool.executeStream(c) { key, _ ->
            used += key
            flow { emit(StreamEvent.Content("stay-k1")); emit(StreamEvent.Done) }
        }.toList()
        assertEquals(listOf("secret-1", "secret-2", "secret-2", "secret-2", "secret-1", "secret-1"), used)
    }

    @Test
    fun `ROUND_ROBIN rotates across keys and skips cooling keys`() = runBlocking {
        val f = Fixture()
        val c = creds(
            GatewayKeyStrategy.ROUND_ROBIN,
            "gw",
            "k1" to "s1",
            "k2" to "s2",
            "k3" to "s3",
        )
        val used = mutableListOf<String>()

        repeat(4) {
            f.pool.executeStream(c) { key, _ ->
                used += key
                flow { emit(StreamEvent.Content("ok")); emit(StreamEvent.Done) }
            }.toList()
        }
        assertEquals(listOf("s1", "s2", "s3", "s1"), used)

        // Next in turn is s2 -> make s2 hit 429 -> fails over to s3
        f.pool.executeStream(c) { key, onFail ->
            used += key
            flow {
                if (key == "s2") {
                    onFail(GatewayKeyPool.StreamAttemptFailure(StreamEvent.Error("429", code = 429), httpCode = 429))
                } else {
                    emit(StreamEvent.Content("ok")); emit(StreamEvent.Done)
                }
            }
        }.toList()
        assertEquals(listOf("s1", "s2", "s3", "s1", "s2", "s3"), used)

        // While s2 is cooling, next requests rotate s1 -> s3 -> s1
        repeat(3) {
            f.pool.executeStream(c) { key, _ ->
                used += key
                flow { emit(StreamEvent.Content("ok")); emit(StreamEvent.Done) }
            }.toList()
        }
        assertEquals(listOf("s1", "s2", "s3", "s1", "s2", "s3", "s1", "s3", "s1"), used)
    }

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
    fun `failover can reach the fifth configured key`() = runBlocking {
        val f = Fixture()
        val c = creds(
            GatewayKeyStrategy.PRIORITY_FAILOVER,
            "p5",
            "k1" to "s1",
            "k2" to "s2",
            "k3" to "s3",
            "k4" to "s4",
            "k5" to "s5",
        )
        val used = mutableListOf<String>()
        val events = f.pool.executeStream(c) { key, onFail ->
            used += key
            flow {
                if (key == "s5") emit(StreamEvent.Done)
                else onFail(GatewayKeyPool.StreamAttemptFailure(StreamEvent.Error("401", code = 401), httpCode = 401))
            }
        }.toList()
        assertEquals(listOf("s1", "s2", "s3", "s4", "s5"), used)
        assertEquals(List(4) { GatewayKeyPool.SWITCH_DELAY_MS }, f.waits)
        assertEquals(List(4) { StreamEvent.KeyRotated } + StreamEvent.Done, events)
        val nextUsed = mutableListOf<String>()
        f.pool.executeStream(c) { key, _ ->
            nextUsed += key
            flow { emit(StreamEvent.Content("still healthy")); emit(StreamEvent.Done) }
        }.toList()
        assertEquals(listOf("s5"), nextUsed)
    }

    @Test
    fun `all keys cooling returns readable cooldown error and resetCooldown immediately restores keys`() = runBlocking {
        val f = Fixture(initialTime = 1_000L)
        val c = creds(GatewayKeyStrategy.PRIORITY_FAILOVER, "p-cool", "k1" to "s1", "k2" to "s2")
        var attempts = 0

        // Both keys hit 429 on first request
        f.pool.executeStream(c) { _, onFail ->
            attempts++
            flow {
                onFail(GatewayKeyPool.StreamAttemptFailure(StreamEvent.Error("429", code = 429), httpCode = 429))
            }
        }.toList()
        assertEquals(2, attempts)

        // Second request fails fast with readable cooldown message and zero network attempts
        val coolingEvents = f.pool.executeStream(c) { _, _ ->
            attempts++
            flow { emit(StreamEvent.Done) }
        }.toList()
        assertEquals(2, attempts)
        val err = coolingEvents.single() as StreamEvent.Error
        assertEquals(429, err.code)
        assertTrue("Expected a readable remaining duration: ${err.message}", err.message.contains("0:05:00"))

        // Also check unary execute fails fast when all keys cooling
        val unaryResult = f.pool.execute(c) { attempts++; "ok" }
        assertTrue(unaryResult.isFailure)
        assertEquals(err.message, unaryResult.exceptionOrNull()!!.message)
        assertEquals(2, attempts)

        // Reset only k1 -> k1 immediately works while k2 remains cooling
        f.pool.resetCooldown("p-cool", keyId = "k1")
        val afterPartialReset = f.pool.healthFlow.value["p-cool"]!!
        assertEquals(GatewayKeyHealthStatus.HEALTHY, afterPartialReset["k1"]?.status)
        assertEquals(GatewayKeyHealthStatus.COOLING_RATE_LIMIT, afterPartialReset["k2"]?.status)

        val usedAfterReset = mutableListOf<String>()
        f.pool.executeStream(c) { key, _ ->
            usedAfterReset += key
            flow { emit(StreamEvent.Content("restored")); emit(StreamEvent.Done) }
        }.toList()
        assertEquals(listOf("s1"), usedAfterReset)

        // Reset all keys -> k2 is restored too
        f.pool.resetCooldown("p-cool", keyId = null)
        assertEquals(GatewayKeyHealthStatus.HEALTHY, f.pool.healthFlow.value["p-cool"]?.get("k2")?.status)
    }

    @Test
    fun `healthFlow updates and recordSingleKeyTestSuccess clears cooldown without storing plaintext keys`() = runBlocking {
        val f = Fixture(initialTime = 5_000L)
        f.pool.recordSingleKeyTestFailure(
            profileId = "p-health",
            keyId = "key-id-1",
            httpCode = 429,
            errorMessage = "rate limited",
            retryAfterMs = 60_000L,
        )
        val failed = f.pool.healthFlow.value["p-health"]?.get("key-id-1")!!
        assertEquals(GatewayKeyHealthStatus.COOLING_RATE_LIMIT, failed.status)
        assertEquals(5_000L + 60_000L, failed.cooldownUntilEpochMs)
        assertEquals(1, failed.failCount)
        assertEquals(1, failed.consecutiveFailures)
        assertEquals("rate limited", failed.lastError)
        assertTrue(failed.isCoolingAt(5_000L))

        f.pool.recordSingleKeyTestSuccess("p-health", "key-id-1")
        val recovered = f.pool.healthFlow.value["p-health"]?.get("key-id-1")!!
        assertEquals(GatewayKeyHealthStatus.HEALTHY, recovered.status)
        assertEquals(0L, recovered.cooldownUntilEpochMs)
        assertEquals(0, recovered.consecutiveFailures)
        assertEquals(1, recovered.successCount)
        assertEquals(1, recovered.failCount)
        assertNull(recovered.lastError)
        assertFalse(recovered.isCoolingAt(5_000L))

        // Single-key direct execution never blocks even if key previously cooled down
        val singleCreds = creds(GatewayKeyStrategy.PRIORITY_FAILOVER, "p-single", "only-key" to "sk-super-secret-plaintext")
        f.pool.recordSingleKeyTestFailure("p-single", "only-key", 429, "rate limit")
        var singleRuns = 0
        f.pool.executeStream(singleCreds) { key, _ ->
            singleRuns++
            assertEquals("sk-super-secret-plaintext", key)
            flow { emit(StreamEvent.Content("direct")); emit(StreamEvent.Done) }
        }.toList()
        assertEquals(1, singleRuns)
        val healthDump = f.pool.healthFlow.value.toString()
        assertFalse("Plaintext API key must never appear in healthFlow", healthDump.contains("sk-super-secret-plaintext"))
    }

    @Test
    fun `ChatApi end-to-end failover for OpenAI stream, Anthropic stream, fetchModelMetadata, and multi-tool affinity`() = runBlocking {
        val f = Fixture(initialTime = 100_000L)
        val json = ChatApi.defaultJson()

        // 1. OpenAI streamChat failover on 429 + Retry-After: 30
        run {
            val seenAuth = mutableListOf<String>()
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val auth = chain.request().header("Authorization").orEmpty()
                seenAuth += auth
                if (auth == "Bearer secret-a") {
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(429)
                        .message("Too Many Requests")
                        .header("Retry-After", "30")
                        .body("""{"error":{"message":"slow down"}}""".toResponseBody("application/json".toMediaType()))
                        .build()
                } else {
                    val sse = """
                        data: {"choices":[{"delta":{"content":"hello from b"}}]}

                        data: {"choices":[{"delta":{},"finish_reason":"stop"}]}

                        data: [DONE]

                    """.trimIndent()
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(sse.toResponseBody("text/event-stream".toMediaType()))
                        .build()
                }
            }.build()
            val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json, f.pool)
            val c = creds(GatewayKeyStrategy.PRIORITY_FAILOVER, "openai-e2e", "ka" to "secret-a", "kb" to "secret-b")
            val events = api.streamChat(
                baseUrl = "https://relay.example.test/v1",
                apiKey = "secret-a",
                model = ModelInfo("gpt-4o", "GPT-4o"),
                messages = listOf(OutMessageDto("user", MessageContent.text("hi"))),
                thinkingEnabled = false,
                credentials = c,
            ).toList()

            assertEquals(listOf("Bearer secret-a", "Bearer secret-b"), seenAuth)
            assertEquals(listOf("hello from b"), events.filterIsInstance<StreamEvent.Content>().map { it.text })
            assertTrue(events.none { it is StreamEvent.Error })
            assertEquals(
                100_000L + 30_000L,
                f.pool.healthFlow.value["openai-e2e"]?.get("ka")?.cooldownUntilEpochMs,
            )
        }

        // 2. Anthropic streamMessage failover on 401
        run {
            val seenAuth = mutableListOf<String>()
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val auth = chain.request().header("x-api-key").orEmpty()
                seenAuth += auth
                assertNull(chain.request().header("Authorization"))
                if (auth == "anth-a") {
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(401)
                        .message("Unauthorized")
                        .body("""{"error":{"message":"invalid key"}}""".toResponseBody("application/json".toMediaType()))
                        .build()
                } else {
                    val sse = listOf(
                        """data: {"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
                        """data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"claude ok"}}""",
                        """data: {"type":"content_block_stop","index":0}""",
                        """data: {"type":"message_delta","delta":{"stop_reason":"end_turn"}}""",
                        """data: {"type":"message_stop"}""",
                    ).joinToString("\n") + "\n"
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(sse.toResponseBody("text/event-stream".toMediaType()))
                        .build()
                }
            }.build()
            val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json, f.pool)
            val c = creds(GatewayKeyStrategy.PRIORITY_FAILOVER, "anth-e2e", "ka" to "anth-a", "kb" to "anth-b")
            val events = api.streamMessage(
                baseUrl = "https://relay.example.test",
                apiKey = "anth-a",
                request = AnthropicRequest(
                    model = "claude-sonnet-4-5",
                    system = "sys",
                    messages = listOf(AnthropicMessageParam(AnthropicMessageParam.RoleUser, MessageContent.text("hi"))),
                    thinking = AnthropicThinking.Disabled,
                    maxTokens = 256,
                ),
                credentials = c,
            ).toList()

            assertEquals(listOf("anth-a", "anth-b"), seenAuth)
            assertEquals(listOf("claude ok"), events.filterIsInstance<StreamEvent.TextDelta>().map { it.text })
            assertTrue(events.none { it is StreamEvent.Error })
        }

        // 3. fetchModelMetadata(credentials) rotates while fetchModelMetadata(apiKey) stays direct single-key
        run {
            val seenAuth = mutableListOf<String>()
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val auth = chain.request().header("Authorization").orEmpty()
                seenAuth += auth
                if (auth == "Bearer bad-key") {
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(401)
                        .message("Unauthorized")
                        .body("""{"error":{"message":"bad key"}}""".toResponseBody("application/json".toMediaType()))
                        .build()
                } else {
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("""{"data":[{"id":"m1"}]}""".toResponseBody("application/json".toMediaType()))
                        .build()
                }
            }.build()
            val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json, f.pool)
            // Direct single-key test does NOT failover
            val single = api.fetchModelMetadata("https://relay.example.test/v1", "bad-key")
            assertTrue(single.isFailure)
            assertEquals(401, (single.exceptionOrNull() as GatewayHttpException).code)
            assertEquals(listOf("Bearer bad-key"), seenAuth)

            // Pool-backed fetch rotates from bad-key to good-key
            seenAuth.clear()
            val c = creds(GatewayKeyStrategy.PRIORITY_FAILOVER, "models-e2e", "k1" to "bad-key", "k2" to "good-key")
            val pooled = api.fetchModelMetadata("https://relay.example.test/v1", c).getOrThrow()
            assertEquals(listOf("m1"), pooled.map { it.id })
            assertEquals(listOf("Bearer bad-key", "Bearer good-key"), seenAuth)
        }

        // 4. Multi-tool SearchChatStream keeps session affinity (preferredKeyId) even under ROUND_ROBIN
        run {
            val seenAuth = mutableListOf<String>()
            var turn = 0
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                seenAuth += chain.request().header("Authorization").orEmpty()
                val sse = if (turn++ == 0) {
                    """
                        data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_1","function":{"name":"web_search","arguments":"{\"query\":\"kotlin\"}"}}]}}]}

                        data: {"choices":[{"delta":{},"finish_reason":"tool_calls"}]}

                        data: [DONE]

                    """.trimIndent()
                } else {
                    """
                        data: {"choices":[{"delta":{"content":"final answer"}}]}

                        data: {"choices":[{"delta":{},"finish_reason":"stop"}]}

                        data: [DONE]

                    """.trimIndent()
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(sse.toResponseBody("text/event-stream".toMediaType()))
                    .build()
            }.build()
            val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json, f.pool)
            val c = creds(GatewayKeyStrategy.ROUND_ROBIN, "tool-rr", "k1" to "rr-1", "k2" to "rr-2")
            val events = api.streamChat(
                baseUrl = "https://relay.example.test/v1",
                apiKey = "rr-1",
                model = ModelInfo("gpt-4o", "GPT-4o"),
                messages = listOf(OutMessageDto("user", MessageContent.text("search kotlin"))),
                thinkingEnabled = false,
                search = { listOf(WebSource("https://kotlinlang.org", "Kotlin", "Kotlin lang")) },
                credentials = c,
            ).toList()
            // Both tool-call turn and final answer turn stay pinned to rr-1!
            assertEquals(listOf("Bearer rr-1", "Bearer rr-1"), seenAuth)
            assertEquals(listOf("final answer"), events.filterIsInstance<StreamEvent.Content>().map { it.text })
        }

        // 5. OpenAI 404 with JSON error.code=ModelNotOpen (not in error.message) still rotates via rawBody
        run {
            val seenAuth = mutableListOf<String>()
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val auth = chain.request().header("Authorization").orEmpty()
                seenAuth += auth
                if (auth == "Bearer k-unopened") {
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(404)
                        .message("Not Found")
                        .body("""{"error":{"code":"ModelNotOpen","message":"resource unavailable"}}""".toResponseBody("application/json".toMediaType()))
                        .build()
                } else {
                    val sse = """
                        data: {"choices":[{"delta":{"content":"opened ok"}}]}

                        data: {"choices":[{"delta":{},"finish_reason":"stop"}]}

                        data: [DONE]

                    """.trimIndent()
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(sse.toResponseBody("text/event-stream".toMediaType()))
                        .build()
                }
            }.build()
            val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json, f.pool)
            val c = creds(GatewayKeyStrategy.PRIORITY_FAILOVER, "mno-e2e", "k1" to "k-unopened", "k2" to "k-opened")
            val events = api.streamChat(
                baseUrl = "https://relay.example.test/v1",
                apiKey = "k-unopened",
                model = ModelInfo("doubao-pro", "Doubao"),
                messages = listOf(OutMessageDto("user", MessageContent.text("hi"))),
                thinkingEnabled = false,
                credentials = c,
            ).toList()
            assertEquals(listOf("Bearer k-unopened", "Bearer k-opened"), seenAuth)
            assertEquals(listOf("opened ok"), events.filterIsInstance<StreamEvent.Content>().map { it.text })
            assertEquals(
                GatewayKeyHealthStatus.COOLING_AUTH_OR_QUOTA,
                f.pool.healthFlow.value["mno-e2e"]?.get("k1")?.status,
            )
        }

        // 6. Multi-tool AnthropicMemoryStream keeps session affinity (preferredKeyId) even under ROUND_ROBIN
        run {
            val seenAuth = mutableListOf<String>()
            var turn = 0
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                seenAuth += chain.request().header("x-api-key").orEmpty()
                assertNull(chain.request().header("Authorization"))
                val sse = if (turn++ == 0) {
                    listOf(
                        """data: {"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"tu_1","name":"read_memories","input":{}}}""",
                        """data: {"type":"content_block_stop","index":0}""",
                        """data: {"type":"message_delta","delta":{"stop_reason":"tool_use"}}""",
                        """data: {"type":"message_stop"}""",
                    ).joinToString("\n") + "\n"
                } else {
                    listOf(
                        """data: {"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
                        """data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"memory ok"}}""",
                        """data: {"type":"content_block_stop","index":0}""",
                        """data: {"type":"message_delta","delta":{"stop_reason":"end_turn"}}""",
                        """data: {"type":"message_stop"}""",
                    ).joinToString("\n") + "\n"
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(sse.toResponseBody("text/event-stream".toMediaType()))
                    .build()
            }.build()
            val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json, f.pool)
            val c = creds(GatewayKeyStrategy.ROUND_ROBIN, "anth-tool-rr", "k1" to "arr-1", "k2" to "arr-2")
            val memoryTools = object : MemoryTools {
                override val policy: String = "policy"
                override val definitions: List<ToolDto> = listOf(
                    ToolDto(
                        function = buildJsonObject {
                            put("name", "read_memories")
                            put("description", "read")
                            put("parameters", buildJsonObject { put("type", "object") })
                        },
                    ),
                )
                override suspend fun execute(name: String, arguments: String): String = """{"status":"ok"}"""
            }
            val events = api.streamMessage(
                baseUrl = "https://relay.example.test",
                apiKey = "arr-1",
                request = AnthropicRequest(
                    model = "claude-sonnet-4-5",
                    system = "sys",
                    messages = listOf(AnthropicMessageParam(AnthropicMessageParam.RoleUser, MessageContent.text("remember"))),
                    thinking = AnthropicThinking.Disabled,
                    maxTokens = 256,
                ),
                memoryTools = memoryTools,
                credentials = c,
            ).toList()
            assertEquals(listOf("arr-1", "arr-1"), seenAuth)
            assertEquals(listOf("memory ok"), events.filterIsInstance<StreamEvent.TextDelta>().map { it.text })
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

    @Test
    fun `peekPreferredKey never returns disabled parked keys`() {
        val f = Fixture()
        val disabledOnly = GatewayCredentials(
            profileId = "p-disabled",
            keys = listOf(GatewayKeyEntry(id = "k1", label = "Old", key = "sk-parked-secret", enabled = false)),
            strategy = GatewayKeyStrategy.PRIORITY_FAILOVER,
        )
        assertEquals("", f.pool.peekPreferredKey(disabledOnly))
    }
}
