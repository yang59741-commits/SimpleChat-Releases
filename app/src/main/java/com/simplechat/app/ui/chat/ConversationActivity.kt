package com.simplechat.app.ui.chat

import kotlinx.coroutines.Job

enum class ConversationActivity { IDLE, STREAMING, FINISHED_UNSEEN, HAS_DRAFT }

/** An in-flight reply owns its text even while another conversation is on screen. */
internal class ConversationReply(
    var message: UiMessage,
    val pathAtSend: List<UiMessage>,
) {
    var job: Job? = null
    var stopped = false
    var imageToolId: String? = null
}

