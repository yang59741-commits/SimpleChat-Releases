package com.simplechat.app.media

import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.simplechat.app.App
import com.simplechat.app.AppContainer
import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.AttachmentFiles
import com.simplechat.app.data.Res
import com.simplechat.app.ui.LocalBottomTabInset
import com.simplechat.app.ui.LocalImeSuppressed
import com.simplechat.app.ui.LocalTabActive
import com.simplechat.app.ui.bottomInsetPadding
import com.simplechat.app.ui.effectiveBottomInsetPx
import com.simplechat.app.ui.chat.AttachmentViewerDialog
import com.simplechat.app.ui.chat.ChatComposerAttachButton
import com.simplechat.app.ui.chat.ChipTextStyle
import com.simplechat.app.ui.chat.ComposerChip
import com.simplechat.app.ui.chat.ChatComposerSendButton
import com.simplechat.app.ui.chat.rememberAttachmentImage
import com.simplechat.app.ui.chat.requestBottomForMeasure
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.ComposerBottomFade
import com.simplechat.app.ui.common.CrayonImageWaiting
import com.simplechat.app.ui.common.CrayonReveal
import com.simplechat.app.ui.common.CrumpledTile
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.PillShape
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftShape
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.TopBarCircleButton
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.theme.LocalChatColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 预览图的最大高度：竖图不至于一张占满一屏，横图照样铺满整行。 */
private val PreviewMaxHeight = 400.dp

private data class ImageTurn(
    val id: String,
    val requestId: String,
    val user: Boolean,
    val text: String,
    val image: Attachment? = null,
    @StringRes val reference: Int? = null,
    val referenceImages: List<Attachment> = emptyList(),
    val failed: Boolean = false,
    val seconds: Int = 0,
    val options: ImageOptions = ImageOptions(),
    val vaultLabels: List<String> = emptyList(),
    val favorite: Boolean = false,
)

private fun ImageGeneration.turns(stopped: String, interrupted: String): List<ImageTurn> {
    val references = normalized().referenceImages
    val note = when {
        references.size != 1 -> null
        referenceSource == ImageReferenceSource.PREVIOUS -> R.string.imagegen_referenced_last
        else -> R.string.imagegen_referenced_selected
    }
    val user = ImageTurn(
        id = "$id-user",
        requestId = id,
        user = true,
        text = prompt,
        reference = note,
        referenceImages = references,
        options = options,
        vaultLabels = vaultLabels,
    )
    if (status == ImageGenerationStatus.RUNNING) return listOf(user)
    val text = when (status) {
        ImageGenerationStatus.STOPPED -> stopped
        ImageGenerationStatus.INTERRUPTED -> interrupted
        else -> error
    }
    return listOf(
        user,
        ImageTurn(
            id = id,
            requestId = id,
            user = false,
            text = text,
            image = image,
            failed = status == ImageGenerationStatus.FAILED,
            seconds = seconds,
            options = options,
            vaultLabels = vaultLabels,
            favorite = favorite,
        ),
    )
}

private fun ImageGeneration.imagePaths(): List<String> =
    listOfNotNull(image?.path, anchorImage?.path) + normalized().referenceImages.mapNotNull { it.path }

/** Explicit reference numbers are visible in the editor and may already appear in the user's prompt. */
internal fun additionalAnchorNumber(refs: List<Attachment>, anchor: Attachment?): Int? {
    if (anchor == null || refs.isEmpty() || refs.size >= ReferenceImages.MAX) return null
    if (refs.any { it == anchor || (it.path != null && it.path == anchor.path) }) return null
    return refs.size + 1
}

internal class ImageComposerDraft(
    prompt: String = "",
    references: List<Attachment> = emptyList(),
    keepReferences: Boolean = false,
    aspectPreset: ImageAspectPreset = ImageAspectPreset.AUTO,
    watermark: Boolean = true,
    transparent: Boolean = false,
    anchorImage: Attachment? = null,
) {
    val prompt = mutableStateOf(TextFieldValue(prompt, TextRange(prompt.length)))
    val references = mutableStateOf(references.filter { it.isImage }.take(ReferenceImages.MAX))
    val keep = mutableStateOf(keepReferences)
    val aspectPreset = mutableStateOf(aspectPreset)
    val watermark = mutableStateOf(watermark)
    val transparent = mutableStateOf(transparent)
    val anchorImage = mutableStateOf(anchorImage)
    val vaultCards = mutableStateOf<List<VaultCard>>(emptyList())
    var submissionError by mutableStateOf<String?>(null)
}

internal data class MediaPanelGeneratePayload(
    val prompt: String,
    val references: List<Attachment>,
    val options: ImageOptions = ImageOptions(),
    val anchorImage: Attachment? = null,
    val sketchNote: String = "",
    val vaultLabels: List<String> = emptyList(),
)

/**
 * 独立生图会话页（保留独立入口与抽屉「生图聊天」分组）：
 * - 画幅比例 / 去水印 / 原生透明贴纸 / 视觉记忆库（角色卡与画风卡）一键直选；
 * - 生成中不锁死草稿与画册翻阅；
 * - 支持轻点参考图角标秒插「图N」、红蜡笔圈改、一键做贴纸、夹进本周周刊与双列手账画册。
 */
