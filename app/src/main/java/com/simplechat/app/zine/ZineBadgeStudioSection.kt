package com.simplechat.app.zine

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.balance.ImageUsageEntry
import com.simplechat.app.data.AttachmentImport
import com.simplechat.app.data.userMessage
import com.simplechat.app.media.ImageOptions
import com.simplechat.app.media.MediaConfig
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.HelpInfoButton
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.JournalDialogAction
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.theme.LocalChatColors
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class ZineBadgeDrawGate { READY, MISSING_REFERENCE, MISSING_KEY }

internal fun zineBadgeDrawGate(hasReference: Boolean, hasImageKey: Boolean): ZineBadgeDrawGate = when {
    !hasReference -> ZineBadgeDrawGate.MISSING_REFERENCE
    !hasImageKey -> ZineBadgeDrawGate.MISSING_KEY
    else -> ZineBadgeDrawGate.READY
}

internal fun badgeSlotTitleRes(slot: ZineBadgeSlot): Int = when (slot) {
    ZineBadgeSlot.ATTENDANCE -> R.string.zine_badge_slot_attendance
    ZineBadgeSlot.SPRING -> R.string.zine_badge_season_spring
    ZineBadgeSlot.SUMMER -> R.string.zine_badge_season_summer
    ZineBadgeSlot.AUTUMN -> R.string.zine_badge_season_autumn
    ZineBadgeSlot.WINTER -> R.string.zine_badge_season_winter
}

internal fun badgeSlotHintRes(slot: ZineBadgeSlot): Int = when (slot) {
    ZineBadgeSlot.ATTENDANCE -> R.string.zine_badge_slot_attendance_hint
    ZineBadgeSlot.SPRING -> R.string.zine_badge_season_spring_hint
    ZineBadgeSlot.SUMMER -> R.string.zine_badge_season_summer_hint
    ZineBadgeSlot.AUTUMN -> R.string.zine_badge_season_autumn_hint
    ZineBadgeSlot.WINTER -> R.string.zine_badge_season_winter_hint
}

