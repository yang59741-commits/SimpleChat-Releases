package com.simplechat.app.memory

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.net.MemoryMutation
import java.text.Normalizer
import java.util.Locale
import java.util.UUID

internal object MemoryRules {
    const val MAX_ENTRIES = 160
    const val MAX_ADVENTURE_ENTRIES = 120

    fun capacity(adventure: Boolean) = if (adventure) MAX_ADVENTURE_ENTRIES else MAX_ENTRIES

    fun atCapacity(entries: List<MemoryEntry>, adventure: Boolean): Boolean =
        entries.count { it.isAdventureMemory == adventure } >= capacity(adventure)

    fun exceedsCapacity(entries: Collection<MemoryEntry>): Boolean {
        val adventures = entries.count { it.isAdventureMemory }
        return adventures > MAX_ADVENTURE_ENTRIES || entries.size - adventures > MAX_ENTRIES
    }

    const val MAX_UNDO_HISTORY = 3
    const val MAX_LENGTH = 500
    const val MAX_TOPIC_LENGTH = 80
    private val stickerNoise = Regex("""\[\[sticker:[^\]\r\n]+]]|[（(]\s*发送了「[^」\r\n]*」表情\s*[）)]""")
    private val trailingSentencePunctuation = Regex("""[。.!！?？]+$""")
    private val confirmation = Regex(
        """(?:是的?|对的?|好(?:的?[啊呀哒呢]?|的)|行[吧呀啊]?|嗯+|没错|确认|可以|没问题)(?:[ ,]*(?:(?:请|帮我)?(?:记住|记一下|记下来)吧?|谢谢你?|感谢))?""" +
            """|(?:请|帮我)?(?:记住|记一下|记下来)吧?""" +
            """|(?:yes|yep|yeah|sure|ok(?:ay)?|correct|go ahead|got it)(?:[ ,]*(?:please|thanks|thank you|remember(?: that)?|go ahead))?""" +
            """|please remember(?: that)?""",
    )
    private val denySaveRegex = Regex(
        "(?i)(?:不要|不用|不需要|无需|请勿|切勿|别)(?:帮我)?(?:记(?:住|下来|一下|录|进记忆|入记忆)?(?![错混漏丢恨仇挂])|记录)|" +
            "(?:不要|不用|不需要|无需|请勿|别)(?:帮我)?(?:保?存|写|放|录)[^。！？.!?\\n]{0,16}记忆|" +
            "\\b(?:don['’]?t|do\\s+not|never)\\s+(?:remember|memorize|record)(?:\\s+(?:this|that|it))?\\b|" +
            "\\b(?:don['’]?t|do\\s+not|never)\\s+(?:save|store|write|add|put|keep)\\b[^.!?\\n]{0,32}\\bmemor(?:y|ies)\\b|" +
            "\\b(?:don['’]?t|do\\s+not)\\s+save\\s+(?:this|that|it)\\b",
    )
    private val explicitDeleteRegex = Regex(
        "(?i)(?:忘掉|忘记|删掉[^。！？.!?\\n]{0,12}记忆|删除[^。！？.!?\\n]{0,12}记忆|清除[^。！？.!?\\n]{0,12}记忆|抹掉[^。！？.!?\\n]{0,12}记忆|去掉[^。！？.!?\\n]{0,12}记忆|把[^。！？.!?\\n]{0,16}记忆(?:删|清|去|忘))|" +
            "\\b(?:forget|(?:delete|remove|clear|erase)\\s+(?:this\\s+|that\\s+|the\\s+|my\\s+)?memor(?:y|ies))\\b",
    )
    private val denyDeleteRegex = Regex(
        """(?:别|不要|请勿|不用|不必)(?:帮我)?(?:忘|删|清除|抹掉|去掉)|\b(?:don't|do not|never)\s+(?:forget|delete|remove|clear|erase)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val explicitWriteOrRemindRegex = Regex(
        "(?i)(?:记住|记一下|记下来|帮我记|记到记忆|记进记忆|记入记忆|存进记忆|存入记忆|存到记忆|写进记忆|写入记忆|保存到记忆|保存进记忆|加入记忆|更新记忆|修改记忆|改一下记忆|别忘了|不要忘了|" +
            "提醒我|设(?:一个|置|定)?[^。！？.!?\\n]{0,10}提醒|定时提醒|取消[^。！？.!?\\n]{0,8}提醒|关闭[^。！？.!?\\n]{0,8}提醒|删掉?[^。！？.!?\\n]{0,8}提醒|改(?:一下|个|成)?[^。！？.!?\\n]{0,10}提醒|换(?:个|成)?[^。！？.!?\\n]{0,10}提醒|把提醒(?:改|换|取消|删))|" +
            "(?<!do\\syou\\s)(?<!did\\syou\\s)\\b(?:remember|memorize|keep\\s+in\\s+mind|note\\s+that|save\\s+(?:this\\s+|that\\s+|it\\s+)?(?:to\\s+|in\\s+)?memor(?:y|ies)|update\\s+(?:my\\s+)?memor(?:y|ies)|remind\\s+me|set\\s+(?:a\\s+)?reminder|(?:cancel|change|reschedule|clear|remove)\\s+(?:the\\s+|my\\s+|that\\s+)?reminder)\\b",
    )
    val CATEGORIES = setOf("preference", "profile", "goal", "agreement")
    private val whitespace = Regex("[\\s\\p{Z}]+")

    fun key(value: String): String {
        val collapsed = Normalizer.normalize(value, Normalizer.Form.NFKC)
            .trim()
            .replace(whitespace, " ")
        val withoutTrailingPunct = collapsed.replace(trailingSentencePunctuation, "").trimEnd().ifEmpty { collapsed }
        return withoutTrailingPunct.uppercase(Locale.ROOT).lowercase(Locale.ROOT)
    }

    /** 同一周目仅留一次回忆。两个不同周目即使短句相同，来源、选择和结局也可能不同。 */
    fun entryKey(entry: MemoryEntry): String =
        if (entry.isAdventureMemory && entry.sourceConversationId.isNotBlank()) "story:" + entry.sourceConversationId
        else textKey(entry.content)

    fun textKey(content: String): String = "text:" + key(content)

    fun duplicateForEdit(entries: List<MemoryEntry>, original: MemoryEntry?, content: String): Boolean {
        val draftKey = when {
            original == null -> textKey(content)
            original.isAdventureMemory -> entryKey(original.copy(content = content).asAdventureMemory(archived = false))
            else -> textKey(content)
        }
        return entries.any { it.id != original?.id && entryKey(it) == draftKey }
    }

    fun clean(value: String): String {
        val result = value.trim().replace(whitespace, " ")
        if (result.isBlank() || result.length > MAX_LENGTH) throw AppTextException(R.string.err_memory_entry_length)
        return result
    }

    fun cleanTopic(value: String): String = value.trim().replace(whitespace, " ").take(MAX_TOPIC_LENGTH)

    internal fun stripStickerNoise(value: String): String = value.replace(stickerNoise, " ")

    private val punctuationPadding = Regex("\\s*([,.:;!?\"'])\\s*")

    /** NFKC + 去贴纸噪声 + 空白折叠 + 常见中英标点与标点邻接空格归一，避免全半角或换行差异导致合法证据被误拒。 */
    internal fun normalizeForEvidence(value: String): String = Normalizer.normalize(stripStickerNoise(value), Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT)
        .replace('，', ',')
        .replace('。', '.')
        .replace('：', ':')
        .replace('；', ';')
        .replace('！', '!')
        .replace('？', '?')
        .replace('“', '"')
        .replace('”', '"')
        .replace('‘', '\'')
        .replace('’', '\'')
        .replace('、', ',')
        .replace(whitespace, " ")
        .replace(punctuationPadding, "$1")
        .trim()

    internal fun isConfirmation(userText: String): Boolean {
        val reply = normalizeForEvidence(userText).trimEnd('.', '!', ' ')
        return reply.isNotEmpty() && confirmation.matches(reply)
    }

    fun deniesMemorySave(userText: String): Boolean {
        val cleaned = Normalizer.normalize(stripStickerNoise(userText), Normalizer.Form.NFKC).trim()
        return cleaned.isNotEmpty() && denySaveRegex.containsMatchIn(cleaned)
    }

    private val quotedIntentText = Regex("""“[^”]*”|「[^」]*」|『[^』]*』|"[^"]*"|‘[^’]*’|(?<!\w)'[^'\n]*'(?!\w)|\x60[^\x60]*\x60""")
    private val intentSentences = Regex("""[.!?;\n]+""")
    private val reportedSpeech = Regex("""(?:他|她|老师|同事|朋友|对方|妈妈|爸爸|有人|你刚才|我刚才)(?:曾经|之前|刚刚)?(?:说|写|问|告诉)|(?:上|里|中)(?:写着|说)|\b(?:said|says|told|asked|wrote|reads)\b""")
    private val directivePrefix = Regex(
        """^(?:(?:明天|后天|今天|下周[一二三四五六日天]?|每天|以后)(?:(?:早上|中午|下午|晚上)?[零一二两三四五六七八九十\d:点时分半]+)?)?(?:(?:请你?|麻烦你?|帮我|替我|我(?:希望|想请|想让|需要)你|你(?:能不能|可以|能)|能不能|能否|可以)(?:帮我|替我)?\s*)?(?:(?:把|将)[^,]{1,32}?)?$|^(?:(?:please|could you|can you|would you|i(?:'d like| want) you to)\s+){0,2}$""",
    )
    private val saveAction = """(?:记住|记下(?:来)?|记一下|(?:保?存|写|记|加)(?:入|进|到)(?:你的|我的)?(?:长期)?记忆|保存(?:这个|这条)?(?:偏好|记忆))"""
    private val asksToSave = Regex(
        """^(?:(?:你?(?:要不要|是否(?:需要|希望)?|需要|想让|希望|要))我(?:帮你|替你)?|要不要(?:帮你|替你)|我(?:帮你|替你|(?:可以|能|来)(?:帮你|替你)?))(?:(?:把|将)[^,]{1,32}?)?$saveAction[^,]*(?:,?(?:可以吗|好吗|好不好))?$|""" +
            """^(?:shall i|should i|may i|can i|would you like me to|do you want me to)\s+(?:remember\b|memorize\b|(?:save|store)\b.*\b(?:memory|preference|future chats)\b).*""",
    )
    private val offersToSave = Regex(
        """^(?:如果你愿意,)?我可以(?:帮你|替你)(?:(?:把|将)[^,]{1,32}?)?$saveAction[^,]*$|""" +
            """^if you(?:'d like| want),i can (?:remember\b|memorize\b|(?:save|store)\b.*\b(?:memory|preference|future chats)\b).*""",
    )

    private fun intentText(text: String): String = normalizeForEvidence(quotedIntentText.replace(text, " "))

    private fun hasDirectedCommand(text: String, actionPattern: Regex): Boolean =
        intentText(text).split(intentSentences).any { sentence ->
            !reportedSpeech.containsMatchIn(sentence) && sentence.split(',').any { raw ->
                val clause = raw.trim()
                actionPattern.findAll(clause).any { action ->
                    directivePrefix.matches(clause.substring(0, action.range.first))
                }
            }
        }

    private fun offeredToSave(text: String): Boolean {
        // Keep the question mark attached to its own clause. A different follow-up question is not consent.
        val normalized = intentText(text)
        val last = normalized.trimEnd('?', '.', '!').substringAfterLast('.').substringAfterLast('!')
            .substringAfterLast(';').substringAfterLast('?').trim()
        if (reportedSpeech.containsMatchIn(last)) return false
        if (offersToSave.matches(last)) return true
        return asksToSave.matches(last) && (normalized.endsWith('?') || last.endsWith("吗") ||
            last.endsWith("么") || last.startsWith("要不要") || last.startsWith("是否") ||
            last.startsWith("shall i ") || last.startsWith("should i ") || last.startsWith("would you like me to "))
    }

    fun isExplicitMemoryIntent(userText: String, previousUserText: String? = null, previousAssistantText: String? = null): Boolean {
        val cleaned = Normalizer.normalize(stripStickerNoise(userText), Normalizer.Form.NFKC).trim()
        if (cleaned.isEmpty()) return false
        if (deniesMemorySave(userText)) return false
        if (hasDirectedCommand(cleaned, explicitWriteOrRemindRegex)) return true
        if (!previousUserText.isNullOrBlank() && isConfirmation(userText) && !deniesMemorySave(previousUserText)) {
            return hasDirectedCommand(previousUserText, explicitWriteOrRemindRegex) ||
                (!previousAssistantText.isNullOrBlank() && offeredToSave(previousAssistantText))
        }
        return false
    }

    fun isExplicitDeleteIntent(userText: String, previousUserText: String?): Boolean {
        val source = if (isConfirmation(userText) && !previousUserText.isNullOrBlank()) previousUserText else userText
        val text = normalizeForEvidence(source)
        return !denyDeleteRegex.containsMatchIn(text) && hasDirectedCommand(source, explicitDeleteRegex)
    }

    internal fun isEvidenceGrounded(evidence: String, userText: String, previousUserText: String? = null): Boolean {
        if (evidence.isBlank()) return false
        val normEvidence = normalizeForEvidence(evidence)
        if (normEvidence.isEmpty() || normEvidence.none { it.isLetterOrDigit() }) return false
        val strippedUser = stripStickerNoise(userText)
        val normUser = normalizeForEvidence(userText)
        val matchesCurrent = strippedUser.contains(evidence) || normUser.contains(normEvidence)
        if (matchesCurrent && (normEvidence.length >= 4 || normEvidence == normUser)) return true
        // Only allow referencing the immediately preceding user turn when the current turn is a short confirmation.
        if (!previousUserText.isNullOrBlank() && isConfirmation(userText)) {
            val strippedPrev = stripStickerNoise(previousUserText)
            val normPrev = normalizeForEvidence(previousUserText)
            val matchesPrev = strippedPrev.contains(evidence) || normPrev.contains(normEvidence)
            if (matchesPrev && (normEvidence.length >= 4 || normEvidence == normPrev)) return true
        }
        return false
    }

    fun requestRejection(
        userText: String,
        content: String,
        evidence: String,
        category: String,
        previousUserText: String? = null,
    ): String? {
        if (deniesMemorySave(userText)) return "用户明确表示不要保存该记忆。"
        if (!previousUserText.isNullOrBlank() && isConfirmation(userText) && deniesMemorySave(previousUserText)) {
            return "用户明确表示不要保存该记忆。"
        }
        if (category !in CATEGORIES) return "仅支持长期偏好、个人资料、长期目标或约定。"
        if (content.isBlank() || content.trim().replace(whitespace, " ").length > MAX_LENGTH) return "记忆内容必须为 1–500 字。"
        if (!isEvidenceGrounded(evidence, userText, previousUserText)) return "证据必须是本轮用户消息中的原文（至少 4 字或整句匹配）。"
        if (evidence.length > 2000) return "请引用不超过 2000 字的直接依据。"
        if (containsCredential(content) || containsCredential(evidence)) return "不能保存密码、密钥或认证信息。"
        return null
    }

    fun deleteRejection(userText: String, evidence: String, previousUserText: String? = null): String? {
        if (denyDeleteRegex.containsMatchIn(normalizeForEvidence(userText)) ||
            (isConfirmation(userText) && previousUserText != null && denyDeleteRegex.containsMatchIn(normalizeForEvidence(previousUserText)))) {
            return "用户明确要求保留记忆，未删除。"
        }
        if (!isEvidenceGrounded(evidence, userText, previousUserText)) return "证据必须是用户明确要求删除或更正的原话。"
        if (evidence.length > 2000) return "请引用不超过 2000 字的直接依据。"
        if (containsCredential(evidence)) return "不能保存密码、密钥或认证信息。"
        return null
    }

    fun containsCredential(text: String): Boolean = credential.containsMatchIn(text)

    private val credential = Regex(
        "(?i)(?:(?<![A-Za-z0-9_])(?:sk|tvly|ghp|github_pat)[-_][A-Za-z0-9_-]{8,}|" +
            "(?<![A-Za-z0-9_])(?-i:AIza[0-9A-Za-z_-]{20,}|AKIA[0-9A-Z]{16}|eyJ[A-Za-z0-9_-]{10,}\\.eyJ[A-Za-z0-9_-]{10,})|" +
            "(?<![A-Za-z0-9_])xox[baprs]-[0-9A-Za-z-]{10,}|" +
            "(?<![A-Za-z0-9_])hf_[0-9A-Za-z]{16,}|" +
            "(?<![A-Za-z0-9_])glpat-[0-9A-Za-z_-]{12,}|" +
            "(?<![A-Za-z0-9_])Bearer\\s+[A-Za-z0-9._-]{12,}|" +
            "-----BEGIN [A-Z ]*PRIVATE KEY-----|" +
            "(?:password|passwd|api[_ -]?key|access[_ -]?token|密码|口令|密钥|令牌)\\s*(?:是|为|[:：=])\\s*\\S+|" +
            "(?:密码|口令|密钥)\\s+\\S{6,}|" +
            "(?:密码|口令|密钥)[A-Za-z0-9_!@#\u0024%^&*+=.-]{6,})",
    )

    fun confirmSuggestion(
        state: MemoryState,
        item: VoiceMemoryExtractor.Candidate,
        origin: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Pair<MemoryState, MemorySaveResult> {
        if (!state.enabled || item.sourceConversationId in state.pausedConversationIds ||
            state.writeMode == MemoryWriteMode.READ_ONLY ||
            (origin == MemoryOrigin.MODEL_SUGGEST && state.writeMode != MemoryWriteMode.HYBRID) ||
            (item.remindAt != null && !state.remindersEnabled)) return state to MemorySaveResult("disabled")
        val previous = item.existingId?.let { id -> state.entries.firstOrNull { it.id == id } }
        if (previous != null && previous.content == item.content && previous.topic == item.topic &&
            previous.category == item.category && (!item.clearReminder || previous.remindAt == null) &&
            (item.remindAt == null || item.remindAt == previous.remindAt)) {
            return state to MemorySaveResult("existing", previous)
        }
        if (item.existingId != null && (previous == null ||
                (item.previousEntry != null && item.previousEntry.contentIdentity() != previous.contentIdentity()) ||
                (item.previousContent.isNotEmpty() && item.previousContent != previous.content))) {
            return state to MemorySaveResult("conflict")
        }
        val write = MemoryWrite(
            item.content, item.topic, item.category, item.evidence.ifBlank { previous?.evidence.orEmpty() },
            item.sourceConversationId.ifBlank { previous?.sourceConversationId.orEmpty() },
            item.sourceMessageId.ifBlank { previous?.sourceMessageId.orEmpty() },
            memoryId = item.existingId, remindAt = item.remindAt, clearReminder = item.clearReminder,
            origin = origin.ifBlank { item.origin }.ifBlank { MemoryOrigin.MODEL_SUGGEST },
        )
        val (next, result) = saveFromTool(state, write, state.entries, nowMs)
        if (result.status == "existing" && item.existingId != null && result.entry?.id != item.existingId) {
            return state to MemorySaveResult("conflict")
        }
        // Confirmed suggestions have no inline undo pill; keep receipts only for untouched entries.
        val keptReceipts = result.evictedEntry?.let { state.undoOperations - it.id } ?: state.undoOperations
        return next.copy(undoOperations = keptReceipts) to result
    }

    fun saveFromTool(
        state: MemoryState,
        request: MemoryWrite,
        snapshot: List<MemoryEntry>,
        nowMs: Long = System.currentTimeMillis(),
    ): Pair<MemoryState, MemorySaveResult> {
        fun unchanged(status: String, entry: MemoryEntry? = null) = state to MemorySaveResult(status, entry)
        if (!state.enabled) return unchanged("disabled")
        val content = clean(request.content)
        // 日常写入工具不能伪造一次回程，也不能把虚构记忆改写成现实资料。
        if (content.startsWith(ADVENTURE_MEMORY_TAG) || request.origin == MemoryOrigin.ADVENTURE) return unchanged("conflict")
        val topic = request.topic.trim().replace(whitespace, " ")
        if (topic.isBlank() || topic.length > MAX_TOPIC_LENGTH) return unchanged("invalid_topic")
        val previous = request.memoryId?.let { id -> snapshot.firstOrNull { it.id == id } }
        val livePrevious = previous?.let { prev -> state.entries.firstOrNull { it.id == prev.id } }
        if (request.memoryId != null) {
            if (previous == null) return unchanged("not_found")
            if (livePrevious == null || livePrevious.contentIdentity() != previous.contentIdentity()) {
                return unchanged("conflict")
            }
            if (livePrevious.isAdventureMemory) return unchanged("conflict")
        } else if (state.entries.map { it.contentIdentity() } != snapshot.map { it.contentIdentity() }) {
            // A new topic was chosen against the full list. Re-read if that list changed.
            return unchanged("conflict")
        }
        val nextRemindAt = if (request.clearReminder) null else request.remindAt ?: livePrevious?.remindAt
        val nextRemindedAt = when {
            request.clearReminder -> null
            request.remindAt != null && request.remindAt != livePrevious?.remindAt -> null
            else -> livePrevious?.remindedAt
        }
        val sameContent = state.entries.firstOrNull { key(it.content) == key(content) }
        if (sameContent != null) {
            if (livePrevious == null || sameContent.id != livePrevious.id) {
                val wantsReminderChange = (request.clearReminder && sameContent.remindAt != null) ||
                    (request.remindAt != null && request.remindAt != sameContent.remindAt)
                return if (wantsReminderChange) unchanged("update_required", sameContent)
                else unchanged("existing", sameContent)
            }
            val reminderChanged = nextRemindAt != livePrevious.remindAt
            val topicChanged = topic != livePrevious.topic
            val categoryChanged = request.category != livePrevious.category
            if (!reminderChanged && !topicChanged && !categoryChanged) {
                return unchanged("existing", sameContent)
            }
        }
        val sameTopic = state.entries.firstOrNull {
            !it.isAdventureMemory && it.id != request.memoryId && it.topic.isNotBlank() && key(it.topic) == key(topic)
        }
        if (sameTopic != null) {
            val keepingOwnTopic = livePrevious != null && livePrevious.topic.isNotBlank() && key(livePrevious.topic) == key(topic)
            if (!keepingOwnTopic) return unchanged("update_required", sameTopic)
        }
        val victim = if (livePrevious == null && atCapacity(state.entries, adventure = false)) {
            MemoryTiering.selectEvictionVictim(state.entries, state.globalTurnCounter) ?: return unchanged("full")
        } else {
            null
        }
        val entry = if (livePrevious != null) {
            livePrevious.copy(
                content = content,
                topic = topic,
                category = request.category,
                evidence = request.evidence,
                sourceConversationId = request.conversationId,
                sourceMessageId = request.messageId,
                updatedAt = nowMs,
                remindAt = nextRemindAt,
                remindedAt = nextRemindedAt,
                createdAt = livePrevious.createdAt.takeIf { it > 0L } ?: nowMs,
                origin = request.origin.ifBlank {
                    livePrevious.origin.ifBlank { MemoryOrigin.MODEL_CHAT }
                },
            )
        } else {
            MemoryTiering.initializeNewEntry(
                MemoryEntry(
                    content = content,
                    topic = topic,
                    category = request.category,
                    evidence = request.evidence,
                    sourceConversationId = request.conversationId,
                    sourceMessageId = request.messageId,
                    updatedAt = nowMs,
                    remindAt = nextRemindAt,
                    remindedAt = nextRemindedAt,
                    createdAt = nowMs,
                    origin = request.origin.ifBlank { MemoryOrigin.MODEL_CHAT },
                ),
                currentTurn = state.globalTurnCounter,
                nowMs = nowMs,
            )
        }
        val entries = if (livePrevious == null) {
            (if (victim != null) state.entries.filterNot { it.id == victim.id } else state.entries) + entry
        } else {
            state.entries.map { if (it.id == entry.id) entry else it }
        }
        return recordMutation(
            state = state,
            entries = entries,
            action = if (livePrevious == null) "saved" else "updated",
            entry = entry,
            before = livePrevious,
            evictedEntry = victim,
        )
    }

    fun deleteFromTool(state: MemoryState, memoryId: String, snapshot: List<MemoryEntry>): Pair<MemoryState, MemorySaveResult> {
        fun unchanged(status: String, entry: MemoryEntry? = null) = state to MemorySaveResult(status, entry)
        if (!state.enabled) return unchanged("disabled")
        val previous = snapshot.firstOrNull { it.id == memoryId } ?: return unchanged("not_found")
        val livePrevious = state.entries.firstOrNull { it.id == previous.id }
        if (livePrevious == null || livePrevious.contentIdentity() != previous.contentIdentity()) return unchanged("conflict")
        if (livePrevious.pinned) return unchanged("pinned_protected", livePrevious)
        val entries = state.entries.filterNot { it.id == memoryId }
        return recordMutation(state, entries, "deleted", livePrevious, livePrevious)
    }

    private fun recordMutation(
        state: MemoryState,
        entries: List<MemoryEntry>,
        action: String,
        entry: MemoryEntry,
        before: MemoryEntry?,
        evictedEntry: MemoryEntry? = null,
    ): Pair<MemoryState, MemorySaveResult> {
        val operationId = UUID.randomUUID().toString()
        val mutation = MemoryMutation(
            action = action,
            memoryId = entry.id,
            topic = entry.topic,
            content = entry.content,
            category = entry.category,
            previousContent = before?.content.orEmpty(),
            previousTopic = before?.topic.orEmpty(),
            previousCategory = before?.category.orEmpty(),
            sourceConversationId = entry.sourceConversationId,
            sourceMessageId = entry.sourceMessageId,
            pinned = entry.pinned,
            operationId = operationId,
            previousEntry = before,
            remindAt = entry.remindAt,
            previousRemindAt = before?.remindAt,
            evidence = entry.evidence,
        )
        val undoOperations = state.undoOperations.toMutableMap()
        if (evictedEntry != null) undoOperations.remove(evictedEntry.id)
        // Keep insertion order by the latest operation, including when a live entry becomes a deletion.
        undoOperations.remove(entry.id)
        undoOperations[entry.id] = operationId
        if (action == "deleted" && undoOperations.size > MAX_ENTRIES) {
            val liveIds = entries.mapTo(HashSet()) { it.id }
            val deletedIds = undoOperations.keys.filterNot(liveIds::contains)
            deletedIds.dropLast(MAX_ENTRIES).forEach(undoOperations::remove)
        }
        val next = state.copy(entries = entries, lastError = "", undoOperations = undoOperations)
        return next to MemorySaveResult(action, entry, mutation, evictedEntry)
    }

    fun invalidateChangedReceipts(before: MemoryState, after: MemoryState): MemoryState {
        if (after.undoOperations.isEmpty() || before.entries == after.entries) return after
        val old = before.entries.associateBy({ it.id }) { it.contentIdentity() }
        val current = after.entries.associateBy({ it.id }) { it.contentIdentity() }
        return after.copy(undoOperations = after.undoOperations.filterKeys { old[it] == current[it] })
    }

    fun undoSummaryForEntries(entries: List<MemoryEntry>): String {
        if (entries.isEmpty()) return ""
        fun snippet(entry: MemoryEntry): String =
            entry.topic.trim().ifEmpty { entry.content.trim() }.replace(whitespace, " ").take(32)
        return if (entries.size == 1) {
            snippet(entries.single())
        } else {
            "${snippet(entries.first())} 等 ${entries.size} 条".take(60)
        }
    }

    fun pushUndoHistory(
        state: MemoryState,
        kind: String,
        summary: String,
        entriesAfter: List<MemoryEntry>,
        nowMs: Long = System.currentTimeMillis(),
    ): List<MemoryUndoSnapshot> {
        val snapshot = MemoryUndoSnapshot(
            createdAt = nowMs,
            kind = kind,
            summary = summary,
            entriesBefore = state.entries,
            activeCountBefore = state.entries.size,
            activeCountAfter = entriesAfter.size,
            changesAfter = memoryChangesAfter(state.entries, entriesAfter),
        )
        return (listOf(snapshot) + state.effectiveUndoHistory).take(MAX_UNDO_HISTORY)
    }

    fun invalidateConsolidationUndo(before: MemoryState, after: MemoryState): MemoryState =
        if (before.consolidationUndoEntries != null && before.consolidationUndoEntries == after.consolidationUndoEntries &&
            before.entries.map { it.contentIdentity() } != after.entries.map { it.contentIdentity() }) {
            after.copy(consolidationUndoEntries = null)
        } else {
            after
        }

    fun undoMutation(state: MemoryState, mutation: MemoryMutation): MemoryState? =
        undoMutationWithEviction(state, mutation).first

    internal fun undoMutationWithEviction(
        state: MemoryState,
        mutation: MemoryMutation,
    ): Pair<MemoryState?, MemoryEntry?> {
        val id = mutation.memoryId
        if (!mutation.canUndo || state.undoOperations[id] != mutation.operationId) return null to null
        val old = mutation.previousEntry
        if (old != null && state.entries.any { it.id != id && entryKey(it) == entryKey(old) }) return null to null
        val current = state.entries.firstOrNull { it.id == id }
        var evicted: MemoryEntry? = null
        val entries = when (mutation.action) {
            "saved", "restored" -> if (current != null) state.entries.filterNot { it.id == id } else return null to null
            "updated" -> if (current != null && old != null) state.entries.map {
                if (it.id != id) it else if (old.remindAt == current.remindAt) old.copy(remindedAt = current.remindedAt) else old
            } else return null to null
            "deleted" -> {
                if (current != null || old == null) return null to null
                if (atCapacity(state.entries, old.isAdventureMemory)) {
                    val victim = MemoryTiering.selectEvictionVictim(state.entries, state.globalTurnCounter, adventure = old.isAdventureMemory)
                        ?: return null to null
                    evicted = victim
                    state.entries.filterNot { it.id == victim.id } + old
                } else {
                    state.entries + old
                }
            }
            else -> return null to null
        }
        val evictedVictim = evicted
        val nextUndo = if (evictedVictim != null) {
            state.undoOperations - id - evictedVictim.id
        } else {
            state.undoOperations - id
        }
        return state.copy(entries = entries, undoOperations = nextUndo, lastError = "") to evictedVictim
    }
}
