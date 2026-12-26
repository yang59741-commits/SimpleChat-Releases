package com.simplechat.app.ui.chat

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.ContextBudget
import com.simplechat.app.data.ContextBudgetPlan
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.data.TokenCalibration
import com.simplechat.app.data.TokenEstimate
import com.simplechat.app.db.CompactionEntity
import com.simplechat.app.db.MessageTree
import com.simplechat.app.media.VisionDescriptions
import com.simplechat.app.media.chatImageRoute
import com.simplechat.app.media.directVisionAttachments
import com.simplechat.app.media.originalImageAttachments
import com.simplechat.app.memory.MemoryWriteMode
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.TokenizerFamily
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** 将已发送历史的计算与输入草稿分开缓存。切换期间对外保持原统计快照。 */
internal class ChatContextMetrics(private val chat: ChatSession) {
    private val currentConversationId get() = chat.currentConversationId
    private val switching get() = chat.conversations.switching
    private val settings get() = chat.configuration.settings
    private val stored get() = chat.configuration.stored
    private val providerKind get() = chat.configuration.providerKind
    private val apiStyle get() = chat.configuration.apiStyle
    private val currentMemoryWriteMode get() = chat.memory.currentMemoryWriteMode

    private val cacheUsageByReply = mutableStateMapOf<String, TurnCacheUsage>()

    /** 按会话记录 Tier-1 历史大附件遮罩滞回态（70% 进入 / 62% 退出），仅受已落定基线驱动。 */
    private val attachmentMaskSticky = mutableStateMapOf<String, Boolean>()

    /** 输入框尚未发送的草稿与待发附件统计（按文本与附件分别缓存，避免击键重扫大附件）。 */
    private var lastPendingText: String = ""
    private var lastPendingAttachments by mutableStateOf<List<Attachment>>(emptyList())
    private var pendingDraftTextCounts by mutableStateOf(TokenEstimate.CharacterCounts(0, 0, 0))
    private var pendingEditingMessage by mutableStateOf<UiMessage?>(null)
    private val pendingDraftAttachments by derivedStateOf {
        val files = pendingEditingMessage?.let { VisionDescriptions.afterEdit(it.attachments, lastPendingAttachments) }
            ?: lastPendingAttachments
        if (chatImageRoute(providerKind, settings.model).acceptsImages) originalImageAttachments(files)
        else directVisionAttachments(files)
    }
    private val pendingDraftAttachmentTextCounts by derivedStateOf {
        TokenEstimate.sumCounts(pendingDraftAttachments.filterNot { it.isBinary }) { TokenEstimate.countCharacters(it.data) }
    }
    private val pendingDraftAttachmentImageCount by derivedStateOf { pendingDraftAttachments.count { it.isImage } }

    /** 会话切换期间冻结上一会话的上下文统计快照，消除旧消息+新设置混合中间态闪跳。 */
    private var frozenContextStatsDuringSwitch by mutableStateOf<ContextStats?>(null)
    /** 自定义贴纸变更版本号：供 `baseContextMetrics` 订阅，贴纸目录增删时重算系统提示词 token。 */
    private var customStickerRevision by mutableIntStateOf(0)

    fun observe() {
        chat.scope.launch {
            AlieStickers.customFlow.collect {
                customStickerRevision++
            }
        }
        chat.scope.launch {
            snapshotFlow {
                if (switching) return@snapshotFlow null
                val id = currentConversationId ?: return@snapshotFlow null
                id to baseContextMetrics.shouldMaskAttachments
            }
                .distinctUntilChanged()
                .collect { pair ->
                    if (pair != null) {
                        if (pair.second) {
                            if (attachmentMaskSticky[pair.first] != true) {
                                attachmentMaskSticky[pair.first] = true
                            }
                        } else {
                            attachmentMaskSticky.remove(pair.first)
                        }
                    }
                }
        }
    }

    fun freeze(snapshot: ContextStats) {
        frozenContextStatsDuringSwitch = snapshot
    }

    fun unfreeze() {
        frozenContextStatsDuringSwitch = null
    }

    fun clearEditingMessage() {
        pendingEditingMessage = null
    }

    fun forgetConversation(id: String) {
        attachmentMaskSticky.remove(id)
    }

    fun wasMasked(id: String) = attachmentMaskSticky[id] == true

    fun clearUsage(replyId: String) {
        cacheUsageByReply.remove(replyId)
    }

