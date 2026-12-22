package com.simplechat.app.ui.chat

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
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.IconCircleButton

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
