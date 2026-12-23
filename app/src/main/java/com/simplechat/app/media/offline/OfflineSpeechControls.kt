package com.simplechat.app.media.offline

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftLineWidth
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.selectedEdge
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.theme.LocalChatColors

@Composable
internal fun OfflineSpeechButton(
    recording: OfflineSenseVoiceEngine.Recording?,
    engine: OfflineSenseVoiceEngine,
    hold: Boolean,
    onToggle: () -> Unit,
    onRelease: () -> Unit,
) {
    val currentToggle by rememberUpdatedState(onToggle)
    val currentRelease by rememberUpdatedState(onRelease)
    val currentRecording by rememberUpdatedState(recording)
    val progress = recording?.progress?.collectAsState()?.value
    val loading by engine.loadingModel.collectAsState()
    val colors = LocalChatColors.current
    val label = when {
        loading -> stringResource(R.string.asr_engine_loading)
        progress?.finished == true -> stringResource(R.string.offline_asr_chip_transcribing)
        progress != null -> stringResource(R.string.asr_level, progress.seconds, (progress.peak * 100).toInt())
        hold -> stringResource(R.string.asr_hold_chip)
        else -> stringResource(R.string.offline_asr_chip_idle)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        val gesture = if (!hold) Modifier.clickable(role = Role.Button, onClick = onToggle) else Modifier
            .semantics { role = Role.Button; onClick { currentToggle(); true } }
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    if (currentRecording == null) {
                        currentToggle()
                        try { tryAwaitRelease() } finally { currentRelease() }
                    }
                })
            }
        Text(label, Modifier.heightIn(min = 30.dp)
            .background(if (recording != null) colors.capsuleSelected else colors.card, SketchShapes.Chip)
            .crayonBorder(
                shape = SketchShapes.Chip,
                color = if (recording != null) colors.selectedEdge(MaterialTheme.colorScheme.primary) else colors.softLine,
                width = SoftLineWidth,
                seed = 24,
            ).then(gesture)
            .padding(horizontal = 10.dp, vertical = 5.dp), style = MaterialTheme.typography.labelMedium)
        if (recording != null) IconCircleButton(
            icon = AppIcons.Close, contentDescription = stringResource(R.string.action_cancel),
            onClick = recording::cancel, size = 38.dp, iconSize = 16.dp,
        )
    }
}

internal val SenseVoiceEmotion.labelRes: Int get() = when (this) {
    SenseVoiceEmotion.HAPPY -> R.string.offline_asr_emo_happy
    SenseVoiceEmotion.SAD -> R.string.offline_asr_emo_sad
    SenseVoiceEmotion.ANGRY -> R.string.offline_asr_emo_angry
    SenseVoiceEmotion.FEARFUL -> R.string.offline_asr_emo_fearful
    SenseVoiceEmotion.SURPRISED -> R.string.offline_asr_emo_surprised
    SenseVoiceEmotion.DISGUSTED -> R.string.offline_asr_emo_disgusted
    SenseVoiceEmotion.NEUTRAL -> R.string.asr_neutral
    SenseVoiceEmotion.UNKNOWN -> R.string.asr_unknown
}
