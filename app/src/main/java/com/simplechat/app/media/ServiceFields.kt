package com.simplechat.app.media

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.simplechat.app.AppContainer
import com.simplechat.app.R
import com.simplechat.app.ui.settings.SettingsNavRow
import com.simplechat.app.ui.settings.maskKey

/** 正在编辑的那一项：弹窗标题、初值、占位、是否密钥，以及怎样写回草稿。 */
internal class FieldEdit(
    val title: String,
    val initial: String,
    val placeholder: String,
    val secret: Boolean,
    val presets: List<Pair<String, String>> = emptyList(),
    val apply: (MediaConfig, String) -> MediaConfig,
)

internal class ServiceFields(
    draftState: MutableState<MediaConfig>,
    val services: AppContainer,
    val editable: Boolean,
    val highlight: String,
    private val savedSites: List<ServiceSite>,
    private val open: (FieldEdit) -> Unit,
) {
    var draft by draftState

    @Composable
    fun KeyRow(value: String, label: String = "API Key", apply: (MediaConfig, String) -> MediaConfig) {
        val unset = stringResource(R.string.api_key_unset)
        val keyPlaceholder = stringResource(R.string.services_key_placeholder)
        SettingsNavRow(
            icon = null,
            label = label,
            value = if (value.isBlank()) unset else maskKey(value),
            onClick = { open(FieldEdit(label, value, keyPlaceholder, secret = true, apply = apply)) },
        )
    }

    @Composable
    fun TextRow(label: String, value: String, placeholder: String, apply: (MediaConfig, String) -> MediaConfig) {
        val unset = stringResource(R.string.api_key_unset)
        SettingsNavRow(
            icon = null,
            label = label,
            value = value.ifBlank { unset },
            onClick = { open(FieldEdit(label, value, placeholder, secret = false, apply = apply)) },
        )
    }

    @Composable
    fun SiteRow(service: MediaService, url: String) {
        ServiceSiteRow(service, url, savedSites, editable) { address ->
            draft = draft.withServiceBaseUrl(service, address)
        }
    }
}
