package com.simplechat.app.db

/** A bounded pair of original messages. No attachment, tool payload, reasoning or generated summary. */
data class CompanionEvidence(
    val replyId: String,
    val conversationId: String,
    val user: String,
    val assistant: String,
    val createdAt: Long,
)
