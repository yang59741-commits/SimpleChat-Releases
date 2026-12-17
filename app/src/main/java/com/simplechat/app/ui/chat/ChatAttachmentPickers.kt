package com.simplechat.app.ui.chat

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.AttachmentImport
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.OriginalDraftFiles
import com.simplechat.app.data.OriginalFileImport
import com.simplechat.app.data.Res
import com.simplechat.app.data.userMessage
import com.simplechat.app.system.ExternalShareParser
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.SheetButton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class PdfPageRequest(val name: String, val total: Int) {
    val answer = CompletableDeferred<IntRange?>()
}

internal class ChatAttachmentPickers(
    val camera: () -> Unit,
    val image: () -> Unit,
    val file: () -> Unit,
    val original: () -> Unit,
    val sticker: () -> Unit,
)

@Composable
internal fun rememberChatAttachmentPickers(
    composer: ChatComposer,
    scope: CoroutineScope,
    onNotice: (String) -> Unit,
    onStickerImage: (Attachment) -> Unit,
    onAttachmentsAdded: (ChatComposer) -> Unit,
    originalFilePolicy: () -> OriginalFilePolicy,
): ChatAttachmentPickers {
    val context = LocalContext.current

    // 以下入口都用系统能力，且**都不需要申请任何权限**：
    // - 拍照走 ACTION_IMAGE_CAPTURE + FileProvider（相机 App 自己持有相机权限）
    // - 图片走 PickMultipleVisualMedia，表情仍然单选
    // - 文件和原件分别走 OpenMultipleDocuments
    // 刻意不申请 READ_MEDIA_IMAGES 之类的权限 —— 为了一个附件功能
    // 弹一堆系统授权，性价比太差。

    /** 附件读取失败/超限时的统一反馈。 */
    fun onImportFailed(message: String?) {
        onNotice(message ?: Res.get(R.string.attach_read_failed))
    }

    /*
     * 相机要往一个 URI 里写，所以得先在启动前把它建好、记下来，
     * 回来时才知道去读哪个文件（`TakePicture` 的回调只给一个 Boolean）。
     */
    var captureUri by remember { mutableStateOf<Uri?>(null) }

    val cameraPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture(),
    ) { ok ->
        val uri = captureUri
        captureUri = null
        if (uri == null) return@rememberLauncherForActivityResult
        if (!ok) {
            // 用户取消了拍摄 —— 中转文件已经在磁盘上，顺手清掉
            AttachmentImport.discardCapture(context, uri)
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            AttachmentImport.image(context, uri)
                .onSuccess { composer.pending.value = composer.pending.value + it }
                .onFailure { onImportFailed(it.userMessage()) }
            AttachmentImport.discardCapture(context, uri)
        }
    }

    fun pickCamera() {
        val uri = runCatching { AttachmentImport.newCaptureUri(context) }.getOrNull()
        if (uri == null) {
            onImportFailed(Res.get(R.string.attach_camera_file_failed))
            return
        }
        captureUri = uri
        cameraPicker.launch(uri)
    }

    val currentComposer by rememberUpdatedState(composer)
    var pickerKey by rememberSaveable { mutableStateOf<String?>(null) }
    var pickerEditId by rememberSaveable { mutableStateOf<String?>(null) }
    fun beginSelection(): Boolean {
        if (pickerKey != null || composer.importingImages || composer.importingOriginal) return false
        pickerKey = composer.key
        pickerEditId = composer.editing.value?.id
        return true
    }
    fun finishSelection(): Boolean {
        val sameDraft = pickerKey == composer.key && pickerEditId == composer.editing.value?.id
        pickerKey = null
        pickerEditId = null
        return sameDraft
    }
    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(ExternalShareParser.MAX_SHARED_STREAMS),
    ) { uris ->
        val sameDraft = finishSelection()
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        if (!sameDraft) {
            onNotice(Res.get(R.string.chat_image_import_changed))
            return@rememberLauncherForActivityResult
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val result = composer.importChatImages(uris) { AttachmentImport.image(context, it) }
                ?: return@launch
            // 切走后 ChatDraftEffects 已停止观察原草稿，单独触发其落盘。
            if (composer !== currentComposer) {
                if (result.added > 0) onAttachmentsAdded(composer)
                return@launch
            }
            val notes = buildList {
                if (result.truncated) add(Res.get(R.string.share_truncated_note, ExternalShareParser.MAX_SHARED_STREAMS))
                if (result.failures.size == 1) {
                    val (index, error) = result.failures.entries.first()
                    add(Res.get(R.string.share_item_error, index, error.userMessage()))
                } else if (result.failures.isNotEmpty()) {
                    add(Res.get(R.string.chat_image_import_failed, result.failures.keys.joinToString(", ")))
                }
            }
            if (notes.isNotEmpty()) onNotice(notes.joinToString("\n"))
        }
    }
    fun pickImages() {
        if (!beginSelection()) return
        imagePicker.launch(
            PickVisualMediaRequest.Builder()
                .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly)
                .setOrderedSelection(true)
                .build(),
        )
    }

    val stickerImagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            AttachmentImport.image(context, uri)
                .onSuccess(onStickerImage)
                .onFailure { onImportFailed(it.userMessage()) }
        }
    }

    val pdfRequests = remember { mutableStateMapOf<ChatComposer, PdfPageRequest>() }
    val batchNotes = remember { mutableStateMapOf<ChatComposer, String>() }

    fun importFiles(uris: List<Uri>, original: Boolean) {
        val sameDraft = finishSelection()
        if (uris.isEmpty()) return
        if (!sameDraft) {
            onNotice(Res.get(R.string.chat_original_changed))
            return
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val policy = if (original) originalFilePolicy() else null
            val staged = mutableListOf<Attachment>()
            val result = try {
                composer.importChatFiles(
                    uris,
                    choosePages = { uri, total ->
                        val name = withContext(Dispatchers.IO) { AttachmentImport.displayName(context, uri) }
                        val request = PdfPageRequest(name.orEmpty(), total)
                        pdfRequests[composer] = request
                        try {
                            request.answer.await()
                        } finally {
                            pdfRequests.remove(composer)
                        }
                    },
                ) { uri, selected, range ->
                    if (policy == null) {
                        AttachmentImport.document(context, uri, range)
                    } else try {
                        val item = OriginalFileImport.read(context, uri, selected, policy::mimeProblem)
                        staged += item
                        Result.success(AttachmentImport.DocumentImport(listOf(item)))
                    } catch (error: AppTextException) {
                        Result.failure(error)
                    }
                }
            } finally {
                // 编辑取消或整个选择任务取消时，释放尚未交给草稿的原件。
                val unused = staged.filterNot { it in composer.pending.value || it in composer.beforeEditAttachments.value }
                if (unused.isNotEmpty()) withContext(NonCancellable) {
                    OriginalDraftFiles.discard(context, unused)
                }
            } ?: return@launch
            val notes = buildList {
                if (result.truncated) add(Res.get(R.string.share_truncated_note, ExternalShareParser.MAX_SHARED_STREAMS))
                result.notes.forEach { (position, note) ->
                    add(if (uris.size == 1) note else Res.get(R.string.share_item_error, position, note))
                }
            }
            val switched = composer !== currentComposer
            if (switched && result.added > 0) onAttachmentsAdded(composer)
            if (notes.isNotEmpty()) {
                if (switched || notes.size > 1) batchNotes[composer] = notes.joinToString("\n\n")
                else onNotice(notes.single())
            }
        }
    }

    val originalPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        importFiles(it, original = true)
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        importFiles(it, original = false)
    }
    pdfRequests[composer]?.let { request ->
        var pages by remember(request) { mutableStateOf("1-${AttachmentImport.PDF_MAX_PAGES}") }
        val range = AttachmentImport.parsePdfRange(pages, request.total)
        JournalDialog(onDismissRequest = { request.answer.complete(null) }) {
            Text(stringResource(R.string.di_pdf_range))
            Text(request.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(stringResource(R.string.di_pdf_hint, request.total, AttachmentImport.PDF_MAX_PAGES))
            OutlinedTextField(pages, { pages = it }, singleLine = true, isError = range == null)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SheetButton(stringResource(R.string.chat_file_skip), { request.answer.complete(null) }, Modifier.weight(1f))
                SheetButton(stringResource(R.string.action_ok), { request.answer.complete(range) }, Modifier.weight(1f),
                    primary = true, enabled = range != null)
            }
        }
    }
    batchNotes[composer]?.let { text ->
        JournalDialog(onDismissRequest = { batchNotes.remove(composer) }) {
            Text(text, Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()))
            SheetButton(stringResource(R.string.action_close), { batchNotes.remove(composer) })
        }
    }

    // 允许选择被不同提供者标为任意 MIME 的文本文件，交由文档导入器检查实际内容。
    fun pickFile() {
        if (beginSelection()) filePicker.launch(arrayOf("*/*"))
    }

    return ChatAttachmentPickers(
        camera = ::pickCamera,
        image = ::pickImages,
        file = ::pickFile,
        original = {
            if (beginSelection()) originalPicker.launch(arrayOf("audio/*", "video/*", "application/pdf"))
        },
        sticker = { stickerImagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
    )
}
