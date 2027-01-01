package com.simplechat.app.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.net.NetworkPreferences
import com.simplechat.app.net.NetworkRouting
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.changesLocalOrigin
import com.simplechat.app.net.isLocalGateway
import com.simplechat.app.ui.chat.Preset
import com.simplechat.app.ui.common.AppConfirmDialog
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
internal fun SettingsEditorDialogs(
    dialogState: MutableState<SettingsDialog?>,
    stored: StoredSettings,
    provider: ProviderKind,
    presets: List<Preset>,
    scope: CoroutineScope,
    editConnection: (suspend () -> Unit) -> Unit,
    transfer: SettingsTransfer,
) {
    val container = (LocalContext.current.applicationContext as App).container
    val resources = LocalResources.current
    val store = container.settingsStore
    val repository = container.chatRepository
    var dialog by dialogState
    // 先收进局部变量：dialog 是委托属性，直接 when(dialog) 无法智能转换
    val activeDialog = dialog
    when (activeDialog) {
        SettingsDialog.Provider -> ChoiceDialog(
            title = stringResource(R.string.label_provider),
            options = ProviderKind.entries.map { it to it.displayName },
            selected = provider,
            onDismiss = { dialog = null },
            onSelect = { picked ->
                dialog = null
                if (picked == provider && isLocalGateway(stored.baseUrl)) return@ChoiceDialog
                editConnection {
                    store.setProvider(
                        providerId = picked.name,
                        baseUrl = picked.defaultBaseUrl,
                        modelId = picked.defaultModel.ifBlank { stored.modelId },
                    )
                }
            },
        )

        SettingsDialog.BaseUrl -> {
            val network by NetworkRouting.flow.collectAsState(initial = NetworkPreferences())
            val current = stored.baseUrl.ifBlank { provider.defaultBaseUrl }
            var pending by remember(stored.activeProfileId, current) { mutableStateOf<String?>(null) }
            fun saveAddress(value: String) {
                dialog = null
                editConnection { store.setBaseUrl(value) }
            }
            val replacement = pending
            if (replacement != null) AppConfirmDialog(
                title = stringResource(R.string.chat_gateway_clear_title),
                message = stringResource(R.string.chat_gateway_clear_hint),
                confirmText = stringResource(R.string.chat_gateway_clear_confirm),
                destructive = true,
                onDismiss = { dialog = null },
                onConfirm = { saveAddress(replacement) },
            ) else TextInputDialog(
                title = "Base URL",
                initial = current,
                placeholder = "https://api.deepseek.com",
                description = stringResource(R.string.chat_gateway_edit_hint),
                validate = { raw ->
                    if (raw.isBlank()) null else gatewayUrlError(raw, network.allowLanHttp)?.let { resources.getString(it) }
                },
                onDismiss = { dialog = null },
                onConfirm = { value ->
                    val next = value.trim().ifBlank { provider.defaultBaseUrl }
                    if (!stored.activeProfile?.effectiveKeys.isNullOrEmpty() && changesLocalOrigin(current, next)) {
                        pending = value
                    } else saveAddress(value)
                },
            )
        }

        SettingsDialog.Model -> ChoiceDialog(
            searchable = true,
            title = stringResource(R.string.label_model),
            options = profileModels(stored, provider).map { it to it.displayName },
            selected = profileModels(stored, provider).firstOrNull { it.id == stored.modelId },
            onDismiss = { dialog = null },
            onSelect = { picked ->
                dialog = null
                editConnection { store.setModel(picked.id) }
            },
        )

        SettingsDialog.ApiKey -> TextInputDialog(
            title = "API Key",
            initial = stored.apiKey,
            placeholder = "sk-…",
            validate = { raw -> if (raw.trim().any { it.code !in 33..126 }) resources.getString(R.string.media_err_key_format) else null },
            secret = true,
            onDismiss = { dialog = null },
            onConfirm = { value ->
                dialog = null
                editConnection { store.setApiKey(value) }
            },
        )

        SettingsDialog.ApiStyle -> ChoiceDialog(
            title = stringResource(R.string.settings_api_style),
            options = ApiStylePreference.entries.map { it to stringResource(it.labelRes) },
            selected = ApiStylePreference.fromId(stored.apiStyleId),
            onDismiss = { dialog = null },
            onSelect = { picked ->
                dialog = null
                editConnection { store.setApiStyle(picked.name) }
            },
        )

        SettingsDialog.Location -> TextInputDialog(
            title = stringResource(R.string.settings_location),
            initial = stored.locationRegion,
            // 占位符要给出**可照抄的例子**，而不是复述"这是干什么用的"
            placeholder = stringResource(R.string.settings_location_placeholder),
            onDismiss = { dialog = null },
            onConfirm = { value ->
                dialog = null
                scope.launch { store.setLocationRegion(value) }
            },
        )

        SettingsDialog.DefaultPreferences, SettingsDialog.UserDescription -> {
            val aboutMe = activeDialog == SettingsDialog.UserDescription
            var saving by remember { mutableStateOf(false) }
            var saveFailed by remember { mutableStateOf(false) }
            TextInputDialog(
                title = stringResource(if (aboutMe) R.string.settings_user_description else R.string.settings_default_preferences),
                initial = if (aboutMe) stored.userDescription else stored.defaultPreferences,
                placeholder = stringResource(
                    if (aboutMe) R.string.settings_user_description_placeholder else R.string.settings_default_preferences_placeholder,
                ),
                description = stringResource(
                    if (aboutMe) R.string.settings_user_description_hint else R.string.settings_default_preferences_description,
                ),
                multiline = true,
                saving = saving,
                error = if (saveFailed) stringResource(R.string.settings_default_preferences_save_failed) else null,
                onDismiss = { dialog = null },
                onConfirm = { value ->
                    if (!saving) {
                        saving = true
                        saveFailed = false
                        scope.launch {
                            try {
                                if (aboutMe) store.setUserDescription(value) else store.setDefaultPreferences(value)
                                dialog = null
                            } catch (_: IOException) {
                                saveFailed = true
                            } finally {
                                saving = false
                            }
                        }
                    }
                },
            )
        }

        is SettingsDialog.PresetEditor -> PresetEditorDialog(
            initial = activeDialog.preset,
            onDismiss = { dialog = null },
            onConfirm = { name, content ->
                val target = activeDialog.preset
                dialog = null
                scope.launch {
                    repository.upsertPreset(
                        preset = Preset(
                            id = target?.id ?: UUID.randomUUID().toString(),
                            name = name,
                            content = content,
                        ),
                        // 新建排在末尾；编辑保持原有位置
                        order = target?.let { presets.indexOfFirst { p -> p.id == it.id } }
                            ?.takeIf { it >= 0 }
                            ?: presets.size,
                    )
                }
            },
        )

        is SettingsDialog.DeletePreset -> AppConfirmDialog(
            title = stringResource(R.string.preset_delete_title, activeDialog.preset.name),
            message = stringResource(R.string.preset_delete_body),
            confirmText = stringResource(R.string.action_delete),
            destructive = true,
            onDismiss = { dialog = null },
            onConfirm = {
                val id = activeDialog.preset.id
                dialog = null
                scope.launch { repository.deletePreset(id) }
            },
        )

        null -> Unit
        is SettingsDialog.Transfer -> transfer.renderDialog(activeDialog)
    }
}
