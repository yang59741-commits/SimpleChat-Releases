package com.simplechat.app.net

import com.simplechat.app.data.GatewayCredentials
import com.simplechat.app.data.GatewayKeyEntry
import com.simplechat.app.net.GatewayKeyRotation.SelectionResult
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

internal const val StreamRetryWindowMs = 15_000L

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
    wallClock: () -> Long = { System.currentTimeMillis() },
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
        val retryableDisconnect: Boolean = false,
    )

    /** 非流式单次请求（如拉取模型列表）的失败元数据。 */
    data class UnaryFailureInfo(
        val httpCode: Int? = null,
        val serverMessage: String? = null,
        val rawBody: String? = null,
        val retryAfterMs: Long? = null,
    )

    private val rotation = GatewayKeyRotation(now, wallClock)
    val healthFlow = rotation.healthFlow

    fun resetCooldown(profileId: String, keyId: String? = null) =
        rotation.resetCooldown(profileId, keyId)

    fun recordSingleKeyTestSuccess(profileId: String, keyId: String) =
        rotation.recordSingleKeyTestSuccess(profileId, keyId)

    fun recordSingleKeyTestFailure(
        profileId: String,
        keyId: String,
        httpCode: Int?,
        errorMessage: String?,
        retryAfterMs: Long? = null,
    ) = rotation.recordSingleKeyTestFailure(profileId, keyId, httpCode, errorMessage, retryAfterMs)

    /**
     * 选取当前最适合的一次性密钥（用于无法接入池重试的辅助调用，例如语音通话视觉兜底）。
     * 单密钥或全部冷却时回落到 [GatewayCredentials.primaryKey]。
     */
    fun peekPreferredKey(credentials: GatewayCredentials): String = rotation.peekPreferredKey(credentials)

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
            val startGen = rotation.currentGeneration(credentials.profileId)
            return try {
                val value = block(single.key)
                rotation.recordSuccess(credentials.profileId, single.id, startGen, credentials.strategy)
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
                        rotation.recordCooldownFailure(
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
            val selection = rotation.selectNextKey(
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
                        rotation.recordSuccess(credentials.profileId, entry.id, selection.startGeneration, credentials.strategy)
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
                        rotation.recordCooldownFailure(
                            profileId = credentials.profileId,
                            keyId = entry.id,
                            action = action,
                            errorSummary = cleanErrorSummary(info?.serverMessage ?: error.message, info?.httpCode),
                            retryAfterMs = info?.retryAfterMs,
                        )
                        val hasMoreAttempts = attemptIndex + 1 < maxAttempts
                        if (!hasMoreAttempts || !rotation.hasHealthyCandidate(credentials, attemptedIds)) {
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
        val startedAt = now()
        // 换密钥仍走同一网关。上游已超时或等待太久时，保留原始错误交给用户。
        suspend fun pauseForRetry(code: Int?, delayMs: Long, transient: Boolean = true): Boolean {
            if (code == 504 || (transient && now() - startedAt >= StreamRetryWindowMs)) return false
            pause(delayMs)
            return !transient || now() - startedAt < StreamRetryWindowMs
        }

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

        val maxAttempts = activeKeys.size
        val attemptedIds = linkedSetOf<String>()
        var lastFailure: StreamAttemptFailure? = null

        for (attemptIndex in 0 until maxAttempts) {
            val selection = if (activeKeys.size == 1 && !credentials.retryFirstKeyOnly) {
                SelectionResult.Selected(activeKeys.single(), rotation.currentGeneration(credentials.profileId))
            } else {
                rotation.selectNextKey(credentials, attemptedIds, preferredKeyId.takeIf { attemptIndex == 0 })
            }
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

                    // The first selected key may be a backup if the preferred one is cooling.
                    var mayRepeat = attemptIndex == 0
                    while (true) {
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

                        val code = capturedFailure?.httpCode ?: deferredError?.code
                        val retryable = if (credentials.retryFirstKeyOnly) {
                            capturedFailure?.retryableDisconnect == true || code in setOf(500, 502, 503, 529)
                        } else {
                            activeKeys.size == 1 && code in setOf(502, 503, 529)
                        }
                        if (!mayRepeat || emittedAny || !retryable || !pauseForRetry(code, StreamRetryDelayMs)) break
                        mayRepeat = false
                        capturedFailure = null
                        deferredError = null
                        deferredCacheUsage = null
                        deferredDone = false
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
                        rotation.recordSuccess(credentials.profileId, entry.id, selection.startGeneration, credentials.strategy)
                        onKeySucceeded?.invoke(entry.id)
                        return@flow
                    }

                    // 只要已经下发过任何事件，哪怕随后收到失败回调也绝不切换密钥
                    if (emittedAny) {
                        emit(failure.event)
                        return@flow
                    }

                    val action = when {
                        failure.retryableDisconnect -> GatewayKeyFailureAction.ROTATE_TRANSIENT
                        failure.httpCode != null -> classifyHttpFailure(
                            failure.httpCode, classificationText(failure.serverMessage, failure.rawBody),
                        )
                        else -> GatewayKeyFailureAction.NO_ROTATE
                    }

                    if (action == GatewayKeyFailureAction.NO_ROTATE) {
                        (failure.requestCacheUsage ?: deferredCacheUsage)?.let { emit(it) }
                        emit(failure.event)
                        if (deferredDone) emit(StreamEvent.Done)
                        return@flow
                    }

                    lastFailure = failure
                    // A dropped socket says nothing about the key's health.
                    if (!failure.retryableDisconnect) {
                        rotation.recordCooldownFailure(
                            profileId = credentials.profileId,
                            keyId = entry.id,
                            action = action,
                            errorSummary = cleanErrorSummary(failure.serverMessage ?: failure.event.message, failure.httpCode),
                            retryAfterMs = failure.retryAfterMs,
                        )
                    }

                    val hasMoreAttempts = attemptIndex + 1 < maxAttempts
                    val transient = action == GatewayKeyFailureAction.ROTATE_TRANSIENT
                    if (!hasMoreAttempts || !rotation.hasHealthyCandidate(credentials, attemptedIds) ||
                        !pauseForRetry(failure.httpCode, SWITCH_DELAY_MS, transient)
                    ) {
                        (failure.requestCacheUsage ?: deferredCacheUsage)?.let { emit(it) }
                        emit(failure.event)
                        if (deferredDone) emit(StreamEvent.Done)
                        return@flow
                    }
                }
            }
        }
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

        private fun classificationText(serverMessage: String?, rawBody: String?): String? =
            listOfNotNull(
                serverMessage?.trim()?.takeIf { it.isNotEmpty() },
                rawBody?.trim()?.takeIf { it.isNotEmpty() },
            ).joinToString(" ").takeIf { it.isNotEmpty() }

        internal fun cleanErrorSummary(message: String?, httpCode: Int?): String? =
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
