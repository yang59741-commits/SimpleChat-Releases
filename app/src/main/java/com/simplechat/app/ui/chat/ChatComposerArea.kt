package com.simplechat.app.ui.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.ui.guide.TourLink
import com.simplechat.app.ui.guide.PageGuide
import com.simplechat.app.ui.guide.TourChapter
import com.simplechat.app.data.Attachment
import com.simplechat.app.media.ActiveImageGenBar
import com.simplechat.app.media.ActiveVoiceCallBar
import com.simplechat.app.medication.MedicationBanner
import com.simplechat.app.medication.MedicationNudge
import com.simplechat.app.memory.MemoryCheckInLaunch
import com.simplechat.app.memory.VoiceMemoryExtractor
import com.simplechat.app.notes.NoteDeleteUndoBatch
import com.simplechat.app.notes.PendingNoteProposal
import com.simplechat.app.notes.StickyNote
import com.simplechat.app.ui.LocalTabActive
import com.simplechat.app.ui.settings.ChatTroubleshootBanner
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.zine.ZineArrivalBanner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** 输入栏上方最多同时展开一个面板。 */
internal enum class InputPanelState { NONE, THINKING, STATS, SETTINGS, ATTACH, STICKERS }

internal fun splitDraft(raw: String): Pair<String, AlieSticker?> {
    val sticker = attachedDraftSticker(raw)
    val text = sticker?.let { raw.removeSuffix(it.token).removeSuffix("\n") } ?: raw
    return text to sticker
}

/**
 * 底部输入区独立子组合：将 `composer.input` / `typedDraft` / `selectedSticker` / `draftWebUrls` /
 * `vm.contextStats` / `zineState` / `offlineAsrState` 的读取全部下沉到本作用域与内层 [ChatInputBarSection]，
 * 使击键打字与上下文估算刷新完全不触发顶层 [ChatScreen] 和 [MessageList] 重组。
 */
