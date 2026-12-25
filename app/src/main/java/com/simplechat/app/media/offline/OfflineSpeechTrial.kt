package com.simplechat.app.media.offline

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.ui.settings.SettingsActionRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun OfflineSpeechTrial(hold: Boolean) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val owner = LocalLifecycleOwner.current
    val engine = remember(context) { (context.applicationContext as App).container.offlineSenseVoice }
    val scope = rememberCoroutineScope()
    var opened by remember { mutableStateOf(false) }
    var capture by remember { mutableStateOf<OfflineSenseVoiceEngine.Recording?>(null) }
    var transcript by remember { mutableStateOf<SenseVoiceTranscript?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) capture?.cancel()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer); capture?.cancel() }
    }
    fun start() {
        if (!owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) || capture != null) return
        val started = engine.startRecording()
        transcript = null
        message = null
        if (started == null) { message = resources.getString(R.string.offline_asr_mic_failed); return }
        capture = started
        scope.launch {
            try {
                val result = engine.transcribeRecording(started)
                if (!started.cancelled) {
                    if (result.text.isBlank()) message = resources.getString(R.string.asr_no_speech) else transcript = result
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message = resources.getString(R.string.asr_trial_failed)
            } finally {
                started.stop()
                capture = null
            }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) message = resources.getString(R.string.offline_asr_mic_denied) else if (!hold) start()
    }
    if (!opened) {
        SettingsActionRow(
            label = stringResource(R.string.asr_trial),
            hint = null,
            onClick = { opened = true },
        )
    } else {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OfflineSpeechButton(
                capture,
                engine,
                hold,
                onToggle = {
                    if (capture != null) capture?.stop()
                    else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) start()
                    else permission.launch(Manifest.permission.RECORD_AUDIO)
                },
                onRelease = { capture?.stop() },
            )
            transcript?.let { result ->
                Text(result.text, style = MaterialTheme.typography.bodyMedium)
                Text(
                    stringResource(R.string.asr_trial_emotion, stringResource(result.emotion.labelRes)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            message?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
