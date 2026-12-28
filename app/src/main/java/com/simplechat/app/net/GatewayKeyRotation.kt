package com.simplechat.app.net

import com.simplechat.app.data.GatewayCredentials
import com.simplechat.app.data.GatewayKeyEntry
import com.simplechat.app.data.GatewayKeyStrategy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 每个密钥池只有一份轮换状态，选取密钥、更新代数与发布健康快照共用同一把锁。 */
internal class GatewayKeyRotation(
    private val now: () -> Long,
    private val wallClock: () -> Long,
) {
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

    sealed interface SelectionResult {
        data class Selected(val entry: GatewayKeyEntry, val startGeneration: Long) : SelectionResult
        data class AllCooling(val minRemainingMs: Long) : SelectionResult
        data object Exhausted : SelectionResult
    }

    private val lock = Any()
    private val profiles = linkedMapOf<String, ProfilePoolState>()
    private val _healthFlow = MutableStateFlow<Map<String, Map<String, GatewayKeyRuntimeHealth>>>(emptyMap())
    val healthFlow: StateFlow<Map<String, Map<String, GatewayKeyRuntimeHealth>>> = _healthFlow.asStateFlow()

    fun resetCooldown(profileId: String, keyId: String?) {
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
        retryAfterMs: Long?,
    ) {
        if (profileId.isBlank() || keyId.isBlank()) return
        synchronized(lock) {
            val nowMono = now()
            val nowEpoch = wallClock()
            val state = profiles.getOrPut(profileId) { ProfilePoolState() }
            expireProfileLocked(state, nowMono)
            val prev = state.health[keyId]
            val action = httpCode?.let { GatewayKeyPool.classifyHttpFailure(it, errorMessage) } ?: GatewayKeyFailureAction.NO_ROTATE
            val cleanError = GatewayKeyPool.cleanErrorSummary(errorMessage, httpCode)
            state.generation++
            val updated = if (action != GatewayKeyFailureAction.NO_ROTATE) {
                val cooldownMs = GatewayKeyPool.computeCooldownMs(action, retryAfterMs)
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

    fun currentGeneration(profileId: String): Long {
        if (profileId.isBlank()) return 0L
        return synchronized(lock) { profiles[profileId]?.generation ?: 0L }
    }

    fun selectNextKey(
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
                }.minOrNull() ?: GatewayKeyPool.RATE_LIMIT_COOLDOWN_MS
                return SelectionResult.AllCooling(minRemaining)
            }
            return SelectionResult.Exhausted
        }
    }

    fun hasHealthyCandidate(
        credentials: GatewayCredentials,
        attemptedIds: Set<String>,
    ): Boolean = synchronized(lock) {
        val nowMono = now()
        val state = profiles[credentials.profileId]
        credentials.activeKeys.any { entry ->
            entry.id !in attemptedIds && (state?.health?.get(entry.id)?.isCoolingAtMono(nowMono) != true)
        }
    }

    fun recordSuccess(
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

    fun recordCooldownFailure(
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
            val cooldownMs = GatewayKeyPool.computeCooldownMs(action, retryAfterMs)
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

    private fun GatewayKeyFailureAction.toHealthStatus(): GatewayKeyHealthStatus = when (this) {
        GatewayKeyFailureAction.ROTATE_RATE_LIMIT -> GatewayKeyHealthStatus.COOLING_RATE_LIMIT
        GatewayKeyFailureAction.ROTATE_AUTH_OR_QUOTA -> GatewayKeyHealthStatus.COOLING_AUTH_OR_QUOTA
        GatewayKeyFailureAction.ROTATE_TRANSIENT -> GatewayKeyHealthStatus.COOLING_TRANSIENT
        GatewayKeyFailureAction.NO_ROTATE -> GatewayKeyHealthStatus.HEALTHY
    }
}
