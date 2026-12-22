package com.simplechat.app.ui.chat

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.AttachmentFiles
import com.simplechat.app.data.Attachments
import com.simplechat.app.data.OriginalFileImport
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.SheetButton
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.theme.LocalChatColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun OriginalFilePickerRow(onClick: () -> Unit) {
    val colors = LocalChatColors.current
    Row(
        modifier = Modifier.fillMaxWidth()
            .crayonPressable(
                shape = SketchShapes.Small, background = colors.capsuleSelected,
                onClick = onClick, shadow = false, borderWidth = 0.dp,
            )
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(AppIcons.Upload, null, Modifier.size(20.dp), tint = colors.sayText)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.chat_original_pick), style = MaterialTheme.typography.titleSmall, color = colors.sayText)
            Text(
                stringResource(R.string.chat_original_hint, OriginalFileImport.MAX_BYTES / (1024 * 1024)),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface,
            )
        }
        Icon(AppIcons.ChevronRight, null, Modifier.size(16.dp), tint = colors.sayText)
    }
}

@Composable
internal fun originalFileSummary(file: Attachment): String {
    val kind = when {
        file.mime.startsWith("audio/") -> stringResource(R.string.chat_original_audio)
        file.mime.startsWith("video/") -> stringResource(R.string.chat_original_video)
        file.mime == "application/pdf" -> "PDF"
        else -> stringResource(R.string.chat_original_file)
    }
    return stringResource(R.string.chat_original_summary, kind, Attachments.formatSize(file.sizeBytes))
}

@Composable
internal fun ChatOriginalFilePreview(file: Attachment, onDismiss: () -> Unit, onAddToDraft: ((Attachment) -> Unit)?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = LocalChatColors.current
    val available by produceState<Boolean?>(null, file) {
        value = if (file.isStored) withContext(Dispatchers.IO) {
            AttachmentFiles.resolveFile(context, file)?.length()?.let { it > 0 } == true
        } else file.data.isNotBlank()
    }
    var saving by remember(file) { mutableStateOf(false) }
    var notice by remember(file) { mutableStateOf<Int?>(null) }
    val contract = remember(file.mime) {
        object : ActivityResultContracts.CreateDocument(file.mime.ifBlank { "application/octet-stream" }) {
            override fun createIntent(context: Context, input: String): Intent =
                super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
        }
    }
    val save = rememberLauncherForActivityResult(contract) { target ->
        if (target != null) scope.launch {
            saving = true
            try {
                withContext(Dispatchers.IO) { saveOriginal(context, file, target) }
                notice = R.string.export_done
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                notice = R.string.error_write_failed
            } finally {
                saving = false
            }
        }
    }
    val enabled = available == true && !saving
    val addPdf = onAddToDraft?.takeIf { file.mime == "application/pdf" }
    JournalDialog(onDismissRequest = { if (!saving) onDismiss() }) {
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(file.name, style = MaterialTheme.typography.titleMedium)
            Text(originalFileSummary(file), style = MaterialTheme.typography.bodyMedium)
            Text(file.mime, style = MaterialTheme.typography.labelMedium, color = colors.processText)
            val status = if (available == false) R.string.err_file_read else notice
            if (status != null) Text(
                stringResource(status), style = MaterialTheme.typography.bodySmall,
                color = if (status == R.string.export_done) colors.processText else colors.dangerText,
            )
        }
        if (addPdf != null) {
            SheetButton(
                stringResource(R.string.chat_image_add_to_draft), { addPdf(file) },
                Modifier.fillMaxWidth().padding(bottom = 8.dp), primary = true, enabled = enabled,
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SheetButton(stringResource(R.string.action_close), onDismiss, Modifier.weight(1f), enabled = !saving)
            SheetButton(stringResource(R.string.studio_save_as), {
                notice = null
                try {
                    save.launch(file.name.substringAfterLast('/').substringAfterLast('\\').ifBlank { "attachment" })
                } catch (_: ActivityNotFoundException) {
                    notice = R.string.error_write_failed
                }
            }, Modifier.weight(1f), primary = addPdf == null, enabled = enabled)
        }
    }
}

private fun saveOriginal(context: Context, file: Attachment, target: Uri) {
    val source = if (file.isStored) {
        checkNotNull(AttachmentFiles.resolveFile(context, file)).inputStream()
    } else {
        Base64.decode(file.data, Base64.DEFAULT).inputStream()
    }
    source.use { input ->
        checkNotNull(context.contentResolver.openOutputStream(target)).use { output -> input.copyTo(output) }
    }
}
