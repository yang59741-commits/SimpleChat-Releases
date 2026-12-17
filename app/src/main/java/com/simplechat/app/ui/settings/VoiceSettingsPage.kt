package com.simplechat.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.media.offline.OfflineAsrModelManager
import com.simplechat.app.media.offline.OfflineAsrModelState
import com.simplechat.app.ui.chat.SpeechVoice
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.PillShape
import com.simplechat.app.ui.theme.LocalChatColors

/**
 * 语音设置：端侧离线语音输入（SenseVoice INT8 按需下载）+ 朗读音色选择（系统 TTS）。
 */
@Composable
internal fun VoicePage(
    selectedName: String,
    voices: List<SpeechVoice>?,
    previewing: Boolean,
    playbackControls: @Composable () -> Unit,
    error: String?,
    onSelect: (SpeechVoice?) -> Unit,
    onPreview: (SpeechVoice?) -> Unit,
    offlineAsrManager: OfflineAsrModelManager? = null,
    onOfflineModelDeleted: () -> Unit = {},
) {
    if (offlineAsrManager != null) {
        OfflineAsrSection(
            manager = offlineAsrManager,
            onDeleted = onOfflineModelDeleted,
        )
        Spacer(Modifier.size(20.dp))
    }

    SettingsSectionLabel(
        modifier = Modifier.guideAnchor(GuideTarget.VoicePreview),
        text = stringResource(R.string.tts_voice),
        help = stringResource(R.string.tts_voice_hint),
    )

    SettingsCard {
        VoiceRow(
            label = stringResource(R.string.tts_voice_default),
            selected = selectedName.isBlank(),
            onClick = { onSelect(null) },
        )
        voices?.forEach { voice ->
            RowDivider(inset = 16.dp)
            VoiceRow(
                label = voice.label,
                selected = voice.name == selectedName,
                onClick = { onSelect(voice) },
                onPreview = { onPreview(voice) },
            )
        }
    }

    val statusHint = when {
        // 报错优先：引擎缺失 / 合成失败时，"正在试听"之类的说明就是误导
        error != null -> error
        voices == null -> stringResource(R.string.tts_voice_loading)
        voices.isEmpty() -> stringResource(R.string.tts_voice_empty)
        else -> null
    }
    if (previewing) playbackControls()
    if (statusHint != null) {
        Text(
            text = statusHint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp, top = 12.dp),
        )
    }
}

/** 一行音色：名字 +（可选）试听 + 选中标记。 */
@Composable
private fun VoiceRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    onPreview: (() -> Unit)? = null,
) {
    val colors = LocalChatColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        if (onPreview != null) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onPreview),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = AppIcons.Play,
                    contentDescription = stringResource(R.string.tts_voice_preview),
                    tint = colors.placeholder,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        if (selected) {
            Icon(
                imageVector = AppIcons.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun OfflineAsrSection(
    manager: OfflineAsrModelManager,
    onDeleted: () -> Unit,
) {
    var confirmDelete by remember(manager) { mutableStateOf(false) }
    val state by manager.state.collectAsState()
    var confirmMetered by remember { mutableStateOf(false) }
    if (confirmMetered) AppConfirmDialog(
        title = stringResource(R.string.offline_asr_download),
        message = stringResource(R.string.asr_metered),
        confirmText = stringResource(R.string.offline_asr_download),
        onDismiss = { confirmMetered = false },
        onConfirm = { confirmMetered = false; manager.startDownload() },
    )
    if (confirmDelete && state is OfflineAsrModelState.Ready) {
        AppConfirmDialog(
            title = stringResource(R.string.asr_confirm_delete_title),
            message = stringResource(R.string.asr_confirm_delete_body),
            confirmText = stringResource(R.string.action_delete),
            destructive = true,
            onDismiss = { confirmDelete = false },
            onConfirm = {
                confirmDelete = false
                onDeleted()
                manager.deleteModel()
            },
        )
    }
    val prefs by manager.preferences.collectAsState()
    val colors = LocalChatColors.current

    SettingsSectionLabel(
        modifier = Modifier.guideAnchor(GuideTarget.VoiceOffline),
        text = stringResource(R.string.offline_asr_section_title),
        help = stringResource(R.string.offline_asr_footer_hint),
    )

    SettingsCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.offline_asr_model_name),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = when (val s = state) {
                            OfflineAsrModelState.NotDownloaded -> stringResource(R.string.offline_asr_status_not_downloaded)
                            is OfflineAsrModelState.Downloading -> stringResource(
                                R.string.offline_asr_status_downloading,
                                (s.progress * 100).toInt(),
                                s.downloadedBytes / (1024 * 1024),
                                (s.totalBytes / (1024 * 1024)).coerceAtLeast(1),
                            )
                            is OfflineAsrModelState.Ready -> stringResource(
                                R.string.offline_asr_status_ready,
                                s.sizeBytes / (1024 * 1024),
                            )
                            is OfflineAsrModelState.Error -> stringResource(R.string.offline_asr_status_error, s.message)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state is OfflineAsrModelState.Error) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }

                when (state) {
                    OfflineAsrModelState.NotDownloaded, is OfflineAsrModelState.Error -> {
                        Box(
                            modifier = Modifier
                                .clip(PillShape)
                                .background(colors.capsuleSelected)
                                .clickable { if (manager.isMeteredNetwork()) confirmMetered = true else manager.startDownload() }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.offline_asr_download),
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.sayText,
                            )
                        }
                    }
                    is OfflineAsrModelState.Downloading -> {
                        Box(
                            modifier = Modifier
                                .clip(PillShape)
                                .background(colors.fieldBackground)
                                .clickable { manager.cancelDownload() }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.action_cancel),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    is OfflineAsrModelState.Ready -> {
                        Box(
                            modifier = Modifier
                                .clip(PillShape)
                                .background(colors.fieldBackground)
                                .clickable { confirmDelete = true }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.action_delete),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }

            (state as? OfflineAsrModelState.Downloading)?.let { dl ->
                LinearProgressIndicator(
                    progress = { dl.progress },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        if (state is OfflineAsrModelState.Ready) {
            RowDivider(inset = 16.dp)
            SettingsSwitchRow(
                icon = null,
                label = stringResource(R.string.offline_asr_enable_chat),
                hint = stringResource(R.string.offline_asr_enable_chat_hint),
                checked = prefs.enabled,
                onCheckedChange = { manager.setEnabled(it) },
            )
            RowDivider(inset = 16.dp)
            SettingsSwitchRow(
                icon = null,
                label = stringResource(R.string.offline_asr_emotion_hint),
                hint = stringResource(R.string.offline_asr_emotion_hint_desc),
                checked = prefs.includeEmotionHint,
                onCheckedChange = { manager.setIncludeEmotionHint(it) },
            )
            RowDivider(inset = 16.dp)
            SettingsSwitchRow(label = stringResource(R.string.asr_hold), checked = prefs.holdToSpeak,
                onCheckedChange = manager::setHoldToSpeak)
            RowDivider(inset = 16.dp)
            com.simplechat.app.media.offline.OfflineSpeechTrial(prefs.holdToSpeak)
        }
    }
}
