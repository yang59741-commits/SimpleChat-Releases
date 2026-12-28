package com.simplechat.app.ui.common

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.chat.CustomStickerRecord
import com.simplechat.app.ui.settings.SettingsCard
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CategoryActionBar(
    category: CharacterAssetCategory,
    batch: CharacterDrawBatch,
    estimate: String,
    stickerCount: Int,
    canDraw: Boolean,
    busy: Boolean,
    onCopyCategoryPrompt: () -> Unit,
    onBatchDraw: () -> Unit,
    onPreviewSplash: () -> Unit,
) {
    val categoryTitle = stringResource(category.labelRes)
    val stickers = category == CharacterAssetCategory.STICKER
    val helpMessage = if (stickers) {
        "${stringResource(category.descriptionRes)}\n\n${stringResource(R.string.fu_studio_sticker_count_tip, stickerCount)}"
    } else {
        stringResource(category.descriptionRes)
    }
    val progressText = if (stickers) stringResource(R.string.character_studio_library_count, stickerCount)
        else "${batch.replacements}/${batch.count}"

    SettingsCard {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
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
            Text(
                text = estimate,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (category == CharacterAssetCategory.SPLASH) {
                    CapsuleButton(stringResource(R.string.fu_studio_preview_splash), onClick = onPreviewSplash)
                }
                CapsuleButton(
                    text = stringResource(R.string.fu_studio_batch_short, batch.count),
                    selected = canDraw,
                    enabled = !busy,
                    onClick = onBatchDraw,
                )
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
internal fun StudioTitleWithHelp(title: String, message: String, bold: Boolean, modifier: Modifier = Modifier) {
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

@Immutable
internal data class StudioGenerationProgress(val currentLabel: String, val currentIndex: Int = 1, val totalCount: Int = 1)

@Immutable
internal data class StudioBatchSummary(val succeeded: Int, val total: Int, val errors: List<String>)

@Composable
internal fun GenerationProgressBanner(progress: StudioGenerationProgress, onCancel: () -> Unit) {
    val colors = LocalChatColors.current
    val statusText = if (progress.totalCount > 1) {
        stringResource(R.string.fu_studio_progress_batch, progress.currentIndex, progress.totalCount, progress.currentLabel)
    } else {
        stringResource(R.string.fu_studio_progress_single, progress.currentLabel)
    }
    SettingsCard {
        Row(
            modifier = Modifier.fillMaxWidth().background(colors.capsuleSelected).padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.2.dp, color = MaterialTheme.colorScheme.primary)
            Text(statusText, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium), color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
            CapsuleButton(stringResource(R.string.action_cancel), leadingIcon = AppIcons.Close, onClick = onCancel)
        }
    }
}

@Composable
internal fun BatchSummaryBanner(summary: StudioBatchSummary, onDismiss: () -> Unit) {
    val colors = LocalChatColors.current
    val hasErrors = summary.errors.isNotEmpty()
    val header = if (!hasErrors) {
        stringResource(R.string.fu_studio_batch_done, summary.succeeded, summary.total)
    } else {
        stringResource(R.string.fu_studio_batch_partial, summary.succeeded, summary.total, summary.errors.size)
    }
    SettingsCard {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(header, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), color = if (hasErrors) colors.dangerText else MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                IconCircleButton(AppIcons.Close, stringResource(R.string.action_close), onClick = onDismiss, size = 30.dp, iconSize = 16.dp)
            }
            summary.errors.take(4).forEach { err ->
                Text(text = "• $err", style = MaterialTheme.typography.labelSmall, color = colors.dangerText)
            }
        }
    }
}
