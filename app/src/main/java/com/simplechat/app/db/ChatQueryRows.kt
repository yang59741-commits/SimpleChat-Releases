package com.simplechat.app.db

import androidx.room.ColumnInfo
import androidx.room.Embedded

/**
 * 搜索命中：会话 + 命中的那条消息正文。
 *
 * [snippet] 为 null 表示只有**标题**命中，没有正文片段可显示。
 */
data class ConversationSearchHit(
    @Embedded val conversation: ConversationEntity,
    val snippet: String?,
    val messageId: String?,
)

data class LinkedConversationRow(
    val id: String,
    val title: String,
    val updatedAt: Long,
    @ColumnInfo(name = "tavernChat") val fictionalChat: Boolean = false,
)

data class MessagePathRow(val id: String, val parentId: String, val active: Boolean)

data class StudioPromptTime(val id: String, val createdAt: Long)

/** No attachments, reasoning, draft, model configuration or timeline data enter retrieval. */
data class LinkedMessageRow(
    val id: String,
    val parentId: String,
    val active: Boolean,
    val excluded: Boolean,
    val status: String,
    val role: String,
    val content: String,
    val createdAt: Long,
    /** 只在摘要视图裁剪了正文时携带同一查询快照的摘要版本。 */
    val windowDigestHash: String? = null,
)

/** 每周手账周刊采集用的轻量消息行：截断正文、跳过大附件与思考过程，避免 CursorWindow 溢出。 */
data class ZineMessageRow(
    val id: String,
    val conversationId: String,
    val role: String,
    val content: String,
    val model: String?,
    val createdAt: Long,
)

/** 迷你分支树专用的轻量消息行：不读大附件 / 思考过程 / 时间线，彻底避免 CursorWindow 风险。 */
data class BranchTreeRow(
    val id: String,
    val parentId: String,
    val variantIndex: Int,
    val active: Boolean,
    val role: String,
    val content: String,
    val model: String?,
    val createdAt: Long,
)

/** 语义向量增量同步源库水位（单次轻量聚合查询）。 */
data class SemanticWatermarkRow(
    val conversationCount: Int,
    val conversationMaxUpdatedAt: Long,
    val summaryCount: Int,
    val summaryMaxUpdatedAt: Long,
    val messageCount: Int,
    val messageMaxRowId: Long,
)

/** 抽屉搜索结果片段回查用的轻量消息行，避免 N+1 `SELECT *` 拖入大附件与时间线。 */
data class SearchSnippetRow(
    val id: String,
    val conversationId: String,
    val content: String,
    val excluded: Boolean,
    val status: String,
)

/** 冷启生图历史批量比对用的轻量消息行（`attachments` 截断防 CursorWindow 溢出）。 */
data class ImageSyncStateRow(
    val id: String,
    val conversationId: String,
    val parentId: String,
    val variantIndex: Int,
    val content: String,
    val status: String,
    val errorMessage: String?,
    val reasoning: String?,
    val stopReason: String?,
    val ttftMs: Long?,
    val tps: Float?,
    val thinkingMs: Long?,
    val attachmentsPreview: String,
    val attachmentsLen: Int,
)

/** 本地 Token 账本聚合行：仅读统计列与时间线摘要，零正文 / 附件 IO。 */
data class TokenUsageRow(
    val id: String,
    val conversationId: String,
    val role: String,
    val model: String?,
    val tokensIn: Int?,
    val tokensOut: Int?,
    val contentLen: Int,
    val createdAt: Long,
)
