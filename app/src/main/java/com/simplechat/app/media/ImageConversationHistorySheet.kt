package com.simplechat.app.media

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.ui.chat.rememberAttachmentImage
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.CrayonSheet
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.theme.LocalChatColors

internal enum class ArchivedImageAction { View, Reuse, Redraw, Save, Attach, Delete }

@Composable
internal fun ImageConversationHistorySheet(
    records: List<ImageGeneration>,
    conversationTitles: Map<String, String>,
    currentConversationId: String?,
    canOpenConversation: Boolean,
    canUseReference: (Attachment) -> Boolean,
    canEditArchive: Boolean,
    canRedrawArchive: Boolean,
    onOpenConversation: (String) -> Unit,
    onUseReference: (Attachment) -> Unit,
    onArchiveAction: (ImageGeneration, ArchivedImageAction) -> Unit,
    onDismiss: () -> Unit,
) {
    val groups = remember(records) {
        records.sortedByDescending { it.createdAt }
            .groupBy { it.sourceConversationId.ifBlank { "" } }
    }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = selectedId?.takeIf { it in groups }
    val currentId = currentConversationId?.takeIf { it.isNotBlank() }
    val colors = MaterialTheme.colorScheme
    val paper = LocalChatColors.current

    CrayonSheet(onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(max = Space.ContentMaxWidth)
                .fillMaxWidth(),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (selected != null) {
                    IconCircleButton(
                        icon = AppIcons.ChevronLeft,
                        contentDescription = stringResource(R.string.action_back),
                        onClick = { selectedId = null },
                        size = 48.dp,
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = if (selected == null) stringResource(R.string.imagegen_history_title)
                        else historyGroupTitle(selected, conversationTitles),
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (selected != null && selected == currentId) {
                        Text(
                            stringResource(R.string.imagegen_history_current),
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.primary,
                        )
                    }
                }
                IconCircleButton(
                    icon = AppIcons.Close,
                    contentDescription = stringResource(R.string.action_close),
                    onClick = onDismiss,
                    size = 48.dp,
                )
            }

            if (selected != null) {
                if (canOpenConversation && selected.isNotBlank() &&
                    selected != currentId && selected in conversationTitles
                ) {
                    CapsuleButton(
                        text = stringResource(R.string.imagegen_history_open_conversation),
                        onClick = { onOpenConversation(selected) },
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                LazyColumn(
                    modifier = Modifier.weight(1f, fill = false),
                    contentPadding = PaddingValues(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(groups.getValue(selected), key = { it.id }) { record ->
                        HistoryResultRow(
                            record = record,
                            canUseReference = canUseReference,
                            onUseReference = onUseReference,
                            archiveActions = if (selected !in conversationTitles &&
                                record.status != ImageGenerationStatus.RUNNING && canEditArchive
                            ) {
                                { action -> onArchiveAction(record, action) }
                            } else null,
                            canRedrawArchive = canRedrawArchive,
                        )
                    }
                }
            } else if (groups.isEmpty()) {
                Text(
                    stringResource(R.string.imagegen_history_empty),
                    modifier = Modifier.padding(top = 12.dp, bottom = 24.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f, fill = false),
                    contentPadding = PaddingValues(top = 4.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(groups.keys.toList(), key = { it }) { id ->
                        val group = groups.getValue(id)
                        val count = pluralStringResource(R.plurals.imagegen_history_group_count, group.size, group.size)
                        val metadata = listOfNotNull(
                            count,
                            if (id == currentId) stringResource(R.string.imagegen_history_current) else null,
                            if (group.any { it.status == ImageGenerationStatus.RUNNING }) {
                                stringResource(R.string.imagegen_generating)
                            } else null,
                        ).joinToString(" · ")

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .crayonPressable(
                                    shape = SketchShapes.CardNeat,
                                    background = paper.fieldBackground.copy(alpha = 0.45f),
                                    onClick = { selectedId = id },
                                    shadow = false,
                                    borderWidth = 1.dp,
                                    borderColor = paper.outline,
                                    wobble = 0.5f,
                                )
                                .padding(horizontal = 9.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val cover = group.firstNotNullOfOrNull { it.image }
                            HistoryThumbnail(cover, 52.dp, ContentScale.Crop)
                            Column(Modifier.weight(1f)) {
                                Text(
                                    historyGroupTitle(id, conversationTitles),
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (id.isBlank() || id !in conversationTitles) {
                                    Text(
                                        group.first().prompt,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(metadata, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                            }
                            Icon(AppIcons.ChevronRight, contentDescription = null, tint = colors.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun historyGroupTitle(id: String, conversationTitles: Map<String, String>): String = when {
    id.isBlank() -> stringResource(R.string.imagegen_history_legacy)
    id !in conversationTitles -> stringResource(R.string.imagegen_history_deleted)
    else -> conversationTitles.getValue(id).ifBlank { stringResource(R.string.conversation_default_title) }
}

@Composable
private fun HistoryResultRow(
    record: ImageGeneration,
    canUseReference: (Attachment) -> Boolean,
    onUseReference: (Attachment) -> Unit,
    archiveActions: ((ArchivedImageAction) -> Unit)?,
    canRedrawArchive: Boolean,
) {
    val image = record.image
    val paper = LocalChatColors.current
    val status = when (record.status) {
        ImageGenerationStatus.RUNNING -> R.string.imagegen_generating
        ImageGenerationStatus.SUCCEEDED -> if (image == null) R.string.imagegen_source_missing else null
        ImageGenerationStatus.FAILED -> R.string.image_chat_failed
        ImageGenerationStatus.STOPPED -> R.string.imagegen_stopped
        ImageGenerationStatus.INTERRUPTED -> R.string.image_chat_interrupted
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(paper.fieldBackground.copy(alpha = 0.32f), SketchShapes.CardNeat)
            .crayonBorder(SketchShapes.CardNeat, paper.outline, width = 1.dp, wobble = 0.5f)
            .padding(start = 9.dp, end = if (archiveActions == null) 9.dp else 2.dp, top = 9.dp, bottom = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        HistoryThumbnail(image, 80.dp, ContentScale.Fit)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                record.prompt,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            if (status != null) {
                Text(
                    stringResource(status),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (record.status == ImageGenerationStatus.SUCCEEDED && image?.isImage == true) {
                CapsuleButton(
                    text = stringResource(R.string.imagegen_as_reference),
                    enabled = canUseReference(image),
                    onClick = { onUseReference(image) },
                )
            }
        }
        if (archiveActions != null) {
            ArchiveActions(image != null, canRedrawArchive, archiveActions)
        }
    }
}

@Composable
private fun ArchiveActions(
    hasImage: Boolean,
    canRedraw: Boolean,
    onAction: (ArchivedImageAction) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    fun choose(action: ArchivedImageAction) {
        expanded = false
        onAction(action)
    }
    Box {
        IconCircleButton(
            icon = AppIcons.More,
            contentDescription = stringResource(R.string.imagegen_history_actions),
            onClick = { expanded = true },
            size = 48.dp,
        )
        AppMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            AppMenuItem(stringResource(R.string.imagegen_history_reuse), AppIcons.Copy) { choose(ArchivedImageAction.Reuse) }
            if (canRedraw) {
                AppMenuItem(stringResource(R.string.imagegen_redo), AppIcons.Refresh) { choose(ArchivedImageAction.Redraw) }
            }
            if (hasImage) {
                AppMenuItem(stringResource(R.string.imagegen_view), AppIcons.Image) { choose(ArchivedImageAction.View) }
                AppMenuItem(stringResource(R.string.imagegen_save), AppIcons.Download) { choose(ArchivedImageAction.Save) }
                AppMenuItem(stringResource(R.string.imagegen_attach), AppIcons.PlusCircle) { choose(ArchivedImageAction.Attach) }
            }
            AppMenuItem(stringResource(R.string.action_delete), AppIcons.Trash, destructive = true) {
                choose(ArchivedImageAction.Delete)
            }
        }
    }
}

@Composable
private fun HistoryThumbnail(image: Attachment?, size: Dp, contentScale: ContentScale) {
    val targetPx = with(LocalDensity.current) { size.roundToPx() }
    val bitmap = if (image != null) rememberAttachmentImage(image, targetPx) else null
    val paper = LocalChatColors.current
    Box(
        modifier = Modifier
            .size(size)
            .clip(SketchShapes.Small)
            .background(paper.fieldBackground)
            .crayonBorder(SketchShapes.Small, paper.outline, width = 1.dp, wobble = 0.5f),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = stringResource(R.string.imagegen_image_a11y),
                modifier = Modifier.fillMaxSize(),
                contentScale = contentScale,
            )
        } else {
            Icon(
                AppIcons.Image,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
