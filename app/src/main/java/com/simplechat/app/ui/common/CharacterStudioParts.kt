package com.simplechat.app.ui.common

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.simplechat.app.R
import com.simplechat.app.ui.chat.CustomStickerRecord
import com.simplechat.app.ui.settings.SettingsCard
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReferencePhotoSection(
    kitStore: CharacterKitStore,
    hasReference: Boolean,
    referenceVersion: Long,
    enabled: Boolean,
    onPick: () -> Unit,
    onClear: () -> Unit,
) {
    val colors = LocalChatColors.current
    var refExpanded by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(hasReference) { if (!hasReference) refExpanded = false }

    val title = stringResource(R.string.fu_studio_ref_title)
    val helpMessage = stringResource(R.string.fu_studio_ref_hint)

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .then(if (hasReference) Modifier.clickable(role = Role.Button) { refExpanded = !refExpanded } else Modifier)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(AppIcons.Image, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(21.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                StudioTitleWithHelp(title = title, message = helpMessage, bold = false)
                if (!hasReference) {
                    Text(
                        text = stringResource(R.string.fu_studio_ref_required_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (hasReference) {
                Text(stringResource(R.string.fu_studio_ref_ready), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, maxLines = 1)
                StudioChevron(expanded = refExpanded)
            } else {
                CapsuleButton(stringResource(R.string.fu_studio_ref_pick_short), selected = true, enabled = enabled, onClick = onPick)
            }
        }

        StudioFoldSection(visible = hasReference && refExpanded) {
            val previewSize = 72.dp
            val previewPx = with(LocalDensity.current) { previewSize.roundToPx().coerceAtLeast(128) }
            val refBitmap by key(referenceVersion) {
                produceState<ImageBitmap?>(initialValue = null, key1 = previewPx) { value = kitStore.loadReferenceBitmap(previewPx) }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 51.dp, end = 16.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(previewSize)
                        .clip(SketchShapes.CardNeat)
                        .background(colors.fieldBackground, SketchShapes.CardNeat)
                        .crayonBorder(SketchShapes.CardNeat, width = 1.5.dp, seed = 31)
                        .clickable(enabled = enabled, role = Role.Button, onClick = onPick),
                    contentAlignment = Alignment.Center,
                ) {
                    val bmp = refBitmap
                    if (bmp != null) {
                        Image(bitmap = bmp, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    } else {
                        Icon(AppIcons.Image, contentDescription = null, tint = colors.processText, modifier = Modifier.size(24.dp))
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    CapsuleButton(stringResource(R.string.fu_studio_ref_change_short), leadingIcon = AppIcons.Upload, enabled = enabled, onClick = onPick)
                    CapsuleButton(stringResource(R.string.fu_studio_ref_clear_short), leadingIcon = AppIcons.Trash, enabled = enabled, onClick = onClear)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StyleGuideRow(
    effectivePrompt: String,
    isCustom: Boolean,
    onCopy: () -> Unit,
    onEdit: () -> Unit,
    onReset: () -> Unit,
) {
    val colors = LocalChatColors.current
    var styleExpanded by rememberSaveable { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button) { styleExpanded = !styleExpanded }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(AppIcons.Palette, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(21.dp))
            Text(
                text = stringResource(R.string.fu_studio_style_section),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(if (isCustom) R.string.fu_studio_style_badge_custom else R.string.fu_studio_style_badge_default_short),
                style = MaterialTheme.typography.bodyMedium,
                color = if (isCustom) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            StudioChevron(expanded = styleExpanded)
        }

        StudioFoldSection(visible = styleExpanded) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.fieldBackground, SketchShapes.Small)
                        .crayonBorder(SketchShapes.Small, color = colors.outline, width = 1.1.dp, seed = 19)
                        .padding(12.dp),
                ) {
                    Text(
                        text = effectivePrompt,
                        style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    CapsuleButton(stringResource(R.string.fu_studio_style_copy_short), leadingIcon = AppIcons.Copy, onClick = onCopy)
                    CapsuleButton(stringResource(R.string.fu_studio_style_edit_short), leadingIcon = AppIcons.Edit, onClick = onEdit)
                    if (isCustom) {
                        JournalDialogAction(stringResource(R.string.fu_studio_style_reset_short), onClick = onReset)
                    }
                }
            }
        }
    }
}

@Composable
internal fun CategorySegmentedSelector(
    selected: CharacterAssetCategory,
    onSelect: (CharacterAssetCategory) -> Unit,
) {
    val avatarLabel = stringResource(R.string.fu_studio_cat_avatar_short)
    val splashLabel = stringResource(R.string.fu_studio_cat_splash_short)
    val drawerLabel = stringResource(R.string.fu_studio_cat_drawer_short)
    val stickerLabel = stringResource(R.string.fu_studio_cat_sticker_short)

    SegmentedSwitch(
        options = CharacterAssetCategory.entries,
        selected = selected,
        onSelect = onSelect,
        label = { category ->
            when (category) {
                CharacterAssetCategory.AVATAR -> avatarLabel
                CharacterAssetCategory.SPLASH -> splashLabel
                CharacterAssetCategory.DRAWER -> drawerLabel
                CharacterAssetCategory.STICKER -> stickerLabel
            }
        },
    )
}

@Composable
internal fun CategoryActionBar(
    category: CharacterAssetCategory,
    kitState: CharacterKitState,
    stickerCount: Int,
    canDraw: Boolean,
    busy: Boolean,
    onCopyCategoryPrompt: () -> Unit,
    onBatchDraw: () -> Unit,
    onPreviewSplash: () -> Unit,
) {
    val progressText = when (category) {
        CharacterAssetCategory.AVATAR -> "${kitState.avatarCount}/${CharacterAssetSlot.AvatarSlots.size}"
        CharacterAssetCategory.SPLASH -> "${kitState.splashCount}/${CharacterAssetSlot.SplashSlots.size}"
        CharacterAssetCategory.DRAWER -> "${kitState.drawerCount}/${CharacterAssetSlot.DrawerSlots.size}"
        CharacterAssetCategory.STICKER -> stickerCount.toString()
    }
    val categoryTitle = stringResource(category.labelRes)
    val helpMessage = if (category == CharacterAssetCategory.STICKER) {
        "${stringResource(category.descriptionRes)}\n\n${stringResource(R.string.fu_studio_sticker_count_tip, stickerCount)}"
    } else {
        stringResource(category.descriptionRes)
    }

    SettingsCard {
        if (category == CharacterAssetCategory.SPLASH) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StudioTitleWithHelp(
                        title = "$categoryTitle · $progressText",
                        message = helpMessage,
                        bold = true,
                        modifier = Modifier.weight(1f),
                    )
                    StudioMoreMenuButton { dismiss ->
                        AppMenuItem(stringResource(R.string.fu_studio_copy_category_prompt), icon = AppIcons.Copy, onClick = { dismiss(); onCopyCategoryPrompt() })
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SheetButton(
                        text = stringResource(R.string.fu_studio_preview_splash),
                        onClick = onPreviewSplash,
                        modifier = Modifier.weight(1f),
                    )
                    SheetButton(
                        text = stringResource(R.string.fu_studio_batch_short),
                        primary = canDraw,
                        enabled = !busy,
                        onClick = onBatchDraw,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                StudioTitleWithHelp(
                    title = "$categoryTitle · $progressText",
                    message = helpMessage,
                    bold = true,
                    modifier = Modifier.weight(1f),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    CapsuleButton(stringResource(R.string.fu_studio_batch_short), selected = canDraw, enabled = !busy, onClick = onBatchDraw)
                    StudioMoreMenuButton { dismiss ->
                        AppMenuItem(stringResource(R.string.fu_studio_copy_category_prompt), icon = AppIcons.Copy, onClick = { dismiss(); onCopyCategoryPrompt() })
                    }
                }
            }
        }
    }
}

@Composable
internal fun AssetSlotRow(
    kitStore: CharacterKitStore,
    slot: CharacterAssetSlot,
    slotVersion: Long,
    hasCustom: Boolean,
    canDraw: Boolean,
    busy: Boolean,
    onAiDraw: () -> Unit,
    onUpload: () -> Unit,
    onClear: () -> Unit,
    onCopyPrompt: () -> Unit,
) {
    val dark = LocalIsDarkTheme.current
    val thumbPx = with(LocalDensity.current) { 46.dp.roundToPx().coerceAtLeast(96) }
    val previewBitmap by key(slot, slotVersion, thumbPx) {
        produceState<ImageBitmap?>(initialValue = null) {
            if (hasCustom) value = kitStore.loadSlotBitmap(slot, thumbPx)
        }
    }
    val label = stringResource(slot.labelRes)

    WorkshopItemRow(
        title = label,
        subtitle = stringResource(slot.subtitleRes),
        subtitleHighlighted = false,
        thumbShape = CircleShape,
        thumbBackground = if (dark) slot.badgeBgDark else slot.badgeBgLight,
        thumbBorderSeed = 17 + slot.ordinal * 5,
        hasCustom = hasCustom,
        canDraw = canDraw,
        busy = busy,
        onAiDraw = onAiDraw,
        onUpload = onUpload,
        onCopyPrompt = onCopyPrompt,
        onClear = if (hasCustom) onClear else null,
    ) {
        val bmp = previewBitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = label,
                contentScale = ContentScale.Crop,
                colorFilter = if (dark) DarkAvatarFilterSoft else null,
                modifier = Modifier.fillMaxSize().clip(CircleShape),
            )
        } else {
            Icon(slotPlaceholderIcon(slot), contentDescription = null, tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.56f), modifier = Modifier.size(21.dp))
        }
    }
}

@Composable
internal fun StickerPresetRow(
    preset: CharacterStickerPreset,
    stickerDir: File,
    matchedRecord: CustomStickerRecord?,
    canDraw: Boolean,
    busy: Boolean,
    onAiDraw: () -> Unit,
    onUpload: () -> Unit,
    onCopyPrompt: () -> Unit,
) {
    val dark = LocalIsDarkTheme.current
    val thumbPx = with(LocalDensity.current) { 46.dp.roundToPx().coerceAtLeast(96) }
    val matchedFile = remember(stickerDir, matchedRecord?.file) {
        matchedRecord?.file?.let { File(stickerDir, it) }?.takeIf { it.isFile }
    }
    val previewBitmap by key(matchedRecord?.id, matchedRecord?.createdAt, thumbPx) {
        produceState<ImageBitmap?>(null) {
            value = matchedFile?.let { file -> decodeSampledSticker(file, thumbPx) }
        }
    }

    val inLibrary = matchedRecord != null
    val label = stringResource(preset.labelRes)

    WorkshopItemRow(
        title = label,
        subtitle = stringResource(if (inLibrary) R.string.fu_studio_status_in_library else R.string.fu_studio_status_not_added),
        subtitleHighlighted = inLibrary,
        thumbShape = SketchShapes.Small,
        thumbBackground = if (dark) preset.tintDark else preset.tintLight,
        thumbBorderSeed = 41 + preset.id.hashCode(),
        hasCustom = inLibrary,
        canDraw = canDraw,
        busy = busy,
        onAiDraw = onAiDraw,
        onUpload = onUpload,
        onCopyPrompt = onCopyPrompt,
        onClear = null,
    ) {
        val bmp = previewBitmap
        if (bmp != null) {
            Image(bitmap = bmp, contentDescription = label, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(3.dp))
        } else {
            Icon(AppIcons.Sticker, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.56f), modifier = Modifier.size(21.dp))
        }
    }
}

private suspend fun decodeSampledSticker(file: File, thumbPx: Int): ImageBitmap? = withContext(Dispatchers.IO) {
    runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val shortSide = minOf(bounds.outWidth, bounds.outHeight)
        if (shortSide <= 0) return@runCatching null
        var sample = 1
        while (shortSide / (sample * 2) >= thumbPx) sample *= 2
        BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
    }.getOrNull()
}

