package com.simplechat.app.embedding

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.db.ConversationEntity
import com.simplechat.app.media.MediaConfig
import com.simplechat.app.memory.MemoryEntry
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.net.NetworkRouting
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class EmbeddingConsentTest {
    private class Endpoint : Interceptor {
        val bodies = CopyOnWriteArrayList<String>()
        val holdNext = AtomicBoolean(false)
        val waiting = CountDownLatch(1)
        val cancelled = CountDownLatch(1)

        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            check(request.url.host == "embeddings.invalid")
            val body = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
            bodies += body
            if (holdNext.compareAndSet(true, false)) {
                waiting.countDown()
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                while (!chain.call().isCanceled() && System.nanoTime() < deadline) Thread.sleep(5)
                if (!chain.call().isCanceled()) throw IOException("Fixture request was never cancelled")
                cancelled.countDown()
                throw IOException("Fixture request cancelled")
            }
            val inputs = Json.parseToJsonElement(body).jsonObject.getValue("input").jsonArray
            val vector = List(64) { 1 }.joinToString()
            val rows = inputs.indices.joinToString { """{"index":$it,"embedding":[$vector]}""" }
            return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"data":[$rows]}""".toResponseBody("application/json".toMediaType())).build()
        }
    }

    private class Fixture(val db: AppDatabase) {
        val endpoint = Endpoint()
        val config = MutableStateFlow(MediaConfig(embeddingBaseUrl = "https://embeddings.invalid/v1",
            embeddingApiKey = "synthetic", embeddingModel = "example", embeddingDimensions = 64))
        val memories = MutableStateFlow(MemoryState(enabled = false,
            entries = List(15) { MemoryEntry(id = "mem-$it", content = "MEMORY-FIXTURE-$it") }))
        val vectors = InMemoryVectorStore()
        val index = SemanticIndexer(db, memories, vectors,
            EmbeddingApi(OkHttpClient.Builder().addInterceptor(endpoint).build()), config)

        suspend fun addConversations(count: Int) {
            repeat(count) { i ->
                db.conversationDao().upsert(ConversationEntity("c$i", "Conversation fixture $i", "CREATIVE", "TEST",
                    "example", createdAt = i.toLong(), updatedAt = i.toLong()))
            }
        }
    }

    private fun fixture(test: suspend Fixture.() -> Unit) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val route = NetworkRouting.flow.first()
        try {
            NetworkRouting.save(route.copy(embedding = "SYSTEM"))
            withTimeout(15_000) { Fixture(db).test() }
        } finally {
            db.close()
            NetworkRouting.save(route)
        }
    }

    private suspend fun CountDownLatch.expectSignal() {
        assertTrue(withContext(Dispatchers.IO) { await(4, TimeUnit.SECONDS) })
    }

    @Test fun disabledMemoryStillIndexesAndSearchesConversations() = fixture {
        addConversations(1)
        assertEquals(1, index.syncNow().updated)
        assertEquals(listOf("c0"), index.searchConversations("current", "find fixture").map { it.conversationId })
        assertTrue(endpoint.bodies.none { "MEMORY-FIXTURE" in it })
    }

    @Test fun pausingMemoryPreservesItsExistingVectorsWithoutResendingThem() = fixture {
        memories.value = memories.value.copy(enabled = true)
        index.syncNow()
        val before = vectors.storedHashes(config.value.embeddingSignature)
        val requests = endpoint.bodies.size
        memories.value = memories.value.copy(enabled = false)
        index.syncNow()
        assertEquals(before, vectors.storedHashes(config.value.embeddingSignature))
        assertEquals(requests, endpoint.bodies.size)
    }

    @Test fun clearingConversationVectorsKeepsMemoriesAndClearingAllEmptiesTheCache() = fixture {
        addConversations(1)
        memories.value = memories.value.copy(enabled = true)
        index.syncNow()
        val signature = config.value.embeddingSignature
        val memoryKeys = memories.value.entries.mapTo(mutableSetOf()) { "mem:${it.id}" }
        index.clearConversations()
        assertEquals(memoryKeys, vectors.storedHashes(signature).keys)
        assertEquals(memoryKeys.size, index.cachedCount.value)
        index.clearAll()
        assertEquals(0, vectors.count(signature))
        assertEquals(0, index.cachedCount.value)
    }

    @Test fun disablingMemoryCancelsItsBatchAndLetsChatIndexingFinish() = fixture {
        addConversations(1)
        memories.value = memories.value.copy(enabled = true)
        endpoint.holdNext.set(true)
        coroutineScope {
            val result = async { index.syncNow() }
            endpoint.waiting.expectSignal()
            memories.value = memories.value.copy(enabled = false)
            endpoint.cancelled.expectSignal()
            assertEquals(1, result.await().updated)
        }
        assertEquals(1, endpoint.bodies.count { "MEMORY-FIXTURE" in it })
        assertEquals(setOf("sum:c0"), vectors.storedHashes(config.value.embeddingSignature).keys)
    }

    @Test fun pausingTheConversationCancelsItsOverflowQuery() = fixture {
        memories.value = memories.value.copy(enabled = true)
        index.syncNow()
        endpoint.holdNext.set(true)
        coroutineScope {
            val scores = async {
                index.scoreMemoriesForOverflow(memories.value.entries, "sensitive fixture", 8_000, conversationId = "chat")
            }
            endpoint.waiting.expectSignal()
            memories.value = memories.value.copy(pausedConversationIds = setOf("chat"))
            endpoint.cancelled.expectSignal()
            assertTrue(scores.await().isEmpty())
        }
        val previousRequests = endpoint.bodies.size
        index.scoreMemoriesForOverflow(memories.value.entries, "paused follow-up", conversationId = "chat")
        assertEquals(previousRequests, endpoint.bodies.size)
    }

    @Test fun disablingServiceCancelsAnActiveBackgroundBackfill() = fixture {
        addConversations(15)
        endpoint.holdNext.set(true)
        index.request()
        endpoint.waiting.expectSignal()
        config.value = config.value.copy(embeddingEnabled = false)
        endpoint.cancelled.expectSignal()
        index.syncInternal(maxBatches = 1, throwOnError = false)
        assertEquals(1, endpoint.bodies.size)
        assertEquals(0, vectors.count(config.value.embeddingSignature))
    }

    @Test fun changingCredentialsRevokesManualSyncEvenWhenTheVectorSignatureMatches() = fixture {
        addConversations(15)
        endpoint.holdNext.set(true)
        coroutineScope {
            val result = async { runCatching { index.syncNow() } }
            endpoint.waiting.expectSignal()
            config.value = config.value.copy(embeddingApiKey = "new-fixture-key")
            endpoint.cancelled.expectSignal()
            assertTrue(result.await().isFailure)
        }
        assertEquals(1, endpoint.bodies.size)
        assertEquals(0, vectors.count(config.value.embeddingSignature))
    }

    @Test fun changingModelDuringQueryCatchUpDoesNotSendTheQueryUsingTheOldConnection() = fixture {
        addConversations(1)
        index.syncNow()
        val old = config.value
        addConversations(2)
        endpoint.holdNext.set(true)
        coroutineScope {
            val search = async { index.searchConversations("current", "new query") }
            endpoint.waiting.expectSignal()
            config.value = old.copy(embeddingModel = "replacement")
            endpoint.cancelled.expectSignal()
            assertTrue(search.await().isEmpty())
        }
        assertTrue(endpoint.bodies.none { "new query" in it })
        assertEquals(1, vectors.count(old.embeddingSignature))
    }
}
