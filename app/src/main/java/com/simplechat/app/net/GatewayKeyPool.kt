package com.simplechat.app.net

import com.simplechat.app.data.GatewayCredentials
import com.simplechat.app.data.GatewayKeyEntry
import com.simplechat.app.data.GatewayKeyStrategy
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow

enum class GatewayKeyHealthStatus {
    HEALTHY,
    COOLING_RATE_LIMIT,
    COOLING_AUTH_OR_QUOTA,
    COOLING_TRANSIENT,
}

data class GatewayKeyRuntimeHealth(
    val keyId: String,
    val status: GatewayKeyHealthStatus = GatewayKeyHealthStatus.HEALTHY,
    val cooldownUntilEpochMs: Long = 0L,
    val lastError: String? = null,
    val consecutiveFailures: Int = 0,
    val successCount: Int = 0,
    val failCount: Int = 0,
) {
    fun isCoolingAt(nowEpochMs: Long): Boolean =
        status != GatewayKeyHealthStatus.HEALTHY && cooldownUntilEpochMs > nowEpochMs
}

enum class GatewayKeyFailureAction {
    NO_ROTATE,
    ROTATE_RATE_LIMIT,
    ROTATE_AUTH_OR_QUOTA,
    ROTATE_TRANSIENT,
}

/**
 * 同一网关下的多密钥运行时调度与故障切换池（纯内存态，重启后清零）。
 *
 * 安全约束：池内与日志均以 [GatewayKeyEntry.id] 为键，绝不存储或打印明文 API Key。
 */