    fun recordUsage(replyId: String, usage: TurnCacheUsage) {
        cacheUsageByReply[replyId] = usage
    }

    /** 同步输入框草稿、待发附件与编辑态目标，供上下文进度条与分项明细实时计入。 */
    fun updatePendingComposerMetrics(
        text: String,
        attachments: List<Attachment>,
        editingMessage: UiMessage? = null,
    ) {
        if (pendingEditingMessage != editingMessage) {
            pendingEditingMessage = editingMessage
        }
        if (text != lastPendingText) {
            lastPendingText = text
            pendingDraftTextCounts = if (text.isEmpty()) {
                TokenEstimate.CharacterCounts(0, 0, 0)
            } else {
                TokenEstimate.countCharacters(text)
            }
        }
        lastPendingAttachments = attachments
    }

    private data class MaskedAttachmentSnapshot(
        val rawTokens: Int,
        val maskedCount: Int,
        val messages: List<UiMessage>,
    )

    private data class BaseContextMetrics(
        val family: TokenizerFamily,
        val originalUserImages: Boolean,
        val plan: ContextBudgetPlan,
        val activeCalibrationFactor: Float?,
        val systemAndToolsRaw: Int,
        val memoryAndContextRaw: Int,
        val baseHistoryRaw: Int,
        val outgoing: List<UiMessage>,
        val unmaskedOutgoingAttachmentRaw: Int,
        val shouldMaskAttachments: Boolean,
        val compactThresholdTokens: Int,
        val messageCount: Int,
        val totalTokens: Int,
        val compactedTokenSaving: Int,
        val compactedOriginalTokens: Int,
        val summaryTokens: Int,
        val avgTtftMs: Long?,
        val avgTps: Float?,
        val totalThinkingSeconds: Long?,
        val hasCompaction: Boolean,
        val cacheUsage: TurnCacheUsage?,
        val compactedMessageCount: Int,
    ) {
        val maskedOutgoingAttachmentResult: MaskedAttachmentSnapshot by lazy {
            val maskResult = ContextCompactionPolicy.maskStaleBulkAttachments(outgoing)
            val effectiveRaw = if (maskResult.maskedCount > 0) {
                estimateOutgoingAttachmentsRaw(maskResult.messages, family, originalUserImages)
            } else {
                unmaskedOutgoingAttachmentRaw
            }
            MaskedAttachmentSnapshot(
                rawTokens = effectiveRaw,
                maskedCount = maskResult.maskedCount,
                messages = if (maskResult.maskedCount > 0) maskResult.messages else outgoing,
            )
        }
    }

