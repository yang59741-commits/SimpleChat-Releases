package com.simplechat.app.balance

import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext

open class BalanceMonitor<T> internal constructor(
    private val configurations: Flow<BalanceConfiguration>,
    private val fetch: suspend (String) -> T,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val now: () -> Instant = Instant::now,
    private val pause: suspend (Long) -> Unit = { delay(it) },
    /** 每次成功查询后调用（用于记录额度快照）。失败只丢这一条记录，不影响余额展示。 */
    private val onSuccess: suspend (balance: T, at: Instant, sourceId: String?) -> Unit = { _, _, _ -> },
    private val onSourceKeyChanged: suspend (String?) -> Unit = {},
) {
    protected val mutableState = MutableStateFlow(BalanceUiState<T>())
    val state = mutableState.asStateFlow()

    private var configuration = BalanceConfiguration()
    private var inFlight: Job? = null

    /** The root screen owns this collection, so leaving the foreground cancels polling and requests. */
    suspend fun runWhileStarted() = withContext(dispatcher) {
        var first = true
        val observedTokens = mutableMapOf<String, String>()
        configuration.sourceId?.let { if (configuration.token.isNotEmpty()) observedTokens[it] = configuration.token }
        try {
            configurations.distinctUntilChanged().collectLatest { next ->
                val changed = next.token != configuration.token ||
                    next.sourceId != configuration.sourceId ||
                    next.unreadableToken != configuration.unreadableToken
                val refreshNow = first || changed || (!configuration.autoRefresh && next.autoRefresh) ||
                    next.sourceName != configuration.sourceName
                first = false
                if (changed) {
                    inFlight?.cancelAndJoin()
                    next.sourceId?.let { source ->
                        val previous = observedTokens[source]
                        if (!next.unreadableToken && next.token.isNotEmpty()) {
                            if (previous != null && previous != next.token) onSourceKeyChanged(source)
                            observedTokens[source] = next.token
                        }
                    }
                    mutableState.value = BalanceUiState(
                        configured = next.token.isNotEmpty(),
                        autoRefresh = next.autoRefresh,
                        error = if (next.unreadableToken) BalanceError.STORAGE else null,
                        saving = mutableState.value.saving,
                        sourceName = next.sourceName,
                        sourceId = next.sourceId,
                    )
                } else {
                    mutableState.update { it.copy(autoRefresh = next.autoRefresh, sourceName = next.sourceName) }
                }
                configuration = next
                if (next.token.isEmpty()) return@collectLatest
                if (refreshNow) refresh()
                if (next.autoRefresh) {
                    while (currentCoroutineContext().isActive) {
                        pause(REFRESH_INTERVAL_MILLIS)
                        refresh()
                    }
                }
            }
        } catch (error: IOException) {
            mutableState.update { it.copy(error = BalanceError.STORAGE) }
        } finally {
            inFlight?.cancel()
        }
    }

    suspend fun refresh() = withContext(dispatcher) {
        coroutineScope {
            val token = configuration.token
            val sourceId = configuration.sourceId
            if (token.isEmpty()) return@coroutineScope
            inFlight?.let { it.join(); return@coroutineScope }
            val request = currentCoroutineContext().job
            inFlight = request
            mutableState.update { it.copy(refreshing = true) }
            try {
                val balance = fetch(token)
                currentCoroutineContext().ensureActive()
                val checkedAt = now()
                mutableState.update {
                    it.copy(balance = balance, checkedAt = checkedAt, error = null)
                }
                try {
                    onSuccess(balance, checkedAt, sourceId)
                } catch (_: IOException) {
                    // 快照写入失败只意味着少一个数据点。
                }
            } catch (error: BalanceRequestException) {
                currentCoroutineContext().ensureActive()
                mutableState.update {
                    if (error.reason == BalanceError.AUTH) {
                        it.copy(balance = null, checkedAt = null, error = error.reason)
                    } else it.copy(error = error.reason)
                }
            } finally {
                if (inFlight === request) {
                    inFlight = null
                    mutableState.update { it.copy(refreshing = false) }
                }
            }
        }
    }

    private companion object {
        const val REFRESH_INTERVAL_MILLIS = 5 * 60 * 1000L
    }
}

class BalanceController internal constructor(
    private val store: BalanceSettingsSource,
    fetch: suspend (String) -> MonetwlBalance,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    now: () -> Instant = Instant::now,
    pause: suspend (Long) -> Unit = { delay(it) },
    onSuccess: suspend (balance: MonetwlBalance, at: Instant) -> Unit = { _, _ -> },
    /** 令牌被替换或移除后调用：换账号后旧历史会把余额跳变误判成充值或消耗，所以要清掉。 */
    private val onAccountChanged: suspend () -> Unit = {},
) : BalanceMonitor<MonetwlBalance>(
    store.flow, fetch, dispatcher, now, pause,
    onSuccess = { balance, at, _ -> onSuccess(balance, at) },
) {

    suspend fun saveToken(value: String): Boolean = withContext(dispatcher) {
        val token = normalizeBalanceToken(value)
        if (token == null) {
            mutableState.update { it.copy(error = BalanceError.INVALID_TOKEN) }
            return@withContext false
        }
        save { resetHistory(); store.saveToken(token) }
    }

    suspend fun removeToken(): Boolean = withContext(dispatcher) {
        save { resetHistory(); store.removeToken() }
    }

    /** 必须先清再存：令牌一变，监控会立刻重新查询并写入新账号的第一条快照。 */
    private suspend fun resetHistory() {
        try {
            onAccountChanged()
        } catch (_: IOException) {
            // 清不掉历史不应阻止用户保存或移除令牌。
        }
    }

    suspend fun setAutoRefresh(enabled: Boolean) = withContext(dispatcher) {
        save { store.setAutoRefresh(enabled) }
        Unit
    }

    private suspend fun save(action: suspend () -> Unit): Boolean {
        if (mutableState.value.saving) return false
        mutableState.update { it.copy(saving = true) }
        return try {
            action()
            true
        } catch (error: IOException) {
            mutableState.update { it.copy(error = BalanceError.STORAGE) }
            false
        } finally {
            mutableState.update { it.copy(saving = false) }
        }
    }
}