@Composable
internal fun MediaPanel(
    draft: ImageComposerDraft,
    conversationId: String?,
    conversationTitle: String,
    conversationTitles: Map<String, String>,
    onImageGenerated: (Attachment) -> Unit,
    onClose: () -> Unit,
    onGenerateRequest: (MediaPanelGeneratePayload, () -> Unit) -> Unit,
    canGenerateRequest: Boolean,
    submitting: Boolean,
    onHistoryImagesDeleted: (Set<String>) -> Unit,
    onNewConversation: () -> Unit,
    onOpenConversation: (String) -> Unit,
    container: AppContainer = (LocalContext.current.applicationContext as App).container,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val controller = container.imageGenerationController
    val vaultStore = container.visualVaultStore
    val generationState by controller.state.collectAsState()
    val colors = LocalChatColors.current
    val history = remember(generationState.records, generationState.pendingRequests) {
        (generationState.records + generationState.pendingRequests).sortedBy { it.createdAt }
    }
    val historyReady = generationState.loaded
    val loading = generationState.loading
    val notifyHistoryImagesDeleted by rememberUpdatedState(onHistoryImagesDeleted)
    var deleting by remember { mutableStateOf<ImageGeneration?>(null) }
    val list = rememberLazyListState()
    val controlsHeight = remember { ControlsHeightState() }
    val bottomTabInset = LocalBottomTabInset.current
    val imeSuppressed = LocalImeSuppressed.current
    val navBarInsets = WindowInsets.navigationBars
    val imeInsets = WindowInsets.ime
    var prompt by draft.prompt
    var refs by draft.references
    var keep by draft.keep
    var aspectPreset by draft.aspectPreset
    var watermark by draft.watermark
    var transparent by draft.transparent
    var anchorImage by draft.anchorImage
    var selectedVaultCards by draft.vaultCards
    var showHistory by rememberSaveable { mutableStateOf(false) }
    var showVaultSheet by rememberSaveable { mutableStateOf(false) }
    var showRatioMenu by remember { mutableStateOf(false) }

    val visibleHistory = remember(history, conversationId) {
        if (conversationId == null) emptyList() else history.filter { it.sourceConversationId == conversationId }
    }
    val activeRequest = visibleHistory.lastOrNull { it.status == ImageGenerationStatus.RUNNING }
    val busy = activeRequest != null
    var revealRequestId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(activeRequest?.id) {
        val running = activeRequest?.id
        if (running != null) {
            revealRequestId = running
        } else if (revealRequestId != null) {
            delay(2600)
            revealRequestId = null
        }
    }
    val promptFocus = remember { FocusRequester() }
    var refocusPrompt by remember { mutableIntStateOf(0) }
    var notice by remember { mutableStateOf("") }
    var noticeError by remember { mutableStateOf(false) }
    var noticeTransient by remember { mutableStateOf(false) }
    var noticeToken by remember { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf<Attachment?>(null) }
    var viewing by remember { mutableStateOf<Pair<List<Attachment>, Attachment>?>(null) }
    var markupTarget by remember { mutableStateOf<Pair<ImageGeneration?, Attachment>?>(null) }
    var stickerTarget by remember { mutableStateOf<Pair<Attachment, String>?>(null) }
    var zineTarget by remember { mutableStateOf<Pair<Attachment, String>?>(null) }
    var vaultSaveTarget by remember { mutableStateOf<Pair<Attachment, String>?>(null) }
    var previewIndex by remember { mutableStateOf<Int?>(null) }
    var picking by remember { mutableStateOf(false) }
    var preparing by remember { mutableStateOf(false) }
    var referenceMenu by remember { mutableStateOf(false) }
    val attached = remember { mutableStateListOf<String>() }

    val stoppedText = stringResource(R.string.imagegen_stopped)
    val interruptedText = stringResource(R.string.imagegen_history_interrupted)
    val historyWriteText = stringResource(R.string.imagegen_history_write_failed)
    val historyCleanupText = stringResource(R.string.imagegen_history_cleanup_failed)
    val turns = visibleHistory.flatMap { it.turns(stoppedText, interruptedText) }
    val lastRecord = visibleHistory.lastOrNull { it.status == ImageGenerationStatus.SUCCEEDED && it.image != null }
    val lastResult = lastRecord?.image

    // 解除等待期整页锁死：生成期间允许翻看画册、准备下一轮参考图与提示词；仅阻止重复提交
    val canEditDraft = historyReady && !picking && !submitting && !preparing
    val canSubmit = canEditDraft && !busy && canGenerateRequest

    val failedText = stringResource(R.string.imagegen_failed)
    val failedNetworkText = stringResource(R.string.imagegen_failed_network)
    val sourceMissingText = stringResource(R.string.imagegen_source_missing)
    val saveTargetText = stringResource(R.string.imagegen_save_target_failed)
    val savedText = stringResource(R.string.imagegen_saved)
    val attachedText = stringResource(R.string.imagegen_attached)

    val defaultSuggestions = listOf(
        stringResource(R.string.imagegen_suggest_1),
        stringResource(R.string.imagegen_suggest_2),
        stringResource(R.string.imagegen_suggest_3),
    )
    var suggestions by remember { mutableStateOf(defaultSuggestions) }
    LaunchedEffect(Unit) {
        val dynamic = withContext(Dispatchers.IO) {
            buildList {
                val vault = vaultStore.read()
                val primaryChar = vault.characters.firstOrNull()
                if (primaryChar != null) {
                    add("画「${primaryChar.name}」在暖黄台灯下的窗边喝热可可，手账蜡笔水彩风")
                }
                val mem = try {
                    container.memoryStore.read()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                val recentTopic = if (mem?.enabled == true) {
                    mem.entries.maxByOrNull { it.updatedAt }?.topic?.trim()?.takeIf { it.length in 2..14 }
                } else {
                    null
                }
                if (recentTopic != null) {
                    add("把「$recentTopic」画成一张 3:4 手账拍立得插画，柔和纸面质感")
                }
                val zine = container.zineStore.read().latestIssue
                if (zine != null) {
                    add("为手账周刊《${zine.title.take(10)}》画一张温暖治愈的 4:3 封面插画")
                }
            }
        }
        suggestions = (dynamic + defaultSuggestions).distinct().take(3)
    }

    fun recordForImage(image: Attachment): ImageGeneration? =
        history.lastOrNull { it.image == image || (it.image?.path != null && it.image.path == image.path) }

    fun stop() { activeRequest?.let { controller.stop(it.id) } }
    fun close() { if (!submitting) onClose() }
    BackHandler(enabled = LocalTabActive.current) { close() }
    fun tell(text: String, error: Boolean = false, transient: Boolean = false) {
        notice = text
        noticeError = error
        noticeTransient = transient
        noticeToken++
    }
    LaunchedEffect(generationState.error) {
        generationState.error?.let { tell(it, error = true) }
    }
    LaunchedEffect(noticeToken) {
        if (noticeTransient && notice.isNotBlank()) {
            delay(4_000)
            notice = ""
        }
    }
    LaunchedEffect(refocusPrompt) {
        if (refocusPrompt > 0) {
            delay(120)
            runCatching { promptFocus.requestFocus() }
        }
    }
    LaunchedEffect(turns.size, busy) {
        val count = turns.size + if (busy) 1 else 0
        if (count > 0) list.animateScrollToItem(count - 1)
    }
    LaunchedEffect(list) {
        var previousPadding = list.layoutInfo.afterContentPadding
        var pinned = !list.canScrollForward
        // 等列表实际用上输入栏的新留白；在输入栏测量时滚动仍会使用旧留白。
        snapshotFlow { list.layoutInfo.afterContentPadding to list.canScrollForward }.collect { (padding, canScroll) ->
            if (padding > previousPadding && pinned && canScroll && !list.isScrollInProgress) {
                list.requestBottomForMeasure(list.layoutInfo.totalItemsCount - 1)
            } else {
                pinned = !canScroll
            }
            previousPadding = padding
        }
    }
    fun failure(error: Exception): String = when (error) {
        is AppTextException -> error.text.resolve()
        is IllegalStateException, is IllegalArgumentException -> error.message?.takeIf { it.isNotBlank() } ?: failedText
        else -> failedNetworkText
    }

    fun cited() = ReferenceImages.mentions(prompt.text)
    fun referenceRemovalWarning(): String? =
        if (cited()) Res.get(R.string.imagegen_reference_removed_cited) else null

    fun addReferences(images: List<Attachment>, lockAnchor: Attachment? = null) {
        if (images.isEmpty()) return
        val result = ReferenceImages.append(refs, images)
        refs = result.list
        if (result.added > 0 && lockAnchor != null && anchorImage == null) {
            anchorImage = lockAnchor
        }
        when {
            result.added == 0 -> tell(Res.get(R.string.imagegen_reference_full, ReferenceImages.MAX), error = true, transient = true)
            result.dropped > 0 ->
                tell(Res.get(R.string.imagegen_reference_trimmed, ReferenceImages.MAX, result.added), error = true, transient = true)
            else -> tell("")
        }
    }

    fun removeReference(index: Int) {
        if (!canEditDraft || index !in refs.indices) return
        val removed = refs[index]
        refs = refs.toMutableList().also { it.removeAt(index) }
        if (refs.isEmpty() || (anchorImage != null && anchorImage == removed)) {
            anchorImage = null
        }
        previewIndex = null
        val warning = referenceRemovalWarning()
        tell(warning.orEmpty(), error = warning != null, transient = warning != null)
    }

    fun moveReference(index: Int, by: Int) {
        if (!canEditDraft) return
        val moved = ReferenceImages.move(refs, index, by) ?: return
        refs = moved
        previewIndex = index + by
        if (cited()) tell(Res.get(R.string.imagegen_reference_reordered_cited), error = true, transient = true)
    }

    fun citeReference(index: Int) {
        if (index !in refs.indices) return
        val inserted = ReferenceImages.insertTag(
            text = prompt.text,
            selectionStart = prompt.selection.start,
            selectionEnd = prompt.selection.end,
            tag = Res.get(R.string.imagegen_reference_label, index + 1),
        )
        prompt = TextFieldValue(inserted.text, TextRange(inserted.cursor))
        previewIndex = null
        refocusPrompt++
    }

    fun setPrompt(text: String) { prompt = TextFieldValue(text, TextRange(text.length)) }

    fun toggleVaultCard(card: VaultCard) {
        if (selectedVaultCards.any { it.id == card.id }) {
            selectedVaultCards = selectedVaultCards.filterNot { it.id == card.id }
        } else {
            selectedVaultCards = selectedVaultCards + card
            tell(Res.get(R.string.vault_attached_toast, card.name), transient = true)
        }
    }

    val picker = rememberReferenceImagesPicker(
        enabled = canEditDraft,
        maxItems = ReferenceImages.MAX,
        onSelected = { addReferences(it) },
        onError = { tell(it, error = true) },
        onLoading = { picking = it },
    )

    val saveContract = remember {
        object : ActivityResultContracts.CreateDocument("image/png") {
            override fun createIntent(context: android.content.Context, input: String): android.content.Intent {
                val mime = when (input.substringAfterLast('.')) { "jpg" -> "image/jpeg"; "webp" -> "image/webp"; "gif" -> "image/gif"; else -> "image/png" }
                return super.createIntent(context, input).setType(mime)
            }
        }
    }
    val save = rememberLauncherForActivityResult(saveContract) { uri ->
        val image = saving
        if (uri != null && image != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val inline = AttachmentFiles.materialize(context, image)
                    check(inline.data.isNotEmpty()) { sourceMissingText }
                    context.contentResolver.openOutputStream(uri)?.use { it.write(Base64.decode(inline.data, Base64.DEFAULT)) }
                        ?: error(saveTargetText)
                }
                tell(savedText)
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) { tell(failure(error), error = true) }
        }
    }
    fun saveImage(image: Attachment) {
        saving = image
        val suffix = when (image.mime.lowercase()) {
            "image/jpeg", "image/jpg" -> "jpg"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            else -> "png"
        }
        save.launch("generated-${System.currentTimeMillis()}.$suffix")
    }
    fun attachImage(id: String, image: Attachment) {
        if (id in attached) return
        attached += id
        scope.launch {
            try {
                val inline = withContext(Dispatchers.IO) {
                    AttachmentFiles.materialize(context, image).also { check(it.data.isNotBlank()) { sourceMissingText } }
                }
                onImageGenerated(inline)
                tell(attachedText)
                onClose()
            } catch (cancel: CancellationException) {
                attached.remove(id)
                throw cancel
            } catch (error: Exception) {
                attached.remove(id)
                tell(failure(error), error = true)
            }
        }
    }
    fun reuseRequest(record: ImageGeneration) {
        val norm = record.normalized()
        setPrompt(norm.prompt)
        refs = norm.referenceImages.take(ReferenceImages.MAX)
        aspectPreset = norm.options.preset
        watermark = norm.options.watermark
        transparent = norm.options.transparent
        anchorImage = norm.anchorImage
        previewIndex = null
        tell("")
    }
    fun submitPayload(payload: MediaPanelGeneratePayload, onSubmitted: () -> Unit = {}) {
        if (!canSubmit) return
        onGenerateRequest(payload) {
            notice = ""
            onSubmitted()
        }
    }
    val nextOptions = ImageOptions.fromPreset(aspectPreset, watermark = watermark, transparent = transparent)
    val pricingModel by remember(container) {
        container.mediaConfigStore.flow.map { ImageOptions.pricingModel(it) }.catch { emit("") }
    }.collectAsState(initial = "")

    fun generate() {
        val rawPrompt = prompt.text.trim()
        if (rawPrompt.isBlank() || !canSubmit) return
        val currentRefs = refs
        val currentCards = selectedVaultCards
        val currentAnchor = anchorImage
        preparing = true
        scope.launch {
            try {
                val anchorNumber = additionalAnchorNumber(currentRefs, currentAnchor)
                val allRefs = currentRefs.toMutableList()
                if (anchorNumber != null && currentAnchor != null) allRefs += currentAnchor
                val vaultRanges = LinkedHashMap<String, IntRange>()
                // 素材卡的编号跟在显式参考图与锚点之后。
                for (card in currentCards) {
                    val room = (ReferenceImages.MAX - allRefs.size).coerceAtLeast(0)
                    if (room <= 0) break
                    val loaded = vaultStore.loadAttachments(card).take(room)
                    if (loaded.size != minOf(room, card.imageFiles.size)) {
                        tell(sourceMissingText, error = true)
                        return@launch
                    }
                    if (loaded.isNotEmpty()) {
                        val start = allRefs.size + 1
                        allRefs += loaded
                        vaultRanges[card.id] = start..allRefs.size
                    }
                }
                var finalPrompt = VisualVaultPrompt.compose(rawPrompt, currentCards, vaultRanges)
                if (anchorNumber != null) {
                    finalPrompt = "保持图${anchorNumber}的原始人物长相、构图与核心画风，并按以下指令修改：\n$finalPrompt"
                }
                submitPayload(
                    MediaPanelGeneratePayload(
                        prompt = finalPrompt,
                        references = allRefs.take(ReferenceImages.MAX),
                        options = nextOptions,
                        anchorImage = currentAnchor ?: currentRefs.firstOrNull(),
                        sketchNote = rawPrompt.take(36),
                        vaultLabels = currentCards.map { it.name },
                    ),
                ) {
                    if (prompt.text.trim() == rawPrompt) setPrompt("")
                    if (!keep && refs == currentRefs && anchorImage == currentAnchor) {
                        refs = emptyList()
                        anchorImage = null
                    }
                    previewIndex = null
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                tell(failure(error), error = true)
            } finally {
                preparing = false
            }
        }
    }
    fun redo(turnId: String) {
        val source = visibleHistory.firstOrNull { it.id == turnId }?.normalized() ?: return
        submitPayload(
            MediaPanelGeneratePayload(
                prompt = source.prompt,
                references = source.referenceImages,
                options = source.options,
                anchorImage = source.anchorImage,
                sketchNote = source.sketchNote,
                vaultLabels = source.vaultLabels,
            ),
        )
    }

    val explicitAndAnchorCount = additionalAnchorNumber(refs, anchorImage) ?: refs.size
    val totalPlannedRefs = (explicitAndAnchorCount + selectedVaultCards.sumOf { it.imageFiles.size }).coerceAtMost(ReferenceImages.MAX)
    val estimatedFen = ImageOptions.estimatedCostFen(totalPlannedRefs, options = nextOptions, model = pricingModel)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .paper(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .bottomInsetPadding {
                    effectiveBottomInsetPx(bottomTabInset, imeSuppressed, navBarInsets, imeInsets)
                }
                .widthIn(max = Space.ContentMaxWidth)
                .fillMaxSize(),
        ) {
            ConversationHeader(
                title = stringResource(R.string.attach_generate_image),
                onBack = ::close,
                action = {
                    TopBarCircleButton(
                        icon = AppIcons.StackedImages,
                        contentDescription = stringResource(R.string.imagegen_history_open),
                        onClick = { showHistory = true },
                        enabled = historyReady && !picking,
                    )
                    TopBarCircleButton(
                        icon = AppIcons.MessageSquarePlus,
                        contentDescription = stringResource(R.string.topbar_new_chat),
                        enabled = !picking && !submitting,
                        onClick = onNewConversation,
                    )
                },
            )

            if (!historyReady) {
                ConversationStatus(text = stringResource(if (loading) R.string.imagegen_history_loading else R.string.imagegen_history_read_failed), error = !loading)
                if (!loading) CapsuleButton(text = stringResource(R.string.action_retry), onClick = { controller.retryLoad() })
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = conversationTitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.processText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Text(
                        text = "· " + pluralStringResource(
                            R.plurals.imagegen_history_group_count, visibleHistory.size, visibleHistory.size,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.processText,
                        maxLines = 1,
                    )
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                if (turns.isEmpty() && !busy && historyReady) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .padding(rememberControlsPadding(PaddingValues(0.dp), controlsHeight)),
                    ) {
                        Column(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(horizontal = 16.dp)
                                .verticalScroll(rememberScrollState())
                                .padding(vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(20.dp),
                        ) {
                            ConversationEmpty(
                                icon = AppIcons.Image,
                                text = stringResource(R.string.imagegen_empty),
                            )
                            Text(
                                text = stringResource(R.string.imagegen_empty_hint, ReferenceImages.MAX),
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.processText,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 32.dp),
                            )
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                suggestions.forEach { text -> SuggestionChip(text) { setPrompt(text) } }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        state = list,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = rememberControlsPadding(
                            fixed = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 12.dp),
                            height = controlsHeight,
                        ),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        items(turns, key = { it.id }) { turn ->
                            val image = turn.image
                            when {
                                turn.user -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    ConversationMessage(user = true, text = turn.text) {
                                        if (turn.vaultLabels.isNotEmpty()) {
                                            ReferenceTag(turn.vaultLabels.joinToString(" ") { "#$it" })
                                        }
                                        if (turn.referenceImages.isNotEmpty()) {
                                            ReferenceTag(
                                                turn.reference?.let { stringResource(it) }
                                                    ?: stringResource(R.string.imagegen_referenced_many, turn.referenceImages.size),
                                            )
                                            ReferenceBubbleThumbs(
                                                images = turn.referenceImages,
                                                onOpen = { all, chosen -> viewing = all to chosen },
                                            )
                                        }
                                    }
                                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.End) {
                                        CapsuleButton(text = stringResource(R.string.imagegen_history_reuse), enabled = canEditDraft,
                                            onClick = {
                                                visibleHistory.firstOrNull { it.id == turn.requestId }?.let(::reuseRequest)
                                            })
                                        IconCircleButton(icon = AppIcons.Trash, contentDescription = stringResource(R.string.action_delete),
                                            enabled = canEditDraft, size = 40.dp,
                                            onClick = { deleting = history.firstOrNull { it.id == turn.requestId } })
                                    }
                                }

                                image != null -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    GeneratedImage(
                                        image = image,
                                        onOpen = {
                                            val currentImages = turns.mapNotNull { it.image }
                                            viewing = (if (image in currentImages) currentImages else listOf(image)) to image
                                        },
                                        reveal = turn.requestId == revealRequestId,
                                    )
                                    val metaText = buildString {
                                        if (image.width > 0 && image.height > 0) {
                                            append(stringResource(R.string.imagegen_meta, image.width, image.height, turn.seconds))
                                        } else {
                                            append(stringResource(R.string.imagegen_meta_time, turn.seconds))
                                        }
                                        if (turn.options.transparent) append(" · PNG")
                                    }
                                    Text(
                                        text = metaText,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.processText,
                                    )
                                    Row(modifier = Modifier.fillMaxWidth()) {
                                        val added = turn.id in attached
                                        ImageAction(
                                            icon = AppIcons.Edit,
                                            label = stringResource(R.string.markup_action),
                                            modifier = Modifier.weight(1f),
                                            enabled = canSubmit,
                                            onClick = {
                                                markupTarget = visibleHistory.firstOrNull { it.id == turn.requestId } to image
                                            },
                                        )
                                        ImageAction(
                                            icon = if (added) AppIcons.Check else AppIcons.PlusCircle,
                                            label = stringResource(if (added) R.string.imagegen_attach_done else R.string.imagegen_attach),
                                            modifier = Modifier.weight(1f),
                                            enabled = !added && !submitting,
                                            prominent = !added,
                                            onClick = { attachImage(turn.id, image) },
                                        )
                                        ImageAction(
                                            icon = AppIcons.Feather,
                                            label = stringResource(R.string.zine_clip_action),
                                            modifier = Modifier.weight(1f),
                                            enabled = canEditDraft,
                                            onClick = { zineTarget = image to (visibleHistory.firstOrNull { it.id == turn.requestId }?.prompt.orEmpty()) },
                                        )
                                        val referenced = image in refs
                                        ImageAction(
                                            icon = if (referenced) AppIcons.Check else AppIcons.Image,
                                            label = stringResource(if (referenced) R.string.imagegen_as_reference_added else R.string.imagegen_as_reference),
                                            modifier = Modifier.weight(1f),
                                            enabled = canEditDraft,
                                            onClick = {
                                                val rec = visibleHistory.firstOrNull { it.id == turn.requestId }
                                                when {
                                                    referenced -> tell(Res.get(R.string.imagegen_reference_duplicate), transient = true)
                                                    refs.size >= ReferenceImages.MAX ->
                                                        tell(Res.get(R.string.imagegen_reference_full, ReferenceImages.MAX), error = true, transient = true)
                                                    else -> {
                                                        refs = refs + image
                                                        if (anchorImage == null) anchorImage = rec?.anchorImage ?: image
                                                        tell(Res.get(R.string.imagegen_reference_added, refs.size), transient = true)
                                                    }
                                                }
                                            },
                                        )
                                        ImageAction(
                                            icon = AppIcons.Download,
                                            label = stringResource(R.string.imagegen_save),
                                            modifier = Modifier.weight(1f),
                                            enabled = canEditDraft,
                                            onClick = { saveImage(image) },
                                        )
                                    }
                                }

                                turn.failed -> CrumpledTile(
                                    message = turn.text,
                                    onRetry = if (canSubmit) ({ redo(turn.requestId) }) else null,
                                    play = turn.requestId == revealRequestId,
                                    modifier = Modifier.fillMaxWidth(0.64f).aspectRatio(1f),
                                )

                                else -> ConversationNote(
                                    text = turn.text,
                                    color = if (turn.failed) colors.danger else null,
                                )
                            }
                        }
                        if (activeRequest != null) item(key = "generating-${activeRequest.id}") {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                GeneratingTile(
                                    startedAt = activeRequest.createdAt,
                                    aspectRatio = activeRequest.options.placeholderAspectRatio,
                                    sketchNote = activeRequest.sketchNote.takeIf { it.isNotBlank() },
                                )
                                Text(
                                    text = stringResource(R.string.imagegen_waiting_hint),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.processText,
                                )
                            }
                        }
                    }
                }

                ComposerBottomFade(modifier = Modifier.align(Alignment.BottomCenter))
                // 在横屏或键盘压缩窗口时，工具区也可滚动，消息仍保有触摸滚动空间。
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        // 在测量期限制最大高度，避免用 BoxWithConstraints 触发整页每帧子组合。
                        .layout { measurable, constraints ->
                            val maxH = constraints.maxHeight
                            val cappedMaxH = if (maxH == Constraints.Infinity) {
                                maxH
                            } else {
                                val minus48 = maxH - 48.dp.roundToPx()
                                maxOf(minus48, maxH / 2).coerceIn(constraints.minHeight, maxH)
                            }
                            val placeable = measurable.measure(constraints.copy(maxHeight = cappedMaxH))
                            layout(placeable.width, placeable.height) {
                                placeable.placeRelative(0, 0)
                            }
                        }
                        .onSizeChanged { controlsHeight.px = it.height }
                        .verticalScroll(rememberScrollState(), reverseScrolling = true),
                ) {
                    if (submitting) {
                        ConversationStatus(text = stringResource(R.string.imagegen_submitting))
                    } else if (notice.isNotBlank()) {
                        ConversationStatus(text = notice, error = noticeError)
                    } else {
                        draft.submissionError?.let { ConversationStatus(text = it, error = true) }
                    }

                    // 极简画布选项小签行：画幅比例 / 去水印 / 原生透明贴纸 / 角色与画风素材卡 + 预估费用
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box {
                            OptionChip(
                                text = aspectPresetLabel(aspectPreset),
                                selected = aspectPreset != ImageAspectPreset.AUTO,
                                enabled = canEditDraft,
                                onClick = { showRatioMenu = true },
                            )
                            AppMenu(expanded = showRatioMenu, onDismissRequest = { showRatioMenu = false }) {
                                ImageAspectPreset.entries.forEach { preset ->
                                    AppMenuItem(
                                        label = aspectPresetLabel(preset),
                                        icon = if (preset == aspectPreset) AppIcons.Check else AppIcons.Image,
                                        onClick = {
                                            aspectPreset = preset
                                            showRatioMenu = false
                                        },
                                    )
                                }
                            }
                        }
                        OptionChip(
                            text = stringResource(if (watermark) R.string.imagegen_opt_watermark_on else R.string.imagegen_opt_watermark_off),
                            selected = !watermark,
                            enabled = canEditDraft,
                            onClick = { watermark = !watermark },
                        )
                        OptionChip(
                            text = stringResource(R.string.imagegen_opt_transparent),
                            selected = transparent,
                            enabled = canEditDraft,
                            onClick = { transparent = !transparent },
                        )
                        OptionChip(
                            text = stringResource(R.string.imagegen_opt_vault) +
                                if (selectedVaultCards.isNotEmpty()) " (${selectedVaultCards.size})" else "",
                            selected = selectedVaultCards.isNotEmpty(),
                            enabled = canEditDraft,
                            onClick = { showVaultSheet = true },
                        )
                        if (lastResult != null && refs.size < ReferenceImages.MAX && lastResult !in refs) {
                            OptionChip(
                                text = stringResource(R.string.imagegen_reference_last),
                                selected = false,
                                leadingIcon = AppIcons.StackedImages,
                                enabled = canEditDraft,
                                onClick = {
                                    refs = refs + lastResult
                                    if (anchorImage == null) anchorImage = lastRecord.anchorImage ?: lastResult
                                    tell(Res.get(R.string.imagegen_reference_added, refs.size), transient = true)
                                },
                            )
                        }
                        Text(
                            text = if (estimatedFen < 0) stringResource(R.string.image_cost_unknown)
                            else stringResource(R.string.imagegen_est_cost, estimatedFen / 100.0),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.processText,
                            modifier = Modifier.padding(start = 4.dp),
                        )
                    }

                    // 已挂载的素材卡与 Anchor 续改锚点轻提示条
                    if (selectedVaultCards.isNotEmpty() || anchorImage != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (anchorImage != null && refs.isNotEmpty()) {
                                OptionChip(
                                    text = stringResource(R.string.imagegen_anchor_badge) + " ✕",
                                    selected = true,
                                    enabled = canEditDraft,
                                    onClick = { anchorImage = null },
                                )
                            }
                            selectedVaultCards.forEach { card ->
                                OptionChip(
                                    text = "#${card.name} ✕",
                                    selected = true,
                                    enabled = canEditDraft,
                                    onClick = { selectedVaultCards = selectedVaultCards.filterNot { it.id == card.id } },
                                )
                            }
                        }
                    }

                    val promptHint = stringResource(
                        when (refs.size) {
                            0 -> R.string.imagegen_prompt_hint
                            1 -> R.string.imagegen_prompt_hint_one
                            else -> R.string.imagegen_prompt_hint_many
                        },
                    )
                    val referenceHeader: (@Composable ColumnScope.() -> Unit)? = if (refs.isEmpty()) null else {
                        {
                            ReferenceStrip(
                                images = refs,
                                keep = keep,
                                enabled = canEditDraft,
                                onKeepChange = { keep = it },
                                onOpen = { previewIndex = it },
                                onCite = ::citeReference,
                                onRemove = ::removeReference,
                                onAdd = { referenceMenu = true },
                            )
                        }
                    }
                    ConversationComposer(
                        value = prompt,
                        onValueChange = { prompt = it },
                        placeholder = promptHint,
                        focusRequester = promptFocus,
                        enabled = !submitting && !preparing,
                        header = referenceHeader,
                        leading = {
                            Box {
                                ChatComposerAttachButton(
                                    expanded = referenceMenu,
                                    contentDescription = stringResource(R.string.imagegen_reference_add),
                                    enabled = canEditDraft && refs.size < ReferenceImages.MAX,
                                    onClick = { referenceMenu = !referenceMenu },
                                )
                                AppMenu(expanded = referenceMenu, onDismissRequest = { referenceMenu = false }) {
                                    AppMenuItem(label = stringResource(R.string.vault_title), icon = AppIcons.Palette, onClick = { referenceMenu = false; if (canEditDraft) showVaultSheet = true })
                                    AppMenuItem(label = stringResource(R.string.attach_camera), icon = AppIcons.Camera, onClick = { referenceMenu = false; if (canEditDraft) picker.camera() })
                                    AppMenuItem(label = stringResource(R.string.imagegen_reference_gallery_multi), icon = AppIcons.Image, onClick = { referenceMenu = false; if (canEditDraft) picker.gallery() })
                                    AppMenuItem(label = stringResource(R.string.attach_file), icon = AppIcons.FileText, onClick = { referenceMenu = false; if (canEditDraft) picker.file() })
                                }
                            }
                        },
                        trailing = {
                            ChatComposerSendButton(
                                stopping = busy,
                                enabled = busy || (canSubmit && prompt.text.isNotBlank()),
                            ) {
                                if (busy) { stop(); tell(stoppedText) } else generate()
                            }
                        },
                    )

                    Spacer(Modifier.size(8.dp))
                }
            }
        }
    }

    if (showVaultSheet) {
        VisualVaultSheet(
            vaultStore = vaultStore,
            selectedCardIds = selectedVaultCards.mapTo(HashSet()) { it.id },
            onPickCard = { card -> toggleVaultCard(card) },
            onDismiss = { showVaultSheet = false },
        )
    }

    if (showHistory) {
        ImageConversationHistorySheet(
            vaultStore = vaultStore,
            records = history,
            conversationTitles = conversationTitles,
            currentConversationId = conversationId,
            canOpenConversation = !submitting && !picking,
            canUseReference = { canEditDraft && refs.size < ReferenceImages.MAX && it !in refs },
            canEditArchive = canEditDraft,
            canRedrawArchive = canSubmit,
            onOpenConversation = { id ->
                showHistory = false
                onOpenConversation(id)
            },
            onUseReference = { image ->
                showHistory = false
                val rec = recordForImage(image)
                addReferences(listOf(image), lockAnchor = rec?.anchorImage ?: image)
            },
            onPickVaultCard = { card ->
                showHistory = false
                toggleVaultCard(card)
            },
            onArchiveAction = { record, action ->
                when (action) {
                    ArchivedImageAction.Favorite -> scope.launch { controller.toggleFavorite(record.id) }
                    ArchivedImageAction.View -> {
                        showHistory = false
                        record.image?.let { img ->
                            val allArt = history.mapNotNull { it.image }
                            viewing = (if (img in allArt) allArt else listOf(img)) to img
                        }
                    }
                    ArchivedImageAction.CircleEdit -> {
                        showHistory = false
                        record.image?.let { img -> markupTarget = record to img }
                    }
                    ArchivedImageAction.ClipZine -> {
                        showHistory = false
                        record.image?.let { img -> zineTarget = img to record.prompt }
                    }
                    ArchivedImageAction.MintSticker -> {
                        showHistory = false
                        record.image?.let { img -> stickerTarget = img to record.prompt }
                    }
                    ArchivedImageAction.SaveVault -> {
                        showHistory = false
                        record.image?.let { img -> vaultSaveTarget = img to record.prompt }
                    }
                    ArchivedImageAction.Reuse -> {
                        showHistory = false
                        reuseRequest(record)
                    }
                    ArchivedImageAction.Redraw -> {
                        showHistory = false
                        val norm = record.normalized()
                        submitPayload(
                            MediaPanelGeneratePayload(
                                prompt = norm.prompt,
                                references = norm.referenceImages,
                                options = norm.options,
                                anchorImage = norm.anchorImage,
                                sketchNote = norm.sketchNote,
                                vaultLabels = norm.vaultLabels,
                            ),
                        )
                    }
                    ArchivedImageAction.Save -> {
                        showHistory = false
                        record.image?.let(::saveImage)
                    }
                    ArchivedImageAction.Attach -> {
                        showHistory = false
                        record.image?.let { attachImage(record.id, it) }
                    }
                    ArchivedImageAction.Delete -> {
                        showHistory = false
                        deleting = record
                    }
                }
            },
            onDismiss = { showHistory = false },
        )
    }

    deleting?.let { record ->
        AppConfirmDialog(
            title = stringResource(R.string.imagegen_history_delete),
            message = stringResource(R.string.imagegen_history_delete_hint),
            confirmText = stringResource(R.string.action_delete), destructive = true,
            onDismiss = { deleting = null },
            onConfirm = {
                deleting = null
                picking = true
                scope.launch {
                    try {
                        withContext(NonCancellable) {
                            val deletion = controller.delete(record.id)
                            attached.remove(record.id)
                            val retainedPaths = controller.state.value.records
                                .flatMap { it.imagePaths() }.toSet()
                            val removedPaths = record.imagePaths()
                                .filter { it.startsWith("image-history/") && it !in retainedPaths }.toSet()
                            if (anchorImage?.path in removedPaths) anchorImage = null
                            val warning = if (refs.any { it.path in removedPaths }) {
                                refs = refs.filterNot { it.path in removedPaths }
                                previewIndex = null
                                referenceRemovalWarning()
                            } else {
                                null
                            }
                            if (deletion.cleanupFailed) {
                                tell(listOfNotNull(historyCleanupText, warning).joinToString("\n"), error = true)
                            } else if (warning != null) {
                                tell(warning, error = true, transient = true)
                            }
                            if (removedPaths.isNotEmpty()) notifyHistoryImagesDeleted(removedPaths)
                        }
                    } catch (cancel: CancellationException) { throw cancel }
                    catch (_: Exception) { tell(historyWriteText, error = true) }
                    finally { picking = false }
                }
            },
        )
    }

    viewing?.let { (images, initial) ->
        AttachmentViewerDialog(
            images = images,
            initial = initial,
            onDismiss = { viewing = null },
            originalFor = { att -> recordForImage(att)?.comparisonOriginal() },
            isFavoriteFor = { att -> recordForImage(att)?.favorite == true },
            onToggleFavorite = { att ->
                recordForImage(att)?.let { rec -> scope.launch { controller.toggleFavorite(rec.id) } }
            },
            onCircleEdit = if (canSubmit) ({ att ->
                viewing = null
                markupTarget = recordForImage(att) to att
            }) else null,
            onUseAsReference = if (canEditDraft) ({ att ->
                viewing = null
                val rec = recordForImage(att)
                addReferences(listOf(att), lockAnchor = rec?.anchorImage ?: att)
            }) else null,
            onClipToZine = { att ->
                viewing = null
                zineTarget = att to recordForImage(att)?.prompt.orEmpty()
            },
            onMintSticker = { att ->
                viewing = null
                stickerTarget = att to recordForImage(att)?.prompt.orEmpty()
            },
            onSaveToVault = { att ->
                viewing = null
                vaultSaveTarget = att to recordForImage(att)?.prompt.orEmpty()
            },
            onSaveImage = { att ->
                viewing = null
                saveImage(att)
            },
        )
    }

    markupTarget?.let { (rec, img) ->
        CrayonMarkupEditorDialog(
            image = img,
            onDismiss = { markupTarget = null },
            onSubmit = { submission ->
                markupTarget = null
                val refsToSend = buildList {
                    add(img)
                    submission.annotatedAttachment?.let(::add)
                }
                submitPayload(
                    MediaPanelGeneratePayload(
                        prompt = submission.prompt,
                        references = refsToSend,
                        options = rec?.options ?: ImageOptions.fromPreset(aspectPreset, watermark = watermark, transparent = transparent),
                        anchorImage = rec?.anchorImage ?: img,
                        sketchNote = submission.prompt.substringAfterLast('：').take(32),
                        vaultLabels = rec?.vaultLabels.orEmpty(),
                    ),
                )
            },
        )
    }

    stickerTarget?.let { (img, hint) ->
        MintStickerDialog(
            image = img,
            defaultLabel = hint.take(8),
            onDismiss = { stickerTarget = null },
            onDone = { msg ->
                stickerTarget = null
                tell(msg, transient = true)
            },
        )
    }

    zineTarget?.let { (img, hint) ->
        ClipToZineDialog(
            image = img,
            defaultCaption = hint.take(20),
            onDismiss = { zineTarget = null },
            onDone = { msg ->
                zineTarget = null
                tell(msg, transient = true)
            },
        )
    }

    vaultSaveTarget?.let { (img, hint) ->
        SaveToVaultDialog(
            initialKind = VaultCardKind.STYLE,
            defaultName = hint.take(10),
            onDismiss = { vaultSaveTarget = null },
            onConfirm = { kind, name, note ->
                vaultSaveTarget = null
                scope.launch {
                    try {
                        val savedCard = vaultStore.saveCardFromAttachment(context, kind, name, note, img)
                        val resId = if (kind == VaultCardKind.CHARACTER) R.string.vault_saved_char else R.string.vault_saved_style
                        tell(Res.get(resId, savedCard.name), transient = true)
                    } catch (cancel: CancellationException) { throw cancel }
                    catch (error: Exception) { tell(failure(error), error = true) }
                }
            },
        )
    }

    previewIndex?.let { index ->
        ReferencePreviewDialog(
            images = refs,
            index = index,
            enabled = canEditDraft,
            onDismiss = { previewIndex = null },
            onCite = { citeReference(index) },
            onMove = { by -> moveReference(index, by) },
            onRemove = { removeReference(index) },
        )
    }
}

