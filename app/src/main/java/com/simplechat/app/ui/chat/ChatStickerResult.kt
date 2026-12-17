package com.simplechat.app.ui.chat

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.media.ImageGeneration
import com.simplechat.app.media.ImageGenerationStatus
import com.simplechat.app.ui.common.JournalImageViewer
import com.simplechat.app.ui.common.LoadedImage
import com.simplechat.app.ui.theme.LocalChatColors

@Composable
internal fun ChatStickerResult(record: ImageGeneration, image: Attachment?) {
    val colors = LocalChatColors.current
    val status = record.status
    if (status != ImageGenerationStatus.SUCCEEDED || image == null) {
        val text = when (status) {
            ImageGenerationStatus.RUNNING -> R.string.chat_sticker_drawing
            ImageGenerationStatus.STOPPED -> R.string.chat_sticker_stopped
            ImageGenerationStatus.INTERRUPTED -> R.string.chat_sticker_interrupted
            ImageGenerationStatus.FAILED -> R.string.chat_sticker_failed
            ImageGenerationStatus.SUCCEEDED -> R.string.viewer_image_missing
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (status == ImageGenerationStatus.RUNNING) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            }
            Text(
                text = stringResource(text),
                color = if (status == ImageGenerationStatus.FAILED) colors.dangerText else colors.processText,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        return
    }

    val label = record.stickerLabel.ifBlank { stringResource(R.string.sticker_custom_badge) }
    var preview by remember(record.id) { mutableStateOf(false) }
    when (val art = rememberAttachmentImageState(image, 512)) {
        LoadedImage.Loading -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        LoadedImage.Missing -> Text(stringResource(R.string.viewer_image_missing), color = colors.processText)
        is LoadedImage.Ready -> Image(
            bitmap = art.bitmap,
            contentDescription = label,
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(128.dp).clickable(
                role = Role.Button,
                onClickLabel = stringResource(R.string.sticker_art_preview),
                onClick = { preview = true },
            ),
        )
    }
    if (record.stickerSaveFailed) {
        Text(
            text = stringResource(R.string.chat_sticker_save_failed),
            style = MaterialTheme.typography.bodySmall,
            color = colors.dangerText,
        )
    }
    if (preview) {
        JournalImageViewer(title = label, onDismiss = { preview = false }) {
            Picture(rememberAttachmentImageState(image, 1536), label)
        }
    }
}
