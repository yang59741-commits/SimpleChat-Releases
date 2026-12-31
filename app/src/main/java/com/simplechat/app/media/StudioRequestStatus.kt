package com.simplechat.app.media

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.chat.rememberAttachmentImageState
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.CardActionButton
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.JournalDialogAction
import com.simplechat.app.ui.common.LoadedImage
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.rememberElapsedSeconds
import com.simplechat.app.ui.theme.LocalChatColors

@Composable
internal fun StudioRequestStatus(
    record: ImageGeneration,
    version: Int,
    onStop: () -> Unit,
    onRetry: (() -> Unit)?,
    onLocate: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val label = when (record.status) {
        ImageGenerationStatus.RUNNING -> stringResource(
            R.string.studio_request_running, version,
            rememberElapsedSeconds(tickMs = 1000L, startedAt = record.createdAt),
        )
        ImageGenerationStatus.FAILED -> stringResource(R.string.studio_request_failed, version)
        ImageGenerationStatus.INTERRUPTED -> stringResource(R.string.studio_request_interrupted, version)
        ImageGenerationStatus.STOPPED -> stringResource(R.string.studio_request_stopped, version)
        ImageGenerationStatus.SUCCEEDED -> return
    }
    val colors = LocalChatColors.current
    val failed = record.status == ImageGenerationStatus.FAILED
    Row(
        modifier = modifier.fillMaxWidth().background(colors.card, SketchShapes.Small)
            .padding(start = 10.dp, end = 6.dp, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val locate = if (onLocate == null) Modifier else Modifier.clickable(
            role = Role.Button, onClickLabel = stringResource(R.string.studio_request_locate), onClick = onLocate,
        )
        Row(
            modifier = Modifier.weight(1f).then(locate).heightIn(min = 42.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = label, style = MaterialTheme.typography.labelLarge,
                    color = if (failed) colors.dangerText else MaterialTheme.colorScheme.onSurface,
                )
                if (failed && record.error.isNotBlank()) {
                    Text(
                        text = record.error, style = MaterialTheme.typography.bodySmall, color = colors.processText,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (onLocate != null) Icon(AppIcons.ChevronRight, null, Modifier.size(18.dp), tint = colors.processText)
        }
        if (record.status == ImageGenerationStatus.RUNNING) {
            CardActionButton(text = stringResource(R.string.live_action_stop), leadingIcon = AppIcons.Stop, onClick = onStop)
        } else if (onRetry != null) {
            CardActionButton(text = stringResource(R.string.action_retry), leadingIcon = AppIcons.Refresh, onClick = onRetry)
        }
    }
}

@Composable
internal fun StudioDeleteVersionDialog(
    record: ImageGeneration,
    version: Int,
    total: Int,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    JournalDialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                stringResource(R.string.studio_request_delete_title, version, total),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                record.image?.let { image ->
                    Box(
                        modifier = Modifier.size(84.dp).clip(SketchShapes.Small)
                            .background(LocalChatColors.current.fieldBackground),
                        contentAlignment = Alignment.Center,
                    ) {
                        when (val preview = rememberAttachmentImageState(image, 256)) {
                            is LoadedImage.Ready -> Image(
                                bitmap = preview.bitmap, contentDescription = stringResource(R.string.imagegen_image_a11y),
                                contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize(),
                            )
                            LoadedImage.Loading -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            LoadedImage.Missing -> Icon(AppIcons.Info, stringResource(R.string.viewer_image_missing))
                        }
                    }
                }
                Text(record.prompt, style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
            Text(
                stringResource(R.string.studio_request_delete_hint),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            JournalDialogAction(stringResource(R.string.action_cancel), onClick = onDismiss)
            JournalDialogAction(stringResource(R.string.action_delete), onClick = onConfirm, destructive = true)
        }
    }
}
