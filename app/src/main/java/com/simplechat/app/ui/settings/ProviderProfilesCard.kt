package com.simplechat.app.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Text
import androidx.compose.material3.RadioButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.IconCircleButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.net.ModelCatalog
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.ui.common.AppConfirmDialog

internal fun profileModels(stored: StoredSettings, kind: ProviderKind): List<ModelInfo> {
    val activeProfile = stored.activeProfile
    if (activeProfile != null) {
        val picked = activeProfile.pickerModels(alwaysIncludeId = stored.modelId)
        if (picked.isNotEmpty()) return picked
    }
    return ModelCatalog.knownModels(kind)
}

@Composable
internal fun ProviderProfilesCard(
    stored: StoredSettings,
    onSelect: (String) -> Unit,
    onAdd: (String, ProviderKind) -> Unit,
    onRename: (String, String) -> Unit,
    onRemove: (String) -> Unit,
) {
    var adding by remember { mutableStateOf(false) }
    var addingKind by remember { mutableStateOf<ProviderKind?>(null) }
    var renamingId by remember { mutableStateOf<String?>(null) }
    var removingId by remember { mutableStateOf<String?>(null) }

    SettingsSectionLabel(
        text = stringResource(R.string.provider_profiles_title),
        help = stringResource(R.string.provider_profiles_hint),
    )
    SettingsCard {
        stored.providerProfiles.forEachIndexed { index, profile ->
            if (index > 0) RowDivider(inset = 16.dp)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val selected = profile.id == stored.activeProfileId
                Row(Modifier.weight(1f).selectable(selected, role = Role.RadioButton, onClick = { onSelect(profile.id) })
                    .padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected, onClick = null)
                    Text(profile.name, Modifier.padding(start = 8.dp))
                }
                var open by remember(profile.id) { mutableStateOf(false) }
                Box {
                    IconCircleButton(AppIcons.More, stringResource(R.string.imagegen_history_actions), { open = true })
                    AppMenu(expanded = open, onDismissRequest = { open = false }) {
                        AppMenuItem(stringResource(R.string.provider_profile_rename), AppIcons.Edit) { open = false; renamingId = profile.id }
                        if (stored.providerProfiles.size > 1) AppMenuItem(stringResource(R.string.provider_profile_remove), AppIcons.Trash) {
                            open = false; removingId = profile.id
                        }
                    }
                }
            }
        }
        if (stored.providerProfiles.isNotEmpty()) RowDivider(inset = 16.dp)
        SettingsActionRow(
            modifier = Modifier.guideAnchor(GuideTarget.ApiProfile),
            label = stringResource(R.string.provider_profile_add),
            hint = null,
            onClick = { adding = true },
        )

    }

    if (adding) ChoiceDialog(
        title = stringResource(R.string.provider_profile_preset),
        options = ProviderKind.entries.map { it to it.displayName },
        selected = null,
        onDismiss = { adding = false },
        onSelect = { adding = false; addingKind = it },
    )
    addingKind?.let { kind ->
        TextInputDialog(
            title = stringResource(R.string.provider_profile_name),
            initial = kind.displayName,
            placeholder = stringResource(R.string.provider_profile_name_hint),
            onDismiss = { addingKind = null },
            onConfirm = { name ->
                if (name.isNotBlank()) {
                    addingKind = null
                    onAdd(name.trim(), kind)
                }
            },
        )
    }
    stored.providerProfiles.firstOrNull { it.id == renamingId }?.let { profile ->
        TextInputDialog(
            title = stringResource(R.string.provider_profile_rename),
            initial = profile.name,
            placeholder = stringResource(R.string.provider_profile_name_hint),
            onDismiss = { renamingId = null },
            onConfirm = { name ->
                if (name.isNotBlank()) {
                    renamingId = null
                    onRename(profile.id, name.trim())
                }
            },
        )
    }
    stored.providerProfiles.firstOrNull { it.id == removingId }?.let { profile ->
        AppConfirmDialog(
            title = stringResource(R.string.provider_profile_remove_confirm),
            message = stringResource(R.string.provider_profile_remove_hint, profile.name),
            confirmText = stringResource(R.string.action_delete),
            destructive = true,
            onDismiss = { removingId = null },
            onConfirm = { removingId = null; onRemove(profile.id) },
        )
    }
}
