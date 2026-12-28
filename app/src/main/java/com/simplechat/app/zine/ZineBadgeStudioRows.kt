package com.simplechat.app.zine

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.data.AttachmentImport
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.HelpInfoButton
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.JournalDialogAction
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.theme.LocalChatColors
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun BadgeReferenceRow(
    referenceUri: Uri?,
    previewOpen: Boolean,
    onTogglePreview: () -> Unit,
    onPick: () -> Unit,
    onClear: () -> Unit,
) {
    if (referenceUri == null) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(AppIcons.Image, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(stringResource(R.string.zine_badge_ref_title), style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold), color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.zine_badge_ref_empty), style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            BadgeMiniActionPill(icon = null, label = stringResource(R.string.zine_badge_ref_pick), primary = true, onClick = onPick)
        }
        return
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().clip(SketchShapes.Small).clickable(onClick = onTogglePreview).padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(AppIcons.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
            Text(
                text = stringResource(R.string.zine_badge_ref_title),
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(R.string.zine_badge_ref_ready),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
            )
            Icon(
                imageVector = if (previewOpen) AppIcons.ChevronUp else AppIcons.ChevronDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
        AnimatedVisibility(visible = previewOpen) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    BadgeReferencePreviewThumbnail(uri = referenceUri)
                    Text(stringResource(R.string.zine_badge_ref_selected), style = MaterialTheme.typography.labelSmall.copy(lineHeight = 16.sp), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    BadgeMiniActionPill(icon = AppIcons.Upload, label = stringResource(R.string.zine_badge_ref_change), primary = false, onClick = onPick)
                    BadgeMiniActionPill(icon = AppIcons.Close, label = stringResource(R.string.zine_badge_ref_clear), primary = false, onClick = onClear)
                }
            }
        }
    }
}

@Composable
internal fun BadgePromptRow(
    promptDraft: String,
    promptOpen: Boolean,
    isPromptModified: Boolean,
    canResetPrompt: Boolean,
    onToggleOpen: () -> Unit,
    onDraftChange: (String) -> Unit,
    onCopy: () -> Unit,
    onSave: () -> Unit,
    onReset: () -> Unit,
) {
    val colors = LocalChatColors.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().clip(SketchShapes.Small).clickable(onClick = onToggleOpen).padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(AppIcons.Palette, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.zine_badge_prompt_card_title),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                HelpInfoButton(title = stringResource(R.string.zine_badge_prompt_guide_title), message = stringResource(R.string.zine_badge_prompt_guide_body))
            }
            Text(
                text = stringResource(if (canResetPrompt) R.string.zine_badge_prompt_custom else R.string.zine_badge_prompt_default),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 11.sp,
                    fontWeight = if (canResetPrompt) FontWeight.Bold else FontWeight.Normal,
                ),
                color = if (canResetPrompt) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            Icon(
                imageVector = if (promptOpen) AppIcons.ChevronUp else AppIcons.ChevronDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
        AnimatedVisibility(visible = promptOpen) {
            Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier.fillMaxWidth().background(colors.fieldBackground, SketchShapes.Small)
                        .border(1.2.dp, colors.outline, SketchShapes.Small).padding(horizontal = 10.dp, vertical = 9.dp),
                ) {
                    BasicTextField(
                        value = promptDraft,
                        onValueChange = onDraftChange,
                        textStyle = MaterialTheme.typography.bodySmall.copy(
                            color = MaterialTheme.colorScheme.onSurface, fontFamily = FontFamily.Monospace, lineHeight = 18.sp,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        minLines = 3, maxLines = 6, modifier = Modifier.fillMaxWidth(),
                        decorationBox = { inner ->
                            if (promptDraft.isEmpty()) {
                                Text(stringResource(R.string.zine_badge_prompt_placeholder), style = MaterialTheme.typography.bodySmall, color = colors.placeholder)
                            }
                            inner()
                        },
                    )
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    BadgeMiniActionPill(icon = AppIcons.Copy, label = stringResource(R.string.zine_badge_prompt_copy), primary = false, onClick = onCopy)
                    BadgeMiniActionPill(
                        icon = AppIcons.Check, label = stringResource(R.string.zine_badge_prompt_save),
                        primary = isPromptModified, enabled = isPromptModified, onClick = onSave,
                    )
                    if (canResetPrompt) {
                        JournalDialogAction(stringResource(R.string.zine_badge_prompt_reset), onClick = onReset)
                    }
                }
            }
        }
    }
}

