package com.simplechat.app.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.media.VisionDescriptions
import com.simplechat.app.settings.assistant.SettingsTriggerParser
import com.simplechat.app.ui.common.MotionEasing
import com.simplechat.app.ui.common.VoiceInputEnabled
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.settings.ChatSlashSettingBanner
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private class SuggestionExitCache(var items: List<AlieSticker> = emptyList())

/**
 * 击键热路径隔离作用域：仅负责待发附件 / 贴纸与 [InputBar]。
 * 逐字输入时不会触发上方横幅与五个 [InputPanel] 重组。
 */
@Composable
internal fun ChatInputBarSection(
    compact: Boolean,
    vm: ChatViewModel,
    composer: ChatComposer,
    editorFocusRequester: FocusRequester,
    panel: InputPanelState,
    onPanelChange: (InputPanelState) -> Unit,
    onOpenPanel: (InputPanelState) -> Unit,
    stickerStore: com.simplechat.app.data.SettingsStore,
    onPickSticker: (AlieSticker) -> Unit,
    onOpenPendingAttachment: (Attachment, Int?) -> Unit,
    onCancelEdit: () -> Unit,
    onRequestVoiceChat: () -> Unit,
    voice: VoiceInputController?,
    hasMicrophonePermission: Boolean,
    onVoiceHoldStart: () -> Unit,
    onVoiceHoldEnd: () -> Unit,
    onVoiceHoldCancel: () -> Unit,
    voiceSendSignal: Int,
    offlineAsrManager: com.simplechat.app.media.offline.OfflineAsrModelManager,
    offlineControl: @Composable () -> Unit,
    onOpenSettingsAssistant: (initialPrompt: String?) -> Unit = {},
    onSlashSettingActiveChange: (Boolean) -> Unit = {},
    onStatsChipPositioned: ((Rect) -> Unit)? = null,
    onResumeReading: (() -> Unit)? = null,
    onSend: () -> Unit,
) {
    val offlineAsrState by offlineAsrManager.state.collectAsStateWithLifecycle()
    val offlineAsrPrefs by offlineAsrManager.preferences.collectAsStateWithLifecycle()
    val customStickers by AlieStickers.customFlow.collectAsStateWithLifecycle()
    val recentStickers by remember(stickerStore) {
        stickerStore.flow.map { it.recentStickerIds }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(
        initialValue = remember(stickerStore) { stickerStore.currentOrDefault().recentStickerIds },
    )
    // 复用 AlieStickers 预构建索引与预计算 recentRank，按键期不再拼接列表或重建哈希表。
    val catalogIndex = remember(customStickers) { AlieStickers.catalogIndex }
    val recentRank = remember(recentStickers) { StickerCatalogIndex.buildRecentRank(recentStickers) }
    // 首条消息落库时沿用原 composer，切换到另一会话才重置联想和计时。
    var suggestState by remember(composer) { mutableStateOf(StickerSuggestState()) }
    val exitCache = remember(composer) { SuggestionExitCache() }

    val rawInput = composer.input.value
    val pending = composer.pending.value
    val editingMessage = composer.editing.value
    val (typedDraft, selectedSticker) = remember(rawInput) { splitDraft(rawInput) }

    val showSlashSetting = editingMessage == null &&
        pending.isEmpty() &&
        selectedSticker == null &&
        SettingsTriggerParser.shouldShowSlashBanner(typedDraft)
    val observed = suggestState
    val synced = if (editingMessage == null) observed.syncDraft(typedDraft) else observed.hideSuggestions()
    val display = if (compact || selectedSticker != null || showSlashSetting || panel != InputPanelState.NONE ||
        synced.suggestions.any { AlieStickers.byId[it.id] != it }
    ) synced.hideSuggestions() else synced
    SideEffect {
        onSlashSettingActiveChange(showSlashSetting)
        if (display !== observed && suggestState === observed) suggestState = display
        if (display.showSuggestions) exitCache.items = display.suggestions
    }
    LaunchedEffect(composer, suggestState.showSuggestions, suggestState.suggestionGeneration) {
        if (!suggestState.showSuggestions) return@LaunchedEffect
        val generation = suggestState.suggestionGeneration
        delay(StickerAutoSuggest.SUGGESTION_VISIBLE_MS)
        suggestState = suggestState.onSuggestionTimeout(generation)
    }
    LaunchedEffect(composer, suggestState.capsulesCollapsed, suggestState.capsuleCollapseGeneration) {
        if (!suggestState.capsulesCollapsed) return@LaunchedEffect
        val generation = suggestState.capsuleCollapseGeneration
        delay(StickerAutoSuggest.CAPSULES_COLLAPSED_MS)
        suggestState = suggestState.onCapsuleRestoreTimeout(generation)
    }

    if (showSlashSetting && !compact) {
        val extractedPrompt = remember(typedDraft) {
            SettingsTriggerParser.matchSubmitTrigger(typedDraft)?.initialPrompt
        }
        ChatSlashSettingBanner(
            extractedPrompt = extractedPrompt,
            onOpenAssistant = {
                composer.input.value = ""
                vm.flushComposer(composer)
                onOpenSettingsAssistant(extractedPrompt)
            },
            onDismiss = {
                composer.input.value = ""
                vm.flushComposer(composer)
            },
        )
    }

    // 待发送附件排在输入栏**上面**：先看到"我挂了什么"，再看到输入框
    if (!compact) {
        // 发送清空或批量导入后，重组前的旧点击仍携带上一份附件列表的位置。
        PendingAttachmentsRow(
            attachments = pending,
            onRemove = { position ->
                if (composer.pending.value !== pending) return@PendingAttachmentsRow
                val next = pending.toMutableList().apply { removeAt(position) }
                composer.pending.value = VisionDescriptions.afterEdit(pending, next)
                if (pending[position].isOriginal) vm.flushComposer(composer, listOf(pending[position]))
            },
            onOpen = { position ->
                if (composer.pending.value !== pending) return@PendingAttachmentsRow
                val attachment = pending[position]
                val ordinal = if (attachment.isImage) pending.subList(0, position).count { it.isImage } else null
                onOpenPendingAttachment(attachment, ordinal)
            },
        )

        selectedSticker?.let { sticker ->
            PendingSticker(
                sticker = sticker,
                onRemove = { composer.input.value = splitDraft(composer.input.value).first },
            )
        }
    }

    val visibleSuggestions = display.suggestions.ifEmpty { exitCache.items }
    AnimatedVisibility(
        visible = display.showSuggestions,
        enter = expandVertically(tween(180, easing = MotionEasing)) + fadeIn(tween(150)),
        exit = shrinkVertically(tween(150, easing = MotionEasing)) + fadeOut(tween(120)),
    ) {
        key(composer, visibleSuggestions) {
            StickerSuggestionStrip(
                stickers = visibleSuggestions,
                onPick = { sticker ->
                    if (!display.showSuggestions || composer.editing.value != null ||
                        !suggestState.canPick(sticker, composer.input.value, display.suggestionGeneration) ||
                        AlieStickers.byId[sticker.id] != sticker
                    ) return@StickerSuggestionStrip
                    suggestState = suggestState.onStickerPicked()
                    onPickSticker(sticker)
                },
            )
        }
    }

    InputBar(
        modifier = Modifier.guideAnchor(GuideTarget.Composer),
        focusRequester = editorFocusRequester,
        compact = compact,
        hideDefaultCapsules = suggestState.capsulesCollapsed,
        text = typedDraft,
        onTextChange = { nextText ->
            val (previousText, currentSticker) = splitDraft(composer.input.value)
            composer.input.value = withDraftSticker(nextText, currentSticker)
            val nextShowSlashSetting = editingMessage == null &&
                pending.isEmpty() &&
                currentSticker == null &&
                SettingsTriggerParser.shouldShowSlashBanner(nextText)
            val canSuggest = !compact &&
                editingMessage == null &&
                currentSticker == null &&
                !nextShowSlashSetting &&
                panel == InputPanelState.NONE &&
                composer.loaded
            if (composer.editing.value == null) {
                suggestState = suggestState.syncDraft(previousText).onTextEdited(
                    text = nextText,
                    canSuggest = canSuggest,
                    index = catalogIndex,
                    recentRank = recentRank,
                )
            }
            if (panel != InputPanelState.NONE) onPanelChange(InputPanelState.NONE)
        },
        editingLabel = if (editingMessage != null) stringResource(R.string.msg_edit_input) else null,
        onCancelEdit = onCancelEdit,
        // 面板展开时输入栏投影淡出，两块合看成一体
        panelExpanded = panel != InputPanelState.NONE,
        contextStats = vm.contextStats,
        compacting = vm.compacting,
        statsPanelOpen = panel == InputPanelState.STATS,
        onOpenStatsPanel = { onOpenPanel(InputPanelState.STATS) },
        /*
         * 麦克风进入专用语音聊天页，原系统长按识别保持关闭。
         */
        showVoice = true,
        voiceListening = false,
        onToggleVoice = onRequestVoiceChat,
        holdToTalkEnabled = VoiceInputEnabled && voice?.state?.available == true && hasMicrophonePermission,
        onVoiceHoldStart = onVoiceHoldStart,
        onVoiceHoldEnd = onVoiceHoldEnd,
        onVoiceHoldCancel = onVoiceHoldCancel,
        sendSignal = voiceSendSignal,
        onStatsChipPositioned = onStatsChipPositioned,
        onResumeReading = onResumeReading,
        reasoningLevel = vm.settings.reasoningLevel,
        supportsThinking = vm.settings.model.supportsThinking,
        offThinkingAsLow = vm.offThinkingAsLow,
        showWebSearch = vm.supportsWebSearch,
        onToggleWebSearch = { vm.toggleWebSearch() },
        webSearchEnabled = vm.supportsWebSearch && vm.webSearch,
        showMcpTools = vm.mcpAvailableToolCount > 0,
        mcpToolsEnabled = vm.mcpToolsEnabled,
        onToggleMcpTools = { vm.toggleMcpTools() },
        showOfflineVoice = offlineAsrState is com.simplechat.app.media.offline.OfflineAsrModelState.Ready && offlineAsrPrefs.enabled,
        offlineControl = offlineControl,
        thinkingPanelOpen = panel == InputPanelState.THINKING,
        onOpenThinkingPanel = { onOpenPanel(InputPanelState.THINKING) },
        streaming = vm.isStreaming,
        onSend = {
            // 校验和打卡可能拦截发送；等 onStored 真正清空草稿后再解除长度锁。
            suggestState = suggestState.hideSuggestions()
            onSend()
        },
        onStop = { vm.stop() },
        // ⊕ 真的能用了：展开与其它面板同一个容器（浮在输入栏上方的卡片）
        canAttach = true,
        onAttachClick = { onOpenPanel(InputPanelState.ATTACH) },
        attachPanelOpen = panel == InputPanelState.ATTACH,
        pendingCount = pending.size + if (selectedSticker == null) 0 else 1,
        stickerPanelOpen = panel == InputPanelState.STICKERS,
        onOpenStickers = { onOpenPanel(InputPanelState.STICKERS) },
        onTextFieldFocused = { onPanelChange(InputPanelState.NONE) },
    )
}