    /**
     * 历史/系统/记忆/压缩基线指标：不读取草稿状态，输入框击键时零重算。
     */
    private val baseContextMetrics: BaseContextMetrics by derivedStateOf {
        val messages = chat.statsPath
        val active = chat.compaction.active
        val family = TokenizerFamily.forModel(settings.model.id)
        val plan = stored.contextBudget(settings, chat.context.effectiveContextCapTokens)
        val activeCalibrationFactor = chat.context.calibrationFactorFor(chat.configuration.activeProfileId, settings.model.id)

        // —— 分项 1：系统提示词、工具政策与已启用的 MCP Schema ——
        // 读取自定义贴纸版本号，确保贴纸增删时触发系统提示词 token 重算
        val memoryActiveForConversation = chat.memory.cachedMemoryEnabled && !chat.memory.currentConversationMemoryPaused
        val system = if (customStickerRevision >= 0) {
            chat.context.chatSystemPromptFor(settings, stored, messages)
                .withSystemMemory(birthdayPreview(stored, memoryActiveForConversation))
        } else ""
        val mcpSchemaRaw = if (chat.mcpToolsEnabled) {
            estimateMcpSchemaTokens(chat.enabledMcpTools, family)
        } else {
            0
        }
        val memoryReadOnlyForConversation = currentMemoryWriteMode == MemoryWriteMode.READ_ONLY ||
            settings.mode == ConversationMode.ROLEPLAY
        val includeMemoryTools = memoryActiveForConversation &&
            (!memoryReadOnlyForConversation || chat.memory.memoryOverflowed(chat.configuration.immersiveRoleplay))
        val systemAndToolsRaw = TokenEstimate.of(system, family) +
            estimateToolPolicyBaselineTokens(
                includeHistory = true,
                includeMemory = includeMemoryTools,
                includeWebSearch = chat.configuration.webSearch,
                family = family,
                memoryWriteMode = currentMemoryWriteMode,
                memoryReadOnly = memoryReadOnlyForConversation,
                apiStyle = apiStyle,
                immersiveRoleplay = chat.configuration.immersiveRoleplay,
            ) + mcpSchemaRaw

        // —— 分项 2：长期记忆、最近目录与本轮应用背景 ——
        val memoryAndContextRaw = chat.memory.estimateMemoryAndContextRawFor(
            conversationId = currentConversationId,
            apiStyle = apiStyle,
            family = family,
            immersiveRoleplay = chat.configuration.immersiveRoleplay,
        )

        // —— 分项 3 & 4 基线：前情摘要、活跃对话正文与历史附件 ——
        val summary = active?.summary.orEmpty()
        val outgoing = orderedOutgoingMessages(messages, active)
        val summaryRaw = if (summary.isBlank()) {
            0
        } else {
            val compactionMode = chat.context.resolveCompactionPromptMode(
                conversationId = currentConversationId,
                conversationMode = settings.mode,
                enabledPresetIds = settings.enabledPresetIds,
                immersiveRoleplay = chat.configuration.immersiveRoleplay,
            )
            TokenEstimate.of(recapIntroFor(compactionMode, stored.immersiveRoleplay) + summary, family)
        }
        val outgoingTextRaw = TokenEstimate.sumCounts(outgoing) { it.contentTokenCounts }.estimate(family)
        val framingRaw = outgoing.size * TokenEstimate.MESSAGE_FRAMING_TOKENS
        val baseHistoryRaw = summaryRaw + outgoingTextRaw + framingRaw
        val originalUserImages = chatImageRoute(providerKind, settings.model).acceptsImages
        val unmaskedOutgoingAttachmentRaw = estimateOutgoingAttachmentsRaw(outgoing, family, originalUserImages)
        // Tier-1 70%/62% 遮罩滞回仅由已落定基线决定，绝不因草稿打字或编辑反复翻越阈值
        val unmaskedBaselineCalibrated = TokenCalibration.apply(
            systemAndToolsRaw + memoryAndContextRaw + unmaskedOutgoingAttachmentRaw + baseHistoryRaw,
            activeCalibrationFactor,
        )
        val wasMasked = currentConversationId?.let { attachmentMaskSticky[it] } == true
        val shouldMaskAttachments = ContextCompactionPolicy.shouldMaskStaleAttachments(
            baselineCalibratedTokens = unmaskedBaselineCalibrated,
            enterThreshold = plan.attachmentPruneThreshold,
            releaseThreshold = ContextCompactionPolicy.attachmentPruneReleaseThreshold(plan.inputCeiling),
            wasMasked = wasMasked,
        )

        // —— 本地全部内容（含被压缩掉的与全部附件；附件使用 UiMessage 懒缓存）——
        val completed = messages.filterNot { it.streaming }
        val totalTokens = TokenEstimate.sumCounts(completed) { it.contentTokenCounts }.estimate(family) +
            completed.sumOf { it.allAttachmentTokensFor(family) }

        val compactedCut = if (active == null) -1 else messages.indexOfFirst { it.id == active.throughMessageId }
        val compactedMessageCount = if (compactedCut >= 0) compactedCut + 1 else 0
        val originalTokens = messages.subList(0, compactedMessageCount).compactedSourceTokens(family)

        val ttfts = messages.mapNotNull { it.ttftMs }
        val tpsList = messages.mapNotNull { it.tps }
        val thinking = messages.mapNotNull { it.reasoningSeconds }

        BaseContextMetrics(
            family = family,
            originalUserImages = originalUserImages,
            plan = plan,
            activeCalibrationFactor = activeCalibrationFactor,
            systemAndToolsRaw = systemAndToolsRaw,
            memoryAndContextRaw = memoryAndContextRaw,
            baseHistoryRaw = baseHistoryRaw,
            outgoing = outgoing,
            unmaskedOutgoingAttachmentRaw = unmaskedOutgoingAttachmentRaw,
            shouldMaskAttachments = shouldMaskAttachments,
            // 关闭自动压缩时记 0：面板据此不画压缩线
            compactThresholdTokens = if (chat.context.autoCompactEnabled) plan.softCompactThreshold else 0,
            messageCount = messages.size,
            totalTokens = totalTokens,
            compactedTokenSaving = calibratedCompactedTokenSaving(originalTokens, summaryRaw, activeCalibrationFactor),
            compactedOriginalTokens = TokenCalibration.apply(originalTokens, activeCalibrationFactor),
            summaryTokens = TokenCalibration.apply(summaryRaw, activeCalibrationFactor),
            avgTtftMs = ttfts.takeIf { it.isNotEmpty() }?.average()?.toLong(),
            avgTps = tpsList.takeIf { it.isNotEmpty() }?.average()?.toFloat(),
            totalThinkingSeconds = thinking.takeIf { it.isNotEmpty() }?.sum(),
            hasCompaction = active != null,
            cacheUsage = messages.lastOrNull()?.let { cacheUsageByReply[it.id] },
            compactedMessageCount = compactedMessageCount,
        )
    }

