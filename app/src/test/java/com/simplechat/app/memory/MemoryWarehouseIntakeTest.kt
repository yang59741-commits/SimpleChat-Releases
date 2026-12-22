package com.simplechat.app.memory

import com.simplechat.app.data.ProviderProfile
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.GatewayKeyPool
import com.simplechat.app.net.SseClient
import com.simplechat.app.net.anthropic.AnthropicApi
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MemoryWarehouseIntakeTest {
    @get:Rule val folder = TemporaryFolder()
    private val now = 1_805_000_000_000L
    private val original = MemoryEntry(
        id = "row", content = "之前聊天时说过，每年九月十号是小李的生日，希望记得那天给他祝福。",
        topic = "生日", evidence = "不要发送证据", sourceConversationId = "source",
    )
    private val result = """{"entries":[{"id":"row","topic":"生日","brief":"9 月 10 日给小李庆生","category":"daily","keywords":["生日","庆生"]}]}"""
    private val relay = ProviderProfile("relay", "Relay", "CUSTOM", "https://relay.invalid/v1", "chat-model", "relay-key")
    private val official = ProviderProfile(
        "official", "DeepSeek", "DEEPSEEK", "https://api.deepseek.com/anthropic", "deepseek-v4-pro", "official-key",
        apiStyleId = "ANTHROPIC", thinkingOverrides = mapOf("deepseek-flash" to false),
    )
    private val settings = StoredSettings(
        providerId = relay.providerId, baseUrl = relay.baseUrl, modelId = relay.modelId, apiKey = relay.apiKey,
        activeProfileId = relay.id, providerProfiles = listOf(relay, official),
    )

    private fun api(reply: (Request) -> String): ChatApi {
        val json = ChatApi.defaultJson()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val content = JsonPrimitive(reply(request))
            val body = """data: {"choices":[{"index":0,"delta":{"content":$content},"finish_reason":"stop"}]}

data: [DONE]

"""
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("ok")
                .body(body.toResponseBody()).build()
        }.build()
        return ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json, GatewayKeyPool(pause = {}))
    }

    @Test fun officialFlashUsesFirstThinkingLevelAndOnlyConfirmedContent() = runBlocking {
        val fixture = MemoryWarehouseTest.StoreFixture(folder.root) { now }
        val queue = mapOf("source" to listOf(VoiceMemoryExtractor.Candidate("待确认", "goal", "尚未确认的计划", "source", "m")))
        fixture.seedRawState(MemoryState(entries = listOf(original), chatSuggestionQueue = queue, voiceSuggestionQueue = queue))
        assertTrue(fixture.memoryStore.demoteToWarehouse("row"))
        val requests = mutableListOf<Request>()
        val api = api { requests.add(it); result }
        assertTrue(MemoryWarehouseIntake.distill(fixture.memoryStore, settings, api, "chat") { now + 1000 })
        val request = requests.single()
        assertEquals("https://api.deepseek.com/chat/completions", request.url.toString())
        assertEquals("Bearer official-key", request.header("Authorization"))
        val raw = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
        val body = Json.parseToJsonElement(raw).jsonObject
        assertEquals("deepseek-flash", body.getValue("model").jsonPrimitive.content)
        assertEquals("enabled", body.getValue("thinking").jsonObject.getValue("type").jsonPrimitive.content)
        assertEquals("low", body.getValue("reasoning_effort").jsonPrimitive.content)
        assertTrue(original.content in raw)
        assertFalse(original.evidence in raw)
        assertFalse("尚未确认的计划" in raw)
        assertEquals(relay, settings.activeProfile)
        val warehouse = fixture.warehouseStore.read()
        assertTrue(warehouse.pending.isEmpty())
        val brief = warehouse.entries.single()
        assertEquals(now, brief.archivedAt)
        assertEquals("9 月 10 日给小李庆生", brief.entry.content)
        assertEquals("", brief.entry.evidence)
        assertEquals("daily", brief.entry.category)
        assertEquals(listOf("生日", "庆生"), brief.keywords)
        val active = fixture.memoryStore.read()
        assertEquals(queue, active.chatSuggestionQueue)
        assertEquals(queue, active.voiceSuggestionQueue)
        assertFalse(original.content in fixture.rawPrefs.orEmpty())
        assertTrue(fixture.memoryStore.undoHistorySnapshot(active.effectiveUndoHistory.single().id))
        assertEquals(brief.entry.content, fixture.memoryStore.read().entries.single().content)
        assertEquals("", fixture.memoryStore.read().entries.single().category)
        assertEquals(0, fixture.warehouseStore.read().totalEntryCount)
    }

    @Test fun missingOfficialConnectionAndFailedBriefNeverRouteToChatOrCopyOriginal() = runBlocking {
        val fixture = MemoryWarehouseTest.StoreFixture(folder.root) { now }
        val pending = WarehouseEntry(original, now)
        fixture.warehouseStore.enqueue(listOf(pending))
        val requests = mutableListOf<Request>()
        val api = api { requests.add(it); "invalid JSON" }
        for (url in listOf("https://api.deepseek.com.invalid", "http://api.deepseek.com", "https://relay.invalid")) {
            val custom = settings.copy(providerProfiles = listOf(relay, official.copy(baseUrl = url)))
            assertFalse(MemoryWarehouseIntake.distill(fixture.memoryStore, custom, api, "chat"))
        }
        assertTrue(requests.isEmpty())
        repeat(2) { assertFalse(MemoryWarehouseIntake.distill(fixture.memoryStore, settings, api, "chat") { now }) }
        assertEquals("api.deepseek.com", requests.single().url.host)
        val warehouse = fixture.warehouseStore.read()
        assertEquals(listOf(pending), warehouse.pending)
        assertTrue(warehouse.entries.isEmpty())
        assertEquals(now, warehouse.lastDistillationFailedAt)
        assertTrue(MemoryWarehouseIntake.ready(warehouse, now + 30 * 60_000L))
    }

    @Test fun disabledReadOnlyAndPausedSourcesDoNotLeaveTheDevice() = runBlocking {
        val fixture = MemoryWarehouseTest.StoreFixture(folder.root) { now }
        fixture.warehouseStore.enqueue(listOf(WarehouseEntry(original, now)))
        val api = api { fail("unexpected request"); result }
        for (state in listOf(
            MemoryState(enabled = false), MemoryState(writeMode = MemoryWriteMode.READ_ONLY),
            MemoryState(pausedConversationIds = setOf("source")), MemoryState(pausedConversationIds = setOf("chat")),
        )) {
            fixture.seedRawState(state)
            assertFalse(MemoryWarehouseIntake.distill(fixture.memoryStore, settings, api, "chat"))
        }
        assertEquals(original, fixture.warehouseStore.read().pending.single().entry)
    }

    @Test fun undoDuringRequestCannotBeOverwrittenByLateBrief() = runBlocking {
        val fixture = MemoryWarehouseTest.StoreFixture(folder.root) { now }
        fixture.warehouseStore.enqueue(listOf(WarehouseEntry(original, now)))
        val api = api {
            runBlocking { assertTrue(fixture.memoryStore.promoteFromWarehouse("row").succeeded) }
            result
        }
        assertFalse(MemoryWarehouseIntake.distill(fixture.memoryStore, settings, api, "chat"))
        assertEquals(0, fixture.warehouseStore.read().totalEntryCount)
        assertEquals(original.content, fixture.memoryStore.read().entries.single().content)
    }

    @Test fun copiedOverlongWrongOrRepeatedRowsCannotReplaceOriginal() {
        val batch = listOf(WarehouseEntry(original, now))
        val content = "9 月 10 日给小李庆生"
        for (raw in listOf(
            result.replace(content, original.content), result.replace(content, "复".repeat(81)),
            result.replace("row", "missing"), result.replace("[{", """[{"id":"row"},{"""),
        )) assertTrue(MemoryWarehouseIntake.parse(raw, batch).isEmpty())
    }

    @Test fun compressionAlsoRetiresActiveArchiveUndoWithoutLosingOtherUndoSteps() = runBlocking {
        val fixture = MemoryWarehouseTest.StoreFixture(folder.root) { now }
        val store = fixture.memoryStore
        val second = MemoryEntry(id = "other", content = "她过生日时喜欢巧克力蛋糕。")
        val keep = MemoryEntry(id = "keep", content = "每周游泳")
        fixture.seedRawState(MemoryState(entries = listOf(original, second, keep)))
        assertTrue(store.demoteToWarehouse(keep.id))
        assertTrue(store.demoteToWarehouse(original.id))
        assertTrue(store.demoteToWarehouse(second.id))
        val history = store.read().effectiveUndoHistory
        val batch = fixture.warehouseStore.read().pending
        val briefs = batch.map {
            val text = when (it.entry.id) {
                "row" -> "小李的生日是 9 月 10 日"
                "other" -> "生日蛋糕选巧克力"
                else -> "每周去泳池"
            }
            it.copy(entry = it.entry.copy(content = text, evidence = ""))
        }
        store.restore { state ->
            assertTrue(fixture.warehouseStore.commitBriefs(batch, briefs))
            state.replaceArchivedOriginals(briefs) to Unit
        }
        val outcome = fixture.engine.compressWarehouseWith(manual = true) { _, _ ->
            """{"clusters":[{"source_ids":["row","other"],"topic":"生日","summary":"9月10日送巧克力蛋糕","keywords":["生日"]}]}"""
        }
        assertEquals("compressed", outcome.status)
        assertFalse(store.undoHistorySnapshot(history.first().id))
        assertFalse(store.undoHistorySnapshot(history[1].id))
        assertFalse(fixture.rawPrefs.orEmpty().contains("生日蛋糕选巧克力"))
        assertFalse(fixture.rawPrefs.orEmpty().contains("小李的生日是"))
        assertTrue(store.undoHistorySnapshot(history.last().id))
        assertEquals(keep.id, store.read().entries.single().id)
        assertEquals(1, fixture.warehouseStore.read().clusters.size)
    }
}
