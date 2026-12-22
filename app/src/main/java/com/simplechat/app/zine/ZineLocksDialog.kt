package com.simplechat.app.zine

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppSwitch
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.SheetButton

@Composable
internal fun ZineLocksDialog(
    issue: ZineIssue,
    onChange: (Set<ZineEditorialField>, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val finalized = rememberIssueFinalized(issue)
    JournalDialog(onDismissRequest = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.zine_locks), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.zine_locks_hint), style = MaterialTheme.typography.bodySmall)
            for (field in ZineEditorialField.entries) {
                val (label, preview) = when (field) {
                    ZineEditorialField.TITLE -> R.string.zr_title to issue.title
                    ZineEditorialField.EPIGRAPH -> R.string.zr_epigraph to issue.epigraph
                    ZineEditorialField.LETTER -> R.string.zr_letter to issue.letter.paragraphs.firstOrNull().orEmpty()
                }
                LockRow(stringResource(label), preview, field in issue.lockedFields) { lock ->
                    onChange(if (lock) issue.lockedFields + field else issue.lockedFields - field, issue.coverLockedByUser)
                }
            }
            LockRow(
                stringResource(R.string.zine_lock_cover),
                stringResource(if (finalized) R.string.zine_cover_lock_hint else R.string.zine_lock_cover_hint),
                checked = finalized || issue.coverLockedByUser,
                enabled = !finalized,
                maxLines = Int.MAX_VALUE,
            ) { onChange(issue.lockedFields, it) }
            SheetButton(stringResource(R.string.action_close), onDismiss, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun LockRow(
    label: String,
    description: String,
    checked: Boolean,
    enabled: Boolean = true,
    maxLines: Int = 1,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.titleSmall)
            if (description.isNotBlank()) Text(
                description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = maxLines, overflow = TextOverflow.Ellipsis,
            )
        }
        AppSwitch(checked, onCheckedChange = null, enabled = enabled)
    }
}
