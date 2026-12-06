package com.simplechat.app.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.net.ModelCatalog
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.ui.common.AppConfirmDialog

internal fun profileModels(stored: StoredSettings, kind: ProviderKind): List<ModelInfo> {
    val ids = stored.providerProfiles.firstOrNull { it.id == stored.activeProfileId }?.modelIds.orEmpty()
    return if (ids.isEmpty()) ModelCatalog.knownModels(kind)
    else ids.distinct().map { ModelCatalog.find(kind, it) }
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
    val active = stored.providerProfiles.firstOrNull { it.id == stored.activeProfileId }

    SettingsSectionLabel(
        text = stringResource(R.string.provider_profiles_title),
        help = stringResource(R.string.provider_profiles_hint),
    )
    SettingsCard {
        stored.providerProfiles.forEachIndexed { index, profile ->
            if (index > 0) RowDivider(inset = 16.dp)
            SettingsNavRow(
                icon = null,
                label = profile.name,
                value = if (profile.id == stored.activeProfileId) {
                    stringResource(R.string.provider_profile_current)
                } else profile.modelId.ifBlank { profile.kind.displayName },
                onClick = { onSelect(profile.id) },
            )
        }
        if (stored.providerProfiles.isNotEmpty()) RowDivider(inset = 16.dp)
        SettingsActionRow(
            label = stringResource(R.string.provider_profile_add),
            hint = null,
            onClick = { adding = true },
        )
        if (active != null) {
            RowDivider(inset = 16.dp)
            SettingsActionRow(
                label = stringResource(R.string.provider_profile_rename),
                hint = null,
                onClick = { renamingId = active.id },
            )
            RowDivider(inset = 16.dp)
            SettingsActionRow(
                label = stringResource(R.string.provider_profile_remove),
                hint = if (stored.providerProfiles.size == 1) stringResource(R.string.provider_profile_keep_one) else null,
                destructive = true,
                enabled = stored.providerProfiles.size > 1,
                onClick = { removingId = active.id },
            )
        }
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