@Composable
internal fun ChatComposerArea(
    compact: Boolean,
    vm: ChatViewModel,
    speechConfiguration: @Composable () -> Unit,
    composer: ChatComposer,
    editId: String?,
    draftScope: CoroutineScope,
    scope: CoroutineScope,
    panel: InputPanelState,
    onPanelChange: (InputPanelState) -> Unit,
    onOpenPanel: (InputPanelState) -> Unit,
    onOpenVoiceChat: () -> Unit,
    onMediaPanelOpenChange: (Boolean) -> Unit,
    onOpenZineIssue: (String) -> Unit,
    onOpenAdventure: (() -> Unit)?,
    imageToolNotice: String?,
    onDismissImageToolNotice: () -> Unit,
    zineStore: com.simplechat.app.zine.ZineStore,
    memoryCheckIn: MemoryCheckInLaunch?,
    onMemoryCheckInDismissed: () -> Unit,
    medicationSaving: Boolean,
    onMedicationCheckIn: () -> Unit,
    medicationNotice: String?,
    onOpenMedicationReward: (() -> Unit)?,
    onDismissMedicationNotice: () -> Unit,
    attachError: String?,
    onAttachError: (String?) -> Unit,
    speechError: String?,
    onDismissSpeechError: () -> Unit,
    stickerStore: com.simplechat.app.data.SettingsStore,
    onPickCamera: () -> Unit,
    onPickImage: () -> Unit,
    onPickFile: () -> Unit,
    onPickOriginal: () -> Unit,
    onPickSticker: (AlieSticker) -> Unit,
    onCreateSticker: () -> Unit,
    exportHint: String?,
    onExportMarkdown: (() -> Unit)?,
    onExportText: (() -> Unit)?,
    onExportJson: (() -> Unit)?,
    httpClient: okhttp3.OkHttpClient,
    fetchingWebUrlState: MutableState<String?>,
    chatSuggestions: List<VoiceMemoryExtractor.Candidate>,
    stickyNotes: List<StickyNote> = emptyList(),
    pendingNoteProposals: List<PendingNoteProposal> = emptyList(),
    noteDeleteUndoBatch: NoteDeleteUndoBatch? = null,
    onConfirmStickyNoteProposals: (List<PendingNoteProposal>) -> Unit = {},
    onReviewStickyNoteProposals: () -> Unit = {},
    onDismissAllStickyNoteProposals: () -> Unit = {},
    onUndoNoteDeleteBatch: (String) -> Unit = {},
    onDismissNoteDeleteUndo: (String) -> Unit = {},
    voiceChatOpen: Boolean,
    showActiveVoiceCallBar: Boolean,
    onReviewChatSuggestions: () -> Unit,
    onDismissReviewChatSuggestions: () -> Unit,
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
    onOpenGatewayKeys: () -> Unit = {},
    onOpenNetworkRouting: () -> Unit = {},
    onManageModels: (() -> Unit)? = null,
    onOpenSettingsAssistant: (initialPrompt: String?) -> Unit = {},
    onTroubleshootError: ((String) -> Unit)? = null,
    hasConnectivityRollback: Boolean = false,
    onRollbackConnectivity: (() -> Unit)? = null,
    onSlashSettingActiveChange: (Boolean) -> Unit = {},
    miniBookmark: ReadingBookmarkState? = null,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (vm.adventure.readOnly) {
        AdventureArchiveBar(
            modifier = modifier,
            onReview = if (vm.adventure.isAdventure && onOpenAdventure != null) ({
                vm.adventure.openEndingPage()
                onOpenAdventure()
            }) else null,
        )
        return
    }
    val context = LocalContext.current
    val resources = LocalResources.current
    val editorFocusRequester = remember(composer) { FocusRequester() }
    val stickerGuideReady = LocalTabActive.current && !compact && composer.loaded && !vm.switching &&
        !vm.isStreaming && !vm.isSubmittingChatInput && !vm.isSubmittingImage &&
        !voiceChatOpen && !showActiveVoiceCallBar && voice?.state?.listening != true
    val zineState by zineStore.flow.collectAsStateWithLifecycle()
    Column(modifier = modifier) {
        Column(
            modifier = Modifier.weight(1f, fill = false).then(
                if (compact) Modifier.layout { _, _ -> layout(0, 0) {} } else Modifier,
            ),
        ) {
            speechConfiguration()
            val webBanner = rememberWebPageFetchBanner(
                vm, composer, editId, draftScope, httpClient, fetchingWebUrlState, onAttachError,
            ) { onOpenPendingAttachment(it, null) }
            val error = vm.banner?.takeUnless { vm.bannerIsTransient }
            var snoozedUntil by rememberSaveable { mutableLongStateOf(0L) }
            LaunchedEffect(snoozedUntil) {
                if (snoozedUntil > 0L) {
                    delay((snoozedUntil - System.currentTimeMillis()).coerceAtLeast(0))
                    snoozedUntil = 0L
                }
            }
            val snoozeMedication = { snoozedUntil = System.currentTimeMillis() + 30 * 60_000L }
            val medication = vm.medication?.takeIf { snoozedUntil <= System.currentTimeMillis() && MedicationNudge.showBanner(it) }
            val pendingZine = zineState.pendingBannerIssue
            when {
                error != null -> {
                    vm.failedReply?.takeIf { it.error == error && it.conversationId == vm.currentConversationId }?.let { failure ->
                        val label = when (failure.action) {
                            ReplyRecovery.KEYS -> R.string.chat_recover_keys
                            ReplyRecovery.RESET -> R.string.chat_recover_reset
                            ReplyRecovery.COMPACT -> R.string.chat_recover_compact
                            ReplyRecovery.SYSTEM_ROUTE -> R.string.chat_recover_route
                            ReplyRecovery.RETRY -> R.string.action_retry
                        }
                        Row {
                            androidx.compose.material3.TextButton(onClick = {
                                when (failure.action) {
                                    ReplyRecovery.KEYS -> onOpenGatewayKeys()
                                    ReplyRecovery.COMPACT -> vm.compactContext()
                                    ReplyRecovery.RETRY -> vm.retryFailure(failure)
                                    ReplyRecovery.RESET -> scope.launch {
                                        (context.applicationContext as App).container.gatewayKeyPool.resetCooldown(failure.profileId)
                                        com.simplechat.app.net.WebSearchApi().resetCooldown()
                                        vm.retryFailure(failure)
                                    }
                                    ReplyRecovery.SYSTEM_ROUTE -> scope.launch {
                                        val routes = com.simplechat.app.net.NetworkRouting
                                        routes.save(routes.flow.first().copy(chat = "SYSTEM"))
                                        vm.retryFailure(failure)
                                    }
                                }
                            }) { Text(stringResource(label)) }
                            if (failure.action == ReplyRecovery.SYSTEM_ROUTE) androidx.compose.material3.TextButton(onClick = onOpenNetworkRouting) {
                                Text(stringResource(R.string.chat_network_settings))
                            }
                        }
                    }
                    ChatTroubleshootBanner(
                        message = error,
                        onDismiss = vm::dismissBanner,
                        onTroubleshoot = onTroubleshootError?.let { handler ->
                            {
                                vm.dismissBanner()
                                handler(error)
                            }
                        },
                        onRollback = if (hasConnectivityRollback && onRollbackConnectivity != null) {
                            {
                                vm.dismissBanner()
                                onRollbackConnectivity()
                            }
                        } else null,
                    )
                }
                speechError != null -> BannerBar(speechError, onDismissSpeechError)
                medicationNotice != null -> BannerBar(medicationNotice, onDismissMedicationNotice) {
                    if (onOpenMedicationReward != null) androidx.compose.material3.TextButton(onClick = onOpenMedicationReward) {
                        Text(stringResource(R.string.med_open_reward), color = LocalChatColors.current.card)
                    }
                }
                medication?.gate == com.simplechat.app.medication.MedicationGate.STRICT ->
                    MedicationBanner(medication, medicationSaving, onMedicationCheckIn, snoozeMedication)
                composer.importingOriginal -> composer.fileImportProgress?.let { (done, total) ->
                    TransientBannerToast(stringResource(R.string.chat_file_import_progress, done, total))
                }
                composer.importingImages -> composer.imageImportProgress?.let { (done, total) ->
                    TransientBannerToast(stringResource(R.string.chat_image_import_progress, done, total))
                }
                attachError != null -> {
                    LaunchedEffect(attachError) {
                        delay(ChatBannerController.DEFAULT_AUTO_DISMISS_MS)
                        onAttachError(null)
                    }
                    TransientBannerToast(attachError)
                }
                showActiveVoiceCallBar -> ActiveVoiceCallBar(onOpenCall = onOpenVoiceChat)
                else -> ActiveImageGenBar(
                    onOpenRecord = { record ->
                        if (record.sourceConversationId.isNotBlank() &&
                            record.sourceConversationId != vm.currentConversationId
                        ) {
                            vm.openConversation(record.sourceConversationId)
                        }
                        if (record.managedReply || record.status == com.simplechat.app.media.ImageGenerationStatus.FAILED) {
                            onMediaPanelOpenChange(true)
                        }
                    },
                    whenIdle = {
                        val sticker = if (LocalTabActive.current && !compact && panel == InputPanelState.NONE && editId == null) {
                            vm.pendingSticker
                        } else null
                        when {
                            webBanner != null -> webBanner()
                            imageToolNotice != null -> {
                                LaunchedEffect(imageToolNotice) {
                                    delay(ChatBannerController.DEFAULT_AUTO_DISMISS_MS)
                                    onDismissImageToolNotice()
                                }
                                TransientBannerToast(imageToolNotice)
                            }
                            vm.bannerIsTransient -> vm.banner?.let { TransientBannerToast(it) }
                            noteDeleteUndoBatch != null -> StickyNoteDeleteUndoBar(
                                batch = noteDeleteUndoBatch,
                                onUndo = onUndoNoteDeleteBatch,
                                onExpire = onDismissNoteDeleteUndo,
                            )
                            sticker != null -> StickerConfirmationBar(
                                proposal = sticker,
                                guideReady = stickerGuideReady,
                                editorFocusRequester = editorFocusRequester,
                                submitting = vm.isSubmittingImage,
                                onAdjust = { vm.adjustSticker(sticker, it) },
                                onConfirm = vm::confirmSticker,
                                onDismiss = { vm.dismissPendingImageProposal(sticker.replyMessageId) },
                            )
                            pendingNoteProposals.isNotEmpty() && !vm.isStreaming && !voiceChatOpen ->
                                PendingStickyNoteBar(
                                    proposals = pendingNoteProposals,
                                    notes = stickyNotes,
                                    onConfirmAll = onConfirmStickyNoteProposals,
                                    onReview = onReviewStickyNoteProposals,
                                    onDismissAll = onDismissAllStickyNoteProposals,
                                )
                            chatSuggestions.isNotEmpty() && !vm.isStreaming && !voiceChatOpen ->
                                PendingMemorySuggestionBar(
                                    candidates = chatSuggestions,
                                    onSaveAll = {
                                        onDismissReviewChatSuggestions()
                                        vm.savePendingMemorySuggestions(chatSuggestions)
                                    },
                                    onReview = onReviewChatSuggestions,
                                    onDismiss = {
                                        onDismissReviewChatSuggestions()
                                        vm.dismissAllPendingMemorySuggestions(chatSuggestions)
                                    },
                                )
                            medication != null -> MedicationBanner(medication, medicationSaving, onMedicationCheckIn, snoozeMedication)
                            pendingZine != null ->
                                ZineArrivalBanner(
                                    issue = pendingZine,
                                    onOpen = { onOpenZineIssue(pendingZine.id) },
                                    onDismiss = { zineStore.dismissArrivalBanner(pendingZine.id) },
                                )
                            memoryCheckIn != null -> {
                                val checkIn = memoryCheckIn
                                MemoryCheckInBanner(
                                    checkIn = checkIn,
                                    onReply = {
                                        val prompt = if (checkIn.topic.isNotBlank()) {
                                            resources.getString(R.string.memory_checkin_reply_prefill_topic, checkIn.topic)
                                        } else {
                                            resources.getString(R.string.memory_checkin_reply_prefill)
                                        }
                                        vm.insertSharedContentIntoNewChat(prompt, emptyList())
                                        onMemoryCheckInDismissed()
                                    },
                                    onDismiss = onMemoryCheckInDismissed,
                                )
                            }
                            else -> Unit
                        }
                    },
                )
            }

            Box(Modifier.weight(1f, fill = false).readingPanelBounds()) {
                // ── 面板零：附件与设置 ────────────────────────────────
                // 与下面三个面板**同一个容器**（浮在输入栏上方的卡片），
                // 不是 Material 的 ModalBottomSheet —— 那个满宽、自带蒙版，
                // 摆在应用里和输入栏对不齐，是另一套语言。
                InputPanel(
                    visible = panel == InputPanelState.ATTACH,
                    modifier = Modifier.padding(bottom = 10.dp),
                ) {
                    AttachmentPanelContent(
                        onCapture = {
                            // 先收面板再拉起相机，否则拍完回来它还挂着
                            onPanelChange(InputPanelState.NONE)
                            onPickCamera()
                        },
                        onPickImage = {
                            // 先收面板再拉起系统选择器，否则选完回来它还挂着
                            onPanelChange(InputPanelState.NONE)
                            onPickImage()
                        },
                        onPickFile = {
                            onPanelChange(InputPanelState.NONE)
                            onPickFile()
                        },
                        onPickOriginal = {
                            onPanelChange(InputPanelState.NONE)
                            onPickOriginal()
                        },
                        onOpenSettings = { onOpenPanel(InputPanelState.SETTINGS) },
                    )
                    StickerPreference(vm.assistantStickersEnabled) { enabled ->
                        scope.launch { stickerStore.setAssistantStickersEnabled(enabled) }
                    }
                }
                InputPanel(
                    visible = panel == InputPanelState.STICKERS,
                    scrollContent = false,
                    modifier = Modifier.padding(bottom = 10.dp),
                ) {
                    val recentStickers by remember(stickerStore) {
                        stickerStore.flow.map { it.recentStickerIds }.distinctUntilChanged()
                    }.collectAsStateWithLifecycle(
                        initialValue = remember(stickerStore) { stickerStore.currentOrDefault().recentStickerIds },
                    )
                    val (typed, selectedSticker) = splitDraft(composer.input.value)
                    ChatPageGuide(TourChapter.STICKERS, ready = stickerGuideReady && panel == InputPanelState.STICKERS)
                    StickerPicker(
                        recent = recentStickers,
                        onCreate = onCreateSticker,
                        canPick = composer.loaded,
                        attachToDraft = vm.isStreaming || typed.isNotBlank() ||
                            selectedSticker != null ||
                            composer.pending.value.isNotEmpty() ||
                            composer.editing.value != null,
                        onPick = onPickSticker,
                    )
                }

                // ── 面板一：思考档位 + 模型 ─────────────────────
                InputPanel(
                    visible = panel == InputPanelState.THINKING,
                    scrollContent = false,
                    modifier = Modifier.padding(bottom = 10.dp),
                ) {
                    val manageModels = onManageModels?.let { open ->
                        {
                            onPanelChange(InputPanelState.NONE)
                            open()
                        }
                    }
                    PageGuide(TourChapter.THINKING) { link ->
                        if (link == TourLink.MODELS) manageModels?.invoke()
                    }
                    ThinkingPanelContent(
                        settings = vm.settings,
                        onSettingsChange = { vm.updateSettings(it) },
                        models = vm.models,
                        modelGroups = vm.modelGroups,
                        activeProfileId = vm.activeProfileId,
                        onSelectModel = vm::selectModel,
                        modelSelectionEnabled = vm.canSelectModel,
                        conversationModelLock = vm.conversationModelLock,
                        canLockConversationModel = vm.currentConversationId != null && !vm.switching,
                        onToggleConversationModelLock = vm::toggleConversationModelLock,
                        onManageModels = manageModels,
                        onRefreshModels = { vm.refreshModels() },
                        refreshing = vm.refreshingModels,
                        hint = vm.modelHint,
                    )
                }

                // ── 面板二：统计 + 上下文压缩 ───────────────────
                InputPanel(
                    visible = panel == InputPanelState.STATS,
                    modifier = Modifier.padding(bottom = 10.dp),
                ) {
                    PageGuide(TourChapter.STATS)
                    ContextPanelContent(
                        stats = vm.contextStats,
                        requestDetails = { SentContextButton(vm.lastSentContext) },
                        compaction = vm.compaction,
                        compacting = vm.compacting,
                        compactPreview = vm.compactPreview,
                        onCompact = { vm.compactContext() },
                        onCancelCompact = { vm.cancelCompaction() },
                        onClearCompaction = { vm.clearCompaction() },
                        onUpdateSummary = { vm.updateCompactionSummary(it) },
                        model = vm.settings.model,
                        conversationCapOverride = vm.conversationContextCapOverride,
                        effectiveCapTokens = vm.effectiveContextCapTokens,
                        onConversationCapChange = vm::setConversationContextCap,
                        conversationCompactionModeOverride = vm.conversationCompactionModeOverride,
                        effectiveCompactionMode = vm.effectiveCompactionMode,
                        onConversationCompactionModeChange = vm::setConversationCompactionMode,
                        onEditModelWindow = vm::setCurrentModelWindowOverride,
                    )
                }

                // ── 面板三：对话设置 ────────────────────────────
                InputPanel(
                    visible = panel == InputPanelState.SETTINGS,
                    modifier = Modifier.padding(bottom = 10.dp),
                ) {
                    PageGuide(TourChapter.CONVERSATION)
                    ConversationSettingsPanelContent(
                        settings = vm.settings,
                        userDescription = vm.userDescription,
                        contextCap = vm.effectiveContextCapTokens,
                        onSettingsChange = { vm.updateSettings(it) },
                        presets = vm.presets,
                        conversationId = vm.currentConversationId,
                        title = vm.conversationTitle(),
                        /*
                         * 「新对话」也**可以**起名 —— 名字先当待用标题记下（§35），
                         * 建会话时一并落库，AI 起名那条路不再覆盖它。
                         */
                        onTitleChange = { vm.renameCurrentConversation(it) },
                        onExportMarkdown = onExportMarkdown,
                        onExportText = onExportText,
                        onExportJson = onExportJson,
                        exportHint = exportHint,
                        memoryPaused = vm.currentConversationMemoryPaused,
                        onToggleMemoryPaused = vm::toggleCurrentConversationMemoryPaused,
                    )
                }
            }
        }

        ChatInputBarSection(
            compact = compact,
            vm = vm,
            composer = composer,
            editorFocusRequester = editorFocusRequester,
            panel = panel,
            onPanelChange = onPanelChange,
            onOpenPanel = onOpenPanel,
            stickerStore = stickerStore,
            onPickSticker = onPickSticker,
            onOpenPendingAttachment = onOpenPendingAttachment,
            onCancelEdit = onCancelEdit,
            onRequestVoiceChat = onRequestVoiceChat,
            voice = voice,
            hasMicrophonePermission = hasMicrophonePermission,
            onVoiceHoldStart = onVoiceHoldStart,
            onVoiceHoldEnd = onVoiceHoldEnd,
            onVoiceHoldCancel = onVoiceHoldCancel,
            voiceSendSignal = voiceSendSignal,
            offlineAsrManager = offlineAsrManager,
            offlineControl = offlineControl,
            onOpenSettingsAssistant = onOpenSettingsAssistant,
            onSlashSettingActiveChange = onSlashSettingActiveChange,
            miniBookmark = miniBookmark,
            onSend = onSend,
        )

        Spacer(Modifier.size(8.dp))
    }
}

internal fun needsCompactChatComposer(
    landscape: Boolean,
    viewportHeight: Int,
    keyboardHeight: Int,
    headerHeight: Int,
    fullComposerHeight: Int,
): Boolean = landscape && keyboardHeight > 0 && viewportHeight - keyboardHeight - headerHeight < fullComposerHeight
