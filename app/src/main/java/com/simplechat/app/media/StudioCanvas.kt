package com.simplechat.app.media

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.data.Res
import com.simplechat.app.ui.LocalBottomTabInset
import com.simplechat.app.ui.LocalImeSuppressed
import com.simplechat.app.ui.bottomInsetPadding
import com.simplechat.app.ui.chat.ChatComposerAttachButton
import com.simplechat.app.ui.chat.ChatComposerSendButton
import com.simplechat.app.ui.chat.needsCompactChatComposer
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.ComposerBottomFade
import com.simplechat.app.ui.common.CrumpledTile
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.effectiveBottomInsetPx
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@Composable
internal fun StudioPanelActions.StudioCanvas(
    painterAvatar: ImageBitmap?,
    studioLabel: String,
    list: LazyListState,
    promptFocus: FocusRequester,
    inspirationState: MutableState<List<StudioInspiration>>,
    personalState: MutableState<Boolean>,
    picker: ReferenceImagePicker,
    saves: StudioSaves,
    nextOptions: ImageOptions,
    pricingModel: String,
    transparencySupported: Boolean,
): Unit = with(ui) {
    var personalInspiration by personalState
    var inspirations by inspirationState
    val onContinueVariant = callbacks.onContinueVariant
    val isChatVersion = callbacks.isChatVersion
    val history = timeline.history
    val visibleHistory = timeline.visibleHistory
    val groups = timeline.groups
    val selection = timeline.selection
    val historyReady = timeline.historyReady
    val loading = timeline.loading
    val activeRequest = timeline.activeRequest
    val activeGroupIndex = timeline.activeGroupIndex
    val busy = activeRequest != null
    val topBarHeight = remember { LayoutPxState() }
    val controlsHeight = remember { LayoutPxState() }
    val bottomTabInset = LocalBottomTabInset.current
    val imeSuppressed = LocalImeSuppressed.current
    val navBarInsets = WindowInsets.navigationBars
    val imeInsets = WindowInsets.ime
    val stoppedText = stringResource(R.string.imagegen_stopped)
    val interruptedText = stringResource(R.string.imagegen_history_interrupted)
    val runningGroup = groups.getOrNull(activeGroupIndex)
    val lastRecord = groups.asReversed().asSequence().map(selection::current).firstOrNull {
        it.status == ImageGenerationStatus.SUCCEEDED && it.image != null
    }
    val lastResult = lastRecord?.image
    fun stop() { activeRequest?.let { controller.stop(it.id) } }
    fun close() { if (!submitting) callbacks.onClose() }
    val continuedText = stringResource(R.string.studio_continue_done)
    val totalPlannedRefs = plannedReferenceCount(refs, anchorImage, liveSelectedVaultCards)
    val estimatedFen = ImageOptions.estimatedCostFen(totalPlannedRefs, options = nextOptions, model = pricingModel)
    val toastText = when {
        submitting -> stringResource(R.string.imagegen_submitting)
        notice.isNotBlank() -> notice
        !draft.submissionError.isNullOrBlank() -> draft.submissionError.orEmpty()
        else -> ""
    }
    val toastError = when {
        submitting -> false
        notice.isNotBlank() -> noticeError
        !draft.submissionError.isNullOrBlank() -> true
        else -> false
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .paper(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Box(
            modifier = Modifier
                .bottomInsetPadding {
                    effectiveBottomInsetPx(bottomTabInset, imeSuppressed, navBarInsets, imeInsets)
                }
                .widthIn(max = Space.ContentMaxWidth)
                .fillMaxSize(),
        ) {
            // ── 中央画布 / 创作记录流（铺满全屏，顶部与底部留白随浮层自动适配）──
            when {
                !historyReady -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(rememberStudioPadding(PaddingValues(horizontal = 24.dp), topBarHeight, controlsHeight)),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                    ) {
                        ConversationStatus(
                            text = stringResource(if (loading) R.string.imagegen_history_loading else R.string.imagegen_history_read_failed),
                            error = !loading,
                        )
                        if (!loading) {
                            CapsuleButton(text = stringResource(R.string.action_retry), onClick = { controller.retryLoad() })
                        }
                    }
                }

                groups.isEmpty() && !busy -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(rememberStudioPadding(PaddingValues(0.dp), topBarHeight, controlsHeight)),
                    ) {
                        StudioEmptyState(
                            inspirations = inspirations.take(3),
                            onShuffle = { inspirations = inspirations.drop(1) + inspirations.take(1) },
                            personalInspiration = personalInspiration,
                            onPersonalChange = { enabled ->
                                personalInspiration = enabled
                                studioPrefs.edit().putBoolean(PrefKeyPersonalInspiration, enabled).apply()
                            },
                            canPick = canEditDraft,
                            onPickInspiration = { item ->
                                draft.appendInspiration(item)
                                canvasPanelOpen = false
                                refocusPrompt++
                            },
                            modifier = Modifier
                                .align(Alignment.Center)
                                .verticalScroll(rememberScrollState())
                                .padding(vertical = 12.dp),
                        )
                    }
                }

                else -> {
                    LazyColumn(
                        state = list,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = rememberStudioPadding(
                            fixed = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 14.dp),
                            top = topBarHeight,
                            bottom = controlsHeight,
                        ),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        groups.forEachIndexed { groupIndex, group ->
                            val isLatest = groupIndex == groups.lastIndex
                            val peeked = peekedGroupKey == group.key
                            val showActions = isLatest || peeked
                            val active = selection.current(group).normalized()
                            val activeIndex = group.variantIndex(active)
                            val referenceNote = studioReferenceNote(active)
                            item(key = "${group.key}-user") {
                                StudioUserTurnBubble(
                                    text = active.prompt,
                                    options = active.options,
                                    vaultLabels = active.vaultLabels,
                                    referenceNote = referenceNote?.let { stringResource(it) }
                                        ?: active.referenceImages.takeIf { it.size > 1 }?.let {
                                            stringResource(R.string.imagegen_referenced_many, it.size)
                                        },
                                    referenceImages = active.referenceImages,
                                    onOpenReferences = { all, chosen -> viewing = all to chosen },
                                    isLatest = isLatest,
                                    peeked = peeked,
                                    onTogglePeek = if (!isLatest) ({
                                        peekedGroupKey = if (peekedGroupKey == group.key) null else group.key
                                    }) else null,
                                )
                            }
                            item(key = "${group.key}-reply") {
                                val image = active.image
                                val selectVariant: (Int) -> Unit = { index ->
                                    group.variants.getOrNull(index)?.let { selection.select(group, it) }
                                }
                                var stripExpanded by rememberSaveable(group.key) { mutableStateOf(false) }
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (image != null) {
                                        StudioPolaroidCard(
                                            image = image,
                                            options = active.options,
                                            seconds = active.seconds,
                                            vaultLabels = active.vaultLabels,
                                            favorite = active.favorite,
                                            hasOriginal = active.comparisonOriginal() != null,
                                            reveal = active.id == revealRequestId,
                                            isLatest = isLatest,
                                            variantGroup = group,
                                            variantIndex = activeIndex,
                                            onVariantChange = selectVariant,
                                            onOpen = {
                                                val currentImages = groups.flatMap { it.variants }.mapNotNull { it.image }
                                                viewing = (if (image in currentImages) currentImages else listOf(image)) to image
                                            },
                                        )
                                        val latest = group.latest
                                        if (latest.image == null && latest.status != ImageGenerationStatus.RUNNING) {
                                            StudioRequestStatus(
                                                record = latest, version = group.variants.size, onStop = {},
                                                onRetry = if (canSubmit) ({ redo(latest) }) else null,
                                            )
                                        }
                                        val canContinue = onContinueVariant != null &&
                                            canRedrawInPlace(active, conversationId) &&
                                            !isChatVersion(active) &&
                                            active.status == ImageGenerationStatus.SUCCEEDED
                                        val added = active.id in attached
                                        val referenced = refs.referenceIndex(image) >= 0
                                        StudioArtworkActionRow(
                                            showActions = showActions,
                                            favorite = active.favorite,
                                            referenced = referenced,
                                            attachedToChat = added,
                                            canEditDraft = canEditDraft,
                                            canSubmit = canSubmit,
                                            submitting = submitting,
                                            onCircleEdit = { markupTarget = active to image },
                                            onRedraw = { redo(active) },
                                            onReuse = { reuseRequest(active) },
                                            onContinue = if (canContinue) ({
                                                onContinueVariant(active) { error ->
                                                    tell(error ?: continuedText, error = error != null, transient = true)
                                                }
                                            }) else null,
                                            onSave = { saves.saveImage(image) },
                                            onSaveAs = { saves.saveImageAs(image) },
                                            onToggleFavorite = {
                                                scope.launch { controller.toggleFavorite(active.id) }
                                            },
                                            onToggleReference = {
                                                if (referenced) {
                                                    val idx = refs.referenceIndex(image)
                                                    if (idx >= 0) removeReference(idx)
                                                } else if (refs.size >= ReferenceImages.MAX) {
                                                    tell(Res.get(R.string.imagegen_reference_full, ReferenceImages.MAX), error = true, transient = true)
                                                } else {
                                                    addReferences(listOf(image), lockAnchor = active.anchorImage ?: image)
                                                }
                                            },
                                            onAttachToChat = { attachImage(active.id, image) },
                                            onClipToZine = { zineTarget = image to active.prompt },
                                            onMintSticker = { stickerTarget = image to active.prompt },
                                            onSaveToVault = { vaultSaveTarget = image to active.prompt },
                                            onCopyPrompt = { copyPrompt(active.prompt) },
                                            onDelete = { deleting = active },
                                            variantGroup = group,
                                            variantIndex = activeIndex,
                                            onVariantChange = selectVariant,
                                            stripExpanded = stripExpanded,
                                            onToggleStrip = { stripExpanded = !stripExpanded },
                                        )
                                    } else {
                                        val running = active.status == ImageGenerationStatus.RUNNING
                                        if (running) {
                                            StudioGeneratingCard(
                                                startedAt = active.createdAt,
                                                aspectRatio = active.options.placeholderAspectRatio,
                                                sketchNote = active.sketchNote.takeIf { it.isNotBlank() },
                                            )
                                        } else if (active.status == ImageGenerationStatus.FAILED) {
                                            CrumpledTile(
                                                message = active.error,
                                                onRetry = if (canSubmit) ({ redo(active) }) else null,
                                                play = active.id == revealRequestId,
                                                modifier = Modifier.fillMaxWidth(0.68f).aspectRatio(1f),
                                            )
                                        } else {
                                            ConversationNote(text = when (active.status) {
                                                ImageGenerationStatus.STOPPED -> stoppedText
                                                ImageGenerationStatus.INTERRUPTED -> interruptedText
                                                else -> active.error
                                            })
                                        }
                                        StudioNoImageActionRow(
                                            showActions = !running && showActions,
                                            canEditDraft = canEditDraft,
                                            canSubmit = canSubmit,
                                            submitting = submitting,
                                            onRedraw = { redo(active) },
                                            onReuse = { reuseRequest(active) },
                                            onCopyPrompt = { copyPrompt(active.prompt) },
                                            onDelete = { deleting = active },
                                            variantGroup = group,
                                            variantIndex = activeIndex,
                                            onVariantChange = selectVariant,
                                            stripExpanded = stripExpanded,
                                            onToggleStrip = { stripExpanded = !stripExpanded },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 键盘挤占横屏高度时，和聊天页一样将顶栏与输入框并排。
            val windowSize = LocalWindowInfo.current.containerSize
            val density = LocalDensity.current
            val statusBars = WindowInsets.statusBars
            val wide = windowSize.width > windowSize.height && windowSize.width >= with(density) { 600.dp.roundToPx() }
            val viewportHeight = windowSize.height
            val sideBySide by remember(wide, viewportHeight, density, imeInsets, imeSuppressed) {
                derivedStateOf {
                    val imeHeight = if (imeSuppressed.suppressed) 0 else imeInsets.getBottom(density)
                    needsCompactChatComposer(wide, viewportHeight, imeHeight, topBarHeight.px, with(density) { 120.dp.roundToPx() })
                }
            }
            val headerWidth = if (sideBySide) 300.dp else 0.dp
            ImageStudioTopBar(
                painterAvatar = painterAvatar,
                studioLabel = studioLabel,
                costLabel = run {
                    val today = java.time.LocalDate.now()
                    val zone = java.time.ZoneId.systemDefault()
                    val costs = history.filter { it.status == ImageGenerationStatus.SUCCEEDED && it.estimatedCostFen > 0 }
                    fun costSince(day: java.time.LocalDate) = costs.filter { it.createdAt >= day.atStartOfDay(zone).toInstant().toEpochMilli() }.sumOf { it.estimatedCostFen.toLong() } / 100.0
                    stringResource(R.string.studio_spend, costSince(today), costSince(today.withDayOfMonth(1)))
                },
                artworkCount = visibleHistory.count { it.status == ImageGenerationStatus.SUCCEEDED },
                onBack = ::close,
                onOpenHistory = {
                    canvasPanelOpen = false
                    showHistory = true
                },
                onNewConversation = {
                    canvasPanelOpen = false
                    callbacks.onNewConversation()
                },
                historyEnabled = historyReady && !picking,
                newChatEnabled = !picking && !submitting,
                modifier = Modifier
                    .align(if (sideBySide) Alignment.TopStart else Alignment.TopCenter)
                    .then(if (sideBySide) Modifier.width(headerWidth) else Modifier)
                    .onSizeChanged { topBarHeight.px = it.height },
            )

            // ── 悬浮轻提示（不占底部流式高度，彻底消除输入栏上下跳动）──
            StudioFloatingToast(
                text = toastText,
                error = toastError,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = with(density) { controlsHeight.px.toDp() } + 8.dp),
            )

            ComposerBottomFade(modifier = Modifier.align(Alignment.BottomCenter).padding(start = headerWidth))

            // ── 底部创作台（可展开的画布面板 + 内含工具条的输入框）──
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = headerWidth)
                    .fillMaxWidth()
                    .studioControlsBelowHeader { if (sideBySide) statusBars.getTop(this) else topBarHeight.px }
                    .onSizeChanged { controlsHeight.px = it.height },
            ) {
                // 先给输入框留位，画幅面板在顶栏下方的剩余空间内独立滚动。
                Box(Modifier.weight(1f, fill = false)) {
                    StudioCanvasSettingsPanel(
                        visible = canvasPanelOpen,
                        watermarkHighlight = watermarkHighlight,
                        onHighlightFinished = { watermarkHighlight = 0 },
                        aspectPreset = aspectPreset,
                        watermark = watermark,
                        transparent = transparent,
                        enabled = canEditDraft,
                        onSelectAspect = { aspectPreset = it },
                        onWatermarkChange = this@StudioCanvas::updateWatermark,
                        onTransparentChange = { transparent = it },
                        transparencySupported = transparencySupported,
                    )
                }
                if (canvasPanelOpen) Spacer(Modifier.height(6.dp))

                // 写下一轮草稿时，停止操作留在状态条，避免点发送时误停或翻看旧图时找不到停止键。
                val showStopInComposer = busy && prompt.text.isBlank() && runningGroup?.variants?.size == 1
                if (activeRequest != null && runningGroup != null && !showStopInComposer) {
                    StudioRequestStatus(
                        record = activeRequest, version = runningGroup.variantIndex(activeRequest) + 1,
                        onStop = ::stop, onRetry = null,
                        onLocate = { scope.launch { list.animateScrollToItem(activeGroupIndex * 2 + 1) } },
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 3.dp),
                    )
                }
                val promptHint = stringResource(
                    when (refs.size) {
                        0 -> R.string.imagegen_prompt_hint
                        1 -> R.string.imagegen_prompt_hint_one
                        else -> R.string.imagegen_prompt_hint_many
                    },
                )
                val attachmentHeader: (@Composable ColumnScope.() -> Unit)? =
                    if (refs.isEmpty() && liveSelectedVaultCards.isEmpty()) null else {
                        {
                            ReferenceStrip(
                                images = refs,
                                keep = keep,
                                enabled = canEditDraft,
                                onKeepChange = { keep = it },
                                onOpen = { previewIndex = it },
                                onCite = this@StudioCanvas::citeReference,
                                onRemove = this@StudioCanvas::removeReference,
                                onAdd = { referenceMenu = true },
                                onClearAll = {
                                    refs = emptyList()
                                    anchorImage = null
                                    previewIndex = null
                                    referenceRemovalWarning()?.let { tell(it, error = true, transient = true) }
                                },
                                onReorder = { from, to ->
                                    refs = refs.toMutableList().apply { add(to, removeAt(from)) }
                                    if (cited()) tell(Res.get(R.string.imagegen_reference_reordered_cited), error = true, transient = true)
                                },
                                anchorLocked = anchorImage != null && refs.isNotEmpty(),
                                onUnlockAnchor = { anchorImage = null },
                                vaultCards = liveSelectedVaultCards,
                                onRemoveVaultCard = { card ->
                                    selectedVaultCards = selectedVaultCards.filterNot { it.id == card.id }
                                },
                            )
                        }
                    }

                val sendEnabled = when {
                    showStopInComposer -> true
                    busy -> false
                    else -> canSubmit && prompt.text.isNotBlank()
                }
                ConversationComposer(
                    modifier = Modifier
                        .guideAnchor(GuideTarget.StudioComposer)
                        .layout { measurable, constraints ->
                            // 横屏或参考图很多时仍需给画幅面板留出可滑动区域。
                            val reserve = if (canvasPanelOpen) minOf(96.dp.roundToPx(), constraints.maxHeight / 2) else 0
                            val field = measurable.measure(constraints.copy(maxHeight = constraints.maxHeight - reserve))
                            layout(field.width, field.height) { field.placeRelative(0, 0) }
                        },
                    value = prompt,
                    onValueChange = { prompt = it },
                    placeholder = if (busy && prompt.text.isBlank()) stringResource(R.string.imagegen_busy_draft_ready) else promptHint,
                    focusRequester = promptFocus,
                    onFocused = { canvasPanelOpen = false },
                    enabled = !submitting && !preparing,
                    header = attachmentHeader,
                    leading = {
                        Box(Modifier.guideAnchor(GuideTarget.StudioAttach)) {
                            ChatComposerAttachButton(
                                expanded = referenceMenu,
                                contentDescription = stringResource(R.string.imagegen_reference_add),
                                enabled = canEditDraft && refs.size < ReferenceImages.MAX,
                                onClick = {
                                    canvasPanelOpen = false
                                    referenceMenu = !referenceMenu
                                },
                            )
                            AppMenu(expanded = referenceMenu, onDismissRequest = { referenceMenu = false }) {
                                AppMenuItem(
                                    label = stringResource(R.string.imagegen_reference_gallery_multi),
                                    icon = AppIcons.Image,
                                    onClick = { referenceMenu = false; if (canEditDraft) picker.gallery() },
                                )
                                AppMenuItem(
                                    label = stringResource(R.string.attach_camera),
                                    icon = AppIcons.Camera,
                                    onClick = { referenceMenu = false; if (canEditDraft) picker.camera() },
                                )
                                AppMenuItem(
                                    label = stringResource(R.string.attach_file),
                                    icon = AppIcons.FileText,
                                    onClick = { referenceMenu = false; if (canEditDraft) picker.file() },
                                )
                            }
                        }
                    },
                    toolbar = {
                        StudioComposerToolbar(
                            lastReference = lastResult,
                            aspectPreset = aspectPreset,
                            watermark = watermark,
                            transparent = transparent,
                            canvasPanelOpen = canvasPanelOpen,
                            vaultCount = liveSelectedVaultCards.size,
                            showLastReference = lastResult != null && refs.referenceIndex(lastResult) < 0 &&
                                plannedReferenceCount(refs + lastResult, anchorImage ?: lastRecord.anchorImage ?: lastResult, liveSelectedVaultCards) <= ReferenceImages.MAX,
                            estimatedFen = estimatedFen,
                            enabled = canEditDraft,
                            onToggleCanvasPanel = { canvasPanelOpen = !canvasPanelOpen },
                            onOpenVault = {
                                canvasPanelOpen = false
                                showVaultSheet = true
                            },
                            onAttachLastReference = {
                                lastResult?.let { prev ->
                                    addReferences(listOf(prev), lockAnchor = lastRecord.anchorImage ?: prev)
                                }
                            },
                        )
                    },
                    trailing = {
                        ChatComposerSendButton(
                            stopping = showStopInComposer,
                            enabled = sendEnabled,
                        ) {
                            if (showStopInComposer) {
                                stop()
                                tell(stoppedText, transient = true)
                            } else {
                                generate(nextOptions)
                            }
                        }
                    },
                )

                Spacer(Modifier.size(10.dp))
            }
        }
    }
}

@Stable
private class LayoutPxState {
    var px by mutableIntStateOf(0)
}

@Composable
private fun rememberStudioPadding(
    fixed: PaddingValues,
    top: LayoutPxState,
    bottom: LayoutPxState,
): PaddingValues {
    val density = LocalDensity.current
    return remember(fixed, top, bottom, density) {
        object : PaddingValues by fixed {
            override fun calculateTopPadding(): Dp =
                fixed.calculateTopPadding() + with(density) { top.px.toDp() }

            override fun calculateBottomPadding(): Dp =
                fixed.calculateBottomPadding() + with(density) { bottom.px.toDp() }
        }
    }
}
