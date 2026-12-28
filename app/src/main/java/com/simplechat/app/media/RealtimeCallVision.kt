package com.simplechat.app.media

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.Res

internal class RealtimeCallVision {
    var visualItemId: String? = null
        private set
    private var visualEventIds: Set<String> = emptySet()
    private var visualSentAt = 0L
    private var visualDeliveryNotice: String? = null
    var visionBusy by mutableStateOf(false)
        private set
    var visionNotice by mutableStateOf<String?>(null)
        private set
    var visionError by mutableStateOf(false)
        private set
    var lastSharedImage by mutableStateOf<Attachment?>(null)
        private set

    fun startCall() {
        clearVisionPreview()
        visualItemId = null
        visualEventIds = emptySet()
    }

    fun setVisionPending(image: Attachment?, notice: String) {
        visualDeliveryNotice = null
        lastSharedImage = image
        visionBusy = true
        visionError = false
        visionNotice = notice
    }

    fun setVisionResult(notice: String, isError: Boolean) {
        visionBusy = false
        visionError = isError
        visionNotice = notice
    }

    fun clearVisionPreview() {
        visualDeliveryNotice = null
        visionBusy = false
        lastSharedImage = null
        visionNotice = null
        visionError = false
    }

    fun send(
        transport: DoubaoRealtimeTransport,
        itemId: String,
        prompt: String,
        deliveryNotice: String,
    ): Boolean {
        visualItemId = itemId
        visualDeliveryNotice = deliveryNotice
        val itemEvent = java.util.UUID.randomUUID().toString()
        val responseEvent = java.util.UUID.randomUUID().toString()
        visualEventIds = setOf(itemEvent, responseEvent)
        visualSentAt = SystemClock.elapsedRealtime()
        return transport.sendRawJson(DoubaoRealtimeProtocol.buildUserTextItemJson(prompt, itemId, itemEvent)) &&
            transport.sendRawJson(DoubaoRealtimeProtocol.buildResponseCreateJson(responseEvent))
    }

    fun clearEvents() {
        visualEventIds = emptySet()
    }

    fun markSyncing() {
        visualDeliveryNotice = Res.get(R.string.call_vision_synced)
    }

    fun confirmPhotoDelivery(itemId: String?) {
        if (itemId != null && itemId == visualItemId) {
            visualDeliveryNotice?.let { setVisionResult(it, isError = false) }
            visualDeliveryNotice = null
        }
    }

    fun onAssistantTurnDone(questionId: String?) {
        confirmPhotoDelivery(questionId)
        if (questionId != null && questionId == visualItemId) visualEventIds = emptySet()
    }

    fun isRejected(action: RealtimeAction.ProtocolError): Boolean {
        // Some gateways return a bare server error for an unsupported event.
        val anonymousRejection = action.sourceEventId == null && action.messageRes == R.string.voicechat_err_server &&
            (action.namesVisualEvent || SystemClock.elapsedRealtime() - visualSentAt <= 4_000L)
        return visualEventIds.isNotEmpty() &&
            (action.sourceEventId in visualEventIds || anonymousRejection)
    }
}
