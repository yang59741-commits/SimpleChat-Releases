package com.simplechat.app.ui.chat

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.media.rememberVaultThumbnail
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.LoadedImage
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftLineWidth
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.dashedBorder
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val DefaultStickerAsset = "stickers/alie/alie_happy.webp"
private val SchemeCardWidth = 78.dp
private val SchemeThumbSize = 68.dp

private val defaultStickerThumbCache = ConcurrentHashMap<Int, ImageBitmap>(2)

private val NightStickerThumbFilter = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            0.90f, 0.04f, 0.01f, 0f, 2f,
            0.01f, 0.91f, 0.01f, 0f, 2f,
            0.01f, 0.02f, 0.86f, 0f, 2f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)
@Composable
internal fun PoseReferenceCard(
    hasPose: Boolean,
    imageState: LoadedImage?,
    enabled: Boolean,
    importing: Boolean,
    error: String?,
    onGallery: (() -> Unit)?,
    onCamera: (() -> Unit)?,
    onFile: (() -> Unit)?,
    onRemove: () -> Unit,
) {
    val colors = LocalChatColors.current
    val scheme = MaterialTheme.colorScheme
    val shape = SketchShapes.Chip
    val label = stringResource(R.string.sticker_tune_pose)
    val actionDesc = stringResource(if (hasPose) R.string.sticker_design_change else R.string.sticker_design_add, label)
    val hasPicker = onGallery != null || onCamera != null || onFile != null
    var menu by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.fieldBackground, shape)
                    .then(
                        if (hasPose) {
                            Modifier.crayonBorder(shape, color = colors.softLine, width = SoftLineWidth, seed = 5)
                        } else {
                            Modifier.dashedBorder(shape, color = colors.outline, width = 1.2.dp)
                        },
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(shape)
                        .clickable(enabled = enabled && hasPicker, role = Role.Button) { menu = true }
                        .semantics { contentDescription = actionDesc }
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val thumbShape = SketchShapes.Small
                    Box(
                        modifier = Modifier
                            .size(if (hasPose) 44.dp else 38.dp)
                            .clip(thumbShape)
                            .background(if (hasPose) colors.card else colors.capsuleSelected, thumbShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        when {
                            importing || imageState == LoadedImage.Loading -> {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            }
                            imageState is LoadedImage.Ready -> {
                                Image(
                                    bitmap = imageState.bitmap,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            imageState == LoadedImage.Missing -> {
                                Icon(AppIcons.Image, contentDescription = null, modifier = Modifier.size(18.dp), tint = colors.dangerText)
                            }
                            else -> {
                                Icon(AppIcons.PlusCircle, contentDescription = null, modifier = Modifier.size(20.dp), tint = colors.actionText)
                            }
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(1.dp),
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            color = scheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = when {
                                imageState == LoadedImage.Missing -> stringResource(R.string.err_image_read)
                                hasPose -> stringResource(R.string.sticker_tune_pose_replace)
                                else -> stringResource(R.string.sticker_tune_pose_add)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (imageState == LoadedImage.Missing) colors.dangerText else scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (hasPose) {
                    IconCircleButton(
                        icon = AppIcons.Trash,
                        contentDescription = stringResource(R.string.sticker_design_remove, label),
                        onClick = onRemove,
                        enabled = enabled,
                        size = 40.dp,
                        iconSize = 17.dp,
                        modifier = Modifier.padding(end = 6.dp),
                    )
                }
            }
            AppMenu(expanded = menu && enabled && hasPicker, onDismissRequest = { menu = false }, scrollable = true) {
                if (onGallery != null) {
                    AppMenuItem(stringResource(R.string.attach_gallery), AppIcons.Image) { menu = false; onGallery() }
                }
                if (onCamera != null) {
                    AppMenuItem(stringResource(R.string.attach_camera), AppIcons.Camera) { menu = false; onCamera() }
                }
                if (onFile != null) {
                    AppMenuItem(stringResource(R.string.attach_file), AppIcons.FileText) { menu = false; onFile() }
                }
            }
        }
        if (error != null) {
            Text(
                text = error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodySmall,
                color = colors.dangerText,
            )
        }
    }
}

@Composable
internal fun DefaultSchemeCard(
    name: String,
    thumbnail: ImageBitmap?,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalChatColors.current
    val scheme = MaterialTheme.colorScheme
    val dark = LocalIsDarkTheme.current
    SchemeThumbnailCard(
        name = name,
        selected = selected,
        enabled = enabled,
        loading = false,
        seed = 13,
        onClick = onClick,
    ) {
        if (thumbnail != null) {
            Image(
                bitmap = thumbnail,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                colorFilter = if (dark) NightStickerThumbFilter else null,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(4.dp),
            )
        } else {
            Icon(
                imageVector = AppIcons.Sticker,
                contentDescription = null,
                tint = if (selected) scheme.primary else colors.actionText,
                modifier = Modifier.size(26.dp),
            )
        }
    }
}

@Composable
internal fun CustomSchemeCard(
    option: StickerSchemeOption,
    selected: Boolean,
    enabled: Boolean,
    loading: Boolean,
    seed: Int,
    onClick: () -> Unit,
) {
    val colors = LocalChatColors.current
    val scheme = MaterialTheme.colorScheme
    val loadedThumbnail = if (option.previewBitmap == null && option.thumbnailFile != null) {
        rememberVaultThumbnail(option.thumbnailFile)
    } else {
        null
    }
    val thumbnail = option.previewBitmap ?: loadedThumbnail
    SchemeThumbnailCard(
        name = option.name,
        selected = selected,
        enabled = enabled,
        loading = loading,
        seed = seed,
        onClick = onClick,
    ) {
        if (thumbnail != null) {
            Image(
                bitmap = thumbnail,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                imageVector = AppIcons.Palette,
                contentDescription = null,
                tint = if (selected) scheme.primary else colors.actionText,
                modifier = Modifier.size(26.dp),
            )
        }
    }
}

@Composable
private fun SchemeThumbnailCard(
    name: String,
    selected: Boolean,
    enabled: Boolean,
    loading: Boolean,
    seed: Int,
    onClick: () -> Unit,
    thumbnailContent: @Composable () -> Unit,
) {
    val colors = LocalChatColors.current
    val scheme = MaterialTheme.colorScheme
    val shape = SketchShapes.Chip

    Column(
        modifier = Modifier
            .widthIn(min = SchemeCardWidth, max = 104.dp)
            .clip(shape)
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .size(SchemeThumbSize)
                .background(if (selected) colors.capsuleSelected else colors.fieldBackground, shape)
                .crayonBorder(
                    shape = shape,
                    color = if (selected) scheme.primary else colors.softLine,
                    width = if (selected) 2.dp else 1.dp,
                    seed = seed,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(shape),
                contentAlignment = Alignment.Center,
            ) {
                thumbnailContent()
                if (loading) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(colors.card.copy(alpha = 0.65f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    }
                }
            }
            if (selected) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(19.dp)
                        .background(colors.menuBackground, CircleShape)
                        .padding(1.5.dp)
                        .background(scheme.primary, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = AppIcons.Check,
                        contentDescription = null,
                        tint = scheme.onPrimary,
                        modifier = Modifier.size(11.dp),
                    )
                }
            }
        }
        Text(
            text = name,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            ),
            color = if (selected) colors.sayText else scheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
    }
}

