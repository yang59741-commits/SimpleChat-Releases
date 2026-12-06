package com.simplechat.app.ui.chat

/** OpenAI sends deltas without block timestamps. Keep their combined duration across tool rounds. */
internal class ReplyReasoningClock(previousMillis: Long? = null, previousEnd: Long = 0L) {
    var startedAt: Long? = previousMillis?.let { previousEnd - it }
        private set
    var endedAt: Long? = previousMillis?.let { previousEnd }
        private set

    val activeStart: Long? get() = if (endedAt == null) startedAt else null

    fun start(now: Long): Boolean {
        if (activeStart != null) return false
        // Move the effective start forward by exactly the time spent outside reasoning.
        startedAt = now - (duration(now) ?: 0L)
        endedAt = null
        return true
    }

    fun pause(now: Long) {
        if (activeStart != null) endedAt = now
    }

    fun duration(now: Long): Long? = startedAt?.let { ((endedAt ?: now) - it).coerceAtLeast(0L) }
}
