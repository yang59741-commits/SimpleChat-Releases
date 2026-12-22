package com.simplechat.app.ui.settings

import android.content.Context
import android.text.format.Formatter
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.media.CloudSpeechCache
import com.simplechat.app.media.SpeechCondenseCache
import com.simplechat.app.media.SpeechTableSummaryCache
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun storageBreakdown(context: Context): Map<Int, Long> {
    fun bytes(file: File) = file.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    fun store(name: String) = bytes(File(context.filesDir, name))
    fun db(name: String): Long = listOf("", "-wal", "-shm", "-journal").sumOf { context.getDatabasePath(name + it).length() }
    val studioImages = store("attachments/image-history")
    return linkedMapOf(
        R.string.storage_database to db("simplechat.db"),
        R.string.storage_chat_images to (store("attachments") - studioImages).coerceAtLeast(0),
        R.string.storage_medication to store("medication"),
        R.string.storage_studio to store("image-history") + studioImages + store("visual-vault"),
        R.string.storage_zine to store("zine"),
        R.string.storage_offline to store("asr"),
        R.string.storage_tts to bytes(CloudSpeechCache.directory(context)) +
            bytes(SpeechTableSummaryCache.directory(context)) +
            bytes(SpeechCondenseCache.directory(context)),
        R.string.storage_vectors to db("semantic_vectors.db"),
    )
}

@Composable
internal fun StorageUsageSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var version by remember { mutableIntStateOf(0) }
    val sizes by produceState<Map<Int, Long>>(emptyMap(), version) {
        value = withContext(Dispatchers.IO) { storageBreakdown(context) }
    }
    SettingsSectionLabel(stringResource(R.string.storage_breakdown))
    SettingsCard {
        sizes.forEach { (label, bytes) ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                Text(stringResource(label), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Text(Formatter.formatShortFileSize(context, bytes), style = MaterialTheme.typography.bodyMedium)
            }
        }
        SettingsActionRow(
            label = stringResource(R.string.storage_clear),
            hint = stringResource(R.string.storage_clear_detail),
            enabled = !busy,
            onClick = {
                busy = true
                scope.launch {
                    try {
                        val container = (context.applicationContext as App).container
                        container.speechNotes.clear()
                        container.speechCache.clear()
                        container.speechTableSummaryCache.clear()
                        container.speechCondenseCache.clear()
                        version++
                    } finally { busy = false }
                }
            },
        )
    }
}