@Composable
private fun WorkshopItemRow(
    title: String,
    subtitle: String,
    subtitleHighlighted: Boolean,
    thumbShape: Shape,
    thumbBackground: Color,
    thumbBorderSeed: Int,
    hasCustom: Boolean,
    canDraw: Boolean,
    busy: Boolean,
    onAiDraw: () -> Unit,
    onUpload: () -> Unit,
    onCopyPrompt: () -> Unit,
    onClear: (() -> Unit)?,
    thumbContent: @Composable BoxScope.() -> Unit,
) {
    val colors = LocalChatColors.current
    val borderColor = if (hasCustom) MaterialTheme.colorScheme.primary else colors.outline
    val borderWidth = if (hasCustom) 1.8.dp else 1.4.dp

    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .background(thumbBackground, thumbShape)
                .crayonBorder(thumbShape, color = borderColor, width = borderWidth, seed = thumbBorderSeed),
            contentAlignment = Alignment.Center,
            content = thumbContent,
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = if (subtitleHighlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            CapsuleButton(stringResource(R.string.fu_studio_draw_short), selected = canDraw, enabled = !busy, onClick = onAiDraw)
            StudioMoreMenuButton { dismiss ->
                if (!busy) {
                    AppMenuItem(stringResource(R.string.fu_studio_upload), icon = AppIcons.Upload, onClick = { dismiss(); onUpload() })
                }
                AppMenuItem(stringResource(R.string.fu_studio_copy_prompt_short), icon = AppIcons.Copy, onClick = { dismiss(); onCopyPrompt() })
                if (onClear != null && !busy) {
                    AppMenuItem(stringResource(R.string.fu_studio_clear_slot), icon = AppIcons.Refresh, onClick = { dismiss(); onClear() })
                }
            }
        }
    }
}

