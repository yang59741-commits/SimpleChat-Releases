package com.simplechat.app.net

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

/** Record each credential's cooldown so independent credentials can continue serving searches. */
internal class SearchKeyPool(
    private val now: () -> Long = { System.nanoTime() / 1_000_000L },
    private val pause: suspend (Long) -> Unit = { delay(it) },
) {
    private val concurrency = Semaphore(MAX_CONCURRENT)
    private val mutex = Mutex()
    private val cooldowns = mutableMapOf<String, Long>()
    private var preferred: String? = null
    private val rateLimited = mutableSetOf<String>()
    private var lastStartedAt: Long? = null

    suspend fun <T> search(keys: List<String>, attempt: suspend (String) -> T): T = concurrency.withPermit {
        if (keys.isEmpty()) throw AppTextException(R.string.web_err_missing_key)
        val attempted = mutableSetOf<String>()
        repeat(keys.size) {
            val key = acquireKey(keys, attempted)
            attempted += key
            try {
                return@withPermit attempt(key)
            } catch (error: SearchKeyRejected) {
                mutex.withLock { cooldowns[key] = now() + KEY_COOLDOWN_MS; rateLimited.remove(key) }
            } catch (error: SearchRateLimited) {
                mutex.withLock {
                    val until = now() + error.retryAfterMs.coerceAtLeast(1000L)
                    cooldowns[key] = maxOf(cooldowns[key] ?: 0, until)
                    rateLimited += key
                }
            }
        }
        throw mutex.withLock { cooldownError(keys) }
    }

    suspend fun resetCooldown() = mutex.withLock { cooldowns.clear(); rateLimited.clear() }

    private fun cooldownError(keys: List<String>) = AppTextException(
        if (keys.any { it in rateLimited }) R.string.web_err_rate_cooling_down else R.string.web_err_keys_cooling_down,
    )

    private suspend fun acquireKey(keys: List<String>, attempted: Set<String>): String {
        val switchAt = if (attempted.isEmpty()) null else now() + SWITCH_DELAY_MS
        while (true) {
            val wait = mutex.withLock {
                val current = now()
                cooldowns.entries.removeAll { it.value <= current }
                rateLimited.retainAll(cooldowns.keys)
                val start = preferred?.let(keys::indexOf)?.coerceAtLeast(0) ?: 0
                val key = keys.indices.asSequence().map { keys[(start + it) % keys.size] }
                    .firstOrNull { it !in attempted && it !in cooldowns }
                    ?: throw cooldownError(keys)
                val spacing = lastStartedAt?.let { it + MIN_INTERVAL_MS - current } ?: 0L
                val remaining = maxOf(spacing, switchAt?.minus(current) ?: 0L)
                if (remaining <= 0) {
                    lastStartedAt = current
                    preferred = key
                    return key
                }
                remaining
            }
            // Other requests may report a rejection or start another attempt while we wait.
            pause(wait)
        }
    }

    internal companion object {
        const val MAX_CONCURRENT = 2
        const val MIN_INTERVAL_MS = 400L
        const val SWITCH_DELAY_MS = 500L
        const val KEY_COOLDOWN_MS = 6 * 60 * 60 * 1000L
    }
}
