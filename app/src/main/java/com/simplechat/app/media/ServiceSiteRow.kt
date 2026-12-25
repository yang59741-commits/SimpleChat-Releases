package com.simplechat.app.media

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenuCheck
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.JournalDialogAction
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.settings.SettingsNavRow
import com.simplechat.app.ui.settings.SettingsRowTitleAndHint
import com.simplechat.app.ui.settings.SettingsSectionLabel
import com.simplechat.app.ui.settings.TextInputDialog
import com.simplechat.app.ui.theme.LocalChatColors

private enum class SiteDialog { PICK, EDIT }

// 空串可表示未配置或火山原生朗读。无效地址可能带有凭据，不能回填到界面。
private fun safeSiteUrl(raw: String): String? = try {
    if (raw.isBlank()) "" else MediaApi.secureUrl(raw).trimEnd('/')
} catch (_: AppTextException) {
    null
}

@Composable
internal fun ServiceSiteRow(
    service: MediaService,
    url: String,
    savedSites: List<ServiceSite>,
    enabled: Boolean,
    onChange: (String) -> Unit,
) {
    val presets = servicePresets(service)
    val current = remember(service, url) {
        safeSiteUrl(url)?.let { serviceBase(it, service.route) }
    }
    val chosen = presets.firstOrNull { it.url == current } ?: savedSites.firstOrNull { it.url == current }
    val title = stringResource(R.string.service_site_title)
    val custom = stringResource(R.string.service_site_custom)
    var dialog by remember(service, enabled) { mutableStateOf<SiteDialog?>(null) }
    fun choose(address: String) {
        dialog = null
        if (address != current) onChange(address)
    }
    SettingsNavRow(
        icon = null,
        label = title,
        value = if (chosen != null) null else stringResource(when (current) {
            null -> R.string.service_site_invalid
            "" -> R.string.api_key_unset
            else -> R.string.provider_name_custom
        }),
        hint = listOfNotNull(chosen?.name, current?.removePrefix("https://")?.takeIf(String::isNotBlank))
            .joinToString("\n"),
        modifier = if (enabled) Modifier else Modifier.alpha(.5f).semantics { disabled() },
        onClick = { if (enabled) dialog = SiteDialog.PICK },
    )
    when (dialog) {
        null -> Unit
        SiteDialog.PICK -> JournalDialog(onDismissRequest = { dialog = null }) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() })
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).selectableGroup()) {
                Text(
                    text = stringResource(
                        if (service == MediaService.TTS) R.string.service_site_tts_hint else R.string.service_site_hint,
                        stringResource(R.string.services_save),
                    ),
                    modifier = Modifier.padding(top = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (presets.isNotEmpty()) {
                    SettingsSectionLabel(stringResource(R.string.sw_url_presets))
                    for (site in presets) SiteOption(site, current, ::choose)
                }
                if (savedSites.isNotEmpty()) {
                    SettingsSectionLabel(stringResource(R.string.service_site_saved))
                    for (site in savedSites) SiteOption(site, current, ::choose)
                }
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                JournalDialogAction(stringResource(R.string.action_cancel), onClick = { dialog = null })
                JournalDialogAction(custom, icon = AppIcons.Edit, primary = true, onClick = { dialog = SiteDialog.EDIT })
            }
        }
        SiteDialog.EDIT -> {
            val invalid = stringResource(R.string.media_err_https)
            TextInputDialog(
                title = custom,
                initial = current.orEmpty(),
                placeholder = "https://example.com/v1",
                description = stringResource(R.string.service_site_input_hint) + "\n" + stringResource(
                    if (service == MediaService.TTS) R.string.service_site_native else R.string.service_site_unset,
                ),
                confirmText = stringResource(R.string.action_ok),
                validate = { if (safeSiteUrl(it) == null) invalid else null },
                onDismiss = { dialog = SiteDialog.PICK },
                onConfirm = { choose(checkNotNull(safeSiteUrl(it))) },
            )
        }
    }
}

@Composable
private fun SiteOption(site: ServiceSite, current: String?, onSelect: (String) -> Unit) {
    val selected = site.url == current
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(SketchShapes.Small)
            .background(if (selected) LocalChatColors.current.capsuleSelected else Color.Transparent)
            .selectable(selected, role = Role.RadioButton, onClick = { onSelect(site.url) })
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SettingsRowTitleAndHint(
            label = site.name,
            labelColor = MaterialTheme.colorScheme.onSurface,
            hint = site.url,
            collapseLongHint = false,
            modifier = Modifier.weight(1f),
        )
        AppMenuCheck(selected)
    }
}
