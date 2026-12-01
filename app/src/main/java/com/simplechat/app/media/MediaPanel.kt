package com.simplechat.app.media

import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.AttachmentFiles
import com.simplechat.app.data.Res
import com.simplechat.app.ui.chat.AttachmentViewerDialog
import com.simplechat.app.ui.chat.rememberAttachmentImage
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.CrayonImageWaiting
import com.simplechat.app.ui.common.CrayonReveal
import com.simplechat.app.ui.common.CrumpledTile
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.rememberThinkingColors
import com.simplechat.app.ui.common.textShimmer
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.PillShape
import com.simplechat.app.ui.common.SoftShape
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.ProcessTextStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 预览图的最大高度：竖图不至于一张占满一屏，横图照样铺满整行。 */
private val PreviewMaxHeight = 400.dp

/**
 * 一轮对话：用户的描述，或一张生成结果，或一条失败说明。
 *
 * - [referenceImages]：这轮用了哪几张参考图，显示在用户气泡里；
 * - [reference]：只有一张时的说明文案（资源）；多张时为 null，改显示「参考了 N 张图」；
 * - [failed]：失败说明用警示色的过程文字，而不是像一条正常回复。
 */
private data class ImageTurn(
    val id: String,
    val requestId: String,
    val user: Boolean,
    val text: String,
    val image: Attachment? = null,
    @StringRes val reference: Int? = null,
    val referenceImages: List<Attachment> = emptyList(),
    val failed: Boolean = false,
    /** 生成结果这一轮用了几秒；其他类型的轮次为 0。 */
    val seconds: Int = 0,
)

private fun ImageGeneration.turns(stopped: String, interrupted: String): List<ImageTurn> {
    val references = normalized().referenceImages
    // 老记录只有一张：沿用「参考了上一张图 / 附件图」的说法；多张统一说张数
    val note = when {
        references.size != 1 -> null
        referenceSource == ImageReferenceSource.PREVIOUS -> R.string.imagegen_referenced_last
        else -> R.string.imagegen_referenced_selected
    }
    val user = ImageTurn("$id-user", id, user = true, text = prompt,
        reference = note, referenceImages = references)
    if (status == ImageGenerationStatus.RUNNING) return listOf(user)
    val text = when (status) {
        ImageGenerationStatus.STOPPED -> stopped
        ImageGenerationStatus.INTERRUPTED -> interrupted
        else -> error
    }
    return listOf(user, ImageTurn(id, id, user = false, text = text, image = image,
        failed = status == ImageGenerationStatus.FAILED, seconds = seconds))
}

private fun ImageGeneration.imagePaths(): List<String> =
    listOfNotNull(image?.path) + normalized().referenceImages.mapNotNull { it.path }

internal class ImageComposerDraft(
    prompt: String = "",
    references: List<Attachment> = emptyList(),
    keepReferences: Boolean = false,
) {
    val prompt = mutableStateOf(TextFieldValue(prompt, TextRange(prompt.length)))
    val references = mutableStateOf(references.filter { it.isImage }.take(ReferenceImages.MAX))
    val keep = mutableStateOf(keepReferences)
    var submissionError by mutableStateOf<String?>(null)
}

/**
 * 生成图片：一问一图的小会话页（附件面板「生成图片」进入）。
 *
 * 外形与主对话页一致（见 ConversationChrome）：用户描述用气泡，生成结果直接铺开，
 * 下面跟「保存图片」「加入聊天」两个胶囊；点图片整屏查看。
 * 生成中先占一块会呼吸的方形底，图出来后原位替换。
 *
 * 参考图（最多 [ReferenceImages.MAX] 张）放在输入卡顶部的参考图条里：顺序即「图1」「图2」…，
 * 描述里可以直接这样指代；发送后默认清空，打开「发送后保留」则带到本会话的下一次。
 */