@Composable
private fun aspectPresetLabel(preset: ImageAspectPreset): String = stringResource(
    when (preset) {
        ImageAspectPreset.AUTO -> R.string.imagegen_ratio_auto
        ImageAspectPreset.SQUARE_1_1 -> R.string.imagegen_ratio_1_1
        ImageAspectPreset.PORTRAIT_3_4 -> R.string.imagegen_ratio_3_4
        ImageAspectPreset.WALLPAPER_9_16 -> R.string.imagegen_ratio_9_16
        ImageAspectPreset.LANDSCAPE_4_3 -> R.string.imagegen_ratio_4_3
        ImageAspectPreset.LANDSCAPE_16_9 -> R.string.imagegen_ratio_16_9
    },
)

@Composable
private fun OptionChip(
    text: String,
    selected: Boolean,
    enabled: Boolean,
    leadingIcon: ImageVector? = null,
    onClick: () -> Unit,
) {
    ComposerChip(on = selected, onClick = onClick, seed = 21, enabled = enabled) { ink ->
        if (leadingIcon != null) {
            Icon(leadingIcon, contentDescription = null, tint = ink, modifier = Modifier.size(15.dp))
        }
        Text(text = text, style = ChipTextStyle, color = ink, maxLines = 1)
    }
}

@Composable
private fun SuggestionChip(text: String, onClick: () -> Unit) {
    val colors = LocalChatColors.current
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .clip(PillShape)
            .background(colors.fieldBackground)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
    )
}

