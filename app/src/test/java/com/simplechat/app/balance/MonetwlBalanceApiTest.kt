package com.simplechat.app.balance

import java.io.IOException
import java.math.BigDecimal
import java.net.InetAddress
import java.net.ServerSocket
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class MonetwlBalanceApiTest {
    private val token = "mqb_unit_test_only"
    private val sample = """{"object":"balance","credits":12.345678,"yuan":12.3456,"updated_at":"2026-01-01T00:00:00Z"}"""

    @Test fun `numeric and string amounts retain decimal precision`() = runBlocking {
        val balance = api(sample).fetch(token)
        assertEquals(BigDecimal("12.345678"), balance.credits)
        assertEquals(BigDecimal("12.3456"), balance.yuan)
        assertEquals(Instant.parse("2026-01-01T00:00:00Z"), balance.updatedAt)
        val precise = "12345678901234567890.12345678901234567890"
        val result = api(sample.replace("12.345678", "\"$precise\"")).fetch(token)
        assertEquals(BigDecimal(precise), result.credits)
        assertEquals(BigDecimal(precise), api(sample.replace("12.345678", precise)).fetch(token).credits)
    }

    @Test fun `zero and debt balances are valid`() = runBlocking {
        val balance = api(sample.replace("12.345678", "0").replace("12.3456", "\"-0.2500\"")).fetch(token)
        assertEquals(BigDecimal.ZERO, balance.credits)
        assertEquals(BigDecimal("-0.2500"), balance.yuan)
    }

    @Test fun `malformed missing and invalid fields are rejected`() = runBlocking {
        val invalid = listOf(
            "", "not json", "[]", "null", "{}",
            sample.replace("\"object\":\"balance\",", ""),
            sample.replace("\"balance\"", "\"error\""),
            sample.replace("\"credits\":12.345678,", ""),
            sample.replace("\"yuan\":12.3456,", ""),
            sample.replace("12.345678", "null"),
            sample.replace("12.345678", "true"),
            sample.replace("12.345678", "{}"),
            sample.replace("12.3456,", "\"NaN\","),
            sample.replace("12.3456,", "\"Infinity\","),
            sample.replace("12.345678", "\"\""),
            sample.replace(",\"updated_at\":\"2026-01-01T00:00:00Z\"", ""),
            sample.replace("2026-01-01T00:00:00Z", "2026-99-19T06:14:21Z"),
            sample.replace("2026-01-01T00:00:00Z", "2026-11-19"),
        )
        for (body in invalid) expect(BalanceError.INVALID_RESPONSE) { api(body).fetch(token) }
    }

    @Test fun `invalid tokens fail before calling client`() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { error("Must not make a request") }.build()
        for (value in listOf("", " ", "mqb_", "sk_fake", "Bearer $token", "mqb_test\r\nX-Test: bad", "mqb_a b")) {
            expect(BalanceError.INVALID_TOKEN) { MonetwlBalanceApi(client).fetch(value) }
        }
    }

    @Test fun `fixed endpoint uses bearer header and bounded timeouts`() = runBlocking {
        val seen = AtomicReference<Request>()
        val readTimeout = AtomicReference<Int>()
        val callTimeout = AtomicReference<Long>()
        val client = OkHttpClient.Builder().readTimeout(0, TimeUnit.MILLISECONDS)
            .addInterceptor { chain ->
                seen.set(chain.request())
                readTimeout.set(chain.readTimeoutMillis())
                callTimeout.set(chain.call().timeout().timeoutNanos())
                response(chain.request(), 200, sample)
            }.build()
        MonetwlBalanceApi(client).fetch(" $token \n")
        val request = seen.get()
        assertEquals("GET", request.method)
        assertEquals("https://monetwl.com/balance-api/v1/balance", request.url.toString())
        assertNull(request.url.query)
        assertEquals("Bearer $token", request.header("Authorization"))
        assertEquals("application/json", request.header("Accept"))
        assertFalse(request.url.toString().contains(token))
        assertEquals(15_000, readTimeout.get().toInt())
        assertEquals(TimeUnit.SECONDS.toNanos(20), callTimeout.get().toLong())
        assertEquals(0, client.readTimeoutMillis)
    }

    @Test fun `http failures expose only categorized errors`() = runBlocking {
        val statuses = mapOf(401 to BalanceError.AUTH, 403 to BalanceError.AUTH,
            429 to BalanceError.RATE_LIMIT, 400 to BalanceError.SERVICE,
            404 to BalanceError.SERVICE, 500 to BalanceError.SERVICE, 503 to BalanceError.SERVICE)
        for ((code, reason) in statuses) {
            expect(reason) { api("private server body $token", code).fetch(token) }
        }
        expect(BalanceError.INVALID_RESPONSE) { api("", 204).fetch(token) }
    }

    @Test fun `network exception does not expose credentials or cause`() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { throw IOException("private $token") }.build()
        expect(BalanceError.NETWORK) { MonetwlBalanceApi(client).fetch(token) }
    }

    @Test fun `redirect is not followed even to another local origin`() = runBlocking {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { destination ->
            ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { origin ->
                val failure = AtomicReference<Throwable>()
                val server = thread(isDaemon = true) {
                    try {
                        origin.soTimeout = 3000
                        origin.accept().use { socket ->
                            socket.soTimeout = 3000
                            val reader = socket.getInputStream().bufferedReader()
                            while (!reader.readLine().isNullOrEmpty()) { /* Consume request headers. */ }
                            socket.getOutputStream().write(("HTTP/1.1 302 Found\r\n" +
                                "Location: http://127.0.0.1:${destination.localPort}/other\r\n" +
                                "Content-Length: 0\r\nConnection: close\r\n\r\n").toByteArray())
                        }
                    } catch (e: Exception) { failure.set(e) }
                }
                // Rewrite only inside this test; production has no configurable endpoint.
                val client = OkHttpClient.Builder().addInterceptor { chain ->
                    chain.proceed(chain.request().newBuilder()
                        .url("http://127.0.0.1:${origin.localPort}/balance-api/v1/balance").build())
                }.build()
                expect(BalanceError.SERVICE) { MonetwlBalanceApi(client).fetch(token) }
                server.join(4000)
                assertFalse(server.isAlive)
                assertNull(failure.get())
                destination.soTimeout = 200
                try {
                    destination.accept().use { fail("Redirect destination received a connection") }
                } catch (_: java.net.SocketTimeoutException) { /* No credential forwarding. */ }
            }
        }
    }

    @Test fun `coroutine cancellation cancels underlying call`() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val observed = AtomicReference<Call>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            observed.set(chain.call())
            entered.countDown()
            try {
                check(release.await(3, TimeUnit.SECONDS))
                response(chain.request(), 200, sample)
            } finally { finished.countDown() }
        }.build()
        val job = launch(start = CoroutineStart.UNDISPATCHED) { MonetwlBalanceApi(client).fetch(token) }
        try {
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            job.cancelAndJoin()
            assertTrue(job.isCancelled)
            assertTrue(observed.get().isCanceled())
        } finally {
            job.cancel()
            release.countDown()
            assertTrue(finished.await(3, TimeUnit.SECONDS))
        }
    }

    private fun api(body: String, code: Int = 200): MonetwlBalanceApi = MonetwlBalanceApi(
        OkHttpClient.Builder().addInterceptor { response(it.request(), code, body) }.build(),
    )

    private fun response(request: Request, code: Int, body: String): Response = Response.Builder()
        .request(request).protocol(Protocol.HTTP_1_1).code(code).message("Test response")
        .body(body.toResponseBody()).build()

    private suspend fun expect(reason: BalanceError, block: suspend () -> Unit) {
        try {
            block()
            fail("Expected $reason")
        } catch (e: BalanceRequestException) {
            assertEquals(reason, e.reason)
            assertEquals(reason.name, e.message)
            assertNull(e.cause)
        }
    }
}
