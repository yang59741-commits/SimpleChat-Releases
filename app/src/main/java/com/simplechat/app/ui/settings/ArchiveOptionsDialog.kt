package com.simplechat.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppSwitch
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.SheetButton

@Composable
internal fun ArchiveOptionsDialog(importing: Boolean, onDismiss: () -> Unit, onSubmit: (CharArray?, Boolean) -> Unit) {
    var encrypted by remember { mutableStateOf(importing) }
    var includeUsage by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    JournalDialog(onDismissRequest = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(if (importing) R.string.backup_unlock else R.string.backup_archive_title), style = MaterialTheme.typography.titleLarge)
            if (!importing) {
                Text(stringResource(R.string.backup_archive_details), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.backup_exclusions), style = MaterialTheme.typography.bodySmall)
                ArchiveSwitch(stringResource(R.string.backup_encrypt), encrypted) { encrypted = it }
                ArchiveSwitch(stringResource(R.string.backup_include_usage), includeUsage) { includeUsage = it }
            }
            if (encrypted) {
                if (!importing) Text(stringResource(R.string.backup_password_hint), style = MaterialTheme.typography.bodySmall)
                PasswordField(password, { password = it }, R.string.backup_password)
                if (!importing) PasswordField(confirmation, { confirmation = it }, R.string.backup_password_confirm)
            }
            SheetButton(
                stringResource(if (importing) R.string.backup_unlock else R.string.backup_archive_title),
                { onSubmit(if (encrypted) password.toCharArray() else null, includeUsage) },
                modifier = Modifier.fillMaxWidth(), primary = true,
                enabled = !encrypted || (password.isNotEmpty() && (importing || password == confirmation)),
            )
            SheetButton(stringResource(R.string.action_cancel), onDismiss, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun ArchiveSwitch(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.weight(1f))
        AppSwitch(value, onChange)
    }
}

@Composable
private fun PasswordField(value: String, update: (String) -> Unit, label: Int) {
    OutlinedTextField(
        value, update, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(label)) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), visualTransformation = PasswordVisualTransformation(),
    )
}
