package com.simplechat.app.ui.common

import android.content.res.Configuration
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.media.StickerDesign
import com.simplechat.app.media.StickerTemplate
import com.simplechat.app.media.StickerTemplates
import com.simplechat.app.media.rememberVaultThumbnail
import com.simplechat.app.ui.settings.FieldBox
import com.simplechat.app.ui.settings.SettingsNavRow
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.SimpleChatTheme
import com.simplechat.app.ui.theme.ThemeMode
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun StickerTemplateSettingsRow(templates: StickerTemplates, enabled: Boolean) {
    var open by rememberSaveable { mutableStateOf(false) }
    SettingsNavRow(
        icon = AppIcons.Sticker,
        label = stringResource(R.string.sticker_templates_title),
        value = templates.active?.name ?: stringResource(R.string.sticker_templates_default),
        hint = stringResource(R.string.sticker_templates_hint),
        modifier = if (enabled) Modifier else Modifier.alpha(.5f).semantics { disabled() },
        onClick = { if (enabled) open = true },
    )
    if (open) StickerTemplateManager(templates.items, templates.active?.id.orEmpty(), enabled, onDismiss = { open = false })
}

private data class TemplateDraft(val id: String?, val design: StickerDesign)

@Composable
internal fun StickerTemplateManager(
    templates: List<StickerTemplate>,
    selectedId: String?,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onPickForSticker: ((StickerTemplate?) -> Unit)? = null,
    styleOnly: Boolean = false,
) {
    val store = (LocalContext.current.applicationContext as App).container.stickerTemplates
    val scope = rememberCoroutineScope()
    val startWithEditor = remember { onPickForSticker != null && templates.isEmpty() }
    var draft by remember {
        mutableStateOf(if (startWithEditor) TemplateDraft(null, StickerDesign()) else null)
    }
    var removing by remember { mutableStateOf<StickerTemplate?>(null) }
    var busy by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val available = enabled && !busy && !importing
    val editor = draft
    val duplicateName = editor != null && templates.any {
        it.id != editor.id && it.name.equals(editor.design.name.trim(), ignoreCase = true)
    }
    fun change(block: suspend () -> Unit) {
        if (!enabled || busy || importing) return
        busy = true
        failed = false
        scope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } finally {
                busy = false
            }
        }
    }
    fun back() {
        if (busy || importing) return
        failed = false
        if (editor == null || startWithEditor) onDismiss() else draft = null
    }
    fun select(item: StickerTemplate?) {
        if (onPickForSticker != null) onPickForSticker(item)
        else change { store.select(item?.id.orEmpty()); onDismiss() }
    }
    JournalDialog(onDismissRequest = ::back, properties = DialogProperties(decorFitsSystemWindows = false)) {
        val title = when {
            editor == null -> R.string.sticker_templates_title
            editor.id == null -> R.string.sticker_templates_new
            else -> R.string.sticker_templates_edit
        }
        val titleText = stringResource(title)
        if (editor == null) {
            StickerTemplateListHeader(titleText, forSticker = onPickForSticker != null)
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f, fill = false).selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                item {
                    TemplateOption(
                        name = stringResource(R.string.sticker_templates_default),
                        selected = selectedId == "", enabled = available, preview = null,
                        onSelect = { select(null) },
                    )
                }
                items(templates, key = { it.id }) { item ->
                    TemplateOption(
                        name = item.name, selected = item.id == selectedId, enabled = available,
                        preview = (if (styleOnly) item.styleFile else item.characterFile ?: item.styleFile)?.let { name ->
                            try { store.file(name) } catch (_: IllegalArgumentException) { null }
                        },
                        onSelect = { select(item) },
                        onEdit = { change { draft = TemplateDraft(item.id, store.load(item)) } },
                        onDelete = { removing = item },
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())
                    .padding(vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(titleText, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                val name = stringResource(R.string.sticker_templates_name)
                Text(name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FieldBox {
                    BasicTextField(
                        value = editor.design.name,
                        onValueChange = { input ->
                            if (input.length <= 24) {
                                val clean = input.replace('\n', ' ').replace('\r', ' ')
                                draft = editor.copy(design = editor.design.copy(name = clean))
                            }
                        },
                        enabled = available, singleLine = true,
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = name },
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    )
                }
                if (duplicateName) Text(
                    stringResource(R.string.sticker_templates_duplicate),
                    style = MaterialTheme.typography.bodySmall, color = LocalChatColors.current.dangerText,
                )
                StickerDesignFields(
                    design = editor.design,
                    onChange = { draft = editor.copy(design = it) },
                    enabled = available,
                    onLoading = { importing = it },
                )
            }
        }
        if (failed) Text(
            stringResource(R.string.sticker_templates_error), Modifier.padding(top = 8.dp),
            style = MaterialTheme.typography.bodySmall, color = LocalChatColors.current.dangerText,
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (busy) CircularProgressIndicator(Modifier.align(Alignment.CenterVertically).size(20.dp), strokeWidth = 2.dp)
            JournalDialogAction(
                stringResource(if (editor == null) R.string.action_close else R.string.action_cancel),
                enabled = !busy && !importing, onClick = ::back,
            )
            if (editor == null) {
                JournalDialogAction(
                    stringResource(R.string.sticker_templates_new), icon = AppIcons.PlusCircle,
                    primary = true, enabled = available,
                    onClick = { failed = false; draft = TemplateDraft(null, StickerDesign()) },
                )
            } else {
                JournalDialogAction(
                    stringResource(if (onPickForSticker == null) R.string.sticker_templates_save else R.string.sticker_tune_save_pick),
                    primary = true,
                    enabled = available && editor.design.name.isNotBlank() && !duplicateName,
                    onClick = {
                        change {
                            val saved = store.save(editor.id, editor.design, activate = onPickForSticker == null)
                            if (onPickForSticker != null) onPickForSticker(saved) else draft = null
                        }
                    },
                )
            }
        }
    }
    removing?.let { item ->
        AppConfirmDialog(
            title = stringResource(R.string.sticker_templates_delete, item.name),
            message = stringResource(R.string.sticker_templates_delete_hint),
            confirmText = stringResource(R.string.action_delete),
            destructive = true,
            onDismiss = { removing = null },
            onConfirm = { removing = null; change { store.delete(item.id) } },
        )
    }
}