@Composable
internal fun MediaPanel(
    draft: ImageComposerDraft,
    conversationId: String?,
    conversationTitle: String,
    conversationTitles: Map<String, String>,
    onImageGenerated: (Attachment) -> Unit,
    onClose: () -> Unit,
    onGenerateRequest: (String, List<Attachment>, () -> Unit) -> Unit,
    canGenerateRequest: Boolean,
    submitting: Boolean,
    onHistoryImagesDeleted: (Set<String>) -> Unit,
    onNewConversation: () -> Unit,
    onOpenConversation: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val controller = remember { (context.applicationContext as App).container.imageGenerationController }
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
    var prompt by draft.prompt
    var refs by draft.references
    var keep by draft.keep
    var showHistory by rememberSaveable { mutableStateOf(false) }
    val visibleHistory = remember(history, conversationId) {
        if (conversationId == null) emptyList() else history.filter { it.sourceConversationId == conversationId }
    }
    val activeRequest = visibleHistory.lastOrNull { it.status == ImageGenerationStatus.RUNNING }
    val busy = activeRequest != null
    // 刚画完的那一张播一次「斜向揭开 + 小星星」：记住最近一个进行中的请求，
    // 它的结果出现后播完就清掉 —— 列表滚出去再滚回来不会重播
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
    // 提示默认一直挂着直到下一个动作；参考图增删这类「顺手说一句」的提示几秒后自己收掉
    var noticeTransient by remember { mutableStateOf(false) }
    var noticeToken by remember { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf<Attachment?>(null) }
    var viewing by remember { mutableStateOf<Attachment?>(null) }
    var previewIndex by remember { mutableStateOf<Int?>(null) }
    var picking by remember { mutableStateOf(false) }
    var referenceMenu by remember { mutableStateOf(false) }
    // 已经加入过聊天附件的那几轮：同一张图不该被加两次
    val attached = remember { mutableStateListOf<String>() }
    val stoppedText = stringResource(R.string.imagegen_stopped)
    val interruptedText = stringResource(R.string.imagegen_history_interrupted)
    val historyWriteText = stringResource(R.string.imagegen_history_write_failed)
    val historyCleanupText = stringResource(R.string.imagegen_history_cleanup_failed)
    val turns = visibleHistory.flatMap { it.turns(stoppedText, interruptedText) }
    // 「上一张」：这一轮对话里最近生成的那张
    val lastResult = turns.lastOrNull { it.image != null }?.image
    val editable = historyReady && !busy && !picking && !submitting
    val canSubmit = editable && canGenerateRequest

    val failedText = stringResource(R.string.imagegen_failed)
    val failedNetworkText = stringResource(R.string.imagegen_failed_network)
    val sourceMissingText = stringResource(R.string.imagegen_source_missing)
    val saveTargetText = stringResource(R.string.imagegen_save_target_failed)
    val savedText = stringResource(R.string.imagegen_saved)
    val attachedText = stringResource(R.string.imagegen_attached)
    val suggestions = listOf(
        stringResource(R.string.imagegen_suggest_1),
        stringResource(R.string.imagegen_suggest_2),
        stringResource(R.string.imagegen_suggest_3),
    )

    fun stop() { activeRequest?.let { controller.stop(it.id) } }
    fun close() { if (!submitting) onClose() }
    BackHandler { close() }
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
    // 引用图N、关掉预览之后：焦点还给输入框（光标、键盘一起回来），接着往下写
    LaunchedEffect(refocusPrompt) {
        if (refocusPrompt > 0) {
            delay(120)
            runCatching { promptFocus.requestFocus() }
        }
    }
    // 生成中那块占位也是列表里的一项：滚到它，而不是滚到它上面那条
    LaunchedEffect(turns.size, busy) {
        val count = turns.size + if (busy) 1 else 0
        if (count > 0) list.animateScrollToItem(count - 1)
    }
    fun failure(error: Exception): String = when (error) {
        // MediaApi / MediaConfig 抛的带资源 ID 的报错：按当前界面语言落成文字
        is AppTextException -> error.text.resolve()
        is IllegalStateException, is IllegalArgumentException -> error.message?.takeIf { it.isNotBlank() } ?: failedText
        else -> failedNetworkText
    }

    /** 描述里已经写了「图N」时，调序 / 移除会让它们指到别的图上 —— 提醒一句，不替用户改。 */
    fun cited() = ReferenceImages.mentions(prompt.text)
    fun referenceRemovalWarning(): String? =
        if (cited()) Res.get(R.string.imagegen_reference_removed_cited) else null
    /** 把 [images] 接在参考图条后面：放不下的不挤掉已有的，并说明这次实际加了几张。 */
    fun addReferences(images: List<Attachment>) {
        if (images.isEmpty()) return
        val result = ReferenceImages.append(refs, images)
        refs = result.list
        when {
            result.added == 0 -> tell(Res.get(R.string.imagegen_reference_full, ReferenceImages.MAX), error = true, transient = true)
            result.dropped > 0 ->
                tell(Res.get(R.string.imagegen_reference_trimmed, ReferenceImages.MAX, result.added), error = true, transient = true)
            else -> tell("")
        }
    }
    fun removeReference(index: Int) {
        if (!editable || index !in refs.indices) return
        refs = refs.toMutableList().also { it.removeAt(index) }
        previewIndex = null
        val warning = referenceRemovalWarning()
        tell(warning.orEmpty(), error = warning != null, transient = warning != null)
    }
    fun moveReference(index: Int, by: Int) {
        if (!editable) return
        val moved = ReferenceImages.move(refs, index, by) ?: return
        refs = moved
        previewIndex = index + by
        if (cited()) tell(Res.get(R.string.imagegen_reference_reordered_cited), error = true, transient = true)
    }
    /** 在描述的光标处写上「图N」。预览弹窗里点「引用」走这里。 */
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
    val picker = rememberReferenceImagesPicker(
        enabled = editable,
        maxItems = ReferenceImages.MAX,
        onSelected = ::addReferences,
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
                // Chat deletion owns its attachments; pass an inline copy.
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
    fun reuseRequest(text: String, images: List<Attachment>) {
        setPrompt(text)
        refs = images.take(ReferenceImages.MAX)
        previewIndex = null
        tell("")
    }
    fun submit(text: String, images: List<Attachment>, onSubmitted: () -> Unit = {}) {
        if (!canSubmit) return
        onGenerateRequest(text, images) {
            notice = ""
            onSubmitted()
        }
    }
    fun generate() {
        if (prompt.text.isBlank()) return
        submit(prompt.text.trim(), refs) {
            setPrompt("")
            // 开启「发送后保留」才把本次参考图带到本会话的下一次。
            if (!keep) refs = emptyList()
            previewIndex = null
        }
    }
    /** 重画只取这次请求的原始描述与参考图。 */
    fun redo(turnId: String) {
        val source = visibleHistory.firstOrNull { it.id == turnId }?.normalized() ?: return
        submit(source.prompt, source.referenceImages)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .paper(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .navigationBarsPadding()
                .imePadding()
                .widthIn(max = Space.ContentMaxWidth)
                .fillMaxSize(),
        ) {
            ConversationHeader(
                title = stringResource(R.string.attach_generate_image),
                onBack = ::close,
                // 与主对话页顶栏同一个图标、同一个说法 —— 同一个动作
                action = {
                    ConversationHeaderAction(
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
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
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
                    CapsuleButton(text = stringResource(R.string.imagegen_history_open), enabled = !picking,
                        onClick = { showHistory = true })
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                if (turns.isEmpty() && !busy && historyReady) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 16.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(22.dp),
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
                        // 灵感词条：点一下把整句填进输入框，不直接发送，用户还能改
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            suggestions.forEach { text -> SuggestionChip(text) { setPrompt(text) } }
                        }
                    }
                } else {
                    LazyColumn(
                        state = list,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        items(turns, key = { it.id }) { turn ->
                            val image = turn.image
                            when {
                                turn.user -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    ConversationMessage(user = true, text = turn.text) {
                                        if (turn.referenceImages.isNotEmpty()) {
                                            ReferenceTag(
                                                turn.reference?.let { stringResource(it) }
                                                    ?: stringResource(R.string.imagegen_referenced_many, turn.referenceImages.size),
                                            )
                                            ReferenceBubbleThumbs(turn.referenceImages)
                                        }
                                    }
                                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.End) {
                                        CapsuleButton(text = stringResource(R.string.imagegen_history_reuse), enabled = editable,
                                            onClick = { reuseRequest(turn.text, turn.referenceImages) })
                                        IconCircleButton(icon = AppIcons.Trash, contentDescription = stringResource(R.string.action_delete),
                                            enabled = editable, size = 40.dp,
                                            onClick = { deleting = history.firstOrNull { it.id == turn.requestId } })
                                    }
                                }

                                image != null -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    GeneratedImage(image = image, onOpen = { viewing = image }, reveal = turn.requestId == revealRequestId)
                                    Text(
                                        text = if (image.width > 0 && image.height > 0) {
                                            stringResource(R.string.imagegen_meta, image.width, image.height, turn.seconds)
                                        } else {
                                            stringResource(R.string.imagegen_meta_time, turn.seconds)
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.processText,
                                    )
                                    Row(modifier = Modifier.fillMaxWidth()) {
                                        val added = turn.id in attached
                                        ImageAction(
                                            icon = AppIcons.Download,
                                            label = stringResource(R.string.imagegen_save),
                                            modifier = Modifier.weight(1f),
                                            enabled = editable,
                                            onClick = { saveImage(image) },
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
                                            icon = AppIcons.Refresh,
                                            label = stringResource(R.string.imagegen_redo),
                                            modifier = Modifier.weight(1f),
                                            enabled = canSubmit,
                                            onClick = { redo(turn.id) },
                                        )
                                        val referenced = image in refs
                                        ImageAction(
                                            icon = if (referenced) AppIcons.Check else AppIcons.Image,
                                            label = stringResource(if (referenced) R.string.imagegen_as_reference_added else R.string.imagegen_as_reference),
                                            modifier = Modifier.weight(1f),
                                            enabled = !busy && !picking,
                                            onClick = {
                                                when {
                                                    referenced -> tell(Res.get(R.string.imagegen_reference_duplicate), transient = true)
                                                    refs.size >= ReferenceImages.MAX ->
                                                        tell(Res.get(R.string.imagegen_reference_full, ReferenceImages.MAX), error = true, transient = true)
                                                    else -> {
                                                        refs = refs + image
                                                        tell(Res.get(R.string.imagegen_reference_added, refs.size), transient = true)
                                                    }
                                                }
                                            },
                                        )
                                    }
                                }

                                // demo `.img.fail`：没画出来就是一张皱纸 + 原因 + 重新生成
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
                                GeneratingTile(activeRequest.createdAt)
                                Text(
                                    text = stringResource(R.string.imagegen_waiting_hint),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.processText,
                                )
                            }
                        }
                    }
                }
            }

            if (submitting) {
                ConversationStatus(text = stringResource(R.string.imagegen_submitting))
            } else if (notice.isNotBlank()) {
                ConversationStatus(text = notice, error = noticeError)
            } else {
                draft.submissionError?.let { ConversationStatus(text = it, error = true) }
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
                        enabled = editable,
                         onKeepChange = { keep = it },
                        onOpen = { previewIndex = it },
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
                enabled = !submitting,
                header = referenceHeader,
            ) {
                Box {
                    IconCircleButton(icon = AppIcons.PlusCircle, contentDescription = stringResource(R.string.imagegen_reference_add),
                        size = 40.dp, enabled = editable && refs.size < ReferenceImages.MAX, onClick = { referenceMenu = true })
                    AppMenu(expanded = referenceMenu, onDismissRequest = { referenceMenu = false }) {
                        AppMenuItem(label = stringResource(R.string.attach_camera), icon = AppIcons.Camera, onClick = { referenceMenu = false; if (editable) picker.camera() })
                        AppMenuItem(label = stringResource(R.string.imagegen_reference_gallery_multi), icon = AppIcons.Image, onClick = { referenceMenu = false; if (editable) picker.gallery() })
                        AppMenuItem(label = stringResource(R.string.attach_file), icon = AppIcons.FileText, onClick = { referenceMenu = false; if (editable) picker.file() })
                    }
                }
                // 上一张：一点就把刚生成的那张接到参考图后面，不用先保存再重新选
                if (lastResult != null && refs.size < ReferenceImages.MAX && lastResult !in refs) {
                    CapsuleButton(
                        text = stringResource(R.string.imagegen_reference_last),
                        leadingIcon = AppIcons.StackedImages,
                        enabled = editable,
                        onClick = {
                            refs = refs + lastResult
                            tell(Res.get(R.string.imagegen_reference_added, refs.size), transient = true)
                        },
                        modifier = Modifier.height(ActionSize),
                    )
                }
                Spacer(Modifier.weight(1f))
                ConversationAction(
                    icon = if (busy) AppIcons.Stop else AppIcons.ArrowUp,
                    label = stringResource(if (busy) R.string.input_stop else R.string.input_send),
                    enabled = busy || (canSubmit && prompt.text.isNotBlank()),
                ) {
                    if (busy) { stop(); tell(stoppedText) } else generate()
                }
            }

            Spacer(Modifier.size(8.dp))
        }
    }

    if (showHistory) {
        ImageConversationHistorySheet(
            records = history,
            conversationTitles = conversationTitles,
            currentConversationId = conversationId,
            canOpenConversation = !submitting && !picking,
            canUseReference = { editable && refs.size < ReferenceImages.MAX && it !in refs },
            canEditArchive = editable,
            canRedrawArchive = canSubmit,
            onOpenConversation = { id ->
                showHistory = false
                onOpenConversation(id)
            },
            onUseReference = { image ->
                showHistory = false
                addReferences(listOf(image))
            },
            onArchiveAction = { record, action ->
                showHistory = false
                when (action) {
                    ArchivedImageAction.View -> viewing = record.image
                    ArchivedImageAction.Reuse -> reuseRequest(record.prompt, record.normalized().referenceImages)
                    ArchivedImageAction.Redraw -> submit(record.prompt, record.normalized().referenceImages)
                    ArchivedImageAction.Save -> record.image?.let(::saveImage)
                    ArchivedImageAction.Attach -> record.image?.let { attachImage(record.id, it) }
                    ArchivedImageAction.Delete -> deleting = record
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

    viewing?.let { image ->
        val currentImages = turns.mapNotNull { it.image }
        AttachmentViewerDialog(
            images = if (image in currentImages) currentImages else listOf(image),
            initial = image,
            onDismiss = { viewing = null },
        )
    }

    previewIndex?.let { index ->
        ReferencePreviewDialog(
            images = refs,
            index = index,
            enabled = editable,
            onDismiss = { previewIndex = null },
            onCite = { citeReference(index) },
            onMove = { by -> moveReference(index, by) },
            onRemove = { removeReference(index) },
        )
    }
}

/** 空态里的灵感词条：灰底圆角小条，点一下把整句填进输入框。 */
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

/**
 * 结果下面的一个操作：44dp 圆钮 + 一行小字，四个等分排成一排。
 * [prominent] 的那个用品牌色实心 —— 这一屏此刻最该按的（加入聊天）。
 */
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
        )
    }
}

