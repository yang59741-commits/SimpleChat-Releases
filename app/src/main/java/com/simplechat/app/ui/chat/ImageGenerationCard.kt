package com.simplechat.app.ui.chat

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.AttachmentFiles
import com.simplechat.app.data.userMessage
import com.simplechat.app.media.ImageGeneration
import com.simplechat.app.media.ImageGenerationStatus
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.ContainerShape
import com.simplechat.app.ui.common.CrayonImageWaiting
import com.simplechat.app.ui.common.CrayonReveal
import com.simplechat.app.ui.common.CrumpledTile
import com.simplechat.app.ui.theme.LocalChatColors
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun ImageGenerationCard(
    record: ImageGeneration,
    onOpenImage: (Attachment) -> Unit,
    onStop: () -> Unit,
    onRetry: () -> Unit,
    onModify: (Attachment) -> Unit,
    onDelete: () -> Unit,
) {
    val colors = LocalChatColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var details by remember(record.id) { mutableStateOf(false) }
    var notice by remember(record.id) { mutableStateOf<String?>(null) }
    val saveFailed = stringResource(R.string.image_chat_save_failed)
    val saved = stringResource(R.string.imagegen_saved)
    val saveContract = remember {
        object : ActivityResultContracts.CreateDocument("image/png") {
            override fun createIntent(context: android.content.Context, input: String): android.content.Intent {
                val mime = when (input.substringAfterLast('.')) {
                    "jpg" -> "image/jpeg"
                    "webp" -> "image/webp"
                    "gif" -> "image/gif"
                    else -> "image/png"
                }
                return super.createIntent(context, input).setType(mime)
            }
        }
    }
    val save = rememberLauncherForActivityResult(saveContract) { uri ->
        val image = record.image
        if (uri != null && image != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val inline = AttachmentFiles.materialize(context, image)
                    val bytes = Base64.getDecoder().decode(inline.data)
                    check(bytes.isNotEmpty()) { saveFailed }
                    context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error(saveFailed)
                }
                notice = saved
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { notice = error.userMessage() }
        }
    }
    // 看着它画的那一次（第一次组合时还在 RUNNING）才播揭开 / 皱纸动画；历史记录直接显示
    val sawRunning = remember(record.id) { record.status == ImageGenerationStatus.RUNNING }
    val failedTile = record.image == null && record.status != ImageGenerationStatus.RUNNING &&
        record.status != ImageGenerationStatus.SUCCEEDED
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(when (record.status) {
                ImageGenerationStatus.RUNNING -> R.string.image_chat_running
                ImageGenerationStatus.SUCCEEDED -> R.string.image_chat_succeeded
                ImageGenerationStatus.FAILED -> R.string.image_chat_failed
                ImageGenerationStatus.STOPPED -> R.string.image_chat_stopped
                ImageGenerationStatus.INTERRUPTED -> R.string.image_chat_interrupted
            }),
            style = MaterialTheme.typography.titleSmall,
            color = if (record.status == ImageGenerationStatus.FAILED) colors.danger else colors.processText,
        )
        val image = record.image
        when {
            image != null -> CrayonReveal(play = sawRunning) {
                MessageAttachments(listOf(image), onOpenImage, inUserBubble = false)
            }
            // demo `.img.wait`：蜡笔排线 + 构图中 / 上色中 / 细化中 + 已等待 N 秒
            record.status == ImageGenerationStatus.RUNNING ->
                CrayonImageWaiting(record.createdAt, Modifier.size(180.dp))
            // demo `.img.fail`：皱纸 + 原因 + 重新生成
            failedTile -> CrumpledTile(
                message = record.error.ifBlank {
                    stringResource(if (record.status == ImageGenerationStatus.FAILED) R.string.imagegen_failed else R.string.imagegen_stopped)
                },
                onRetry = onRetry,
                play = sawRunning,
                modifier = Modifier.size(180.dp),
            )
        }
        if (!failedTile && record.error.isNotBlank()) Text(record.error, style = MaterialTheme.typography.bodySmall, color = colors.danger)
        if (record.status == ImageGenerationStatus.RUNNING) {
            CapsuleButton(text = stringResource(R.string.input_stop), onClick = onStop)
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!failedTile) {
                    CapsuleButton(text = stringResource(if (record.status == ImageGenerationStatus.SUCCEEDED) R.string.imagegen_redo else R.string.action_retry), onClick = onRetry)
                }
                record.image?.let { image ->
                    CapsuleButton(text = stringResource(R.string.image_chat_modify), onClick = { onModify(image) })
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                record.image?.let { image ->
                    CapsuleButton(text = stringResource(R.string.imagegen_save), onClick = {
                        val suffix = when (image.mime.lowercase()) {
                            "image/jpeg", "image/jpg" -> "jpg"
                            "image/webp" -> "webp"
                            "image/gif" -> "gif"
                            else -> "png"
                        }
                        save.launch("generated-${record.id}.$suffix")
                    })
                }
                CapsuleButton(text = stringResource(R.string.image_chat_details), onClick = { details = true })
                CapsuleButton(text = stringResource(R.string.action_delete), onClick = onDelete)
            }
        }
        notice?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = colors.placeholder) }
    }
    if (details) Dialog(onDismissRequest = { details = false }) {
        Column(Modifier.fillMaxWidth().clip(ContainerShape).background(colors.card).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.image_chat_details), style = MaterialTheme.typography.titleMedium)
            Text(buildString {
                append(record.prompt)
                if (record.imageModel.isNotBlank()) append("\n\n").append(record.imageModel)
                if (record.seconds > 0) append("\n").append(record.seconds).append(" s")
            }, modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                style = MaterialTheme.typography.bodyMedium)
            CapsuleButton(stringResource(R.string.action_close), onClick = { details = false })
        }
    }
}