@Composable
private fun ImageAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    prominent: Boolean = false,
) {
    val colors = LocalChatColors.current
    val filled = enabled && prominent
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        IconCircleButton(
            icon = icon,
            contentDescription = label,
            onClick = onClick,
            size = 44.dp,
            iconSize = 20.dp,
            enabled = enabled,
            background = if (filled) MaterialTheme.colorScheme.primary else colors.fieldBackground,
            tint = if (filled) Color.White else null,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = when {
                !enabled -> colors.placeholder
                prominent -> MaterialTheme.colorScheme.primary
                else -> colors.processText
            },
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ReferenceTag(text: String) {
    val tint = LocalChatColors.current.onUserBubble.copy(alpha = 0.6f)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = AppIcons.Image,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = tint,
        )
    }
}

@Composable
private fun GeneratedImage(image: Attachment, onOpen: () -> Unit, reveal: Boolean = false) {
    val colors = LocalChatColors.current
    val bitmap = rememberAttachmentImage(image, 1024)
    val ratio = when {
        bitmap != null && bitmap.height > 0 -> bitmap.width.toFloat() / bitmap.height
        image.width > 0 && image.height > 0 -> image.width.toFloat() / image.height
        else -> 1f
    }.coerceIn(0.4f, 2.5f)
    CrayonReveal(play = reveal) {
        Box(
            modifier = Modifier
                .heightIn(max = PreviewMaxHeight)
                .aspectRatio(ratio)
                .clip(SoftShape)
                .background(colors.fieldBackground)
                .clickable(
                    enabled = bitmap != null,
                    onClickLabel = stringResource(R.string.imagegen_view),
                    onClick = onOpen,
                ),
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = stringResource(R.string.imagegen_image_a11y),
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
        }
    }
}

@Composable
private fun GeneratingTile(startedAt: Long, aspectRatio: Float = 1f, sketchNote: String? = null) {
    CrayonImageWaiting(
        startedAt = startedAt,
        sketchNote = sketchNote,
        modifier = Modifier
            .fillMaxWidth(0.72f)
            .heightIn(max = PreviewMaxHeight)
            .aspectRatio(aspectRatio.coerceIn(0.5f, 2.0f)),
    )
}

@Stable
private class ControlsHeightState {
    var px by mutableIntStateOf(0)
}

@Composable
private fun rememberControlsPadding(
    fixed: PaddingValues,
    height: ControlsHeightState,
): PaddingValues {
    val density = LocalDensity.current
    return remember(fixed, height, density) {
        object : PaddingValues by fixed {
            override fun calculateBottomPadding(): Dp =
                fixed.calculateBottomPadding() + with(density) { height.px.toDp() }
        }
    }
}
