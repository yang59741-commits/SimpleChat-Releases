package com.simplechat.app.media

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppSlider
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.settings.RowDivider
import com.simplechat.app.ui.settings.SettingsCard
import com.simplechat.app.ui.settings.SettingsFootnote
import com.simplechat.app.ui.settings.SettingsNavRow
import com.simplechat.app.ui.settings.SettingsSectionLabel
import com.simplechat.app.ui.settings.SettingsSwitchRow
import com.simplechat.app.ui.theme.TabularNumbers
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 语速：服务端接受的区间，以及滑动时吸附的步长（逐 1 调没有意义，也很难停准）。 */
private val SpeechRateRange = -50f..100f
private const val SpeechRateStep = 5
@Composable
internal fun ServiceFields.SpeechServiceSettings(perform: (suspend () -> Unit) -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val unset = stringResource(R.string.api_key_unset)
    val modelLabel = stringResource(R.string.label_model)
    var ttsDetailsExpanded by rememberSaveable { mutableStateOf(false) }
    var callSettingsExpanded by rememberSaveable { mutableStateOf(false) }
    var voicePlayer by remember { mutableStateOf<android.media.MediaPlayer?>(null) }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { voicePlayer?.release() } }

    SettingsSectionLabel(
        settingKey = highlight.takeIf { it.startsWith("media.tts") },
        modifier = Modifier.guideAnchor(GuideTarget.ServicesSpeech),
        text = stringResource(R.string.services_group_tts),
        help = stringResource(if (draft.useCompatibleTts) R.string.service_compatible_speech_hint else R.string.sw_tts_hint),
    )
    fun formatSignedRate(value: Int): String = when {
        value > 0 -> "+$value"
        value < 0 -> "−${-value}"
        else -> "0"
    }
    val rate = draft.speechRate
    val rateText = formatSignedRate(rate)
    val loudness = draft.ttsLoudnessRate
    val loudnessText = formatSignedRate(loudness)
    val ttsModelSummary = when (draft.ttsModel) {
        TtsModelStandard -> stringResource(R.string.services_tts_model_standard)
        TtsModelExpressive -> stringResource(R.string.services_tts_model_expressive)
        else -> draft.ttsModel.ifBlank { unset }
    }
    val ttsSummary = if (draft.useCompatibleTts) stringResource(R.string.service_speech_speed, draft.compatibleSpeechSpeed)
        else stringResource(R.string.services_tts_details_summary, ttsModelSummary, rateText, loudnessText)
    val ttsToggleLabel = stringResource(
        if (ttsDetailsExpanded) R.string.services_tts_details_collapse else R.string.services_tts_details_expand,
    )
    SettingsCard {
        SiteRow(MediaService.TTS, draft.ttsBaseUrl)
        RowDivider(inset = 16.dp)
        if (draft.useCompatibleTts) {
            KeyRow(draft.ttsApiKey) { c, v -> c.copy(ttsApiKey = v) }
            RowDivider(inset = 16.dp)
            ServiceModelField(MediaService.TTS, services.mediaApi, draft.ttsBaseUrl,
                draft.ttsApiKey, draft.ttsCompatibleModel, editable) { draft = draft.copy(ttsCompatibleModel = it) }
            RowDivider(inset = 16.dp)
            val voiceExample = when {
                draft.ttsCompatibleModel.contains("CosyVoice2", ignoreCase = true) -> "FunAudioLLM/CosyVoice2-0.5B:alex"
                draft.ttsCompatibleModel.startsWith("gpt-") || draft.ttsCompatibleModel.startsWith("tts-") -> "alloy"
                else -> stringResource(R.string.services_field_speaker)
            }
            TextRow(stringResource(R.string.services_field_speaker), draft.ttsVoice, voiceExample) { c, v -> c.copy(ttsVoice = v) }
        } else {
            KeyRow(draft.speechApiKey) { c, v -> c.copy(speechApiKey = v) }
            RowDivider(inset = 16.dp)
            TextRow(stringResource(R.string.services_field_speaker), draft.speakerId, "") { c, v -> c.copy(speakerId = v) }
        }
        RowDivider(inset = 16.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClickLabel = ttsToggleLabel) {
                    ttsDetailsExpanded = !ttsDetailsExpanded
                }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.services_tts_details),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = ttsSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                imageVector = if (ttsDetailsExpanded) AppIcons.ChevronUp else AppIcons.ChevronDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
        AnimatedVisibility(visible = ttsDetailsExpanded) {
            Column {
                RowDivider(inset = 16.dp)
                if (!draft.useCompatibleTts) {
                    TextRow(modelLabel, draft.ttsModel, TtsModelStandard) { c, v -> c.copy(ttsModel = v) }
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        CapsuleButton(
                            text = stringResource(R.string.services_tts_model_standard),
                            selected = draft.ttsModel == TtsModelStandard,
                            enabled = editable,
                            onClick = { draft = draft.copy(ttsModel = TtsModelStandard) },
                        )
                        CapsuleButton(
                            text = stringResource(R.string.services_tts_model_expressive),
                            selected = draft.ttsModel == TtsModelExpressive,
                            enabled = editable,
                            onClick = { draft = draft.copy(ttsModel = TtsModelExpressive) },
                        )
                    }
                    RowDivider(inset = 16.dp)
                }

                if (draft.effectiveTtsTone != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.services_tts_tone),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            CapsuleButton(
                                text = stringResource(R.string.services_tts_tone_steady),
                                selected = draft.ttsToneMode == SpeechToneMode.STEADY,
                                enabled = editable,
                                onClick = { draft = draft.copy(ttsToneMode = SpeechToneMode.STEADY) },
                            )
                            CapsuleButton(
                                text = stringResource(R.string.services_tts_tone_warm),
                                selected = draft.ttsToneMode == SpeechToneMode.WARM,
                                enabled = editable,
                                onClick = { draft = draft.copy(ttsToneMode = SpeechToneMode.WARM) },
                            )
                            CapsuleButton(
                                text = stringResource(R.string.services_tts_tone_off),
                                selected = draft.ttsToneMode == SpeechToneMode.OFF,
                                enabled = editable,
                                onClick = { draft = draft.copy(ttsToneMode = SpeechToneMode.OFF) },
                            )
                        }
                    }
                    RowDivider(inset = 16.dp)
                }

                SettingsSwitchRow(
                    label = stringResource(R.string.services_tts_filter_stage),
                    hint = stringResource(R.string.services_tts_filter_stage_hint),
                    checked = draft.ttsFilterStageDirections,
                    enabled = editable,
                    onCheckedChange = { draft = draft.copy(ttsFilterStageDirections = it) },
                )
                RowDivider(inset = 16.dp)

                SettingsSwitchRow(
                    label = stringResource(R.string.services_tts_silent_condense),
                    hint = stringResource(R.string.services_tts_silent_condense_hint),
                    checked = draft.ttsSilentCondense,
                    enabled = editable,
                    onCheckedChange = { draft = draft.copy(ttsSilentCondense = it) },
                )
                RowDivider(inset = 16.dp)

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(R.string.services_speech_rate),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = rateText,
                            style = MaterialTheme.typography.bodyMedium.merge(TabularNumbers),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    AppSlider(
                        value = rate.toFloat().coerceIn(SpeechRateRange),
                        onValueChange = {
                            val snapped = (it / SpeechRateStep).roundToInt() * SpeechRateStep
                            if (snapped != draft.speechRate) draft = draft.copy(speechRate = snapped)
                        },
                        valueRange = SpeechRateRange,
                        enabled = editable,
                        // 读屏念和右上角一样的数，而不是轨道百分比
                        valueLabel = rateText,
                    )
                }
                if (!draft.useCompatibleTts) {
                    RowDivider(inset = 16.dp)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 8.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = stringResource(R.string.services_tts_loudness),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = loudnessText,
                                style = MaterialTheme.typography.bodyMedium.merge(TabularNumbers),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        AppSlider(
                            value = loudness.toFloat().coerceIn(SpeechRateRange),
                            onValueChange = {
                                val snapped = (it / SpeechRateStep).roundToInt() * SpeechRateStep
                                if (snapped != draft.ttsLoudnessRate) draft = draft.copy(ttsLoudnessRate = snapped)
                            },
                            valueRange = SpeechRateRange,
                            enabled = editable,
                            valueLabel = loudnessText,
                        )
                    }
                }
            }
        }
        RowDivider(inset = 16.dp)
        ServiceTestRow(
            draft = draft,
            label = stringResource(R.string.sw_test_speech),
            enabled = editable,
            missing = if (draft.hasSpeechOutput) null else stringResource(R.string.service_tts_missing),
            perform = perform,
        ) {
            voicePlayer?.release()
            voicePlayer = null
            val bytes = services.mediaApi.synthesize(draft, resources.getString(R.string.tts_voice_preview_text))
            val player = android.media.MediaPlayer()
            try {
                withContext(Dispatchers.IO) {
                    val temp = java.io.File.createTempFile("voice-preview-", ".mp3", context.cacheDir)
                    try {
                        temp.writeBytes(bytes)
                        java.io.FileInputStream(temp).use { player.setDataSource(it.fd) }
                        player.prepare()
                    } finally { temp.delete() }
                }
                player.setOnCompletionListener { it.release(); voicePlayer = null }
                voicePlayer = player
                player.start()
            } catch (error: Exception) {
                player.release()
                voicePlayer = null
                throw error
            }
            resources.getString(R.string.service_tts_test_ok)
        }
    }
    if (draft.useCompatibleTts) {
        SettingsFootnote(stringResource(R.string.service_compatible_speech_hint))
        Spacer(Modifier.size(10.dp))
        SettingsCard {
            SettingsNavRow(
                icon = AppIcons.Phone,
                label = stringResource(R.string.service_call_settings),
                value = stringResource(if (callSettingsExpanded) R.string.process_collapse else R.string.process_expand),
                hint = stringResource(R.string.service_call_hint),
                onClick = { callSettingsExpanded = !callSettingsExpanded },
            )
            if (callSettingsExpanded) {
                RowDivider(inset = 16.dp)
                KeyRow(draft.speechApiKey) { c, v -> c.copy(speechApiKey = v) }
                RowDivider(inset = 16.dp)
                TextRow(stringResource(R.string.services_field_speaker), draft.speakerId, "") { c, v -> c.copy(speakerId = v) }
            }
        }
    }
}
