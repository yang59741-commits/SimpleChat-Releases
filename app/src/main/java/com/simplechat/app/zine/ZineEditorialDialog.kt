package com.simplechat.app.zine

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.SheetButton
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ZineEditorialDialog(issue: ZineIssue, original: ZineIssue, store: ZineStore, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf(issue.title) }
    var epigraph by remember { mutableStateOf(issue.epigraph) }
    val displayedLetter = issue.letter.paragraphs.joinToString("\n")
    var letter by remember { mutableStateOf(displayedLetter) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    fun save() {
        if (saving) return
        saving = true
        failed = false
        scope.launch {
            try {
                // 未改动的字段保留原文，避免把隐私模式的显示文案写回。
                withContext(Dispatchers.IO) {
                    store.updateEditorial(
                        issue.id,
                        if (title == issue.title) original.title else title,
                        if (epigraph == issue.epigraph) original.epigraph else epigraph,
                        if (letter == displayedLetter) original.letter.paragraphs.joinToString("\n") else letter,
                    )
                }
            } catch (_: IOException) {
                failed = true
            } catch (_: SecurityException) {
                failed = true
            } finally {
                saving = false
            }
            if (!failed) onDismiss()
        }
    }

    JournalDialog(onDismissRequest = { if (!saving) onDismiss() }) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // 修改其他字段时，不允许用折叠后的占位文本覆盖归档原文。
            OutlinedTextField(title, { title = it }, enabled = !saving && issue.title == original.title,
                label = { Text(stringResource(R.string.zr_title)) })
            OutlinedTextField(epigraph, { epigraph = it }, enabled = !saving && issue.epigraph == original.epigraph,
                label = { Text(stringResource(R.string.zr_epigraph)) })
            OutlinedTextField(letter, { letter = it }, enabled = !saving && issue.letter.paragraphs == original.letter.paragraphs,
                label = { Text(stringResource(R.string.zr_letter)) })
            if (failed) Text(stringResource(R.string.journal_edit_failed), color = MaterialTheme.colorScheme.error)
            SheetButton(text = stringResource(R.string.action_save), enabled = !saving && title.isNotBlank(), onClick = ::save)
        }
    }
}