@Composable
internal fun ZineBadgeStudioSection(
    settings: ZineSettings,
    mediaConfig: MediaConfig?,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val container = remember(context) { (context.applicationContext as App).container }
    val colors = LocalChatColors.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    var studioExpanded by rememberSaveable { mutableStateOf(false) }
    var refPreviewOpen by rememberSaveable { mutableStateOf(false) }
    var promptOpen by rememberSaveable { mutableStateOf(false) }

    val savedPrompt = settings.customBadgePrompt.ifBlank { ZineBadgePrompts.DEFAULT_STYLE_PROMPT }
    var promptDraft by rememberSaveable(savedPrompt) { mutableStateOf(savedPrompt) }

    var pendingUploadSlot by rememberSaveable { mutableStateOf<ZineBadgeSlot?>(null) }
    var uploading by remember { mutableStateOf(false) }
    var referenceUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var generatingSlot by remember { mutableStateOf<ZineBadgeSlot?>(null) }
    var confirmSlot by remember(mediaConfig, referenceUri) { mutableStateOf<ZineBadgeSlot?>(null) }
    var studioNotice by remember { mutableStateOf<String?>(null) }
    var studioError by remember { mutableStateOf<String?>(null) }

    fun slotLabel(slot: ZineBadgeSlot): String = resources.getString(badgeSlotTitleRes(slot))

    val badgeUploadPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val slot = pendingUploadSlot
        pendingUploadSlot = null
        if (uri != null && slot != null) {
            uploading = true
            studioNotice = null
            studioError = null
            scope.launch {
                try {
                    container.zineStore.importBadge(context, slot, uri).fold(
                        onSuccess = { studioNotice = resources.getString(R.string.zine_badge_uploaded, slotLabel(slot)) },
                        onFailure = { studioError = resources.getString(R.string.zine_badge_upload_failed, slotLabel(slot)) },
                    )
                } finally {
                    uploading = false
                }
            }
        }
    }

    val referencePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            referenceUri = uri
            refPreviewOpen = false
            studioError = null
        }
    }

    fun pickReference() {
        referencePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    fun generateBadgeForSlot(slot: ZineBadgeSlot, confirmed: Boolean = false) {
        if (generatingSlot != null || uploading) return
        val cfg = mediaConfig
        val refUriSnapshot = referenceUri
        when (zineBadgeDrawGate(refUriSnapshot != null, cfg?.hasImageApiKey == true)) {
            ZineBadgeDrawGate.MISSING_REFERENCE -> {
                studioNotice = null
                studioError = resources.getString(R.string.zine_badge_need_ref_toast)
                return
            }
            ZineBadgeDrawGate.MISSING_KEY -> {
                studioNotice = null
                studioError = resources.getString(R.string.zine_badge_need_key_toast)
                return
            }
            ZineBadgeDrawGate.READY -> Unit
        }
        if (cfg == null || refUriSnapshot == null) return
        if (!confirmed) {
            confirmSlot = slot
            return
        }
        val activePrompt = promptDraft.trim().ifBlank { ZineBadgePrompts.DEFAULT_STYLE_PROMPT }
        generatingSlot = slot
        studioNotice = null
        studioError = null
        scope.launch {
            try {
                val refAttachment = AttachmentImport.image(context, refUriSnapshot).getOrThrow()
                val fullPrompt = ZineBadgePrompts.buildGenerationPrompt(activePrompt, slot, hasReference = true)
                val generated = container.mediaApi.generateImage(config = cfg, prompt = fullPrompt, reference = refAttachment)
                runCatching {
                    val costFen = ImageOptions.estimatedCostFen(1, ImageOptions(), ImageOptions.pricingModel(cfg), generated)
                    container.tokenLedgerStore.appendImage(
                        ImageUsageEntry(
                            id = "zine-badge-${UUID.randomUUID()}",
                            model = cfg.imageModel, source = "zine", referenceCount = 1,
                            estimatedCostFen = costFen, createdAt = System.currentTimeMillis(),
                        ),
                    )
                }
                container.zineStore.saveBadgeFromAttachment(context, slot, generated).getOrThrow()
                studioNotice = resources.getString(R.string.zine_badge_generated, slotLabel(slot))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                studioError = resources.getString(R.string.zine_badge_generate_failed, slotLabel(slot), e.userMessage())
            } finally {
                generatingSlot = null
            }
        }
    }

    confirmSlot?.let { slot ->
        AppConfirmDialog(
            title = stringResource(R.string.zine_badge_confirm_title, slotLabel(slot)),
            message = stringResource(R.string.zine_badge_confirm_body, mediaConfig?.imageModel.orEmpty()),
            confirmText = stringResource(R.string.zine_badge_action_generate),
            onDismiss = { confirmSlot = null },
            onConfirm = {
                confirmSlot = null
                generateBadgeForSlot(slot, confirmed = true)
            },
        )
    }

    val effectiveExpanded = studioExpanded || generatingSlot != null
    val customCount = ZineBadgeSlot.entries.count { container.zineStore.badgeFile(it, settings)?.isFile == true }
    val hasImageKey = mediaConfig?.hasImageApiKey == true

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .hardShadow(SketchShapes.Card)
            .background(colors.card, SketchShapes.Card)
            .crayonBorder(SketchShapes.Card, seed = 79)
            .padding(14.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(SketchShapes.Small)
                .clickable(enabled = generatingSlot == null) { studioExpanded = !studioExpanded }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(AppIcons.Palette, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.zine_badge_studio_title),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                HelpInfoButton(
                    title = stringResource(R.string.zine_badge_studio_title),
                    message = stringResource(R.string.zine_badge_studio_sub),
                )
            }
            Text(
                text = "$customCount/${ZineBadgeSlot.entries.size}",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold),
                color = if (customCount > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Icon(
                imageVector = if (effectiveExpanded) AppIcons.ChevronUp else AppIcons.ChevronDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }

        AnimatedVisibility(visible = effectiveExpanded) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                DashedDivider()
                BadgeReferenceRow(
                    referenceUri = referenceUri,
                    previewOpen = refPreviewOpen,
                    onTogglePreview = { refPreviewOpen = !refPreviewOpen },
                    onPick = ::pickReference,
                    onClear = {
                        referenceUri = null
                        refPreviewOpen = false
                    },
                )
                DashedDivider()
                val isPromptModified = promptDraft.trim() != savedPrompt.trim()
                val canResetPrompt = settings.customBadgePrompt.isNotBlank() ||
                    promptDraft.trim() != ZineBadgePrompts.DEFAULT_STYLE_PROMPT
                BadgePromptRow(
                    promptDraft = promptDraft,
                    promptOpen = promptOpen,
                    isPromptModified = isPromptModified,
                    canResetPrompt = canResetPrompt,
                    onToggleOpen = { promptOpen = !promptOpen },
                    onDraftChange = { if (it.length <= 800) promptDraft = it },
                    onCopy = {
                        val textToCopy = promptDraft.trim().ifBlank { ZineBadgePrompts.DEFAULT_STYLE_PROMPT }
                        clipboard.setText(AnnotatedString(textToCopy))
                        studioError = null
                        studioNotice = resources.getString(R.string.zine_badge_prompt_copied)
                    },
                    onSave = {
                        container.zineStore.updateCustomBadgePrompt(promptDraft)
                        studioError = null
                        studioNotice = resources.getString(R.string.zine_badge_prompt_saved)
                    },
                    onReset = {
                        container.zineStore.resetCustomBadgePrompt()
                        promptDraft = ZineBadgePrompts.DEFAULT_STYLE_PROMPT
                        studioError = null
                        studioNotice = resources.getString(R.string.zine_badge_prompt_reset_done)
                    },
                )

                if (!hasImageKey) {
                    Text(
                        text = stringResource(R.string.zine_badge_need_key_toast),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.warningText,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                studioNotice?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                studioError?.let { err ->
                    Text(text = err, style = MaterialTheme.typography.labelSmall, color = colors.dangerText)
                }

                DashedDivider()

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ZineBadgeSlot.entries.forEachIndexed { index, slot ->
                        if (index > 0) DashedDivider()
                        val customFile = container.zineStore.badgeFile(slot, settings)?.takeIf { it.isFile }
                        val isGeneratingThis = generatingSlot == slot
                        val anyGenerating = generatingSlot != null
                        BadgeStudioSlotRow(
                            slot = slot,
                            title = stringResource(badgeSlotTitleRes(slot)),
                            tone = settings.stampTone,
                            customFile = customFile,
                            canDrawPrimary = hasImageKey && referenceUri != null,
                            isGenerating = isGeneratingThis,
                            actionsEnabled = !anyGenerating && !uploading,
                            onUpload = {
                                pendingUploadSlot = slot
                                badgeUploadPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            },
                            onGenerate = { generateBadgeForSlot(slot) },
                            onRestore = {
                                container.zineStore.resetBadge(slot)
                                studioError = null
                                studioNotice = resources.getString(R.string.zine_badge_restored, slotLabel(slot))
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BadgeReferenceRow(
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
private fun BadgePromptRow(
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
private fun BadgeStudioSlotRow(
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