@Composable
internal fun CreateSchemeCard(
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalChatColors.current
    val shape = SketchShapes.Chip
    val label = stringResource(R.string.sticker_tune_create_template)

    Column(
        modifier = Modifier
            .widthIn(min = SchemeCardWidth, max = 104.dp)
            .clip(shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .size(SchemeThumbSize)
                .background(colors.fieldBackground, shape)
                .dashedBorder(shape, color = colors.outline, width = 1.4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = AppIcons.Add,
                contentDescription = null,
                tint = if (enabled) colors.actionText else colors.placeholder,
                modifier = Modifier.size(24.dp),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (enabled) colors.actionText else colors.placeholder,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
    }
}

@Composable
internal fun rememberDefaultStickerThumbnail(): ImageBitmap? {
    val context = LocalContext.current
    val inspection = LocalInspectionMode.current
    val edgePx = with(LocalDensity.current) { SchemeThumbSize.roundToPx() }
    val sample = if (edgePx <= 128) 4 else 2
    defaultStickerThumbCache[sample]?.let { return it }
    if (inspection) {
        return remember(context, sample) {
            runCatching {
                val options = BitmapFactory.Options().apply { inSampleSize = sample }
                context.assets.open(DefaultStickerAsset).use { stream ->
                    BitmapFactory.decodeStream(stream, null, options)?.asImageBitmap()
                }
            }.getOrNull()
        }
    }
    var bitmap by remember(sample) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(context, sample) {
        bitmap = withContext(Dispatchers.IO) {
            defaultStickerThumbCache[sample] ?: runCatching {
                val options = BitmapFactory.Options().apply { inSampleSize = sample }
                context.assets.open(DefaultStickerAsset).use { stream ->
                    BitmapFactory.decodeStream(stream, null, options)?.asImageBitmap()
                }
            }.getOrNull()?.also { defaultStickerThumbCache[sample] = it }
        }
    }
    return bitmap
}