    /**
     * 当前会话的上下文占用与性能统计。
     *
     * 生成期间沿用发送时的路径快照，收尾后一次计入本轮回复。
     * 击键时仅以 O(1) 叠加缓存后的草稿字符与待发附件统计，不重扫历史或草稿附件原文。
     */
    val contextStats: ContextStats by derivedStateOf {
        if (switching) {
            frozenContextStatsDuringSwitch?.let { return@derivedStateOf it }
        }
        val base = baseContextMetrics
        val maskedSnapshot = if (base.shouldMaskAttachments) base.maskedOutgoingAttachmentResult else null
        val effectiveOutgoingAttachmentRaw = maskedSnapshot?.rawTokens ?: base.unmaskedOutgoingAttachmentRaw
        val maskedAttachmentCount = maskedSnapshot?.maskedCount ?: 0
        val effectiveOutgoingMessages = maskedSnapshot?.messages ?: base.outgoing
        val overlay = computeDraftOverlay(
            draftTextCounts = pendingDraftTextCounts,
            draftAttachmentTextCounts = pendingDraftAttachmentTextCounts,
            draftAttachmentImageCount = pendingDraftAttachmentImageCount,
            editingMessage = pendingEditingMessage,
            outgoingMessages = effectiveOutgoingMessages,
            family = base.family,
            originalUserImages = base.originalUserImages,
        )
        val historyRaw = (base.baseHistoryRaw + overlay.textDeltaRaw).coerceAtLeast(0)
        val attachmentRaw = (effectiveOutgoingAttachmentRaw + overlay.attachmentDeltaRaw).coerceAtLeast(0)

        val rawTokens = base.systemAndToolsRaw + base.memoryAndContextRaw + attachmentRaw + historyRaw
        val usedTokens = TokenCalibration.apply(rawTokens, base.activeCalibrationFactor)
        val systemAndToolsTokens = TokenCalibration.apply(base.systemAndToolsRaw, base.activeCalibrationFactor)
        val memoryAndContextTokens = TokenCalibration.apply(base.memoryAndContextRaw, base.activeCalibrationFactor)
        val attachmentTokens = TokenCalibration.apply(attachmentRaw, base.activeCalibrationFactor)
        val historyTokens = TokenCalibration.apply(historyRaw, base.activeCalibrationFactor)

        ContextStats(
            usedTokens = usedTokens,
            rawTokens = rawTokens,
            windowTokens = base.plan.inputCeiling,
            compactThresholdTokens = base.compactThresholdTokens,
            messageCount = base.messageCount,
            totalTokens = base.totalTokens,
            compactedTokenSaving = base.compactedTokenSaving,
            compactedOriginalTokens = base.compactedOriginalTokens,
            summaryTokens = base.summaryTokens,
            avgTtftMs = base.avgTtftMs,
            avgTps = base.avgTps,
            totalThinkingSeconds = base.totalThinkingSeconds,
            hasCompaction = base.hasCompaction,
            cacheUsage = base.cacheUsage,
            systemAndToolsTokens = systemAndToolsTokens,
            memoryAndContextTokens = memoryAndContextTokens,
            attachmentTokens = attachmentTokens,
            historyTokens = historyTokens,
            outputReserveTokens = base.plan.outputReserve,
            effectiveWindowTokens = base.plan.effectiveWindow,
            modelWindowTokens = base.plan.modelWindow,
            isKnownModelWindow = base.plan.isKnownWindow,
            pricingCliffWarning = base.plan.pricingCliffWarning,
            maskedAttachmentCount = maskedAttachmentCount,
            isCalibrated = base.activeCalibrationFactor != null,
            compactedMessageCount = base.compactedMessageCount,
        )
    }

