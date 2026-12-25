package com.simplechat.app.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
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

/** 角色工坊「一键换角色」紧凑操作行。 */
@Composable
internal fun CharacterSwitchControls(
    active: Boolean,
    canApply: Boolean,
    enabled: Boolean,
    onSwitch: (Boolean) -> Unit,
) {
    val title = stringResource(R.string.character_switch_short_title)
    val helpMessage = "${stringResource(R.string.character_switch_scope)}\n\n${stringResource(R.string.character_switch_hint)}"

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(
                imageVector = AppIcons.SwitchArrows,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(21.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    HelpInfoButton(title = title, message = helpMessage)
                }
                Text(
                    text = stringResource(if (active) R.string.character_switch_status_on else R.string.character_switch_status_off),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(R.string.character_switch_no_charge),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            if (canApply && !active) {
                CapsuleButton(
                    text = stringResource(R.string.character_switch_apply_short),
                    selected = true,
                    enabled = enabled,
                    onClick = { onSwitch(true) },
                )
            } else if (active && !canApply) {
                CapsuleButton(
                    text = stringResource(R.string.character_switch_restore_short),
                    enabled = enabled,
                    onClick = { onSwitch(false) },
                )
            }
        }
        if (canApply && active) {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 51.dp, end = 16.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CapsuleButton(
                    text = stringResource(R.string.character_switch_update_short),
                    enabled = enabled,
                    onClick = { onSwitch(true) },
                )
                CapsuleButton(
                    text = stringResource(R.string.character_switch_restore_short),
                    enabled = enabled,
                    onClick = { onSwitch(false) },
                )
            }
        }
    }
}
