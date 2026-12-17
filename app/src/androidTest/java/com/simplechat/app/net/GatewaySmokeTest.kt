package com.simplechat.app.net

import android.content.Intent
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.MainActivity
import com.simplechat.app.R
import com.simplechat.app.balance.BalanceUiState
import com.simplechat.app.balance.DeepSeekBalance
import com.simplechat.app.balance.DeepSeekCurrencyBalance
import com.simplechat.app.net.anthropic.AnthropicApi
import com.simplechat.app.net.anthropic.AnthropicMessageParam
import com.simplechat.app.net.anthropic.AnthropicRequest
import com.simplechat.app.net.anthropic.AnthropicThinking
import com.simplechat.app.net.anthropic.AnthropicTitle
import com.simplechat.app.ui.settings.BalanceHeroCard
import com.simplechat.app.ui.theme.SimpleChatTheme
import java.math.BigDecimal
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GatewaySmokeTest {
    private fun Request.reply(code: Int, type: String, body: String) = Response.Builder()
        .request(this).protocol(Protocol.HTTP_1_1).code(code).message("fixture")
        .body(body.toResponseBody(type.toMediaType())).build()

    private fun Request.payload() = Buffer().use { buffer ->
        requireNotNull(body).writeTo(buffer)
        Json.parseToJsonElement(buffer.readUtf8()).jsonObject
    }

    @Test fun thirdPartyMessagesReturnsTheStreamedReply() = runBlocking {
        val requests = CopyOnWriteArrayList<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            requests += req
            val frames = listOf(
                """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
                """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"answer"}}""",
                """{"type":"content_block_stop","index":0}""",
                """{"type":"message_delta","delta":{"stop_reason":"end_turn"}}""",
                """{"type":"message_stop"}""",
            )
            req.reply(200, "text/event-stream", frames.joinToString("\n\n") { "data: $it" })
        }.build()
        val json = ChatApi.defaultJson()
        val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json)
        val events = api.streamMessage("https://relay.example.test/v1", "fixture", AnthropicRequest(
            model = "claude-test", system = "Answer briefly",
            messages = listOf(AnthropicMessageParam("user", MessageContent.text("question"))),
            thinking = AnthropicThinking.Disabled, title = AnthropicTitle(), maxTokens = 120,
        )).toList()
        val sent = requests.single()
        assertEquals("https://relay.example.test/v1/messages", sent.url.toString())
        assertEquals("fixture", sent.header("x-api-key"))
        assertEquals("2023-06-01", sent.header("anthropic-version"))
        assertNull(sent.header("Authorization"))
        val payload = sent.payload()
        assertEquals("120", payload.getValue("max_tokens").jsonPrimitive.content)
        assertFalse("title" in payload || "safety_check" in payload)
        assertEquals(listOf("answer"), events.filterIsInstance<StreamEvent.TextDelta>().map { it.text })
        assertTrue(events.none { it is StreamEvent.Error })
        assertEquals(StreamEvent.Done, events.last())
    }

    @Test fun searchSwitchesLimitedKeyAndReturnsValidSource() = runBlocking {
        val run = UUID.randomUUID()
        val keys = listOf("limited-$run", "healthy-$run")
        val requests = CopyOnWriteArrayList<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            requests += req
            if (req.header("Authorization") == "Bearer ${keys.first()}") {
                req.reply(429, "application/json", "{}").newBuilder().header("Retry-After", "60").build()
            } else {
                req.reply(200, "application/json",
                    """{"results":[null,{"url":"https://docs.example.test/page","title":"Docs","content":"Example reference."}]}""")
            }
        }.build()
        val source = WebSearchApi(client).search(keys, "sample query").single()
        assertEquals(keys.map { "Bearer $it" }, requests.map { it.header("Authorization") })
        requests.forEach { request ->
            assertEquals(WebSearchProvider.TAVILY.endpoint, request.url.toString())
            assertEquals("sample query", request.payload().getValue("query").jsonPrimitive.content)
        }
        assertEquals("https://docs.example.test/page", source.url)
        assertEquals("Docs", source.title)
        assertEquals("Example reference.", source.snippet)
    }

    @Test
    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    @Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")
    fun usdOnlyAccountShowsDollarsInBothHeadlineAndProviderChip() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val activity = instrument.startActivitySync(
            Intent(instrument.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val amount = BigDecimal("12.34")
        val deepSeek = BalanceUiState(configured = true, balance = DeepSeekBalance(true,
            listOf(DeepSeekCurrencyBalance("USD", amount, BigDecimal.ZERO, amount))))
        var root: RootForTest? = null
        try {
            instrument.runOnMainSync {
                activity.setContent {
                    val view = LocalView.current
                    SideEffect { root = view as RootForTest }
                    SimpleChatTheme {
                        BalanceHeroCard(BalanceUiState(), deepSeek, "CNY", refreshEnabled = false, onRefresh = {})
                    }
                }
            }
            val title = activity.getString(R.string.balance_foreign_title, "USD")
            val headline = "$ 12.34"
            val deadline = SystemClock.uptimeMillis() + 5_000
            val labels = mutableListOf<String>()
            do {
                instrument.runOnMainSync {
                    labels.clear()
                    fun visit(node: SemanticsNode) {
                        if (node.layoutInfo.isPlaced && !node.boundsInWindow.isEmpty && !node.isTransparent) {
                            node.config.getOrNull(SemanticsProperties.Text)?.forEach { labels += it.text }
                        }
                        node.children.forEach(::visit)
                    }
                    root?.semanticsOwner?.unmergedRootSemanticsNode?.let(::visit)
                }
                if (title in labels && labels.count { it == headline } == 2) break
                SystemClock.sleep(30)
            } while (SystemClock.uptimeMillis() < deadline)
            assertTrue("Missing USD heading in $labels", title in labels)
            assertEquals("Expected a USD headline and a USD provider chip in $labels", 2, labels.count { it == headline })
        } finally {
            instrument.runOnMainSync { activity.finish() }
        }
    }
}
