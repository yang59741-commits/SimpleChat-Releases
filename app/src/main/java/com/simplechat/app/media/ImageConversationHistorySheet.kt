package com.simplechat.app.media

import com.simplechat.app.ui.common.favoritePop
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.items as staggeredItems
import androidx.compose.material3.OutlinedTextField
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.transparencyGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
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
import com.simplechat.app.ui.common.SegmentedSwitch
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.theme.LocalChatColors

internal enum class ArchivedImageAction {
    View, Reuse, Redraw, Save, Attach, Delete, Favorite, CircleEdit, ClipZine, MintSticker, SaveVault
}

private enum class GalleryTab(val labelRes: Int) {
    ALL(R.string.gallery_tab_all),
    SESSIONS(R.string.gallery_tab_sessions),
    FAVORITES(R.string.gallery_tab_favorites),
    VAULT(R.string.gallery_tab_vault),
}

/**
 * 升级后的「手账画册」抽屉：
 * - 默认呈现双列拍立得瀑布流画廊（全部画作），点击缩略图 1 步直达看图与操作；
 * - 支持切换「全部画作 | 按会话 | 收藏 | 素材卡」，保留按会话定位与跳转能力。
 */
@Composable
internal fun ImageConversationHistorySheet(
    vaultStore: VisualVaultStore,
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
    onBatchSave: (List<ImageGeneration>) -> Unit,
    onBatchDelete: (List<ImageGeneration>) -> Unit,
    selectedCardIds: Set<String> = emptySet(),
    onPickVaultCard: ((VaultCard) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val vaultState by remember(vaultStore) { vaultStore.flow() }
        .collectAsState(initial = remember(vaultStore) { vaultStore.read() })

    val groups = remember(records) {
        records.sortedByDescending { it.createdAt }
            .groupBy { it.sourceConversationId.ifBlank { "" } }
    }
    val groupKeys = remember(groups) { groups.keys.toList() }
    val artworks = remember(records) {
        records.filter { it.status == ImageGenerationStatus.SUCCEEDED && it.image?.isImage == true }
            .sortedByDescending { it.createdAt }
    }
    val favorites = remember(artworks) { artworks.filter { it.favorite } }

    var query by rememberSaveable { mutableStateOf("") }
    var ratio by rememberSaveable { mutableStateOf(ImageAspectPreset.AUTO) }
    var transparentOnly by rememberSaveable { mutableStateOf(false) }
    var multi by rememberSaveable { mutableStateOf(false) }
    var picked by remember { mutableStateOf(emptySet<String>()) }
    var deletingCard by remember { mutableStateOf<VaultCard?>(null) }
    deletingCard?.let { card ->
        AppConfirmDialog(
            title = stringResource(R.string.vault_confirm_delete_title),
            message = stringResource(R.string.vault_confirm_delete_body, card.name),
            confirmText = stringResource(R.string.action_delete),
            destructive = true,
            onDismiss = { deletingCard = null },
            onConfirm = { vaultStore.deleteCustomCard(card.id); deletingCard = null },
        )
    }
    var tab by rememberSaveable { mutableStateOf(GalleryTab.ALL) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = if (tab == GalleryTab.SESSIONS) selectedId?.takeIf { it in groups } else null
    val currentId = currentConversationId?.takeIf { it.isNotBlank() }
    val colors = MaterialTheme.colorScheme
    val paper = LocalChatColors.current

    CrayonSheet(onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(max = Space.ContentMaxWidth)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (selected != null) {
                    IconCircleButton(
                        icon = AppIcons.ChevronLeft,
                        contentDescription = stringResource(R.string.action_back),
                        onClick = { selectedId = null },
                        size = 44.dp,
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
                    size = 44.dp,
                )
            }

            if (selected == null) {
                val labels = GalleryTab.entries.associateWith { stringResource(it.labelRes) }
                SegmentedSwitch(
                    options = GalleryTab.entries,
                    selected = tab,
                    onSelect = { tab = it; selectedId = null },
                    label = { labels.getValue(it) },
                    height = 34.dp,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            when {
                selected != null -> {
                    if (canOpenConversation && selected.isNotBlank() &&
                        selected != currentId && selected in conversationTitles
                    ) {
                        CapsuleButton(
                            text = stringResource(R.string.imagegen_history_open_conversation),
                            onClick = { onOpenConversation(selected) },
                        )
                    }
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 460.dp),
                        contentPadding = PaddingValues(vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(groups.getValue(selected), key = { it.id }) { record ->
                            HistoryResultRow(
                                record = record,
                                canUseReference = canUseReference,
                                onUseReference = onUseReference,
                                archiveActions = if (record.status != ImageGenerationStatus.RUNNING && canEditArchive) {
                                    { action -> onArchiveAction(record, action) }
                                } else null,
                                canRedrawArchive = canRedrawArchive,
                            )
                        }
                    }
                }

                tab == GalleryTab.ALL || tab == GalleryTab.FAVORITES -> {
                    val list = (if (tab == GalleryTab.FAVORITES) favorites else artworks).filter { record ->
                        val image = record.image
                        val actualRatio = if (image != null && image.height > 0 && image.width > 0) image.width.toFloat() / image.height else record.options.preset.ratio
                        (ratio == ImageAspectPreset.AUTO || kotlin.math.abs(actualRatio - ratio.ratio) < 0.05f) &&
                            (!transparentOnly || record.options.transparent) &&
                            (record.prompt.contains(query.trim(), true) || record.vaultLabels.any { it.contains(query.trim(), true) })
                    }
                    OutlinedTextField(value = query, onValueChange = { query = it }, singleLine = true,
                        label = { Text(stringResource(R.string.studio_search)) }, modifier = Modifier.fillMaxWidth())
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        CapsuleButton(text = if (ratio == ImageAspectPreset.AUTO) stringResource(R.string.studio_any_ratio) else ratio.apiLabel,
                            onClick = { ratio = ImageAspectPreset.entries[(ratio.ordinal + 1) % ImageAspectPreset.entries.size] })
                        CapsuleButton(text = stringResource(R.string.imagegen_opt_transparent), selected = transparentOnly,
                            onClick = { transparentOnly = !transparentOnly })
                        CapsuleButton(text = stringResource(R.string.studio_multi), selected = multi,
                            onClick = { multi = !multi; picked = emptySet() })
                        if (multi && picked.isNotEmpty()) {
                            val batch = artworks.filter { it.id in picked }
                            CapsuleButton(text = stringResource(R.string.action_save), onClick = { onBatchSave(batch); picked = emptySet() })
                            CapsuleButton(text = stringResource(R.string.action_delete), enabled = canEditArchive,
                                onClick = { onBatchDelete(batch); picked = emptySet() })
                        }
                    }
                    if (list.isEmpty()) {
                        Text(
                            text = stringResource(
                                if (tab == GalleryTab.FAVORITES) R.string.gallery_empty_favorites else R.string.imagegen_history_empty,
                            ),
                            modifier = Modifier.padding(top = 12.dp, bottom = 24.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                        )
                    } else {
                        LazyVerticalStaggeredGrid(
                            columns = StaggeredGridCells.Adaptive(148.dp),
                            modifier = Modifier.heightIn(max = 480.dp),
                            contentPadding = PaddingValues(top = 4.dp, bottom = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalItemSpacing = 10.dp,
                        ) {
                            staggeredItems(list, key = { it.id }) { record ->
                                GalleryPolaroidTile(
                                    record = record,
                                    selected = record.id in picked,
                                    onOpen = {
                                        if (multi) picked = if (record.id in picked) picked - record.id else picked + record.id
                                        else onArchiveAction(record, ArchivedImageAction.View)
                                    },
                                    onToggleFavorite = { onArchiveAction(record, ArchivedImageAction.Favorite) },
                                    onUseReference = record.image?.takeIf(canUseReference)?.let { img -> { onUseReference(img) } },
                                    onAction = if (canEditArchive) ({ act -> onArchiveAction(record, act) }) else null,
                                    canRedraw = canRedrawArchive,
                                )
                            }
                        }
                    }
                }

                tab == GalleryTab.VAULT -> {
                    val cards = vaultState.all
                    if (cards.isEmpty()) {
                        Text(
                            text = stringResource(R.string.vault_empty_chars),
                            modifier = Modifier.padding(top = 12.dp, bottom = 24.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.heightIn(max = 460.dp),
                            contentPadding = PaddingValues(vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(cards, key = { it.id }) { card ->
                                VaultCardRow(
                                    card = card,
                                    vaultStore = vaultStore,
                                    selected = card.id in selectedCardIds,
                                    onPick = onPickVaultCard?.let { cb -> { cb(card) } },
                                    onDelete = if (card.fromReward) null else ({ deletingCard = card }),
                                )
                            }
                        }
                    }
                }

                groups.isEmpty() -> {
                    Text(
                        stringResource(R.string.imagegen_history_empty),
                        modifier = Modifier.padding(top = 12.dp, bottom = 24.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 460.dp),
                        contentPadding = PaddingValues(top = 4.dp, bottom = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(groupKeys, key = { it }) { id ->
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
}

@Composable
private fun GalleryPolaroidTile(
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
