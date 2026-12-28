package com.simplechat.app.media

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.simplechat.app.ui.chat.MessageRole

internal enum class RealtimeCallStatus {
    IDLE,
    CONNECTING,
    ACTIVE,
    MUTED,
    ERROR,
}

internal data class CallTranscriptLine(val role: MessageRole, val providerId: String, val text: String)

internal class RealtimeCallTranscript(
    private val protocolLock: Any,
    private val onTurnCommitted: (
        role: MessageRole,
        providerId: String,
        text: String,
        interrupted: Boolean,
        parentProviderId: String?,
        sessionTurnIds: MutableMap<Pair<MessageRole, String>, String>,
    ) -> Unit,
) {
    private val pendingTurns = mutableListOf<RealtimeAction.CompletedTurn>()
    private var sessionTurnIds = LinkedHashMap<Pair<MessageRole, String>, String>()
    private var transcriptEpoch = 0
    val transcript = androidx.compose.runtime.mutableStateListOf<CallTranscriptLine>()
    var userLiveText by mutableStateOf("")
        private set
    var assistantLiveText by mutableStateOf("")
        private set
    var lastUserText by mutableStateOf("")
        private set
    var lastAssistantText by mutableStateOf("")
        private set

    fun startCall() {
        // 服务端的轮次 ID 只属于当前连接；已排队的写库任务仍持有旧映射。
        sessionTurnIds = LinkedHashMap()
        transcript.clear()
    }

    fun resetLastText() {
        lastUserText = ""
        lastAssistantText = ""
    }

    fun beginConnection() {
        transcriptEpoch++
    }

    fun recordPhoto(itemId: String, messageId: String) {
        sessionTurnIds[MessageRole.USER to itemId] = messageId
    }

    fun photoMessageId(itemId: String): String? = sessionTurnIds[MessageRole.USER to itemId]

    fun retainPhoto(itemId: String, messageId: String) {
        sessionTurnIds = linkedMapOf((MessageRole.USER to itemId) to messageId)
    }

    fun clearLiveText() {
        userLiveText = ""
        assistantLiveText = ""
    }

    fun updateText(action: RealtimeAction) {
        when (action) {
            is RealtimeAction.UserPartial -> {
                userLiveText = action.text
            }
            is RealtimeAction.UserTurnDone -> {
                lastUserText = action.text
                lastAssistantText = ""
                userLiveText = ""
            }
            is RealtimeAction.AssistantPartial -> {
                assistantLiveText = action.text
            }
            is RealtimeAction.AssistantTurnDone -> {
                lastAssistantText = action.text
                assistantLiveText = ""
            }
            else -> Unit
        }
    }

    // 在协议锁内登记已完成轮次，挂断也会交付已解析但尚未轮到主线程处理的消息。
    fun collectTurns(actions: List<RealtimeAction>): List<RealtimeAction> {
        actions.filterIsInstanceTo(pendingTurns)
        return actions
    }

    fun persistPendingTurns() {
        val turns = synchronized(protocolLock) {
            if (pendingTurns.isEmpty()) return
            pendingTurns.toList().also { pendingTurns.clear() }
        }
        for (turn in turns) {
            val role = if (turn is RealtimeAction.UserTurnDone) MessageRole.USER else MessageRole.ASSISTANT
            val line = when (turn) {
                is RealtimeAction.UserTurnDone -> CallTranscriptLine(role, "$transcriptEpoch/${turn.providerId}", turn.text)
                is RealtimeAction.AssistantTurnDone -> CallTranscriptLine(role, "$transcriptEpoch/${turn.providerId}", turn.text)
            }
            val index = transcript.indexOfFirst { it.role == role && it.providerId == line.providerId }
            if (index < 0) transcript.add(line) else transcript[index] = line
            when (turn) {
                is RealtimeAction.UserTurnDone ->
                    onTurnCommitted(MessageRole.USER, turn.providerId, turn.text, false, null, sessionTurnIds)
                is RealtimeAction.AssistantTurnDone ->
                    onTurnCommitted(MessageRole.ASSISTANT, turn.providerId, turn.text, turn.interrupted, turn.questionId, sessionTurnIds)
            }
        }
    }
}