class GatewayKeyPool(
    private val now: () -> Long = { System.nanoTime() / 1_000_000L },
    private val wallClock: () -> Long = { System.currentTimeMillis() },
    private val pause: suspend (Long) -> Unit = { delay(it) },
) {
    /** 流式单次尝试在发出任何正文前的 HTTP 失败详情，供池决策冷却与切换。 */
    data class StreamAttemptFailure(
        val event: StreamEvent.Error,
        val httpCode: Int? = event.code,
        val serverMessage: String? = null,
        val rawBody: String? = null,
        val retryAfterMs: Long? = null,
        val requestCacheUsage: StreamEvent.RequestCacheUsage? = null,
    )

    /** 非流式单次请求（如拉取模型列表）的失败元数据。 */
    data class UnaryFailureInfo(
        val httpCode: Int? = null,
        val serverMessage: String? = null,
        val rawBody: String? = null,
        val retryAfterMs: Long? = null,
    )

    private data class InternalKeyHealth(
        val keyId: String,
        val status: GatewayKeyHealthStatus = GatewayKeyHealthStatus.HEALTHY,
        val cooldownUntilMonoMs: Long = 0L,
        val cooldownUntilEpochMs: Long = 0L,
        val lastError: String? = null,
        val consecutiveFailures: Int = 0,
        val successCount: Int = 0,
        val failCount: Int = 0,
        val failedAtGeneration: Long = -1L,
    ) {
        fun isCoolingAtMono(nowMonoMs: Long): Boolean =
            status != GatewayKeyHealthStatus.HEALTHY && cooldownUntilMonoMs > nowMonoMs

        fun toPublic(): GatewayKeyRuntimeHealth = GatewayKeyRuntimeHealth(
            keyId = keyId,
            status = status,
            cooldownUntilEpochMs = cooldownUntilEpochMs,
            lastError = lastError,
            consecutiveFailures = consecutiveFailures,
            successCount = successCount,
            failCount = failCount,
        )
    }

    private class ProfilePoolState {
        val health = linkedMapOf<String, InternalKeyHealth>()
        var stickyKeyId: String? = null
        var roundRobinCursor: Int = 0
        var generation: Long = 0L
    }

    private sealed interface SelectionResult {
        data class Selected(val entry: GatewayKeyEntry, val startGeneration: Long) : SelectionResult
        data class AllCooling(val minRemainingMs: Long) : SelectionResult
        data object Exhausted : SelectionResult
    }

    private val lock = Any()
    private val profiles = linkedMapOf<String, ProfilePoolState>()
    private val _healthFlow = MutableStateFlow<Map<String, Map<String, GatewayKeyRuntimeHealth>>>(emptyMap())
    val healthFlow: StateFlow<Map<String, Map<String, GatewayKeyRuntimeHealth>>> = _healthFlow.asStateFlow()

    fun resetCooldown(profileId: String, keyId: String? = null) {
        if (profileId.isBlank()) return
        synchronized(lock) {
            val state = profiles[profileId] ?: return
            var changed = false
            if (keyId != null) {
                val prev = state.health[keyId] ?: return
                state.health[keyId] = prev.copy(
                    status = GatewayKeyHealthStatus.HEALTHY,
                    cooldownUntilMonoMs = 0L,
                    cooldownUntilEpochMs = 0L,
                    consecutiveFailures = 0,
                    lastError = null,
                )
                changed = true
            } else {
                for ((id, prev) in state.health.entries.toList()) {
                    state.health[id] = prev.copy(
                        status = GatewayKeyHealthStatus.HEALTHY,
                        cooldownUntilMonoMs = 0L,
                        cooldownUntilEpochMs = 0L,
                        consecutiveFailures = 0,
                        lastError = null,
                    )
                    changed = true
                }
            }
            if (changed) {
                state.generation++
                publishHealthLocked()
            }
        }
    }

    fun recordSingleKeyTestSuccess(profileId: String, keyId: String) {
        if (profileId.isBlank() || keyId.isBlank()) return
        synchronized(lock) {
            val state = profiles.getOrPut(profileId) { ProfilePoolState() }
            val prev = state.health[keyId]
            state.health[keyId] = InternalKeyHealth(
                keyId = keyId,
                status = GatewayKeyHealthStatus.HEALTHY,
                cooldownUntilMonoMs = 0L,
                cooldownUntilEpochMs = 0L,
                lastError = null,
                consecutiveFailures = 0,
                successCount = (prev?.successCount ?: 0) + 1,
                failCount = prev?.failCount ?: 0,
                failedAtGeneration = prev?.failedAtGeneration ?: -1L,
            )
            publishHealthLocked()
        }
    }

    fun recordSingleKeyTestFailure(
        profileId: String,
        keyId: String,
        httpCode: Int?,
        errorMessage: String?,
        retryAfterMs: Long? = null,
    ) {
        if (profileId.isBlank() || keyId.isBlank()) return
        synchronized(lock) {
            val nowMono = now()
            val nowEpoch = wallClock()
            val state = profiles.getOrPut(profileId) { ProfilePoolState() }
            expireProfileLocked(state, nowMono)
            val prev = state.health[keyId]
            val action = httpCode?.let { classifyHttpFailure(it, errorMessage) } ?: GatewayKeyFailureAction.NO_ROTATE
            val cleanError = cleanErrorSummary(errorMessage, httpCode)
            state.generation++
            val updated = if (action != GatewayKeyFailureAction.NO_ROTATE) {
                val cooldownMs = computeCooldownMs(action, retryAfterMs)
                InternalKeyHealth(
                    keyId = keyId,
                    status = action.toHealthStatus(),
                    cooldownUntilMonoMs = nowMono + cooldownMs,
                    cooldownUntilEpochMs = nowEpoch + cooldownMs,
                    lastError = cleanError,
                    consecutiveFailures = (prev?.consecutiveFailures ?: 0) + 1,
                    successCount = prev?.successCount ?: 0,
                    failCount = (prev?.failCount ?: 0) + 1,
                    failedAtGeneration = state.generation,
                )
            } else {
                val keepCooling = prev != null && prev.isCoolingAtMono(nowMono)
                InternalKeyHealth(
                    keyId = keyId,
                    status = if (keepCooling) prev.status else GatewayKeyHealthStatus.HEALTHY,
                    cooldownUntilMonoMs = if (keepCooling) prev.cooldownUntilMonoMs else 0L,
                    cooldownUntilEpochMs = if (keepCooling) prev.cooldownUntilEpochMs else 0L,
                    lastError = cleanError,
                    consecutiveFailures = (prev?.consecutiveFailures ?: 0) + 1,
                    successCount = prev?.successCount ?: 0,
                    failCount = (prev?.failCount ?: 0) + 1,
                    failedAtGeneration = prev?.failedAtGeneration ?: -1L,
                )
            }
            state.health[keyId] = updated
            publishHealthLocked()
        }
    }

    /**
     * 选取当前最适合的一次性密钥（用于无法接入池重试的辅助调用，例如语音通话视觉兜底）。
     * 单密钥或全部冷却时回落到 [GatewayCredentials.primaryKey]。
     */
    fun peekPreferredKey(credentials: GatewayCredentials): String {
        val activeKeys = credentials.activeKeys
        if (activeKeys.isEmpty()) return ""
        if (activeKeys.size == 1) return activeKeys.first().key
        synchronized(lock) {
            val nowMono = now()
            val state = profiles[credentials.profileId]
            if (state != null) {
                if (expireProfileLocked(state, nowMono)) publishHealthLocked()
                fun isHealthy(entry: GatewayKeyEntry): Boolean =
                    state.health[entry.id]?.isCoolingAtMono(nowMono) != true

                if (credentials.strategy == GatewayKeyStrategy.STICKY_FAILOVER) {
                    state.stickyKeyId?.let { stickyId ->
                        activeKeys.firstOrNull { it.id == stickyId && isHealthy(it) }?.let { return it.key }
                    }
                }
                activeKeys.firstOrNull(::isHealthy)?.let { return it.key }
            }
        }
        return activeKeys.first().key
    }

    /** 执行非流式请求（如拉取模型列表），在多密钥场景下支持自动冷却与切换。 */
    suspend fun <T> execute(
        credentials: GatewayCredentials,
        preferredKeyId: String? = null,
        onKeySucceeded: ((String) -> Unit)? = null,
        classifyFailure: (Throwable) -> UnaryFailureInfo? = { null },
        block: suspend (apiKey: String) -> T,
    ): Result<T> {
        val activeKeys = credentials.activeKeys
        if (activeKeys.isEmpty()) {
            return try {
                Result.success(block(""))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                Result.failure(error)
            }
        }
        if (activeKeys.size == 1) {
            val single = activeKeys.first()
            val startGen = currentGeneration(credentials.profileId)
            return try {
                val value = block(single.key)
                recordSuccess(credentials.profileId, single.id, startGen, credentials.strategy)
                onKeySucceeded?.invoke(single.id)
                Result.success(value)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                val info = classifyFailure(error)
                if (info?.httpCode != null) {
                    val action = classifyHttpFailure(
                        info.httpCode,
                        classificationText(info.serverMessage, info.rawBody),
                    )
                    if (action != GatewayKeyFailureAction.NO_ROTATE) {
                        recordCooldownFailure(
                            profileId = credentials.profileId,
                            keyId = single.id,
                            action = action,
                            errorSummary = cleanErrorSummary(info.serverMessage ?: error.message, info.httpCode),
                            retryAfterMs = info.retryAfterMs,
                        )
                    }
                }
                Result.failure(error)
            }
        }

        val maxAttempts = activeKeys.size
        val attemptedIds = linkedSetOf<String>()
        var lastError: Throwable? = null

        for (attemptIndex in 0 until maxAttempts) {
            val selection = selectNextKey(
                credentials = credentials,
                attemptedIds = attemptedIds,
                preferredKeyId = if (attemptIndex == 0) preferredKeyId else null,
            )
            when (selection) {
                is SelectionResult.AllCooling -> {
                    return Result.failure(IllegalStateException(formatGatewayCooldownMessage(selection.minRemainingMs)))
                }
                SelectionResult.Exhausted -> {
                    break
                }
                is SelectionResult.Selected -> {
                    val entry = selection.entry
                    attemptedIds += entry.id
                    try {
                        val value = block(entry.key)
                        recordSuccess(credentials.profileId, entry.id, selection.startGeneration, credentials.strategy)
                        onKeySucceeded?.invoke(entry.id)
                        return Result.success(value)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Throwable) {
                        lastError = error
                        val info = classifyFailure(error)
                        val action = info?.httpCode?.let { code ->
                            classifyHttpFailure(code, classificationText(info.serverMessage, info.rawBody))
                        } ?: GatewayKeyFailureAction.NO_ROTATE
                        if (action == GatewayKeyFailureAction.NO_ROTATE) {
                            return Result.failure(error)
                        }
                        recordCooldownFailure(
                            profileId = credentials.profileId,
                            keyId = entry.id,
                            action = action,
                            errorSummary = cleanErrorSummary(info?.serverMessage ?: error.message, info?.httpCode),
                            retryAfterMs = info?.retryAfterMs,
                        )
                        val hasMoreAttempts = attemptIndex + 1 < maxAttempts
                        if (!hasMoreAttempts || !hasHealthyCandidate(credentials, attemptedIds)) {
                            return Result.failure(error)
                        }
                        pause(SWITCH_DELAY_MS)
                    }
                }
            }
        }
        return Result.failure(lastError ?: IllegalStateException(formatGatewayCooldownMessage(RATE_LIMIT_COOLDOWN_MS)))
    }

    /**
     * 执行流式请求，并严格保证**流中不切键**：
     * 只要已向下游发出任何正文 / 思考 / 块 / 工具分片事件（`emittedAny == true`），
     * 后续哪怕收到 500 或断流也绝不切换到另一把 Key。
     */
    fun executeStream(
        credentials: GatewayCredentials,
        preferredKeyId: String? = null,
        onKeySucceeded: ((String) -> Unit)? = null,
        attempt: (apiKey: String, onHttpFailure: (StreamAttemptFailure) -> Unit) -> Flow<StreamEvent>,
    ): Flow<StreamEvent> = flow {
        val activeKeys = credentials.activeKeys
        if (activeKeys.isEmpty()) {
            var capturedFailure: StreamAttemptFailure? = null
            attempt("") { failure -> capturedFailure = failure }.collect { event ->
                emit(event)
            }
            capturedFailure?.let { failure ->
                failure.requestCacheUsage?.let { emit(it) }
                emit(failure.event)
            }
            return@flow
        }

        if (activeKeys.size == 1) {
            val single = activeKeys.first()
            val startGen = currentGeneration(credentials.profileId)
            var emittedAny = false
            var midStreamError = false
            var capturedFailure: StreamAttemptFailure? = null
            var deferredError: StreamEvent.Error? = null
            var deferredCacheUsage: StreamEvent.RequestCacheUsage? = null
            var deferredDone = false

            var retry = true
            while (true) {
                attempt(single.key) { failure -> capturedFailure = failure }.collect { event ->
                    when (event) {
                        is StreamEvent.RequestCacheUsage -> {
                            if (emittedAny) emit(event) else deferredCacheUsage = event
                        }
                        is StreamEvent.Error -> {
                            if (emittedAny) {
                                midStreamError = true
                                emit(event)
                            } else {
                                deferredError = event
                            }
                        }
                        StreamEvent.Done -> {
                            if (deferredError != null) {
                                deferredDone = true
                            } else {
                                deferredCacheUsage?.let { emit(it); deferredCacheUsage = null }
                                emittedAny = true
                                emit(event)
                            }
                        }
                        else -> {
                            deferredCacheUsage?.let { emit(it); deferredCacheUsage = null }
                            emittedAny = true
                            emit(event)
                        }
                    }
                }

                val status = capturedFailure?.httpCode ?: deferredError?.code
                if (!retry || emittedAny || status !in setOf(502, 503, 504, 529)) break
                retry = false
                capturedFailure = null
                deferredError = null
                deferredCacheUsage = null
                deferredDone = false
                pause(StreamRetryDelayMs)
            }
            if (midStreamError) return@flow
            val failure = capturedFailure ?: deferredError?.let { err ->
                StreamAttemptFailure(
                    event = err,
                    httpCode = err.code,
                    serverMessage = err.message,
                    requestCacheUsage = deferredCacheUsage,
                )
            }
            if (failure != null) {
                val action = failure.httpCode?.let { code ->
                    classifyHttpFailure(code, classificationText(failure.serverMessage, failure.rawBody))
                } ?: GatewayKeyFailureAction.NO_ROTATE
                if (action != GatewayKeyFailureAction.NO_ROTATE) {
                    recordCooldownFailure(
                        profileId = credentials.profileId,
                        keyId = single.id,
                        action = action,
                        errorSummary = cleanErrorSummary(failure.serverMessage ?: failure.event.message, failure.httpCode),
                        retryAfterMs = failure.retryAfterMs,
                    )
                }
                (failure.requestCacheUsage ?: deferredCacheUsage)?.let { emit(it) }
                emit(failure.event)
                if (deferredDone) emit(StreamEvent.Done)
                return@flow
            }
            deferredCacheUsage?.let { emit(it) }
            recordSuccess(credentials.profileId, single.id, startGen, credentials.strategy)
            onKeySucceeded?.invoke(single.id)
            return@flow
        }

        val maxAttempts = activeKeys.size
        val attemptedIds = linkedSetOf<String>()
        var lastFailure: StreamAttemptFailure? = null

        for (attemptIndex in 0 until maxAttempts) {
            val selection = selectNextKey(
                credentials = credentials,
                attemptedIds = attemptedIds,
                preferredKeyId = if (attemptIndex == 0) preferredKeyId else null,
            )
            when (selection) {
                is SelectionResult.AllCooling -> {
                    emit(
                        StreamEvent.Error(
                            message = formatGatewayCooldownMessage(selection.minRemainingMs),
                            code = 429,
                            retryable = true,
                        ),
                    )
                    return@flow
                }
                SelectionResult.Exhausted -> {
                    lastFailure?.let { failure ->
                        failure.requestCacheUsage?.let { emit(it) }
                        emit(failure.event)
                    } ?: emit(
                        StreamEvent.Error(
                            message = formatGatewayCooldownMessage(RATE_LIMIT_COOLDOWN_MS),
                            code = 429,
                            retryable = true,
                        ),
                    )
                    return@flow
                }
                is SelectionResult.Selected -> {
                    val entry = selection.entry
                    attemptedIds += entry.id
                    if (attemptIndex > 0) emit(StreamEvent.KeyRotated)
                    var emittedAny = false
                    var midStreamError = false
                    var capturedFailure: StreamAttemptFailure? = null
                    var deferredError: StreamEvent.Error? = null
                    var deferredCacheUsage: StreamEvent.RequestCacheUsage? = null
                    var deferredDone = false

                    attempt(entry.key) { failure -> capturedFailure = failure }.collect { event ->
                        when (event) {
                            is StreamEvent.RequestCacheUsage -> {
                                if (emittedAny) emit(event) else deferredCacheUsage = event
                            }
                            is StreamEvent.Error -> {
                                if (emittedAny) {
                                    // 流中出错：严禁切换密钥，立即透传错误并结束
                                    midStreamError = true
                                    emit(event)
                                } else {
                                    deferredError = event
                                }
                            }
                            StreamEvent.Done -> {
                                if (deferredError != null) {
                                    deferredDone = true
                                } else {
                                    deferredCacheUsage?.let { emit(it); deferredCacheUsage = null }
                                    emittedAny = true
                                    emit(event)
                                }
                            }
                            else -> {
                                deferredCacheUsage?.let { emit(it); deferredCacheUsage = null }
                                emittedAny = true
                                emit(event)
                            }
                        }
                    }

                    if (midStreamError) {
                        return@flow
                    }

                    val failure = capturedFailure ?: deferredError?.let { err ->
                        StreamAttemptFailure(
                            event = err,
                            httpCode = err.code,
                            serverMessage = err.message,
                            requestCacheUsage = deferredCacheUsage,
                        )
                    }

                    if (failure == null) {
                        deferredCacheUsage?.let { emit(it) }
                        recordSuccess(credentials.profileId, entry.id, selection.startGeneration, credentials.strategy)
                        onKeySucceeded?.invoke(entry.id)
                        return@flow
                    }

                    // 只要已经下发过任何事件，哪怕随后收到失败回调也绝不切换密钥
                    if (emittedAny) {
                        emit(failure.event)
                        return@flow
                    }

                    val action = failure.httpCode?.let { code ->
                        classifyHttpFailure(code, classificationText(failure.serverMessage, failure.rawBody))
                    } ?: GatewayKeyFailureAction.NO_ROTATE

                    if (action == GatewayKeyFailureAction.NO_ROTATE) {
                        (failure.requestCacheUsage ?: deferredCacheUsage)?.let { emit(it) }
                        emit(failure.event)
                        if (deferredDone) emit(StreamEvent.Done)
                        return@flow
                    }

                    lastFailure = failure
                    recordCooldownFailure(
                        profileId = credentials.profileId,
                        keyId = entry.id,
                        action = action,
                        errorSummary = cleanErrorSummary(failure.serverMessage ?: failure.event.message, failure.httpCode),
                        retryAfterMs = failure.retryAfterMs,
                    )

                    val hasMoreAttempts = attemptIndex + 1 < maxAttempts
                    if (!hasMoreAttempts || !hasHealthyCandidate(credentials, attemptedIds)) {
                        (failure.requestCacheUsage ?: deferredCacheUsage)?.let { emit(it) }
                        emit(failure.event)
                        if (deferredDone) emit(StreamEvent.Done)
                        return@flow
                    }

                    pause(SWITCH_DELAY_MS)
                }
            }
        }
    }

    private fun currentGeneration(profileId: String): Long {
        if (profileId.isBlank()) return 0L
        return synchronized(lock) { profiles[profileId]?.generation ?: 0L }
    }

    private fun selectNextKey(
        credentials: GatewayCredentials,
        attemptedIds: Set<String>,
        preferredKeyId: String?,
    ): SelectionResult {
        val activeKeys = credentials.activeKeys
        synchronized(lock) {
            val nowMono = now()
            val state = profiles.getOrPut(credentials.profileId) { ProfilePoolState() }
            if (expireProfileLocked(state, nowMono)) {
                publishHealthLocked()
            }

            fun isHealthy(entry: GatewayKeyEntry): Boolean =
                state.health[entry.id]?.isCoolingAtMono(nowMono) != true

            if (preferredKeyId != null) {
                activeKeys.firstOrNull {
                    it.id == preferredKeyId && it.id !in attemptedIds && isHealthy(it)
                }?.let { return SelectionResult.Selected(it, state.generation) }
            }

            val selected: GatewayKeyEntry? = when (credentials.strategy) {
                GatewayKeyStrategy.PRIORITY_FAILOVER -> {
                    activeKeys.firstOrNull { it.id !in attemptedIds && isHealthy(it) }
                }
                GatewayKeyStrategy.STICKY_FAILOVER -> {
                    val sticky = state.stickyKeyId?.let { stickyId ->
                        activeKeys.firstOrNull { it.id == stickyId && it.id !in attemptedIds && isHealthy(it) }
                    }
                    sticky ?: activeKeys.firstOrNull { it.id !in attemptedIds && isHealthy(it) }
                }
                GatewayKeyStrategy.ROUND_ROBIN -> {
                    val size = activeKeys.size
                    val start = ((state.roundRobinCursor % size) + size) % size
                    var picked: GatewayKeyEntry? = null
                    for (offset in 0 until size) {
                        val idx = (start + offset) % size
                        val candidate = activeKeys[idx]
                        if (candidate.id !in attemptedIds && isHealthy(candidate)) {
                            state.roundRobinCursor = (idx + 1) % size
                            picked = candidate
                            break
                        }
                    }
                    picked
                }
            }

            if (selected != null) {
                return SelectionResult.Selected(selected, state.generation)
            }

            if (attemptedIds.isEmpty()) {
                val minRemaining = activeKeys.mapNotNull { entry ->
                    state.health[entry.id]?.takeIf { it.isCoolingAtMono(nowMono) }?.let {
                        (it.cooldownUntilMonoMs - nowMono).coerceAtLeast(1_000L)
                    }
                }.minOrNull() ?: RATE_LIMIT_COOLDOWN_MS
                return SelectionResult.AllCooling(minRemaining)
            }
            return SelectionResult.Exhausted
        }
    }

    private fun hasHealthyCandidate(
        credentials: GatewayCredentials,
        attemptedIds: Set<String>,
    ): Boolean = synchronized(lock) {
        val nowMono = now()
        val state = profiles[credentials.profileId]
        credentials.activeKeys.any { entry ->
            entry.id !in attemptedIds && (state?.health?.get(entry.id)?.isCoolingAtMono(nowMono) != true)
        }
    }

    private fun recordSuccess(
        profileId: String,
        keyId: String,
        startGeneration: Long,
        strategy: GatewayKeyStrategy,
    ) {
        if (profileId.isBlank() || keyId.isBlank()) return
        synchronized(lock) {
            val state = profiles.getOrPut(profileId) { ProfilePoolState() }
            val prev = state.health[keyId]
            val newerFailureOccurred = prev != null && prev.failedAtGeneration > startGeneration
            if (newerFailureOccurred) {
                state.health[keyId] = prev.copy(successCount = prev.successCount + 1)
            } else {
                state.health[keyId] = InternalKeyHealth(
                    keyId = keyId,
                    status = GatewayKeyHealthStatus.HEALTHY,
                    cooldownUntilMonoMs = 0L,
                    cooldownUntilEpochMs = 0L,
                    lastError = null,
                    consecutiveFailures = 0,
                    successCount = (prev?.successCount ?: 0) + 1,
                    failCount = prev?.failCount ?: 0,
                    failedAtGeneration = prev?.failedAtGeneration ?: -1L,
                )
                if (strategy == GatewayKeyStrategy.STICKY_FAILOVER) {
                    state.stickyKeyId = keyId
                }
            }
            publishHealthLocked()
        }
    }

    private fun recordCooldownFailure(
        profileId: String,
        keyId: String,
        action: GatewayKeyFailureAction,
        errorSummary: String?,
        retryAfterMs: Long?,
    ) {
        if (profileId.isBlank() || keyId.isBlank()) return
        synchronized(lock) {
            val nowMono = now()
            val nowEpoch = wallClock()
            val state = profiles.getOrPut(profileId) { ProfilePoolState() }
            val prev = state.health[keyId]
            val cooldownMs = computeCooldownMs(action, retryAfterMs)
            state.generation++
            state.health[keyId] = InternalKeyHealth(
                keyId = keyId,
                status = action.toHealthStatus(),
                cooldownUntilMonoMs = nowMono + cooldownMs,
                cooldownUntilEpochMs = nowEpoch + cooldownMs,
                lastError = errorSummary,
                consecutiveFailures = (prev?.consecutiveFailures ?: 0) + 1,
                successCount = prev?.successCount ?: 0,
                failCount = (prev?.failCount ?: 0) + 1,
                failedAtGeneration = state.generation,
            )
            publishHealthLocked()
        }
    }

    private fun expireProfileLocked(state: ProfilePoolState, nowMono: Long): Boolean {
        var changed = false
        for ((id, entry) in state.health.entries.toList()) {
            if (entry.status != GatewayKeyHealthStatus.HEALTHY && entry.cooldownUntilMonoMs <= nowMono) {
                state.health[id] = entry.copy(
                    status = GatewayKeyHealthStatus.HEALTHY,
                    cooldownUntilMonoMs = 0L,
                    cooldownUntilEpochMs = 0L,
                    consecutiveFailures = 0,
                )
                changed = true
            }
        }
        return changed
    }

    private fun publishHealthLocked() {
        val snapshot = linkedMapOf<String, Map<String, GatewayKeyRuntimeHealth>>()
        for ((profileId, state) in profiles) {
            if (state.health.isEmpty()) continue
            val map = linkedMapOf<String, GatewayKeyRuntimeHealth>()
            for ((keyId, entry) in state.health) {
                map[keyId] = entry.toPublic()
            }
            snapshot[profileId] = map
        }
        _healthFlow.value = snapshot
    }

    companion object {
        const val RATE_LIMIT_COOLDOWN_MS = 5L * 60 * 1000L
        const val MAX_RATE_LIMIT_COOLDOWN_MS = 10L * 60 * 1000L
        const val AUTH_OR_QUOTA_COOLDOWN_MS = 2L * 60 * 60 * 1000L
        const val TRANSIENT_COOLDOWN_MS = 20L * 1000L
        const val SWITCH_DELAY_MS = 400L

        private val NOT_FOUND_AUTH_PATTERNS = listOf(
            "modelnotopen",
            "model_not_open",
            "not authorized",
            "no permission",
            "无权限",
            "未开通",
        )

        private val QUOTA_EXHAUSTED_PATTERNS = listOf(
            "insufficient_quota",
            "exceeded your current quota",
            "balance",
            "billing",
            "余额不足",
        )

        private val OTHER_AUTH_OR_QUOTA_PATTERNS = listOf(
            "insufficient_quota",
            "invalid_api_key",
            "account_deactivated",
            "billing",
        )

        fun classifyHttpFailure(code: Int, serverMessage: String?): GatewayKeyFailureAction {
            val normalized = serverMessage.orEmpty().lowercase(Locale.ROOT)
            return when (code) {
                400, 413, 422 -> GatewayKeyFailureAction.NO_ROTATE
                404 -> {
                    if (NOT_FOUND_AUTH_PATTERNS.any { it in normalized }) {
                        GatewayKeyFailureAction.ROTATE_AUTH_OR_QUOTA
                    } else {
                        GatewayKeyFailureAction.NO_ROTATE
                    }
                }
                401, 402, 403 -> GatewayKeyFailureAction.ROTATE_AUTH_OR_QUOTA
                429 -> {
                    if (QUOTA_EXHAUSTED_PATTERNS.any { it in normalized }) {
                        GatewayKeyFailureAction.ROTATE_AUTH_OR_QUOTA
                    } else {
                        GatewayKeyFailureAction.ROTATE_RATE_LIMIT
                    }
                }
                500, 502, 503, 504, 529 -> GatewayKeyFailureAction.ROTATE_TRANSIENT
                else -> {
                    if (OTHER_AUTH_OR_QUOTA_PATTERNS.any { it in normalized }) {
                        GatewayKeyFailureAction.ROTATE_AUTH_OR_QUOTA
                    } else {
                        GatewayKeyFailureAction.NO_ROTATE
                    }
                }
            }
        }

        fun parseRetryAfterMs(headerValue: String?, nowEpochMs: Long = System.currentTimeMillis()): Long? {
            val trimmed = headerValue?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            trimmed.toLongOrNull()?.let { seconds ->
                if (seconds < 0L) return null
                return seconds.coerceAtMost(Long.MAX_VALUE / 1_000L) * 1_000L
            }
            trimmed.toDoubleOrNull()?.let { seconds ->
                if (!seconds.isFinite() || seconds < 0.0) return null
                return (seconds * 1_000.0).toLong().coerceAtLeast(0L)
            }
            return runCatching {
                val targetEpochMs = ZonedDateTime.parse(trimmed, DateTimeFormatter.RFC_1123_DATE_TIME)
                    .toInstant()
                    .toEpochMilli()
                (targetEpochMs - nowEpochMs).coerceAtLeast(0L)
            }.getOrNull()
        }

        internal fun computeCooldownMs(action: GatewayKeyFailureAction, retryAfterMs: Long?): Long = when (action) {
            GatewayKeyFailureAction.ROTATE_RATE_LIMIT -> {
                val hint = retryAfterMs ?: RATE_LIMIT_COOLDOWN_MS
                hint.coerceIn(5_000L, MAX_RATE_LIMIT_COOLDOWN_MS)
            }
            GatewayKeyFailureAction.ROTATE_AUTH_OR_QUOTA -> AUTH_OR_QUOTA_COOLDOWN_MS
            GatewayKeyFailureAction.ROTATE_TRANSIENT -> TRANSIENT_COOLDOWN_MS
            GatewayKeyFailureAction.NO_ROTATE -> 0L
        }

        private fun GatewayKeyFailureAction.toHealthStatus(): GatewayKeyHealthStatus = when (this) {
            GatewayKeyFailureAction.ROTATE_RATE_LIMIT -> GatewayKeyHealthStatus.COOLING_RATE_LIMIT
            GatewayKeyFailureAction.ROTATE_AUTH_OR_QUOTA -> GatewayKeyHealthStatus.COOLING_AUTH_OR_QUOTA
            GatewayKeyFailureAction.ROTATE_TRANSIENT -> GatewayKeyHealthStatus.COOLING_TRANSIENT
            GatewayKeyFailureAction.NO_ROTATE -> GatewayKeyHealthStatus.HEALTHY
        }

        private fun classificationText(serverMessage: String?, rawBody: String?): String? =
            listOfNotNull(
                serverMessage?.trim()?.takeIf { it.isNotEmpty() },
                rawBody?.trim()?.takeIf { it.isNotEmpty() },
            ).joinToString(" ").takeIf { it.isNotEmpty() }

        private fun cleanErrorSummary(message: String?, httpCode: Int?): String? =
            message?.trim()?.takeIf { it.isNotEmpty() }?.take(160)
                ?: httpCode?.let { "HTTP $it" }
    }
}

/** 携带结构化 HTTP 元数据的网关错误（保持 `HTTP <code>` 文案向后兼容）。 */
class GatewayHttpException(
    val code: Int,
    val serverMessage: String? = null,
    val rawBody: String? = null,
    val retryAfterMs: Long? = null,
) : IllegalStateException("HTTP $code")
