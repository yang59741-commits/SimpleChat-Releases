package com.simplechat.app.balance

import java.io.IOException
import java.math.BigDecimal
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class BalanceControllerTest {
    @Test fun `foreground entry and resume query immediately and polling pauses five minutes`() = controllerTest {
        val firstMonitor = start()
        val initial = nextRequest()
        assertEquals(TOKEN_A, initial.token)
        initial.succeed(balance("10"))
        val firstPause = nextPause()
        assertEquals(300_000L, firstPause.millis)
        assertEquals(balance("10"), controller.state.value.balance)

        firstPause.release.complete(Unit)
        val periodic = nextRequest()
        periodic.succeed(balance("11"))
        val stoppedPause = nextPause()
        assertEquals(300_000L, stoppedPause.millis)
        firstMonitor.cancelAndJoin()
        stoppedPause.cancelled.await()
        stoppedPause.release.complete(Unit)
        assertNoRequest()
        assertNoPause()

        start()
        nextRequest().succeed(balance("12"))
        nextPause()
        assertEquals(balance("12"), controller.state.value.balance)
    }

    @Test fun `stopping foreground monitoring cancels an in flight query`() = controllerTest {
        val monitor = start()
        val request = nextRequest()
        assertTrue(controller.state.value.refreshing)
        monitor.cancelAndJoin()
        request.cancelled.await()
        request.succeed(balance("99"))
        assertNull(controller.state.value.balance)
        assertNull(controller.state.value.checkedAt)
        assertFalse(controller.state.value.refreshing)
        assertNoRequest()
        assertNoPause()

        val resumed = start()
        nextRequest().succeed(balance("10"))
        nextPause()
        val manualJob = manualRefresh()
        val manual = nextRequest()
        resumed.cancelAndJoin()
        manual.cancelled.await()
        manualJob.join()
        assertTrue(manualJob.isCancelled)
        assertFalse(controller.state.value.refreshing)
        assertNoRequest()
    }

    @Test fun `disabled auto refresh still queries on each foreground entry without polling`() =
        controllerTest(autoRefresh = false) {
            val monitor = start()
            nextRequest().succeed(balance("10"))
            awaitBalance(balance("10"))
            assertFalse(controller.state.value.autoRefresh)
            assertNoPause()
            assertNoRequest()
            monitor.cancelAndJoin()

            start()
            nextRequest().succeed(balance("11"))
            awaitBalance(balance("11"))
            assertNoPause()
            assertNoRequest()
        }

    @Test fun `manual and automatic queries share in flight work in both directions`() = controllerTest {
        start()
        val automatic = nextRequest()
        val manualJoiner = manualRefresh()
        assertTrue(manualJoiner.isActive)
        assertNoRequest()
        automatic.succeed(balance("10"))
        manualJoiner.join()
        val pause = nextPause()
        assertEquals(balance("10"), controller.state.value.balance)

        val manualOwner = manualRefresh()
        val manual = nextRequest()
        pause.release.complete(Unit)
        assertNoRequest()
        manual.succeed(balance("11"))
        manualOwner.join()
        nextPause()
        assertEquals(balance("11"), controller.state.value.balance)
        assertNoRequest()
    }

    @Test fun `disabling polling cancels timer and reenabling queries immediately`() = controllerTest {
        start()
        nextRequest().succeed(balance("10"))
        val oldPause = nextPause()
        controller.setAutoRefresh(false)
        oldPause.cancelled.await()
        controller.state.first { !it.autoRefresh }
        oldPause.release.complete(Unit)
        assertEquals(balance("10"), controller.state.value.balance)
        assertNoRequest()
        assertNoPause()

        controller.setAutoRefresh(true)
        nextRequest().succeed(balance("11"))
        assertEquals(300_000L, nextPause().millis)
        assertTrue(controller.state.value.autoRefresh)
        assertEquals(balance("11"), controller.state.value.balance)
    }

    @Test fun `replacing token cancels old query and clears balance before new account result`() =
        controllerTest(autoRefresh = false) {
            start()
            nextRequest().succeed(balance("10"))
            awaitBalance(balance("10"))
            val oldJob = manualRefresh()
            val old = nextRequest()
            assertEquals(TOKEN_A, old.token)

            assertTrue(controller.saveToken(" $TOKEN_B "))
            old.cancelled.await()
            oldJob.join()
            val replacement = nextRequest()
            assertEquals(TOKEN_B, replacement.token)
            assertEquals(TOKEN_B, store.flow.value.token)
            assertTrue(controller.state.value.configured)
            assertNull(controller.state.value.balance)
            assertNull(controller.state.value.checkedAt)

            old.succeed(balance("999"))
            assertNull(controller.state.value.balance)
            replacement.succeed(balance("20"))
            awaitBalance(balance("20"))
            assertEquals(balance("20"), controller.state.value.balance)
            assertNoRequest()
        }

    @Test fun `removing token cancels query and discards old account data`() = controllerTest(autoRefresh = false) {
        start()
        nextRequest().succeed(balance("10"))
        awaitBalance(balance("10"))
        val pendingJob = manualRefresh()
        val pending = nextRequest()
        assertTrue(controller.removeToken())
        pending.cancelled.await()
        pendingJob.join()
        controller.state.first { !it.configured }
        pending.succeed(balance("999"))
        assertEquals("", store.flow.value.token)
        assertNull(controller.state.value.balance)
        assertNull(controller.state.value.checkedAt)
        assertFalse(controller.state.value.refreshing)
        val noTokenRefresh = manualRefresh()
        noTokenRefresh.join()
        assertNoRequest()
        assertNoPause()
    }

    @Test fun `network failure keeps last balance and check time while auth clears them`() =
        controllerTest(autoRefresh = false) {
            start()
            nextRequest().succeed(balance("10"))
            awaitBalance(balance("10"))
            val checkedAt = controller.state.value.checkedAt
            assertEquals(clock, checkedAt)
            clock = clock.plusSeconds(600)

            val networkJob = manualRefresh()
            nextRequest().result.completeExceptionally(BalanceRequestException(BalanceError.NETWORK))
            networkJob.join()
            assertEquals(balance("10"), controller.state.value.balance)
            assertEquals(checkedAt, controller.state.value.checkedAt)
            assertEquals(BalanceError.NETWORK, controller.state.value.error)
            assertFalse(controller.state.value.refreshing)

            val authJob = manualRefresh()
            nextRequest().result.completeExceptionally(BalanceRequestException(BalanceError.AUTH))
            authJob.join()
            assertNull(controller.state.value.balance)
            assertNull(controller.state.value.checkedAt)
            assertEquals(BalanceError.AUTH, controller.state.value.error)
            assertTrue(controller.state.value.configured)
            assertFalse(controller.state.value.refreshing)
        }

    @Test fun `invalid token never reaches storage and preserves current account data`() =
        controllerTest(autoRefresh = false) {
            start()
            nextRequest().succeed(balance("10"))
            awaitBalance(balance("10"))
            val previous = controller.state.value
            for (invalid in listOf("", " ", "mqb_", "sk_fake", "mqb_test\r\nInjected: value")) {
                assertFalse(controller.saveToken(invalid))
                assertTrue(store.writes.isEmpty())
                assertEquals(TOKEN_A, store.flow.value.token)
                assertEquals(previous.balance, controller.state.value.balance)
                assertEquals(previous.checkedAt, controller.state.value.checkedAt)
                assertEquals(BalanceError.INVALID_TOKEN, controller.state.value.error)
                assertFalse(controller.state.value.saving)
            }
            assertNoRequest()
        }

    @Test fun `storage IOException preserves settings and balance and reports storage failure`() =
        controllerTest(autoRefresh = false) {
            start()
            nextRequest().succeed(balance("10"))
            awaitBalance(balance("10"))
            val previous = controller.state.value
            val settings = store.flow.value
            store.failWrites = true

            assertFalse(controller.saveToken(TOKEN_B))
            assertStorageFailure(previous, settings)
            assertFalse(controller.removeToken())
            assertStorageFailure(previous, settings)
            controller.setAutoRefresh(true)
            assertStorageFailure(previous, settings)
            assertEquals(listOf("save:$TOKEN_B", "remove", "auto:true"), store.writes)
            assertNoRequest()
            assertNoPause()
        }

    @Test fun `each successful query is reported to the snapshot hook with its check time`() = controllerTest {
        start()
        nextRequest().succeed(balance("10"))
        val firstPause = nextPause()
        assertEquals(listOf("success:10@2026-11-19T06:15:00Z"), events)

        clock = clock.plusSeconds(300)
        firstPause.release.complete(Unit)
        nextRequest().succeed(balance("9"))
        nextPause()
        assertEquals(listOf("success:10@2026-11-19T06:15:00Z", "success:9@2026-11-19T06:20:00Z"), events)
    }

    @Test fun `failed queries are not reported to the snapshot hook`() = controllerTest(autoRefresh = false) {
        start()
        nextRequest().result.completeExceptionally(BalanceRequestException(BalanceError.NETWORK))
        controller.state.first { it.error == BalanceError.NETWORK && !it.refreshing }
        assertTrue(events.isEmpty())
    }

    @Test fun `replacing or removing the token clears history before touching the stored token`() =
        controllerTest(autoRefresh = false) {
            start()
            nextRequest().succeed(balance("10"))
            awaitBalance(balance("10"))
            events.clear()

            assertTrue(controller.saveToken(TOKEN_B))
            assertEquals(listOf("reset", "write:save:$TOKEN_B"), events)
            events.clear()

            assertTrue(controller.removeToken())
            assertEquals(listOf("reset", "write:remove"), events)
        }

    @Test fun `history that cannot be cleared does not block saving or removing the token`() =
        controllerTest(autoRefresh = false) {
            start()
            nextRequest().succeed(balance("10"))
            awaitBalance(balance("10"))
            resetFails = true

            assertTrue(controller.saveToken(TOKEN_B))
            assertEquals(TOKEN_B, store.flow.value.token)
            assertTrue(controller.removeToken())
            assertEquals("", store.flow.value.token)
        }

    @Test fun `rejected tokens never clear history`() = controllerTest(autoRefresh = false) {
        start()
        nextRequest().succeed(balance("10"))
        awaitBalance(balance("10"))
        events.clear()
        assertFalse(controller.saveToken("not-a-token"))
        assertTrue(events.isEmpty())
    }

    private fun controllerTest(autoRefresh: Boolean = true, block: suspend Fixture.() -> Unit) {
        runBlocking {
            withTimeout(5_000) {
                val fixture = Fixture(this, autoRefresh)
                try {
                    fixture.block()
                } finally {
                    fixture.close()
                }
            }
        }
    }

    private class Fixture(private val scope: CoroutineScope, autoRefresh: Boolean) {
        /** 额度快照钩子与令牌写入的先后顺序（`reset` / `success:…` / `write:…`）。 */
        val events = mutableListOf<String>()
        var resetFails = false
        val store = FakeStore(BalanceConfiguration(TOKEN_A, autoRefresh)) { events += "write:$it" }
        var clock: Instant = Instant.parse("2026-11-19T06:15:00Z")
        private val requests = Channel<PendingRequest>(Channel.UNLIMITED)
        private val pauses = Channel<PendingPause>(Channel.UNLIMITED)
        private val jobs = mutableListOf<Job>()
        val controller = BalanceController(
            store = store,
            fetch = { token ->
                val pending = PendingRequest(token)
                requests.send(pending)
                try {
                    pending.result.await()
                } finally {
                    if (!currentCoroutineContext().isActive) pending.cancelled.complete(Unit)
                }
            },
            dispatcher = Dispatchers.Unconfined,
            now = { clock },
            pause = { millis ->
                val pending = PendingPause(millis)
                pauses.send(pending)
                try {
                    pending.release.await()
                } finally {
                    if (!currentCoroutineContext().isActive) pending.cancelled.complete(Unit)
                }
            },
            onSuccess = { balance, at -> events += "success:${balance.yuan.toPlainString()}@$at" },
            onAccountChanged = {
                events += "reset"
                if (resetFails) throw IOException("Test history failure")
            },
        )

        fun start(): Job = scope.launch(Dispatchers.Unconfined) { controller.runWhileStarted() }
            .also { jobs.add(it) }

        fun manualRefresh(): Job = scope.launch(Dispatchers.Unconfined) { controller.refresh() }
            .also { jobs.add(it) }

        suspend fun nextRequest(): PendingRequest = requests.receive()
        suspend fun nextPause(): PendingPause = pauses.receive()
        suspend fun awaitBalance(expected: MonetwlBalance) {
            controller.state.first { it.balance == expected && !it.refreshing }
        }

        fun assertNoRequest() { assertTrue("Unexpected additional balance query", requests.tryReceive().isFailure) }
        fun assertNoPause() { assertTrue("Unexpected polling pause", pauses.tryReceive().isFailure) }

        fun assertStorageFailure(previous: BalanceUiState<MonetwlBalance>, settings: BalanceConfiguration) {
            assertEquals(settings, store.flow.value)
            assertEquals(previous.balance, controller.state.value.balance)
            assertEquals(previous.checkedAt, controller.state.value.checkedAt)
            assertEquals(previous.configured, controller.state.value.configured)
            assertEquals(previous.autoRefresh, controller.state.value.autoRefresh)
            assertEquals(BalanceError.STORAGE, controller.state.value.error)
            assertFalse(controller.state.value.saving)
        }

        suspend fun close() {
            jobs.forEach { it.cancel() }
            jobs.joinAll()
            requests.close()
            pauses.close()
        }
    }

    private class PendingRequest(val token: String) {
        val result = CompletableDeferred<MonetwlBalance>()
        val cancelled = CompletableDeferred<Unit>()
        fun succeed(value: MonetwlBalance) { result.complete(value) }
    }

    private class PendingPause(val millis: Long) {
        val release = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
    }

    private class FakeStore(
        initial: BalanceConfiguration,
        private val onWrite: (String) -> Unit = {},
    ) : BalanceSettingsSource {
        override val flow = MutableStateFlow(initial)
        val writes = mutableListOf<String>()
        var failWrites = false

        override suspend fun saveToken(token: String) {
            write("save:$token")
            flow.value = flow.value.copy(token = token, unreadableToken = false)
        }

        override suspend fun removeToken() {
            write("remove")
            flow.value = flow.value.copy(token = "", unreadableToken = false)
        }

        override suspend fun setAutoRefresh(enabled: Boolean) {
            write("auto:$enabled")
            flow.value = flow.value.copy(autoRefresh = enabled)
        }

        private fun write(operation: String) {
            writes.add(operation)
            onWrite(operation)
            if (failWrites) throw IOException("Test storage failure")
        }
    }

    private companion object {
        const val TOKEN_A = "mqb_test_account_a"
        const val TOKEN_B = "mqb_test_account_b"
        fun balance(amount: String) = MonetwlBalance(
            BigDecimal(amount), BigDecimal(amount), Instant.parse("2026-01-01T00:00:00Z"),
        )
    }
}
