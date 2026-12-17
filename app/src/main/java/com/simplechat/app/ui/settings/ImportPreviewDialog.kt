package com.simplechat.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.data.ImportMode
import com.simplechat.app.data.ImportPreview
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.SheetButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow

@Composable
internal fun ImportPreviewDialog(
    mode: ImportMode,
    load: suspend ((Float) -> Unit) -> ImportPreview,
    onChangeMode: () -> Unit,
    onDismiss: () -> Unit,
    onError: (Exception) -> Unit,
    onConfirm: () -> Unit,
) {
    var result by remember(mode) { mutableStateOf<ImportPreview?>(null) }
    val progress = remember(mode) { MutableStateFlow(0f) }
    LaunchedEffect(mode) {
        try {
            result = load { if (it > 0f) progress.value = it.coerceAtMost(1f) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            ensureActive()
            onError(error)
        }
    }
    JournalDialog(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text(stringResource(R.string.import_preview_title), style = MaterialTheme.typography.titleLarge)
            val preview = result
            if (preview == null) {
                val fraction by progress.collectAsState()
                Text(stringResource(R.string.import_preview_reading), style = MaterialTheme.typography.bodyMedium)
                if (fraction > 0f) LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                else LinearProgressIndicator(Modifier.fillMaxWidth())
                SheetButton(stringResource(R.string.action_cancel), onDismiss, Modifier.fillMaxWidth())
            } else {
                val modeLabel = when (mode) {
                    ImportMode.MERGE -> R.string.import_mode_merge
                    ImportMode.REPLACE_SAME -> R.string.import_mode_replace_same
                    ImportMode.RENAME -> R.string.import_mode_rename
                }
                Text(
                    stringResource(preview.source.nameRes) + " · " + stringResource(modeLabel),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary,
                )
                PreviewCount(R.string.import_preview_new, preview.added)
                PreviewCount(R.string.import_preview_replace, preview.replaced, warning = preview.replaced > 0)
                PreviewCount(R.string.import_preview_skip, preview.skipped)
                PreviewCount(R.string.import_preview_conflicts, preview.titleConflicts)
                PreviewCount(R.string.import_preview_unavailable, preview.unavailable, warning = preview.unavailable > 0)
                PreviewCount(R.string.import_preview_missing, preview.missingAttachments, warning = preview.missingAttachments != 0)
                if (preview.presets > 0) {
                    Text(stringResource(R.string.import_preview_presets, preview.presets), style = MaterialTheme.typography.bodySmall)
                }
                if (preview.personalSections.isNotEmpty()) {
                    val names = preview.personalSections.map { stringResource(it) }
                    Text(
                        stringResource(R.string.backup_found_sections, names.joinToString(stringResource(R.string.list_separator))),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(stringResource(R.string.backup_personal_merge), style = MaterialTheme.typography.bodySmall)
                }
                Text(
                    stringResource(R.string.import_preview_note),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SheetButton(
                    stringResource(R.string.import_preview_confirm), onConfirm, Modifier.fillMaxWidth(),
                    primary = preview.replaced == 0, destructive = preview.replaced > 0,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SheetButton(stringResource(R.string.import_preview_change), onChangeMode, Modifier.weight(1.3f))
                    SheetButton(stringResource(R.string.action_cancel), onDismiss, Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun PreviewCount(label: Int, count: Int?, warning: Boolean = false) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(
            count?.toString() ?: stringResource(R.string.import_preview_unknown),
            style = MaterialTheme.typography.titleSmall,
            color = if (warning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
    }
}
