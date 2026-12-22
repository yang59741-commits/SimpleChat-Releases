package com.simplechat.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.ui.guide.TourLink
import com.simplechat.app.ui.guide.PageGuide
import com.simplechat.app.ui.guide.TourChapter
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.userMessage
import com.simplechat.app.media.ActiveImageGenBar
import com.simplechat.app.media.ActiveVoiceCallBar
import com.simplechat.app.media.VisionDescriptions
import com.simplechat.app.medication.MedicationBanner
import com.simplechat.app.medication.MedicationNudge
import com.simplechat.app.memory.MemoryCheckInLaunch
import com.simplechat.app.memory.VoiceMemoryExtractor
import com.simplechat.app.notes.NoteDeleteUndoBatch
import com.simplechat.app.notes.PendingNoteProposal
import com.simplechat.app.notes.StickyNote
import com.simplechat.app.settings.assistant.SettingsTriggerParser
import com.simplechat.app.ui.LocalTabActive
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.VoiceInputEnabled
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.settings.ChatSlashSettingBanner
import com.simplechat.app.ui.settings.ChatTroubleshootBanner
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.zine.ZineArrivalBanner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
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
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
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
            var snoozedUntil by rememberSaveable { mutableStateOf(0L) }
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
                                submitting = vm.isSubmittingImage,
                                onConfirm = { vm.confirmPendingImageProposal(sticker.replyMessageId) },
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
                                            context.getString(R.string.memory_checkin_reply_prefill_topic, checkIn.topic)
                                        } else {
                                            context.getString(R.string.memory_checkin_reply_prefill)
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

            Box(Modifier.weight(1f, fill = false)) {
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
                    StickerPicker(
                        recent = recentStickers,
                        onCreate = onCreateSticker,
                        canPick = composer.loaded,
                        hasDraft = vm.isStreaming || typed.isNotBlank() ||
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
                        onToggleModelThinking = vm::setCurrentModelThinking,
                        offThinkingAsLow = vm.offThinkingAsLow,
                        conversationModelLocked = vm.conversationModelLocked,
                        canLockConversationModel = vm.currentConversationId != null,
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
            panel = panel,
            onPanelChange = onPanelChange,
            onOpenPanel = onOpenPanel,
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
            onSend = onSend,
        )

        Spacer(Modifier.size(8.dp))
    }
}

/**
 * 网页链接抓取横幅独立作用域：通过 `snapshotFlow` + `"://"` 快速前置判断 + 120ms 防抖提取链接，
 * 普通打字全程零重组、零正则扫描。
 */
@Composable
private fun rememberWebPageFetchBanner(
    vm: ChatViewModel,
    composer: ChatComposer,
    editId: String?,
    draftScope: CoroutineScope,
    httpClient: okhttp3.OkHttpClient,
    fetchingWebUrlState: MutableState<String?>,
    onAttachError: (String?) -> Unit,
    onPreview: (Attachment) -> Unit,
): (@Composable () -> Unit)? {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("web-page-import", android.content.Context.MODE_PRIVATE) }
    var allowProxy by remember { mutableStateOf(prefs.getBoolean("system-proxy", false)) }
    var attachedPages by remember(draftScope) { mutableStateOf(emptyMap<String, Attachment>()) }
    var dismissedFetchUrls by remember(draftScope) { mutableStateOf(emptySet<String>()) }
    var fetchingWebUrl by fetchingWebUrlState
    var draftWebUrls by remember(draftScope) { mutableStateOf<List<String>>(emptyList()) }

    LaunchedEffect(draftScope, composer) {
        snapshotFlow { splitDraft(composer.input.value).first }.collectLatest { text ->
            if (!text.contains("://")) {
                draftWebUrls = emptyList()
            } else {
                delay(120L)
                draftWebUrls = com.simplechat.app.data.WebPageExtractor.extractUrls(text)
            }
        }
    }

    val fetchingUrlInDraft = shouldKeepFetchingWebUrl(fetchingWebUrl, draftWebUrls)
    val pending = composer.pending.value
    LaunchedEffect(pending, draftWebUrls) {
        attachedPages = attachedPages.filter { (url, attachment) -> url in draftWebUrls && attachment in pending }
    }
    val activeFetchBannerUrl = activeWebFetchBannerUrl(fetchingWebUrl, draftWebUrls, dismissedFetchUrls + attachedPages.keys)
        ?: draftWebUrls.firstOrNull { it in attachedPages && it !in dismissedFetchUrls }

    LaunchedEffect(draftScope, fetchingWebUrl, fetchingUrlInDraft) {
        val url = fetchingWebUrl ?: return@LaunchedEffect
        if (!fetchingUrlInDraft) {
            fetchingWebUrl = null
            return@LaunchedEffect
        }
        val result = com.simplechat.app.data.WebPageExtractor.fetchAsAttachment(httpClient, url, allowProxy)
        if (fetchingWebUrl != url) return@LaunchedEffect
        fetchingWebUrl = null
        if (vm.currentConversationId.orEmpty() != composer.key ||
            composer.editing.value?.id != editId ||
            url !in com.simplechat.app.data.WebPageExtractor.extractUrls(composer.input.value)
        ) return@LaunchedEffect
        result.onSuccess { attachment ->
            composer.pending.value = composer.pending.value + attachment
            attachedPages = attachedPages + (url to attachment)
        }.onFailure { onAttachError(it.userMessage()) }
    }

    val bannerUrl = activeFetchBannerUrl ?: return null
    val attached = attachedPages[bannerUrl]
    return {
        WebPageFetchBanner(
            url = bannerUrl,
            allowProxy = allowProxy,
            onProxyChange = { allowProxy = it; prefs.edit().putBoolean("system-proxy", it).apply() },
            fetching = fetchingWebUrl == bannerUrl,
            attached = attached != null,
            onFetch = {
                if (attached != null) {
                    onPreview(attached)
                } else if (fetchingWebUrl == null && !vm.isSubmittingChatInput && composer.loaded) {
                    fetchingWebUrl = bannerUrl
                    onAttachError(null)
                }
            },
            onDismiss = {
                if (fetchingWebUrl == bannerUrl) fetchingWebUrl = null
                dismissedFetchUrls = dismissedFetchUrls + bannerUrl
            },
        )
    }
}

