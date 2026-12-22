package com.simplechat.app.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.data.ProviderProfile
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuDivider
import com.simplechat.app.ui.common.AppMenuItem

@Composable
internal fun TaskModelPicker(
    profiles: List<ProviderProfile>,
    profileId: String,
    modelId: String,
    settingKey: String,
    label: String,
    defaultLabel: String,
    hint: String,
    onChange: (String, String) -> Unit,
    modifier: Modifier = Modifier,
    unavailable: Boolean = false,
) {
    var expanded by remember { mutableStateOf(false) }
    val selected = profiles.firstOrNull { it.id == profileId }
    val useDefault = profileId.isBlank() || modelId.isBlank()
    val value = when {
        useDefault -> defaultLabel
        selected == null -> stringResource(R.string.task_model_removed)
        else -> "${selected.name.ifBlank { selected.kind.displayName }} · $modelId"
    }
    Box {
        SettingsNavRow(
            icon = AppIcons.Brain,
            modifier = modifier,
            settingKey = settingKey,
            label = label,
            value = value,
            hint = if (unavailable) stringResource(R.string.auxiliary_unavailable) else null,
            onClick = { expanded = true },
        )
        AppMenu(expanded = expanded, onDismissRequest = { expanded = false }, width = 296.dp) {
            Text(
                text = hint,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            )
            AppMenuDivider()
            Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                AppMenuItem(label = defaultLabel, selected = useDefault, onClick = {
                    expanded = false
                    onChange("", "")
                })
                for (profile in profiles) {
                    if (!profile.showInModelPicker && profile != selected) continue
                    val name = profile.name.ifBlank { profile.kind.displayName }
                    val options = remember(profile, profileId, modelId) {
                        profile.pickerModels(alwaysIncludeId = modelId.takeIf { profile == selected })
                    }
                    for (model in options) {
                        AppMenuItem(
                            label = "$name · ${model.id}",
                            selected = profile == selected && model.id == modelId,
                            onClick = {
                                expanded = false
                                onChange(profile.id, model.id)
                            },
                        )
                    }
                }
            }
        }
    }
}
