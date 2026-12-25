package com.simplechat.app.ui.common

import android.content.res.Configuration
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.media.StickerDesign
import com.simplechat.app.media.rememberReferenceImagePicker
import com.simplechat.app.ui.chat.rememberAttachmentImageState
import com.simplechat.app.ui.settings.FieldBox
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.SimpleChatTheme
import com.simplechat.app.ui.theme.ThemeMode

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StickerDesignFields(
    design: StickerDesign,
    onChange: (StickerDesign) -> Unit,
    enabled: Boolean,
    onLoading: (Boolean) -> Unit = {},
    showCharacter: Boolean = true,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = LocalChatColors.current
    val styleLabel = stringResource(R.string.sticker_design_description)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (showCharacter) StickerImageField(
                stringResource(R.string.sticker_design_character), design.character, enabled,
                onChange = { onChange(design.copy(character = it)) },
                modifier = Modifier.weight(1f), onLoading = onLoading,
            )
            StickerImageField(
                stringResource(R.string.sticker_design_style), design.style, enabled,
                onChange = { onChange(design.copy(style = it)) },
                modifier = Modifier.weight(1f), onLoading = onLoading,
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val presets = listOf(
                R.string.sticker_design_native to "",
                R.string.sticker_design_watercolor to stringResource(R.string.sticker_design_watercolor_prompt),
                R.string.sticker_design_pixel to stringResource(R.string.sticker_design_pixel_prompt),
            )
            for ((label, prompt) in presets) {
                val active = if (prompt.isEmpty()) !design.customStyle else design.stylePrompt == prompt
                CapsuleButton(
                    text = stringResource(label),
                    selected = active,
                    enabled = enabled,
                    modifier = Modifier.semantics { selected = active },
                    onClick = {
                        onChange(design.copy(style = if (prompt.isEmpty()) null else design.style, stylePrompt = prompt))
                    },
                )
            }
        }
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = styleLabel,
                        modifier = Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.onSurface,
                    )
                    HelpInfoButton(
                        title = stringResource(R.string.sticker_design_style_help_title),
                        message = stringResource(R.string.sticker_design_style_hint),
                    )
                }
                Text(
                    text = "${design.stylePrompt.length} / 500",
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                )
            }
            FieldBox {
                BasicTextField(
                    value = design.stylePrompt,
                    onValueChange = { if (it.length <= 500) onChange(design.copy(stylePrompt = it)) },
                    enabled = enabled,
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = styleLabel },
                    minLines = 2,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = scheme.onSurface),
                    cursorBrush = SolidColor(scheme.primary),
                    decorationBox = { field ->
                        Box {
                            if (design.stylePrompt.isEmpty()) Text(stringResource(R.string.sticker_design_placeholder),
                                style = MaterialTheme.typography.bodyMedium, color = colors.placeholder)
                            field()
                        }
                    },
                )
            }
        }
    }
}

@Composable
internal fun StickerImageField(
    label: String,
    image: Attachment?,
    enabled: Boolean,
    onChange: (Attachment?) -> Unit,
    modifier: Modifier = Modifier,
    onLoading: (Boolean) -> Unit = {},
) {
    val colors = LocalChatColors.current
    val shape = SketchShapes.Chip
    var menu by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var error by remember(image) { mutableStateOf<String?>(null) }
    val editable = enabled && !loading
    val picker = rememberReferenceImagePicker(
        enabled = editable,
        onSelected = { onChange(it) },
        onError = { error = it },
        onLoading = {
            loading = it
            if (it) error = null
            onLoading(it)
        },
    )
    val action = stringResource(if (image == null) R.string.sticker_design_add else R.string.sticker_design_change, label)
    val preview = image?.let { rememberAttachmentImageState(it, with(LocalDensity.current) { 144.dp.roundToPx() }) }
    Column(modifier) {
        Box {
            Box(
                Modifier.fillMaxWidth().height(96.dp)
                    .then(if (image == null) Modifier.dashedBorder(shape, colors.actionText, width = 1.3.dp)
                        else Modifier.crayonBorder(shape, colors.softLine, width = SoftLineWidth))
                    .clip(shape).paper(colors.fieldBackground)
                    .clickable(enabled = editable, role = Role.Button) { menu = true }
                    .semantics { contentDescription = action }.padding(5.dp),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    loading || preview == LoadedImage.Loading -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    preview is LoadedImage.Ready -> Image(preview.bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    preview == LoadedImage.Missing -> Text(stringResource(R.string.err_image_read),
                        style = MaterialTheme.typography.bodySmall, color = colors.dangerText)
                    else -> Icon(AppIcons.PlusCircle, null, Modifier.size(26.dp), tint = colors.actionText)
                }
            }
            AppMenu(expanded = menu && editable, onDismissRequest = { menu = false }, scrollable = true) {
                AppMenuItem(stringResource(R.string.attach_gallery), AppIcons.Image) { menu = false; picker.gallery() }
                AppMenuItem(stringResource(R.string.attach_camera), AppIcons.Camera) { menu = false; picker.camera() }
                AppMenuItem(stringResource(R.string.attach_file), AppIcons.FileText) { menu = false; picker.file() }
            }
        }
        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface)
            if (image != null) {
                IconCircleButton(AppIcons.Trash, stringResource(R.string.sticker_design_remove, label),
                    onClick = { error = null; onChange(null) }, enabled = editable, size = 44.dp, iconSize = 17.dp)
            }
        }
        error?.let {
            Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodySmall, color = colors.dangerText)
        }
    }
}

@Preview(name = "Sticker design fields · day", locale = "zh", widthDp = 390)
@Preview(name = "Sticker design fields · night", locale = "zh", widthDp = 390, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun StickerDesignFieldsPreview() {
    SimpleChatTheme(themeMode = ThemeMode.SYSTEM) {
        val colors = LocalChatColors.current
        val shape = SketchShapes.Card
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .paper()
                .padding(20.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .hardShadow(shape, cacheMask = false)
                    .background(colors.menuBackground, shape)
                    .crayonBorder(shape, color = colors.softLine, width = SoftLineWidth, seed = 17)
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = stringResource(R.string.sticker_templates_new),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                StickerDesignFields(
                    design = StickerDesign(stylePrompt = ""),
                    onChange = {},
                    enabled = true,
                )
            }
        }
    }
}