/**
 * 击键热路径隔离作用域：仅负责待发附件 / 贴纸与 [InputBar]。
 * 逐字输入时不会触发上方横幅与五个 [InputPanel] 重组。
 */
@Composable
private fun ChatInputBarSection(
    compact: Boolean,
    vm: ChatViewModel,
    composer: ChatComposer,
    panel: InputPanelState,
    onPanelChange: (InputPanelState) -> Unit,
    onOpenPanel: (InputPanelState) -> Unit,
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
    onSend: () -> Unit,
) {
    val offlineAsrState by offlineAsrManager.state.collectAsStateWithLifecycle()
    val offlineAsrPrefs by offlineAsrManager.preferences.collectAsStateWithLifecycle()

    val rawInput = composer.input.value
    val pending = composer.pending.value
    val editingMessage = composer.editing.value
    val (typedDraft, selectedSticker) = remember(rawInput) { splitDraft(rawInput) }

    val showSlashSetting = editingMessage == null &&
        pending.isEmpty() &&
        selectedSticker == null &&
        SettingsTriggerParser.shouldShowSlashBanner(typedDraft)
    SideEffect {
        onSlashSettingActiveChange(showSlashSetting)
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

    InputBar(
        modifier = Modifier.guideAnchor(GuideTarget.Composer),
        compact = compact,
        text = typedDraft,
        onTextChange = { nextText ->
            val (_, currentSticker) = splitDraft(composer.input.value)
            composer.input.value = withDraftSticker(nextText, currentSticker)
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
        onSend = onSend,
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

internal fun needsCompactChatComposer(
    landscape: Boolean,
    viewportHeight: Int,
    keyboardHeight: Int,
    headerHeight: Int,
    fullComposerHeight: Int,
): Boolean = landscape && keyboardHeight > 0 && viewportHeight - keyboardHeight - headerHeight < fullComposerHeight

/** demo `.toast` 的 `border-radius: 14px 16px 13px 17px`。 */
private val ToastShape = SketchShape(14.dp to 14.dp, 16.dp to 16.dp, 13.dp to 13.dp, 17.dp to 17.dp)

/** 自动消失的轻量成功气泡（如「已存入 N 条记忆」），无手动关闭按钮，5 秒后自动收起。 */
@Composable
private fun TransientBannerToast(message: String) {
    val ink = MaterialTheme.colorScheme.onSurface
    val paper = LocalChatColors.current.card
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .background(ink, ToastShape)
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 14.sp, lineHeight = 20.sp),
                color = paper,
            )
        }
    }
}

/**
 * 输入栏上方的提示条（demo `.toast`）：墨色底、纸色字、居中、宽度随内容。
 * 与 demo 的一闪而过不同，这里是错误 / 提醒，所以留一个 ✕ 由用户手动关掉。
 */
@Composable
private fun BannerBar(message: String, onDismiss: () -> Unit) = BannerBar(message, onDismiss) {}

@Composable
private fun BannerBar(message: String, onDismiss: () -> Unit, action: @Composable () -> Unit) {
    val ink = MaterialTheme.colorScheme.onSurface
    val paper = LocalChatColors.current.card
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .background(ink, ToastShape)
                .padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 14.sp, lineHeight = 20.sp),
                color = paper,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .padding(vertical = 4.dp),
            )
            action()
            Spacer(Modifier.size(4.dp))
            IconCircleButton(
                icon = AppIcons.Close,
                contentDescription = stringResource(R.string.chat_banner_close),
                onClick = onDismiss,
                size = 26.dp,
                iconSize = 14.dp,
                background = androidx.compose.ui.graphics.Color.Transparent,
                tint = paper.copy(alpha = 0.75f),
            )
        }
    }
}

/** 主动记忆轻触达通知点进聊天页后的轻量问候条。 */
@Composable
private fun MemoryCheckInBanner(
    checkIn: MemoryCheckInLaunch,
    onReply: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalChatColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp)
            .background(colors.capsuleSelected, ToastShape)
            .border(1.3.dp, MaterialTheme.colorScheme.primary, ToastShape)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = AppIcons.TabMemory,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            if (checkIn.topic.isNotBlank()) {
                Text(
                    text = checkIn.topic,
                    style = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.primary),
                    maxLines = 1,
                )
            }
            Text(
                text = checkIn.greeting.ifBlank { checkIn.content },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
            )
        }
        Box(
            modifier = Modifier
                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(10.dp))
                .clickable(onClick = onReply)
                .padding(horizontal = 9.dp, vertical = 5.dp),
        ) {
            Text(
                text = stringResource(R.string.memory_checkin_reply_btn),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onPrimary,
            )
        }
        IconCircleButton(
            icon = AppIcons.Close,
            contentDescription = stringResource(R.string.chat_banner_close),
            onClick = onDismiss,
            size = 24.dp,
            iconSize = 13.dp,
            background = Color.Transparent,
            tint = colors.processText,
        )
    }
}