@Composable
private fun StudioTitleWithHelp(title: String, message: String, bold: Boolean, modifier: Modifier = Modifier) {
    val baseStyle = MaterialTheme.typography.titleSmall
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = title,
            style = if (bold) baseStyle.copy(fontWeight = FontWeight.Bold) else baseStyle,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        HelpInfoButton(title = title, message = message)
    }
}

@Composable
private fun StudioMoreMenuButton(menuContent: @Composable ColumnScope.(dismiss: () -> Unit) -> Unit) {
    val colors = LocalChatColors.current
    var menuOpen by remember { mutableStateOf(false) }
    Box {
        IconCircleButton(
            AppIcons.More,
            stringResource(R.string.med_more),
            onClick = { menuOpen = true },
            size = 36.dp,
            iconSize = 18.dp,
            outlined = false,
            background = null,
            tint = colors.actionText,
        )
        AppMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            menuContent { menuOpen = false }
        }
    }
}

@Composable
private fun StudioChevron(expanded: Boolean) {
    Icon(
        imageVector = if (expanded) AppIcons.ChevronUp else AppIcons.ChevronDown,
        contentDescription = stringResource(if (expanded) R.string.process_collapse else R.string.process_expand),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(16.dp),
    )
}

@Composable
private fun StudioFoldSection(visible: Boolean, content: @Composable ColumnScope.() -> Unit) {
    AnimatedVisibility(
        visible = visible,
        enter = expandVertically(tween(FoldAnimMs, easing = MotionEasing)) + fadeIn(tween(FoldAnimMs)),
        exit = shrinkVertically(tween(FoldAnimMs, easing = MotionEasing)) + fadeOut(tween(FoldAnimMs)),
    ) { Column(content = content) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StylePromptEditorDialog(
    initial: String,
    defaultPrompt: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    val colors = LocalChatColors.current
    var draft by rememberSaveable { mutableStateOf(initial) }
    val titleText = stringResource(R.string.fu_studio_style_edit_title)

    JournalDialog(onDismissRequest = onDismiss, properties = DialogProperties(decorFitsSystemWindows = false)) {
        Column(modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
            Text(titleText, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.semantics { heading() })
            Spacer(Modifier.height(6.dp))
            Text(stringResource(R.string.fu_studio_style_edit_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.fieldBackground, SketchShapes.Small)
                    .crayonBorder(SketchShapes.Small, color = colors.outline, width = 1.2.dp, seed = 13)
                    .padding(12.dp),
            ) {
                BasicTextField(
                    value = draft,
                    onValueChange = { draft = it.take(1600) },
                    minLines = 5,
                    maxLines = 10,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface, lineHeight = 20.sp),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = titleText },
                    decorationBox = { inner ->
                        Box {
                            if (draft.isEmpty()) {
                                Text(defaultPrompt, style = MaterialTheme.typography.bodySmall, color = colors.placeholder, maxLines = 4, overflow = TextOverflow.Ellipsis)
                            }
                            inner()
                        }
                    },
                )
            }
            Spacer(Modifier.height(14.dp))
            FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                JournalDialogAction(stringResource(R.string.fu_studio_style_reset), onClick = { draft = defaultPrompt })
                JournalDialogAction(stringResource(R.string.action_cancel), onClick = onDismiss)
                JournalDialogAction(stringResource(R.string.action_save), primary = true, onClick = { onSave(draft) })
            }
        }
    }
}

