package com.simplechat.app.data

import com.simplechat.app.db.LinkedMessageRow
import com.simplechat.app.db.MessageDigestEntity
import java.security.MessageDigest

/**
 * 消息级配对精简摘要（Tier 2）：
 * - 用户消息始终保留原文（按预算裁剪），确保主语、问题与指代不丢失；
 * - 助手长回复优先使用持久化口语摘要（经 canonical SHA-256 `contentHash` 校验防陈旧）；
 * - 助手短回复（< 300 字）保留原文；无有效摘要的长回复回退到截断原文。
 */
object MessageDigests {
    const val MAX_STORED_DIGEST_CHARS = 2000
    const val USER_DIGEST_CHARS = 240
    const val ASSISTANT_DIGEST_CHARS = 320
    const val ASSISTANT_SHORT_RAW_THRESHOLD = 300
    const val ASSISTANT_RAW_FALLBACK_CHARS = 220

    private const val HASH_PREFIX = "v1|"
    private val WHITESPACE = Regex("""\s+""")

    /** Canonical SHA-256 hex of `"v1|" + rawMessageContent` for staleness detection. */
    fun contentHash(rawMessageContent: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = (HASH_PREFIX + rawMessageContent).toByteArray(Charsets.UTF_8)
        return digest.digest(bytes).joinToString("") { "%02x".format(it) }
    }

    /** Joins sanitized spoken segments into a single persisted summary bounded by [MAX_STORED_DIGEST_CHARS]. */
    fun joinSegments(segments: List<String>): String =
        segments.map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n").take(MAX_STORED_DIGEST_CHARS)

    data class RenderedRow(
        val text: String,
        /** `"user_raw"` | `"condensed"` | `"raw_short"` | `"raw_clipped"` */
        val source: String,
        val isDigest: Boolean,
    )

    /**
     * Pairs User original (clipped) + Assistant condensed digest (when valid) or raw fallback (<300 chars full, >=300 clipped).
     * Never loses user's subject/question!
     */
    fun renderForDigestView(
        row: LinkedMessageRow,
        digest: MessageDigestEntity?,
        terms: List<String> = emptyList(),
    ): RenderedRow {
        val cleanedRaw = row.content.replace(WHITESPACE, " ").trim()
        if (row.role == "user") {
            val clipped = ConversationLookup.excerpt(cleanedRaw, terms, USER_DIGEST_CHARS)
            return RenderedRow(clipped, source = "user_raw", isDigest = false)
        }
        val validDigest = validSummary(row, digest)
        if (validDigest != null) {
            val clipped = ConversationLookup.excerpt(validDigest, terms, ASSISTANT_DIGEST_CHARS)
            return RenderedRow(clipped, source = "condensed", isDigest = true)
        }
        if (cleanedRaw.length < ASSISTANT_SHORT_RAW_THRESHOLD) {
            return RenderedRow(cleanedRaw, source = "raw_short", isDigest = false)
        }
        val clipped = ConversationLookup.excerpt(cleanedRaw, terms, ASSISTANT_RAW_FALLBACK_CHARS)
        return RenderedRow(clipped, source = "raw_clipped", isDigest = false)
    }

    internal fun renderHistoryRow(
        row: LinkedMessageRow,
        digest: MessageDigestEntity?,
        terms: List<String>,
        immersive: Boolean,
    ): RenderedRow {
        if (!immersive || row.role != "assistant") return renderForDigestView(row, digest, terms)
        val projected = ImmersiveHistoryDigest.project(row.content, validSummary(row, digest), terms, ASSISTANT_DIGEST_CHARS)
        val source = when {
            projected.fromSummary -> "condensed"
            row.content.length <= ASSISTANT_DIGEST_CHARS -> "raw_short"
            else -> "raw_clipped"
        }
        return RenderedRow(projected.text, source, projected.fromSummary)
    }

    /** 导入时直接核验已解析的完整助手正文，避免回查包含大附件的消息行。 */
    internal fun validateImported(message: BackupMessage, digest: BackupMessageDigest): Boolean =
        message.role == "assistant" && message.status in setOf("DONE", "STOPPED") &&
            digest.messageId == message.id && digest.spokenSummary.isNotBlank() &&
            digest.spokenSummary.length <= MAX_STORED_DIGEST_CHARS && digest.contentHash == contentHash(message.content)

    fun validSummary(rawContent: String, digest: MessageDigestEntity?): String? {
        if (digest == null || digest.spokenSummary.isBlank() || digest.contentHash != contentHash(rawContent)) return null
        return digest.spokenSummary.replace(WHITESPACE, " ").trim()
    }

    internal fun validSummary(row: LinkedMessageRow, digest: MessageDigestEntity?): String? {
        if (digest == null || digest.messageId != row.id) return null
        // 裁剪后的片段无法重算全文哈希。导入校验和正文更新触发器保证同一次查询关联的摘要有效。
        val windowHash = row.windowDigestHash ?: return validSummary(row.content, digest)
        if (digest.contentHash != windowHash || digest.spokenSummary.isBlank()) return null
        return digest.spokenSummary.replace(WHITESPACE, " ").trim()
    }

    /** BranchTree preview: prefers condensed summary for assistant nodes; user nodes always use raw text. */
    fun branchPreview(
        roleIsAssistant: Boolean,
        rawPreview: String,
        spokenSummary: String?,
        maxChars: Int = 56,
    ): String {
        if (roleIsAssistant && !spokenSummary.isNullOrBlank()) {
            val flat = spokenSummary.replace(WHITESPACE, " ").trim()
            if (flat.isNotEmpty()) return flat.take(maxChars.coerceAtLeast(0))
        }
        return rawPreview
    }
}
