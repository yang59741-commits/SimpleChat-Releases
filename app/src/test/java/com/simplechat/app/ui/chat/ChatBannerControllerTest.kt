package com.simplechat.app.ui.chat

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatBannerControllerTest {
    @Test
    fun transientBannerShowsImmediatelyAndAutoDismissesAfterPause() = runBlocking {
        val observed = mutableListOf<String?>()
        val pauseStarted = CompletableDeferred<Long>()
        val releasePause = CompletableDeferred<Unit>()
        val controller = ChatBannerController(
            scope = this,
            onChanged = { observed += it },
            autoDismissMs = 3_000L,
            pause = { ms ->
                pauseStarted.complete(ms)
                releasePause.await()
            },
        )

        controller.showTransient("已存入 1 条记忆")
        assertEquals("已存入 1 条记忆", controller.message)
        assertEquals(3_000L, pauseStarted.await())
        assertEquals("已存入 1 条记忆", controller.message)

        releasePause.complete(Unit)
        yield()

        assertNull(controller.message)
        assertEquals(listOf("已存入 1 条记忆", null), observed)
    }

    @Test
    fun persistentBannerNeverAutoDismisses() = runBlocking {
        var paused = false
        val controller = ChatBannerController(
            scope = this,
            onChanged = {},
            pause = { paused = true },
        )

        controller.setPersistent("保存失败")
        yield()

        assertEquals("保存失败", controller.message)
        assertEquals(false, paused)
    }

    @Test
    fun persistentErrorCancelsPendingTransientAutoDismiss() = runBlocking {
        val firstStarted = CompletableDeferred<Unit>()
        val firstGate = CompletableDeferred<Unit>()
        val controller = ChatBannerController(
            scope = this,
            onChanged = {},
            pause = {
                firstStarted.complete(Unit)
                firstGate.await()
            },
        )

        controller.showTransient("已存入 1 条记忆")
        firstStarted.await()

        controller.setPersistent("网络请求失败")
        firstGate.complete(Unit)
        yield()

        assertEquals("网络请求失败", controller.message)
    }

    @Test
    fun repeatedIdenticalTransientMessageResetsAutoDismissTimer() = runBlocking {
        val started = mutableListOf<CompletableDeferred<Unit>>()
        val gates = mutableListOf<CompletableDeferred<Unit>>()
        val controller = ChatBannerController(
            scope = this,
            onChanged = {},
            pause = {
                val start = CompletableDeferred<Unit>()
                val gate = CompletableDeferred<Unit>()
                started += start
                gates += gate
                start.complete(Unit)
                gate.await()
            },
        )

        controller.showTransient("已存入 1 条记忆")
        while (started.size < 1) yield()
        started[0].await()

        controller.showTransient("已存入 1 条记忆")
        while (started.size < 2) yield()
        started[1].await()

        // 第一个定时任务被取消后，第二个任务到期前文案仍应保留
        gates[0].complete(Unit)
        yield()
        assertEquals("已存入 1 条记忆", controller.message)

        gates[1].complete(Unit)
        yield()
        assertNull(controller.message)
    }

    @Test
    fun manualDismissCancelsPendingTransientTimer() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val observed = mutableListOf<String?>()
            val gate = CompletableDeferred<Unit>()
            val controller = ChatBannerController(
                scope = scope,
                onChanged = { observed += it },
                pause = { gate.await() },
            )

            controller.showTransient("已存入 2 条记忆")
            controller.setPersistent(null)
            gate.complete(Unit)

            assertNull(controller.message)
            assertEquals(listOf("已存入 2 条记忆", null), observed)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun memorySuggestionBannerPayloadClassifiesPureSuccessPartialFailureAndPureError() {
        assertEquals(
            ChatBannerPayload("已存入 2 条记忆", ChatBannerDismissMode.TRANSIENT),
            memorySuggestionBannerPayload("已存入 2 条记忆", null),
        )
        assertEquals(
            ChatBannerPayload("已存入 1 条记忆 · 记忆已满", ChatBannerDismissMode.PERSISTENT),
            memorySuggestionBannerPayload("已存入 1 条记忆", "记忆已满"),
        )
        assertEquals(
            ChatBannerPayload("记忆已满", ChatBannerDismissMode.PERSISTENT),
            memorySuggestionBannerPayload(null, "记忆已满"),
        )
        assertNull(memorySuggestionBannerPayload(null, null))
    }

    @Test
    fun defaultAutoDismissIsFiveSecondsAndTracksDismissMode() = runBlocking {
        assertEquals(5_000L, ChatBannerController.DEFAULT_AUTO_DISMISS_MS)
        val gate = CompletableDeferred<Unit>()
        val modes = mutableListOf<ChatBannerDismissMode>()
        val controller = ChatBannerController(
            scope = this,
            onChanged = {},
            pause = { gate.await() },
            onModeChanged = { modes += it },
        )
        controller.showTransient("已存入 1 条记忆")
        assertEquals(ChatBannerDismissMode.TRANSIENT, controller.dismissMode)
        gate.complete(Unit)
        yield()
        assertEquals(ChatBannerDismissMode.PERSISTENT, controller.dismissMode)
        assertEquals(listOf(ChatBannerDismissMode.TRANSIENT, ChatBannerDismissMode.PERSISTENT), modes)
    }

    @Test
    fun foldedTailItemsCollapsesOnlyAboveThreshold() {
        assertEquals(listOf(1, 2, 3) to 0, foldedTailItems(listOf(1, 2, 3), expanded = false))
        assertEquals(listOf(1, 2) to 2, foldedTailItems(listOf(1, 2, 3, 4), expanded = false))
        assertEquals(listOf(1, 2) to 4, foldedTailItems(listOf(1, 2, 3, 4, 5, 6), expanded = false))
        assertEquals(listOf(1, 2, 3, 4, 5, 6) to 0, foldedTailItems(listOf(1, 2, 3, 4, 5, 6), expanded = true))
    }
}
