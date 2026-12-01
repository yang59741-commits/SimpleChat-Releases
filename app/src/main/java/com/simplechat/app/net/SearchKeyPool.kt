package com.simplechat.app.net

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Reuse the working credential; rejection cools that key, rate limiting pauses the provider. */
internal class SearchKeyPool(
    private val now: () -> Long = { System.nanoTime() / 1_000_000L },
    private val pause: suspend (Long) -> Unit = { delay(it) },
) {
    private val mutex = Mutex()
    private val cooldowns = mutableMapOf<String, Long>()
    private var preferred: String? = null
    private var retryAt: Long? = null
    private var completedAt: Long? = null

    suspend fun <T> search(keys: List<String>, attempt: suspend (String) -> T): T = mutex.withLock {
        require(keys.isNotEmpty())
        cooldowns.keys.retainAll(keys.toSet())
        if (preferred !in keys) preferred = keys.first()
        checkRateLimit()
        val attempted = mutableSetOf<String>()
        repeat(keys.size) {
            val start = keys.indexOf(preferred).coerceAtLeast(0)
            val key = keys.indices.asSequence().map { keys[(start + it) % keys.size] }
                .firstOrNull { it !in attempted && (cooldowns[it]?.let { until -> until <= now() } ?: true) }
                ?: throw AppTextException(R.string.web_err_keys_cooling_down)
            preferred = key
            attempted += key
            // Match the reviewed QQBot search policy: ten seconds after completion,
            // including failed attempts, and at least 1.5 seconds before switching keys.
            val wait = completedAt?.let { it + MIN_INTERVAL_MS - now() } ?: 0L
            val switchWait = if (attempted.size > 1) SWITCH_DELAY_MS else 0L
            if (maxOf(wait, switchWait) > 0) pause(maxOf(wait, switchWait))
            checkRateLimit()
            try {
                val result = attempt(key)
                cooldowns.remove(key)
                return@withLock result
            } catch (error: SearchKeyRejected) {
                cooldowns[key] = now() + KEY_COOLDOWN_MS
            } catch (error: SearchRateLimited) {
                retryAt = now() + error.retryAfterMs.coerceAtLeast(1000L)
                throw AppTextException(R.string.web_err_rate_cooling_down)
            } finally {
                completedAt = now()
            }
        }
        throw AppTextException(R.string.web_err_keys_cooling_down)
    }

    private fun checkRateLimit() {
        if (retryAt?.let { it > now() } == true) throw AppTextException(R.string.web_err_rate_cooling_down)
        retryAt = null
    }

    private companion object {
        const val MIN_INTERVAL_MS = 10_000L
        const val SWITCH_DELAY_MS = 1500L
        const val KEY_COOLDOWN_MS = 6 * 60 * 60 * 1000L
    }
}
