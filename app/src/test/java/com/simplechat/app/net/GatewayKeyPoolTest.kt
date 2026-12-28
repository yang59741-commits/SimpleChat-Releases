package com.simplechat.app.net

import com.simplechat.app.data.GatewayCredentials
import com.simplechat.app.data.GatewayKeyEntry
import com.simplechat.app.data.GatewayKeyStrategy
import com.simplechat.app.net.GatewayKeyFixtures.Fixture
import com.simplechat.app.net.GatewayKeyFixtures.creds
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GatewayKeyPoolTest {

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
