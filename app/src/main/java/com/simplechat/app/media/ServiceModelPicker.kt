package com.simplechat.app.media

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.ModelVendorBadge
import com.simplechat.app.ui.common.SegmentedSwitch
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.theme.LocalChatColors

@Composable
internal fun ServiceModelPicker(
    service: MediaService,
    choices: List<ModelChoice>,
    selected: String,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    var query by remember(service) { mutableStateOf("") }
    var showAll by remember(service) { mutableStateOf(false) }
    val results = remember(choices, query) {
        val term = query.trim()
        if (term.isEmpty()) choices else choices.filter {
            it.model.id.contains(term, ignoreCase = true) || it.model.name.contains(term, ignoreCase = true)
        }
    }
    val matching = remember(results) { results.filter { it.matches } }
    val visible = if (showAll || matching.isEmpty()) results else matching
    val list = rememberLazyListState()
    LaunchedEffect(query, showAll) { list.scrollToItem(0) }
    val scheme = MaterialTheme.colorScheme
    val colors = LocalChatColors.current
    val title = when (service) {
        MediaService.IMAGE -> R.string.service_picker_image
        MediaService.VISION -> R.string.service_picker_vision
        MediaService.EMBEDDING -> R.string.service_picker_embedding
        MediaService.TTS -> R.string.service_picker_tts
    }
    JournalDialog(onDismissRequest = onDismiss, properties = DialogProperties(decorFitsSystemWindows = false)) {
        val focus = LocalFocusManager.current
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                Text(stringResource(title), Modifier.semantics { heading() }, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleMedium, color = scheme.onSurface, fontWeight = FontWeight.Bold)
                if (selected.isNotBlank()) {
                    Text(stringResource(R.string.service_picker_current, selected),
                        style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            IconCircleButton(AppIcons.Close, stringResource(R.string.action_close), onDismiss, size = 44.dp)
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).background(colors.fieldBackground, SketchShapes.Small)
                .crayonBorder(SketchShapes.Small, color = colors.outline, width = 1.dp)
                .padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(AppIcons.Search, null, Modifier.size(17.dp), tint = scheme.onSurfaceVariant)
            BasicTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.weight(1f).padding(vertical = 10.dp),
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = scheme.onSurface),
                cursorBrush = SolidColor(scheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                decorationBox = { field ->
                    Box {
                        if (query.isEmpty()) Text(stringResource(R.string.api_models_search_placeholder),
                            style = MaterialTheme.typography.bodyMedium, color = colors.placeholder,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        field()
                    }
                },
            )
            if (query.isNotEmpty()) {
                IconCircleButton(AppIcons.Close, stringResource(R.string.action_clear), { query = "" }, size = 40.dp)
            }
        }
        // 筛选和说明随列表滚动，键盘弹出时仍能浏览完整的模型 ID。
        LazyColumn(
            modifier = Modifier.weight(1f, fill = false).fillMaxWidth().heightIn(max = 460.dp).selectableGroup(),
            state = list,
            contentPadding = PaddingValues(top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            item {
                if (matching.isNotEmpty()) {
                    val matchesLabel = stringResource(R.string.service_picker_matches, matching.size)
                    val allLabel = stringResource(R.string.service_picker_all, results.size)
                    SegmentedSwitch(listOf(false, true), showAll, { showAll = it },
                        label = { if (it) allLabel else matchesLabel }, height = 48.dp)
                } else {
                    Text(stringResource(if (results.isEmpty()) R.string.models_search_empty else R.string.service_picker_unclassified),
                        style = MaterialTheme.typography.bodyMedium, color = scheme.onSurface)
                }
            }
            if (results.isNotEmpty()) item {
                Text(stringResource(R.string.service_picker_note), style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant)
            }
            items(visible, key = { it.model.id }) { choice ->
                ServiceModelOption(choice, choice.model.id == selected) { onSelect(choice.model.id) }
            }
        }
    }
}

@Composable
private fun ServiceModelOption(choice: ModelChoice, selected: Boolean, onClick: () -> Unit) {
    val colors = LocalChatColors.current
    val scheme = MaterialTheme.colorScheme
    val model = choice.model
    val hasName = model.name.isNotBlank() && model.name != model.id
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(SketchShapes.Small)
            .background(if (selected) colors.capsuleSelected else colors.card)
            .border(1.dp, if (selected) scheme.primary else colors.outline, SketchShapes.Small)
            .selectable(selected, role = Role.RadioButton, onClick = onClick).padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ModelVendorBadge(model.id, selected = selected)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            if (hasName) {
                Text(model.name, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurface,
                    fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text(model.id, style = if (hasName) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
                color = if (hasName) scheme.onSurfaceVariant else scheme.onSurface)
            choice.reason?.let {
                Text(stringResource(it), style = MaterialTheme.typography.labelMedium, color = scheme.primary)
            }
            choice.price?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
        }
        if (selected) Icon(AppIcons.Check, null, Modifier.size(18.dp), tint = scheme.primary)
    }
}
