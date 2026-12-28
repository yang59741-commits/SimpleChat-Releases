package com.simplechat.app.media

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.net.StreamEvent
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

class SpeechCondenserCacheTest : SpeechCondenserFixture() {

    // ── forceRefresh 与 invalidate ──────────────────────────

    @Test
    fun `forceRefresh invalidates cache and re-runs condensation while invalidate cancels in-flight job`() = runBlocking {
        val scope = testScope()
        try {
            val now = 1_800_000_000_000L
            val calls = AtomicInteger(0)
            val cache = SpeechCondenseCache(temporaryFolder.newFolder(), clock = { now })
            val condenser = SilentSpeechCondenser(
                cache = cache,
                isSilentCondenseEnabled = { true },
                streamCondense = { _, _, _, _ ->
                    flow {
                        val n = calls.incrementAndGet()
                        emit(StreamEvent.Content("第${n}版精简口语。"))
                        emit(StreamEvent.Done)
                    }
                },
                clock = { now },
                scope = scope,
            )

            assertEquals(
                listOf("第1版精简口语。"),
                condenser.streamForPlayback("msg-refresh", longReply, now, defaultStored, defaultModel).toList(),
            )
            assertEquals(1, calls.get())

            // 普通再播走缓存
            assertEquals(
                listOf("第1版精简口语。"),
                condenser.streamForPlayback("msg-refresh", longReply, now, defaultStored, defaultModel).toList(),
            )
            assertEquals(1, calls.get())

            // forceRefresh 强制刷新
            assertEquals(
                listOf("第2版精简口语。"),
                condenser.streamForPlayback(
                    "msg-refresh", longReply, now, defaultStored, defaultModel, forceRefresh = true,
                ).toList(),
            )
            assertEquals(2, calls.get())
            assertEquals(listOf("第2版精简口语。"), condenser.cachedSegments("msg-refresh", longReply))

            // invalidate 清空缓存
            condenser.invalidate("msg-refresh")
            assertNull(condenser.cachedSegments("msg-refresh", longReply))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `missing or disabled chat connection cannot send text or discard a cached transcript`() = runBlocking {
        val cache = SpeechCondenseCache(temporaryFolder.newFolder())
        val now = System.currentTimeMillis()
        val calls = AtomicInteger()
        val condenser = SilentSpeechCondenser(cache, { true }, { _, _, _, _ ->
            calls.incrementAndGet()
            flow { emit(StreamEvent.Error("Unexpected request")) }
        }, scope = this)
        for ((connection, error) in listOf(
            null to R.string.chat_reply_connection_missing,
            defaultStored.copy(apiKey = "") to R.string.error_no_api_key,
        )) {
            for (refresh in listOf(false, true)) {
                if (refresh) cache.put("msg", cache.contentHash(longReply), listOf("本地口语。"))
                try {
                    condenser.streamForPlayback("msg", longReply, now, connection, null, refresh).toList()
                    fail("Expected missing connection or key")
                } catch (failure: AppTextException) {
                    assertEquals(error, failure.text.resId)
                }
            }
            assertEquals(
                listOf("本地口语。"),
                condenser.streamForPlayback("msg", longReply, now, connection, null).toList(),
            )
            cache.clear()
        }
        assertEquals(0, calls.get())
    }

    @Test
    fun `reply deleted before background enqueue never starts a request`() = runBlocking {
        val calls = AtomicInteger()
        val scope = testScope()
        try {
            val cache = SpeechCondenseCache(temporaryFolder.newFolder(), ownerExists = { false })
            val condenser = SilentSpeechCondenser(cache, { true }, { _, _, _, _ ->
                calls.incrementAndGet()
                flow { emit(StreamEvent.Error("Unexpected request")) }
            }, scope = scope)
            condenser.enqueueBackground("deleted", longReply, System.currentTimeMillis(), defaultStored, defaultModel)
            scope.awaitIdle()
            assertEquals(0, calls.get())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `invalidate during settings lookup prevents stale dispatch and allows the same id again`() = runBlocking {
        val scope = testScope()
        try {
            val now = System.currentTimeMillis()
            val checking = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val calls = AtomicInteger()
            val caller = Thread.currentThread()
            val textThread = CompletableDeferred<Thread>()
            val condenser = SilentSpeechCondenser(
                cache = SpeechCondenseCache(temporaryFolder.newFolder()),
                isSilentCondenseEnabled = {
                    checking.complete(Unit)
                    release.await()
                    true
                },
                streamCondense = { _, _, _, _ ->
                    calls.incrementAndGet()
                    flow {
                        emit(StreamEvent.Content("新版口语。"))
                        emit(StreamEvent.Done)
                    }
                },
                scope = scope,
            )
            condenser.enqueueBackground("edit", longReply, now, defaultStored, defaultModel)
            withTimeout(3_000L) { checking.await() }
            condenser.invalidate("edit")
            release.complete(Unit)
            scope.awaitIdle()
            assertEquals(0, calls.get())
            assertNull(condenser.cachedSegments("edit", longReply))

            val revised = "更新。" + longReply
            condenser.enqueueBackground("edit", {
                textThread.complete(Thread.currentThread())
                revised
            }, now, defaultStored, defaultModel)
            scope.awaitIdle()
            assertEquals(1, calls.get())
            assertFalse(caller === withTimeout(3_000L) { textThread.await() })
            assertEquals(listOf("新版口语。"), condenser.cachedSegments("edit", revised))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `invalidate cancels an active in-flight condensation job and prevents stale cache writes`() = runBlocking {
        val scope = testScope()
        try {
            val now = 1_800_000_000_000L
            val started = CompletableDeferred<Unit>()
            val cancelled = CompletableDeferred<Unit>()
            val cache = SpeechCondenseCache(temporaryFolder.newFolder(), clock = { now })
            val condenser = SilentSpeechCondenser(
                cache = cache,
                isSilentCondenseEnabled = { true },
                streamCondense = { _, _, _, _ ->
                    flow {
                        started.complete(Unit)
                        try {
                            awaitCancellation()
                        } finally {
                            cancelled.complete(Unit)
                        }
                    }
                },
                clock = { now },
                scope = scope,
            )

            condenser.enqueueBackground("msg-cancel", longReply, now, defaultStored, defaultModel)
            withTimeout(3_000L) { started.await() }
            condenser.invalidate("msg-cancel")
            withTimeout(3_000L) { cancelled.await() }
            assertNull(condenser.cachedSegments("msg-cancel", longReply))
        } finally {
            scope.cancel()
        }
    }

    // ── SpeechCondenseCache 落盘、删除隔离与 ownerExists ────

    @Test
    fun `SpeechCondenseCache round-trips segments isolates removeMessages and enforces ownerExists`() = runBlocking {
        var now = 1_800_000_000_000L
        val owners = mutableSetOf("m1", "m2")
        val cache = SpeechCondenseCache(
            directory = temporaryFolder.newFolder(),
            ttlMillis = 60_000L,
            clock = { now },
            ownerExists = owners::contains,
        )
        val hash = cache.contentHash("同一段原文")
        val segs1 = listOf("第一段「含引号」与逗号，很自然。", "第二段结尾。")
        val segs2 = listOf("另一条消息的口语版。")

        cache.put("m1", hash, segs1)
        cache.put("m2", hash, segs2)
        assertEquals(segs1, cache.get("m1", hash))
        assertEquals(segs2, cache.get("m2", hash))

        // 删除 m1 不影响同内容哈希的 m2，且拒绝晚到回写
        owners.remove("m1")
        cache.removeMessages(setOf("m1"))
        cache.put("m1", hash, listOf("晚到写入"))
        assertNull(cache.get("m1", hash))
        assertEquals(segs2, cache.get("m2", hash))

        // 超过 TTL 后自动失效
        now += 61_000L
        assertNull(cache.get("m2", hash))
    }
}
