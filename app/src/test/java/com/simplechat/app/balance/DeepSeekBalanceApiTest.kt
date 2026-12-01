package com.simplechat.app.balance

import java.math.BigDecimal
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

class DeepSeekBalanceApiTest {
    private val token = "sk_unit-test-only"
    private val entry =
        """{"currency":"CNY","total_balance":"10.25","granted_balance":"0.00","topped_up_balance":"10.25"}"""
    private val emptyBalance = """{"is_available":false,"balance_infos":[]}"""

    @Test fun `uses fixed official endpoint and bearer header`() = runBlocking {
        val seen = AtomicReference<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            seen.set(chain.request())
            response(chain.request(), emptyBalance)
        }.build()

        assertEquals(DeepSeekBalance(false, emptyList()), DeepSeekBalanceApi(client).fetch(" $token "))
        val request = seen.get()
        assertEquals("GET", request.method)
        assertEquals("https://api.deepseek.com/user/balance", request.url.toString())
        assertEquals("Bearer $token", request.header("Authorization"))
        assertEquals("application/json", request.header("Accept"))
        assertNull(request.body)
    }

    @Test fun `preserves both currencies and exact signed amounts`() = runBlocking {
        val precise = "12345678901234567890.12345678901234567890"
        val result = api(
            """
            {
              "is_available": true,
              "balance_infos": [
                {"currency":"CNY","total_balance":"$precise","granted_balance":0,"topped_up_balance":$precise},
                {"currency":"USD","total_balance":-0.2500,"granted_balance":"0.00","topped_up_balance":"-0.2500"}
              ]
            }
            """.trimIndent(),
        ).fetch(token)

        assertEquals(
            DeepSeekBalance(
                true,
                listOf(
                    DeepSeekCurrencyBalance("CNY", BigDecimal(precise), BigDecimal.ZERO, BigDecimal(precise)),
                    DeepSeekCurrencyBalance("USD", BigDecimal("-0.2500"), BigDecimal("0.00"), BigDecimal("-0.2500")),
                ),
            ),
            result,
        )
    }

    @Test fun `rejects malformed responses and wrong field types`() = runBlocking {
        val invalid = listOf(
            "",
            """{"is_available":true,"balance_infos":[""",
            "[]",
            """{"balance_infos":[]}""",
            """{"is_available":true}""",
            """{"is_available":"true","balance_infos":[]}""",
            """{"is_available":1,"balance_infos":[]}""",
            """{"is_available":true,"balance_infos":null}""",
            """{"is_available":true,"balance_infos":{}}""",
            """{"is_available":true,"balance_infos":[$entry,false]}""",
            withEntry(entry.replace("\"currency\":\"CNY\",", "")),
            withEntry(entry.replace("\"CNY\"", "\"EUR\"")),
            withEntry(entry.replace("\"CNY\"", "CNY")),
            withEntry(entry.replace("\"total_balance\":\"10.25\",", "")),
            withEntry(entry.replace("\"granted_balance\":\"0.00\",", "")),
            withEntry(entry.replace(",\"topped_up_balance\":\"10.25\"", "")),
        ) + listOf("null", "true", "{}", "[]", "\"NaN\"", "\"\"", "+1", "01").map {
            withEntry(entry.replace("\"0.00\"", it))
        }
        for (body in invalid) {
            try {
                api(body).fetch(token)
                fail("Expected INVALID_RESPONSE for $body")
            } catch (e: BalanceRequestException) {
                assertEquals(BalanceError.INVALID_RESPONSE, e.reason)
            }
        }
    }

    private fun withEntry(value: String): String = """{"is_available":true,"balance_infos":[$value]}"""

    private fun api(body: String): DeepSeekBalanceApi = DeepSeekBalanceApi(
        OkHttpClient.Builder().addInterceptor { response(it.request(), body) }.build(),
    )

    private fun response(request: Request, body: String): Response = Response.Builder()
        .request(request).protocol(Protocol.HTTP_1_1).code(200).message("Test response")
        .body(body.toResponseBody()).build()
}
