package com.simplechat.app.ui.common

import android.widget.Toast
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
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
import com.simplechat.app.media.MediaConfig
import com.simplechat.app.media.StickerTemplates
import com.simplechat.app.ui.settings.RowDivider
import com.simplechat.app.ui.settings.SettingsCard
import com.simplechat.app.ui.settings.SettingsNavRow
import com.simplechat.app.ui.settings.SettingsSectionLabel
import com.simplechat.app.ui.theme.LocalChatColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
internal fun CharacterStudioSetup(
    kitStore: CharacterKitStore,
    kitState: CharacterKitState,
    scope: CoroutineScope,
    isBusy: Boolean,
    mediaConfig: MediaConfig,
    templates: StickerTemplates?,
    templateError: Boolean,
    effectiveStylePrompt: String,
    onOpenImageModelSettings: () -> Unit,
    onPickReference: () -> Unit,
    onCopyStyle: () -> Unit,
    onEditStyle: () -> Unit,
    onSaving: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    SettingsSectionLabel(stringResource(R.string.fu_studio_setup_section), help = stringResource(R.string.fu_studio_intro))
    SettingsCard {
        ReferencePhotoSection(
            kitStore = kitStore,
            hasReference = kitState.hasReference,
            referenceVersion = kitState.referenceVersion,
            enabled = kitState.initialized && !isBusy,
            onPick = onPickReference,
            onClear = {
                scope.launch {
                    kitStore.clearReference()
                    Toast.makeText(context, resources.getString(R.string.fu_studio_ref_cleared), Toast.LENGTH_SHORT).show()
                }
            },
        )
        if (kitState.hasReference || kitState.overrideVersion > 0L) {
            RowDivider()
            CharacterSwitchControls(
                active = kitState.overrideVersion > 0L,
                canApply = kitState.hasReference,
                enabled = kitState.initialized && !isBusy,
                onSwitch = { apply ->
                    scope.launch {
                        onSaving(true)
                        val ok = try { if (apply) kitStore.applyReferenceAsOverride() else kitStore.clearOverride() } finally { onSaving(false) }
                        val msg = when {
                            !ok -> R.string.character_switch_failed
                            apply -> R.string.character_switch_applied
                            else -> R.string.character_switch_restored
                        }
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    }
                },
            )
        }
        RowDivider()
        SettingsNavRow(
            icon = AppIcons.Key,
            label = stringResource(R.string.fu_studio_model_section),
            value = null,
            hint = if (mediaConfig.hasImageApiKey) mediaConfig.imageModel.ifBlank { "—" } else stringResource(R.string.fu_studio_model_key_missing),
            onClick = onOpenImageModelSettings,
        )
        RowDivider()
        StyleGuideRow(
            effectivePrompt = effectiveStylePrompt,
            isCustom = kitState.customStylePrompt.isNotBlank(),
            onCopy = onCopyStyle,
            onEdit = onEditStyle,
            onReset = {
                scope.launch {
                    kitStore.resetStylePrompt()
                    Toast.makeText(context, resources.getString(R.string.fu_studio_style_reset_done), Toast.LENGTH_SHORT).show()
                }
            },
        )
        RowDivider()
        templates?.let { StickerTemplateSettingsRow(it, enabled = !isBusy) }
        if (templateError) Text(stringResource(R.string.sticker_templates_error), Modifier.padding(16.dp),
            color = MaterialTheme.colorScheme.error)
    }
}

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
