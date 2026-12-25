package com.simplechat.app.zine

import android.database.sqlite.SQLiteException
import android.text.format.DateFormat
import android.widget.Toast
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.simplechat.app.App
import com.simplechat.app.R
import java.util.Date
import kotlinx.coroutines.launch

@Composable
internal fun JournalExcerptSource(
    source: ZineExcerptSource?,
    ink: Color,
    onChat: ((String, String) -> Unit)?,
) {
    if (source == null) return
    val context = LocalContext.current
    if (source.conversationTitle.isNotBlank()) {
        JournalStickerText(source.conversationTitle, color = ink, style = MaterialTheme.typography.labelMedium)
    }
    val date = Date(source.createdAt)
    val timestamp = DateFormat.getDateFormat(context).format(date) + " " + DateFormat.getTimeFormat(context).format(date)
    val author = stringResource(if (source.role == "user") R.string.export_role_me else R.string.export_role_ai)
    Text(
        stringResource(R.string.journal_source, author, timestamp, source.variantIndex + 1),
        color = ink.copy(alpha = .8f), style = MaterialTheme.typography.labelMedium,
    )
    if (onChat == null) return
    if (!source.canLocate) {
        Text(stringResource(R.string.journal_source_unavailable), color = ink, style = MaterialTheme.typography.labelMedium)
        return
    }
    val scope = rememberCoroutineScope()
    TextButton(onClick = {
        scope.launch {
            val dao = (context.applicationContext as App).container.database.messageDao()
            val found = try {
                dao.pathRows(source.conversationId).any { it.id == source.messageId }
            } catch (_: SQLiteException) {
                Toast.makeText(context, R.string.journal_chat_error, Toast.LENGTH_SHORT).show()
                return@launch
            }
            if (found) onChat(source.conversationId, source.messageId)
            else Toast.makeText(context, R.string.journal_source_missing, Toast.LENGTH_SHORT).show()
        }
    }) { Text(stringResource(R.string.journal_source_open), color = ink) }
}