private fun slotPlaceholderIcon(slot: CharacterAssetSlot): ImageVector = when (slot) {
    CharacterAssetSlot.AVATAR_DAY -> AppIcons.Sun
    CharacterAssetSlot.AVATAR_NIGHT -> AppIcons.Moon
    CharacterAssetSlot.SPLASH_BLISS -> AppIcons.Sun
    CharacterAssetSlot.SPLASH_POUT -> AppIcons.Moon
    CharacterAssetSlot.SPLASH_SHOCK -> AppIcons.Award
    CharacterAssetSlot.SPLASH_SHY -> AppIcons.Brush
    CharacterAssetSlot.SPLASH_SLEEPY -> AppIcons.CloudChat
    CharacterAssetSlot.SPLASH_WINK -> AppIcons.Wand
    CharacterAssetSlot.DRAWER_1 -> AppIcons.JournalBook
    CharacterAssetSlot.DRAWER_2 -> AppIcons.Brain
    CharacterAssetSlot.DRAWER_3 -> AppIcons.Sticker
    CharacterAssetSlot.DRAWER_4 -> AppIcons.Sun
    CharacterAssetSlot.DRAWER_5 -> AppIcons.Moon
    CharacterAssetSlot.DRAWER_6 -> AppIcons.NotePen
}
