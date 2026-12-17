package com.simplechat.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simplechat.app.BuildConfig
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.theme.LocalChatColors

/**
 * 正式包隐藏「第 X 段，第 Y 节」朗读进度，仅在 Debug 构建展示以便排查流式分段。
 */
internal fun visibleSpeechPosition(
    position: Pair<Int, Int>?,
    showProgress: Boolean = BuildConfig.DEBUG,
): Pair<Int, Int>? = position.takeIf { showProgress }

@Composable
internal fun SpeechPlaybackBar(
    loading: Boolean,
    paused: Boolean,
    onTogglePause: () -> Unit,
    onStop: () -> Unit,
    position: Pair<Int, Int>? = null,
    showPosition: Boolean = BuildConfig.DEBUG,
) {
    Row(
        modifier = Modifier.fillMaxWidth().background(LocalChatColors.current.fieldBackground, SketchShapes.Small)
            .padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val label = when {
            paused -> R.string.speech_paused
            loading -> R.string.speech_loading
            else -> R.string.speech_playing
        }
        val status = stringResource(label)
        val visiblePosition = visibleSpeechPosition(position, showPosition)
        val text = visiblePosition?.let { (block, part) ->
            stringResource(R.string.speech_position, status, block + 1, part + 1)
        } ?: status
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = onTogglePause) {
            Text(stringResource(if (paused) R.string.speech_resume else R.string.speech_pause))
        }
        IconCircleButton(AppIcons.Stop, stringResource(R.string.tts_stop), onClick = onStop, size = 44.dp)
    }
}

@Composable
internal fun SpeechConfigurationBar(onConfigure: () -> Unit, onClose: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.tts_cloud_need_config), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = onConfigure) { Text(stringResource(R.string.speech_configure)) }
        IconCircleButton(AppIcons.Close, stringResource(R.string.action_close), onClick = onClose, size = 44.dp)
    }
}