@Composable
private fun BadgeReferencePreviewThumbnail(uri: Uri) {
    val context = LocalContext.current
    val colors = LocalChatColors.current
    var preview by remember(uri) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(uri) {
        preview = withContext(Dispatchers.IO) {
            runCatching { AttachmentImport.decodeImage(context, uri, maxSide = 256).asImageBitmap() }.getOrNull()
        }
    }
    Box(
        modifier = Modifier
            .size(52.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(colors.fieldBackground)
            .border(1.dp, colors.outline, RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center,
    ) {
        val bitmap = preview
        if (bitmap != null) {
            Image(bitmap = bitmap, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Icon(AppIcons.Image, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
internal fun BadgeStudioSlotRow(
    slot: ZineBadgeSlot,
    title: String,
    tone: ZineStampTone,
    customFile: File?,
    canDrawPrimary: Boolean,
    isGenerating: Boolean,
    actionsEnabled: Boolean,
    onUpload: () -> Unit,
    onGenerate: () -> Unit,
    onRestore: () -> Unit,
) {
    val colors = LocalChatColors.current
    val hasCustom = customFile != null
    var menuOpen by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ZineBadgePreview(slot = slot, tone = tone, customFile = customFile, size = 40.dp)
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BadgeMiniActionPill(
                icon = null,
                label = stringResource(if (isGenerating) R.string.zine_badge_action_generating else R.string.zine_badge_draw_short),
                primary = canDrawPrimary,
                loading = isGenerating,
                enabled = actionsEnabled,
                onClick = onGenerate,
            )
            Box {
                IconCircleButton(
                    icon = AppIcons.More,
                    contentDescription = stringResource(R.string.med_more),
                    onClick = { menuOpen = true },
                    enabled = actionsEnabled,
                    size = 34.dp,
                    iconSize = 18.dp,
                    outlined = false,
                    background = null,
                    tint = colors.actionText,
                )
                AppMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    AppMenuItem(stringResource(R.string.zine_badge_action_upload), icon = AppIcons.Upload) {
                        menuOpen = false
                        onUpload()
                    }
                    if (hasCustom) {
                        AppMenuItem(stringResource(R.string.zine_badge_action_restore), icon = AppIcons.Refresh) {
                            menuOpen = false
                            onRestore()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BadgeMiniActionPill(
    icon: ImageVector? = null,
    label: String,
    primary: Boolean,
    enabled: Boolean = true,
    loading: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = LocalChatColors.current
    val bg = when {
        primary && enabled -> MaterialTheme.colorScheme.primary
        primary -> MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
        else -> colors.fieldBackground
    }
    val fg = when {
        primary -> MaterialTheme.colorScheme.onPrimary
        enabled -> MaterialTheme.colorScheme.onSurface
        else -> colors.placeholder
    }
    Box(
        modifier = Modifier
            .crayonPressable(
                shape = SketchShapes.Pill,
                background = bg,
                borderWidth = if (primary) 0.dp else 1.1.dp,
                enabled = enabled,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            if (loading) {
                CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.6.dp, color = fg)
            } else if (icon != null) {
                Icon(imageVector = icon, contentDescription = null, tint = fg, modifier = Modifier.size(12.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 11.5.sp,
                    fontWeight = if (primary) FontWeight.Bold else FontWeight.Medium,
                ),
                color = fg,
                maxLines = 1,
            )
        }
    }
}