@Composable
private fun TemplateOption(
    name: String,
    selected: Boolean,
    enabled: Boolean,
    preview: File?,
    onSelect: () -> Unit,
    onEdit: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
) {
    val colors = LocalChatColors.current
    val rowShape = SketchShapes.Chip
    val thumbnail = rememberVaultThumbnail(preview)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(rowShape)
            .background(if (selected) colors.capsuleSelected else colors.fieldBackground, rowShape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 54.dp)
                .selectable(selected, enabled, role = Role.RadioButton, onClick = onSelect)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (thumbnail == null) {
                Icon(AppIcons.Palette, null, Modifier.size(30.dp), tint = colors.actionText)
            } else {
                Image(thumbnail, null, Modifier.size(38.dp).clip(SketchShapes.Small), contentScale = ContentScale.Crop)
            }
            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            AppMenuCheck(selected)
        }
        if (onEdit != null && onDelete != null) {
            var expanded by remember { mutableStateOf(false) }
            Box {
                IconCircleButton(
                    AppIcons.More, stringResource(R.string.sticker_templates_more, name),
                    onClick = { expanded = true }, size = 48.dp, enabled = enabled,
                )
                AppMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    AppMenuItem(stringResource(R.string.action_edit), AppIcons.Edit) { expanded = false; onEdit() }
                    AppMenuItem(stringResource(R.string.action_delete), AppIcons.Trash, destructive = true) {
                        expanded = false
                        onDelete()
                    }
                }
            }
        }
    }
}

@Composable
private fun StickerTemplateListHeader(titleText: String, forSticker: Boolean = false) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = titleText,
            modifier = Modifier.weight(1f, fill = false).semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        HelpInfoButton(
            title = titleText,
            message = stringResource(if (forSticker) R.string.sticker_tune_schemes_help else R.string.sticker_templates_scope),
        )
    }
}

@Preview(name = "Sticker templates · day", locale = "zh", widthDp = 390)
@Preview(name = "Sticker templates · night", locale = "zh", widthDp = 390, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun StickerTemplateListPreview() {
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
            ) {
                StickerTemplateListHeader(stringResource(R.string.sticker_templates_title))
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    TemplateOption(
                        name = stringResource(R.string.sticker_templates_default),
                        selected = true,
                        enabled = true,
                        preview = null,
                        onSelect = {},
                    )
                    TemplateOption(
                        name = "水彩画风",
                        selected = false,
                        enabled = true,
                        preview = null,
                        onSelect = {},
                        onEdit = {},
                        onDelete = {},
                    )
                    TemplateOption(
                        name = "复古像素",
                        selected = false,
                        enabled = true,
                        preview = null,
                        onSelect = {},
                        onEdit = {},
                        onDelete = {},
                    )
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    JournalDialogAction(stringResource(R.string.action_close), onClick = {})
                    JournalDialogAction(
                        stringResource(R.string.sticker_templates_new),
                        icon = AppIcons.PlusCircle,
                        primary = true,
                        onClick = {},
                    )
                }
            }
        }
    }
}
