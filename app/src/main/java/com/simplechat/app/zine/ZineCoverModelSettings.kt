package com.simplechat.app.zine

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.R
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.media.MediaApi
import com.simplechat.app.media.MediaConfigStore
import com.simplechat.app.media.MonetwlCoverConfig
import com.simplechat.app.media.MonetwlCoverRoute
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.JournalDialogAction
import com.simplechat.app.ui.common.SheetButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@Composable
internal fun ZineCoverModelSettings(store: MediaConfigStore, mediaApi: MediaApi, stored: StoredSettings?) {
    if (stored == null) return
    val result by remember(store) {
        store.flow.map { Result.success(it) }.catch { emit(Result.failure(it)) }
    }.collectAsStateWithLifecycle(initialValue = null)
    if (result?.isFailure == true) {
        Text(stringResource(R.string.media_err_config_unreadable), color = MaterialTheme.colorScheme.error)
        return
    }
    val saved = (result?.getOrNull() ?: return).monetwlCover
    val routes = remember(stored) { MonetwlCoverConfig.routes(stored) }
    val savedRoute = routes.firstOrNull { saved != null && it.profileId == saved.profileId && it.baseUrl == saved.baseUrl }
    val unsupported = saved != null && !saved.isSupportedModel()
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable { open = true }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.zine_cover_model_title), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
            Text(
                if (saved == null) stringResource(R.string.zine_cover_model_original)
                else stringResource(R.string.zine_cover_model_monetwl, saved.model),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (saved != null && savedRoute == null) {
                Text(stringResource(R.string.zine_magazine_route_missing), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            if (unsupported) {
                Text(stringResource(R.string.zine_cover_model_unsupported), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
        Icon(AppIcons.ChevronRight, contentDescription = null, modifier = Modifier.size(18.dp))
    }
    if (open) CoverModelDialog(store, mediaApi, saved, routes, savedRoute) { open = false }
}

@Composable
private fun CoverModelDialog(
    store: MediaConfigStore,
    mediaApi: MediaApi,
    saved: MonetwlCoverConfig?,
    routes: List<MonetwlCoverRoute>,
    savedRoute: MonetwlCoverRoute?,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var choice by remember { mutableStateOf(if (saved == null) routes.firstOrNull() else savedRoute) }
    val route = routes.firstOrNull { it == choice }
    val sameRoute = route != null && route == savedRoute
    var enteredKey by remember(route?.profileId, route?.baseUrl) { mutableStateOf("") }
    val key = enteredKey.trim().ifBlank { if (sameRoute) saved?.apiKey.orEmpty() else "" }
    var models by remember(route, key) { mutableStateOf(emptyList<String>()) }
    var selected by remember(route, key) {
        mutableStateOf(saved?.model?.takeIf(MonetwlCoverConfig::isSupportedModel).orEmpty())
    }
    var remove by remember { mutableStateOf(false) }
    var fetching by remember(route, key) { mutableStateOf(false) }
    var fetchJob by remember { mutableStateOf<Job?>(null) }
    var saving by remember { mutableStateOf(false) }
    var error by remember(route, key) { mutableStateOf<Int?>(null) }
    val invalid = key.isNotEmpty() && !MonetwlCoverConfig.isValidKey(key)
    val busy = fetching || saving

    DisposableEffect(route, key) {
        onDispose { fetchJob?.cancel() }
    }

    JournalDialog(onDismissRequest = {
        if (!saving) {
            fetchJob?.cancel()
            onDismiss()
        }
    }) {
        val focus = LocalFocusManager.current
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.zine_cover_model_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.zine_cover_model_hint), style = MaterialTheme.typography.bodySmall)
            if (saved != null) {
                Text(stringResource(R.string.zine_cover_model_monetwl, saved.model), style = MaterialTheme.typography.titleSmall)
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .toggleable(remove, enabled = !busy, role = Role.Checkbox) {
                            remove = it
                            error = null
                        },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Checkbox(remove, onCheckedChange = null, enabled = !busy)
                    Text(stringResource(R.string.zine_cover_model_remove), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (!remove) {
                if (route == null && saved != null) {
                    Text(stringResource(R.string.zine_magazine_route_missing), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                if (saved != null && !saved.isSupportedModel()) {
                    Text(stringResource(R.string.zine_cover_model_unsupported), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                if (routes.isEmpty()) {
                    Text(stringResource(R.string.zine_cover_route_add), style = MaterialTheme.typography.bodySmall)
                } else {
                    Text(stringResource(R.string.zine_cover_route_title), style = MaterialTheme.typography.titleSmall)
                    Column(Modifier.selectableGroup()) {
                        for (item in routes) {
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                    .selectable(route == item, enabled = !busy, role = Role.RadioButton) { choice = item },
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                RadioButton(route == item, onClick = null, enabled = !busy)
                                Column {
                                    Text(item.name, style = MaterialTheme.typography.bodyMedium)
                                    Text(item.baseUrl, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
            if (!remove && route != null) {
                OutlinedTextField(
                    value = enteredKey,
                    onValueChange = { enteredKey = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.zine_cover_model_key)) },
                    placeholder = { if (sameRoute) Text(stringResource(R.string.zine_cover_model_keep)) },
                    enabled = !busy, singleLine = true, isError = invalid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = PasswordVisualTransformation(),
                )
                if (invalid) Text(stringResource(R.string.zine_cover_model_invalid), color = MaterialTheme.colorScheme.error)
                SheetButton(
                    text = stringResource(if (fetching) R.string.models_refreshing else R.string.zine_cover_model_fetch),
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy && !invalid && key.isNotEmpty(),
                    onClick = {
                        focus.clearFocus()
                        fetchJob?.cancel()
                        fetching = true
                        error = null
                        val activeRoute = route
                        val activeKey = key
                        fetchJob = scope.launch {
                            try {
                                val response = mediaApi.fetchMonetwlModels(activeRoute.baseUrl, activeKey)
                                models = MonetwlCoverConfig.supportedModels(response.getOrNull().orEmpty())
                                selected = models.firstOrNull { it == selected } ?: models.firstOrNull().orEmpty()
                                error = when {
                                    response.isFailure -> R.string.zine_cover_model_fetch_failed
                                    models.isEmpty() -> R.string.zine_cover_model_empty
                                    else -> null
                                }
                            } finally {
                                fetching = false
                            }
                        }
                    },
                )
                for (model in models) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(selected == model, enabled = !busy, role = Role.RadioButton) { selected = model },
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        RadioButton(selected == model, onClick = null, enabled = !busy)
                        Text(model, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                JournalDialogAction(
                    stringResource(R.string.action_cancel),
                    {
                        fetchJob?.cancel()
                        onDismiss()
                    },
                    enabled = !saving,
                )
                JournalDialogAction(
                    text = stringResource(R.string.action_save),
                    primary = true, enabled = !busy && (remove || (route != null && selected in models)),
                    onClick = {
                        val next = when {
                            remove -> null
                            route != null -> MonetwlCoverConfig(key, selected, route.profileId, route.baseUrl)
                            else -> return@JournalDialogAction
                        }
                        saving = true
                        scope.launch {
                            try {
                                store.saveMonetwlCover(next)
                                onDismiss()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                error = R.string.zine_cover_model_save_failed
                                saving = false
                            }
                        }
                    },
                )
            }
        }
    }
}
