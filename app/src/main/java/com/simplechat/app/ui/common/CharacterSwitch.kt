package com.simplechat.app.ui.common

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simplechat.app.R

/** 返回用户主动启用的统一形象。为空时继续使用各入口原本的素材。 */
@Composable
fun rememberCharacterOverride(targetPx: Int = 512): ImageBitmap? {
    val context = LocalContext.current
    val store = remember(context) { CharacterKitStore.get(context) }
    val state by store.state.collectAsState()
    if (state.overrideVersion == 0L) return null
    val bitmap by produceState<ImageBitmap?>(null, state.overrideVersion, targetPx) {
        value = store.loadOverrideBitmap(targetPx)
    }
    return bitmap
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CharacterSwitchControls(
    active: Boolean,
    canApply: Boolean,
    enabled: Boolean,
    onSwitch: (Boolean) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            rememberCharacterOverride(128)?.let { current ->
                Image(current, contentDescription = null, modifier = Modifier.size(42.dp).clip(CircleShape))
            }
            Text(
                text = stringResource(if (active) R.string.character_switch_current else R.string.character_switch_preview),
                style = MaterialTheme.typography.titleSmall,
            )
        }
        Text(
            text = stringResource(R.string.character_switch_scope),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (active) {
            Text(stringResource(R.string.character_switch_hint), style = MaterialTheme.typography.bodySmall)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (canApply) {
                CapsuleButton(
                    text = stringResource(R.string.character_switch_apply),
                    selected = true,
                    enabled = enabled,
                    onClick = { onSwitch(true) },
                )
            }
            if (active) {
                CapsuleButton(
                    text = stringResource(R.string.character_switch_restore),
                    enabled = enabled,
                    onClick = { onSwitch(false) },
                )
            }
        }
    }
}
