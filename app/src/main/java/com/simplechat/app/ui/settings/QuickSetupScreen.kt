package com.simplechat.app.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.AppTextIOException
import com.simplechat.app.ui.guide.PageGuide
import com.simplechat.app.ui.guide.TourChapter
import com.simplechat.app.ui.guide.TourLink
import com.simplechat.app.ui.guide.TourReplayButton
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.net.ApiStyle
import com.simplechat.app.net.GatewayHttpException
import com.simplechat.app.net.ModelCatalog
import com.simplechat.app.net.NetworkPreferences
import com.simplechat.app.net.NetworkRouting
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.SheetButton
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.paper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class QuickField { PROVIDER, ENDPOINT, KEY, MODEL, MANUAL }

@Composable
internal fun QuickSetupScreen(onBack: () -> Unit, onAdvanced: () -> Unit, onStart: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val container = (context.applicationContext as App).container
    val store = container.settingsStore
    val settings by store.flow.collectAsState(initial = store.currentOrNull())
    val network by NetworkRouting.flow.collectAsState(initial = NetworkPreferences())
    val scope = rememberCoroutineScope()
    val drafts = remember { ProviderKind.entries.associateWith { QuickSetupDraft(it) } }
    var provider by remember { mutableStateOf(ProviderKind.DEEPSEEK) }
    val draft = drafts.getValue(provider)
    var dialog by remember { mutableStateOf<QuickField?>(null) }
    var leave by remember { mutableStateOf<(() -> Unit)?>(null) }
    var testing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val busy = testing || saving
    val urlError = gatewayUrlError(draft.url, network.allowLanHttp)
    val ready = urlError == null && (draft.key.isNotBlank() || draft.keyOptional)

    fun navigate(next: () -> Unit) {
        if (saving) return
        if (drafts.values.any { it.key.isNotEmpty() || it.url != it.provider.defaultBaseUrl || it.model != it.provider.defaultModel }) {
            leave = next
        } else next()
    }

    fun testConnection() {
        if (busy) return
        testing = true
        draft.error = null
        scope.launch {
            try {
                val models = container.chatApi.fetchModelMetadata(
                    baseUrl = draft.url,
                    apiKey = draft.key,
                    style = ApiStyle.resolve(provider, "AUTO", draft.url),
                ).getOrThrow()
                draft.showModels(models)
                if (draft.model.isBlank() && draft.models.isNotEmpty()) dialog = QuickField.MODEL
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                draft.error = when (error) {
                    is AppTextException -> error.text.resId
                    is AppTextIOException -> error.text.resId
                    is GatewayHttpException -> when (error.code) {
                        401, 403 -> R.string.quick_setup_auth_error
                        404, 405 -> R.string.quick_setup_no_models
                        429 -> R.string.quick_setup_rate_error
                        else -> R.string.quick_setup_test_error
                    }
                    else -> R.string.quick_setup_test_error
                }
            } finally {
                testing = false
            }
        }
    }

    fun save() {
        if (busy) return
        saving = true
        scope.launch {
            try {
                store.createQuickProfile(provider, draft.url, draft.key, draft.model, draft.models)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                saving = false
                draft.error = R.string.quick_setup_save_error
                return@launch
            }
            onStart()
        }
    }

    var replay by rememberSaveable { mutableStateOf(false) }
    PageGuide(
        TourChapter.QUICK,
        ready = settings != null && dialog == null && leave == null && !busy,
        replay = replay,
    ) { link ->
        replay = false
        if (link == TourLink.API) navigate(onAdvanced)
    }
    BackHandler { navigate(onBack) }
    Column(Modifier.fillMaxSize().paper().navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        SettingsTopBar(stringResource(R.string.quick_setup_title), onBack = { navigate(onBack) }) {
            TourReplayButton { replay = true }
        }
        Column(
            Modifier.widthIn(max = Space.ContentMaxWidth).fillMaxWidth()
                .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        ) {
            settings?.activeProfile?.takeIf {
                it.canUseChat && it.modelId.isNotBlank() && gatewayUrlError(it.effectiveBaseUrl, network.allowLanHttp) == null
            }?.let { active ->
                SettingsCard {
                    SettingsActionRow(
                        stringResource(R.string.quick_setup_current), "${active.name} · ${active.modelId}",
                        onClick = { navigate(onStart) }, enabled = !busy,
                    )
                }
            }
            SettingsSectionLabel(stringResource(R.string.quick_setup_step_one))
            SettingsCard {
                SettingsActionRow(
                    provider.displayName, draft.url.takeUnless { provider == ProviderKind.CUSTOM },
                    modifier = Modifier.guideAnchor(GuideTarget.QuickProvider),
                    onClick = { dialog = QuickField.PROVIDER }, enabled = !busy,
                )
                if (provider == ProviderKind.CUSTOM) {
                    RowDivider(16.dp)
                    SettingsActionRow(
                        "Base URL", draft.url.ifBlank { "https://…" },
                        onClick = { dialog = QuickField.ENDPOINT }, enabled = !busy,
                    )
                }
                RowDivider(16.dp)
                SettingsActionRow(
                    "API Key", when {
                        draft.key.isNotEmpty() -> "••••••••"
                        draft.keyOptional -> stringResource(R.string.chat_gateway_key_optional)
                        else -> stringResource(R.string.api_key_unset)
                    },
                    onClick = { dialog = QuickField.KEY }, enabled = !busy && draft.url.isNotBlank(),
                )
            }
            if (provider == ProviderKind.CUSTOM) {
                SettingsFootnote(stringResource(R.string.quick_setup_local_hint))
                Spacer(Modifier.height(10.dp))
                GatewayLanSwitch()
            } else {
                SettingsFootnote(stringResource(R.string.quick_setup_hint))
            }
            SettingsSectionLabel(stringResource(R.string.quick_setup_step_two))
            SettingsCard {
                SettingsActionRow(
                    stringResource(if (testing) R.string.api_testing else R.string.api_test),
                    when {
                        urlError != null -> stringResource(urlError)
                        !ready -> stringResource(R.string.api_keys_error_empty)
                        testing -> stringResource(R.string.models_refreshing)
                        draft.error != null && draft.error != R.string.quick_setup_save_error -> stringResource(checkNotNull(draft.error))
                        draft.tested -> stringResource(R.string.quick_setup_count, draft.models.size)
                        else -> stringResource(R.string.quick_setup_test_hint)
                    },
                    modifier = Modifier.guideAnchor(GuideTarget.QuickTest),
                    onClick = ::testConnection, enabled = ready && !busy, collapseLongHint = false,
                )
                RowDivider(16.dp)
                SettingsActionRow(
                    stringResource(R.string.label_model), draft.model.ifBlank { stringResource(R.string.quick_setup_choose) },
                    onClick = {
                        dialog = if (provider == ProviderKind.CUSTOM && draft.models.isEmpty()) QuickField.MANUAL else QuickField.MODEL
                    }, enabled = !busy && draft.url.isNotBlank(),
                )
                if (provider == ProviderKind.CUSTOM && draft.models.isNotEmpty()) {
                    RowDivider(16.dp)
                    SettingsActionRow(stringResource(R.string.quick_setup_manual), null, { dialog = QuickField.MANUAL }, enabled = !busy)
                }
            }
            if (draft.error == R.string.quick_setup_save_error) {
                SettingsFootnote(stringResource(R.string.quick_setup_save_error), color = MaterialTheme.colorScheme.error)
            }
            SettingsFootnote(stringResource(R.string.quick_setup_save_hint))
            Spacer(Modifier.height(14.dp))
            SheetButton(
                stringResource(R.string.quick_setup_start), ::save, Modifier.guideAnchor(GuideTarget.QuickSave).fillMaxWidth(),
                primary = true, enabled = settings != null && ready && draft.model.isNotBlank() && !busy,
            )
            Spacer(Modifier.height(8.dp))
            SheetButton(
                stringResource(R.string.quick_setup_advanced), { navigate(onAdvanced) },
                Modifier.fillMaxWidth(), enabled = !busy,
            )
            Spacer(Modifier.height(24.dp))
        }
    }

    leave?.let { next ->
        AppConfirmDialog(
            title = stringResource(R.string.services_discard_title),
            message = stringResource(R.string.services_discard_body),
            confirmText = stringResource(R.string.services_discard_confirm),
            onDismiss = { leave = null }, onConfirm = { leave = null; next() },
        )
    }
    val dismiss = { dialog = null }
    when (dialog) {
        QuickField.PROVIDER -> ChoiceDialog(
            stringResource(R.string.label_provider), ProviderKind.entries.map { it to it.displayName }, provider,
            onDismiss = dismiss, onSelect = { provider = it; dismiss() },
        )
        QuickField.ENDPOINT -> TextInputDialog(
            "Base URL", draft.url, "https://…", description = stringResource(R.string.quick_setup_endpoint_hint),
            confirmText = stringResource(R.string.action_ok),
            validate = { raw -> gatewayUrlError(raw, network.allowLanHttp)?.let { resources.getString(it) } },
            onDismiss = dismiss, onConfirm = { draft.changeEndpoint(it, network.allowLanHttp); dismiss() },
        )
        QuickField.KEY -> TextInputDialog(
            "API Key", draft.key, if (draft.keyOptional) stringResource(R.string.chat_gateway_key_optional) else "sk-…",
            secret = true, description = draft.url,
            confirmText = stringResource(R.string.action_ok),
            validate = { raw ->
                when {
                    raw.isBlank() && !draft.keyOptional -> resources.getString(R.string.media_err_key_missing)
                    raw.trim().any { it.code !in 33..126 } -> resources.getString(R.string.media_err_key_format)
                    else -> null
                }
            },
            onDismiss = dismiss, onConfirm = { draft.changeKey(it); dismiss() },
        )
        QuickField.MODEL -> ChoiceDialog(
            stringResource(R.string.label_model),
            ModelCatalog.merge(provider, draft.models.map { it.id }).map { it.id to it.displayName },
            draft.model, searchable = true, onDismiss = dismiss, onSelect = { draft.model = it; dismiss() },
        )
        QuickField.MANUAL -> TextInputDialog(
            stringResource(R.string.quick_setup_manual), draft.model, "Model ID",
            confirmText = stringResource(R.string.action_ok),
            validate = { raw ->
                if (raw.isBlank() || raw.trim().any { it.isISOControl() }) resources.getString(R.string.quick_setup_choose) else null
            },
            onDismiss = dismiss, onConfirm = { draft.model = it.trim(); dismiss() },
        )
        null -> Unit
    }
}