/** 用户气泡里的小标签：这轮参考了哪张图。比正文淡一档，不和描述本身抢。 */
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

/**
 * 一张生成结果：按图片自己的比例占位，圆角裁切，点开整屏查看。
 *
 * 比例先取附件记下的像素尺寸，解码前就能把位置留好 —— 图出来时下面的按钮不会被顶下去。
 * 极端比例收在 0.4–2.5 之间：再细再扁的图在这里只是缩略，完整的去整屏里看。
 */
@Composable
private fun GeneratedImage(image: Attachment, onOpen: () -> Unit, reveal: Boolean = false) {
    val colors = LocalChatColors.current
    val bitmap = rememberAttachmentImage(image, 1024)
    val ratio = when {
        bitmap != null && bitmap.height > 0 -> bitmap.width.toFloat() / bitmap.height
        image.width > 0 && image.height > 0 -> image.width.toFloat() / image.height
        else -> 1f
    }.coerceIn(0.4f, 2.5f)
    CrayonReveal(play = reveal) { Box(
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
    } }
}

/**
 * 生成中：demo `.img.wait` 的蜡笔排线方块（阶段字 + 已等待 N 秒），图出来后由结果原位替换。
 */
@Composable
private fun GeneratingTile(startedAt: Long) {
    CrayonImageWaiting(startedAt, Modifier.fillMaxWidth(0.64f).aspectRatio(1f))
}
