package com.simplechat.app.ui.chat

import com.simplechat.app.data.isMaomaoChatConnection

// 猫猫站有些模型会直接发正文，不能依靠第一段 reasoning_content 决定是否显示动画。
internal fun ConversationSettings.showThinkingWhilePending(profileName: String, baseUrl: String): Boolean =
    thinkingEnabled && isMaomaoChatConnection(profileName, baseUrl)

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
