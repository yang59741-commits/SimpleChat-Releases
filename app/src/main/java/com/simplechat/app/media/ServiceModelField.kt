package com.simplechat.app.media

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.settings.SettingsNavRow
import com.simplechat.app.ui.settings.TextInputDialog
import com.simplechat.app.ui.theme.LocalChatColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 目录只在本次编辑中保留。换地址或切换主密钥时销毁原查询和结果。 */
@Composable
internal fun ServiceModelField(
    service: MediaService,
    api: MediaApi,
    url: String,
    apiKey: String,
    selected: String,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) = key(service, url, apiKey) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val colors = LocalChatColors.current
    var manual by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var choices by remember { mutableStateOf(emptyList<ModelChoice>()) }
    var failure by remember { mutableStateOf<String?>(null) }
    val missing = url.isBlank() || apiKey.isBlank()
    LaunchedEffect(loading) {
        if (!loading) return@LaunchedEffect
        try {
            val models = api.serviceModels(url, apiKey.trim(), service.route)
            choices = withContext(Dispatchers.Default) { rankServiceModels(service, models, url) }
            picking = true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: AppTextException) {
            failure = error.text.resolve()
        } catch (_: java.io.IOException) {
            failure = resources.getString(R.string.media_err_network)
        } finally {
            loading = false
        }
    }

    SettingsNavRow(
        icon = null,
        label = stringResource(R.string.label_model),
        value = if (selected.isBlank()) stringResource(R.string.service_model_manual) else null,
        hint = selected.takeIf { it.isNotBlank() },
        onClick = { if (enabled && !loading) manual = true },
    )
    Column(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            CapsuleButton(
                text = stringResource(when {
                    loading -> R.string.models_refreshing
                    choices.isEmpty() -> R.string.service_fetch_models
                    else -> R.string.service_refresh_models
                }),
                modifier = Modifier.heightIn(min = 48.dp),
                leadingIcon = AppIcons.Refresh,
                selected = choices.isEmpty(),
                enabled = enabled && !loading && !missing,
                onClick = { failure = null; loading = true },
            )
            if (choices.isNotEmpty()) {
                CapsuleButton(
                    text = stringResource(R.string.service_choose_models, choices.size),
                    leadingIcon = AppIcons.ListChecks,
                    modifier = Modifier.heightIn(min = 48.dp),
                    selected = true,
                    enabled = enabled && !loading,
                    onClick = { picking = true },
                )
            }
        }
        val hint = when {
            missing -> stringResource(R.string.service_directory_missing)
            failure != null -> stringResource(R.string.service_model_lookup_failed, failure.orEmpty())
            choices.isNotEmpty() -> context.directoryTestResult(remember(choices) { choices.map { it.model.id } }, selected)
            else -> stringResource(R.string.service_model_lookup_hint)
        }
        Text(hint, style = MaterialTheme.typography.bodySmall,
            color = if (failure != null) colors.dangerText else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
    if (picking && enabled) {
        ServiceModelPicker(service, choices, selected, onDismiss = { picking = false }) {
            picking = false
            onSelect(it)
        }
    }
    if (manual) {
        TextInputDialog(
            title = stringResource(R.string.service_model_manual),
            initial = selected,
            placeholder = "Model ID",
            confirmText = stringResource(R.string.action_ok),
            onDismiss = { manual = false },
            onConfirm = { onSelect(it.trim()); manual = false },
        )
    }
}
