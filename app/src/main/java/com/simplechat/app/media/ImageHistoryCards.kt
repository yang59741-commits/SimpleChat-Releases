package com.simplechat.app.media

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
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
import com.simplechat.app.ui.common.CardActionButton
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.favoritePop
import com.simplechat.app.ui.common.transparencyGrid
import com.simplechat.app.ui.theme.LocalChatColors

@Composable
internal fun GalleryPolaroidTile(
    record: ImageGeneration,
    onOpen: () -> Unit,
    selected: Boolean,
    onToggleFavorite: () -> Unit,
    onUseReference: (() -> Unit)?,
    onAction: ((ArchivedImageAction) -> Unit)?,
    canRedraw: Boolean,
) {
    val paper = LocalChatColors.current
    val image = record.image ?: return
    val bitmap = rememberAttachmentImage(image, 420)
    var menuOpen by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(paper.fieldBackground.copy(alpha = 0.48f), SketchShapes.CardNeat)
            .crayonBorder(SketchShapes.CardNeat, paper.outline, width = 1.dp, wobble = 0.45f)
            .clickable(onClick = onOpen)
            .padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio((if (image.width > 0 && image.height > 0) image.width.toFloat() / image.height else record.options.preset.ratio).coerceIn(0.42f, 2.4f))
                .clip(SketchShapes.Small)
                .background(paper.fieldBackground)
                .transparencyGrid(record.options.transparent || bitmap?.asAndroidBitmap()?.hasAlpha() == true),
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = record.prompt,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .clip(SketchShapes.Chip)
                    .background(Color(0xA614161E))
                    .clickable(onClick = onToggleFavorite)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(
                    text = if (record.favorite) "★" else "☆",
                    modifier = Modifier.favoritePop(record.favorite),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (record.favorite) Color(0xFFFFD166) else Color.White,
                )
            }
            if (selected) Text(stringResource(R.string.studio_marked), color = Color.White, modifier = Modifier.background(Color.DarkGray, SketchShapes.Chip).padding(4.dp))
            if (record.options.transparent) {
                Text(
                    text = "PNG",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(4.dp)
                        .background(Color(0xA614161E), SketchShapes.Chip)
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = record.prompt,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (onAction != null) {
                Box {
                    IconCircleButton(
                        icon = AppIcons.More,
                        contentDescription = stringResource(R.string.imagegen_history_actions),
                        onClick = { menuOpen = true },
                        size = 32.dp,
                        iconSize = 16.dp,
                    )
                    AppMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        if (onUseReference != null) {
                            AppMenuItem(stringResource(R.string.imagegen_as_reference), AppIcons.Image) {
                                menuOpen = false
                                onUseReference()
                            }
                        }
                        AppMenuItem(stringResource(R.string.markup_action), AppIcons.Edit) {
                            menuOpen = false
                            onAction(ArchivedImageAction.CircleEdit)
                        }
                        AppMenuItem(stringResource(R.string.zine_clip_action), AppIcons.Feather) {
                            menuOpen = false
                            onAction(ArchivedImageAction.ClipZine)
                        }
                        AppMenuItem(stringResource(R.string.sticker_mint_action), AppIcons.Sticker) {
                            menuOpen = false
                            onAction(ArchivedImageAction.MintSticker)
                        }
                        AppMenuItem(stringResource(R.string.vault_save_as_char), AppIcons.Users) {
                            menuOpen = false
                            onAction(ArchivedImageAction.SaveVault)
                        }
                        AppMenuItem(stringResource(R.string.imagegen_history_reuse), AppIcons.Copy) {
                            menuOpen = false
                            onAction(ArchivedImageAction.Reuse)
                        }
                        if (canRedraw) {
                            AppMenuItem(stringResource(R.string.imagegen_redo), AppIcons.Refresh) {
                                menuOpen = false
                                onAction(ArchivedImageAction.Redraw)
                            }
                        }
                        AppMenuItem(stringResource(R.string.imagegen_save), AppIcons.Download) {
                            menuOpen = false
                            onAction(ArchivedImageAction.Save)
                        }
                        AppMenuItem(stringResource(R.string.action_delete), AppIcons.Trash, destructive = true) {
                            menuOpen = false
                            onAction(ArchivedImageAction.Delete)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun HistoryResultRow(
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
        Box(Modifier.clickable(enabled = image != null && archiveActions != null) { archiveActions?.invoke(ArchivedImageAction.View) }) {
            HistoryThumbnail(image, 80.dp, ContentScale.Fit)
        }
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
                CardActionButton(
                    text = stringResource(R.string.imagegen_as_reference),
                    leadingIcon = AppIcons.Image,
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
            size = 44.dp,
        )
        AppMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            AppMenuItem(stringResource(R.string.imagegen_history_reuse), AppIcons.Copy) { choose(ArchivedImageAction.Reuse) }
            if (canRedraw) {
                AppMenuItem(stringResource(R.string.imagegen_redo), AppIcons.Refresh) { choose(ArchivedImageAction.Redraw) }
            }
            if (hasImage) {
                AppMenuItem(stringResource(R.string.imagegen_view), AppIcons.Image) { choose(ArchivedImageAction.View) }
                AppMenuItem(stringResource(R.string.markup_action), AppIcons.Edit) { choose(ArchivedImageAction.CircleEdit) }
                AppMenuItem(stringResource(R.string.zine_clip_action), AppIcons.Feather) { choose(ArchivedImageAction.ClipZine) }
                AppMenuItem(stringResource(R.string.sticker_mint_action), AppIcons.Sticker) { choose(ArchivedImageAction.MintSticker) }
                AppMenuItem(stringResource(R.string.vault_save_as_char), AppIcons.Users) { choose(ArchivedImageAction.SaveVault) }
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
internal fun HistoryThumbnail(image: Attachment?, size: Dp, contentScale: ContentScale) {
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