    /** 已切到其他会话时，使用后台会话自己的模型、路径与覆盖配置判定是否需要压缩。 */
    fun shouldCompactInBackground(
        conversationId: String,
        path: List<UiMessage>,
        compactions: List<CompactionEntity>,
        connection: StoredSettings,
        convSettings: ConversationSettings,
        kind: ProviderKind,
    ): Boolean {
        val model = convSettings.model
        val active = MessageTree.selectActiveCompaction(
            compactions = compactions,
            conversationId = conversationId,
            pathMessageIds = path.map { it.id },
        )
        val outgoing = orderedOutgoingMessages(path, active)
        val family = TokenizerFamily.forModel(model.id)
        val plan = connection.contextBudget(convSettings, chat.context.effectiveContextCapTokensFor(conversationId))
        val calFactor = chat.context.calibrationFactorFor(connection.activeProfileId, model.id)
        val convMemoryActive = chat.memory.cachedMemoryEnabled && !chat.memory.isMemoryPaused(conversationId)
        val system = chat.context.chatSystemPromptFor(convSettings, connection, path)
            .withSystemMemory(birthdayPreview(connection, convMemoryActive))
        val convMemoryReadOnly = currentMemoryWriteMode == MemoryWriteMode.READ_ONLY ||
            convSettings.mode == ConversationMode.ROLEPLAY
        val systemAndToolsRaw = TokenEstimate.of(system, family) +
            estimateToolPolicyBaselineTokens(
                includeHistory = true,
                includeMemory = convMemoryActive && (!convMemoryReadOnly || chat.memory.memoryOverflowed(connection.immersiveRoleplay)),
                includeWebSearch = connection.webSearch,
                family = family,
                memoryWriteMode = currentMemoryWriteMode,
                memoryReadOnly = convMemoryReadOnly,
                apiStyle = connection.resolvedApiStyle,
                immersiveRoleplay = connection.immersiveRoleplay,
            )
        val memoryAndContextRaw = chat.memory.estimateMemoryAndContextRawFor(
            conversationId = conversationId,
            apiStyle = connection.resolvedApiStyle,
            family = family,
            recentDirectory = connection.recentDirectory,
            immersiveRoleplay = connection.immersiveRoleplay,
        )
        val summaryText = active?.summary.orEmpty()
        val summaryRaw = if (summaryText.isBlank()) {
            0
        } else {
            val compactionMode = chat.context.resolveCompactionPromptMode(
                conversationId = conversationId,
                conversationMode = convSettings.mode,
                enabledPresetIds = convSettings.enabledPresetIds,
                immersiveRoleplay = connection.immersiveRoleplay,
            )
            TokenEstimate.of(recapIntroFor(compactionMode, connection.immersiveRoleplay) + summaryText, family)
        }
        val historyRaw = summaryRaw +
            TokenEstimate.sumCounts(outgoing) { it.contentTokenCounts }.estimate(family) +
            outgoing.size * TokenEstimate.MESSAGE_FRAMING_TOKENS
        val originalUserImages = chatImageRoute(kind, model).acceptsImages
        val unmaskedAttRaw = estimateOutgoingAttachmentsRaw(outgoing, family, originalUserImages)
        val unmaskedTotalCal = TokenCalibration.apply(
            systemAndToolsRaw + memoryAndContextRaw + historyRaw + unmaskedAttRaw,
            calFactor,
        )
        val shouldMask = ContextCompactionPolicy.shouldMaskStaleAttachments(
            baselineCalibratedTokens = unmaskedTotalCal,
            enterThreshold = plan.attachmentPruneThreshold,
            releaseThreshold = ContextCompactionPolicy.attachmentPruneReleaseThreshold(plan.inputCeiling),
            wasMasked = attachmentMaskSticky[conversationId] == true,
        )
        val effectiveAttRaw = if (shouldMask) {
            estimateOutgoingAttachmentsRaw(
                ContextCompactionPolicy.maskStaleBulkAttachments(outgoing).messages,
                family,
                originalUserImages,
            )
        } else unmaskedAttRaw
        val usedCal = TokenCalibration.apply(
            systemAndToolsRaw + memoryAndContextRaw + historyRaw + effectiveAttRaw,
            calFactor,
        )
        return ContextBudget.shouldCompact(usedCal, plan.inputCeiling)
    }
}
