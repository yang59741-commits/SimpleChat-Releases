package com.simplechat.app.zine

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.R
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.media.MediaApi
import com.simplechat.app.media.MediaConfig
import com.simplechat.app.media.MediaConfigStore
import com.simplechat.app.media.MonetwlCoverConfig
import com.simplechat.app.media.MonetwlCoverRoute
import com.simplechat.app.media.Seedream55Model
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppSwitch
import com.simplechat.app.ui.common.HelpInfoButton
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.JournalDialogAction
import com.simplechat.app.ui.common.ModelVendor
import com.simplechat.app.ui.common.ModelVendorBadge
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.performToggle
import com.simplechat.app.ui.theme.LocalChatColors
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private val GptImageModelPattern = Regex(
    """^gpt-image-([0-9]+(?:\.[0-9]+)?)(?:-([a-z0-9]+))?-(official|azure)$""",
    RegexOption.IGNORE_CASE,
)

internal data class CoverModelDisplayInfo(
    val title: String,
    val hostTag: String?,
    val rawId: String,
    val isFormatted: Boolean,
) {
    val summaryText: String get() = if (hostTag != null) "$title ($hostTag)" else title
}

internal fun formatCoverModelLabel(modelId: String): CoverModelDisplayInfo {
    val raw = modelId.trim()
    val match = GptImageModelPattern.matchEntire(raw)
        ?: return CoverModelDisplayInfo(title = raw, hostTag = null, rawId = raw, isFormatted = false)
    val version = match.groupValues[1]
    val variant = match.groupValues[2].takeIf(String::isNotEmpty)?.replaceFirstChar { ch ->
        if (ch.isLowerCase()) ch.titlecase(Locale.US) else ch.toString()
    }
    val host = when (match.groupValues[3].lowercase(Locale.US)) {
        "official" -> "Official"
        "azure" -> "Azure"
        else -> null
    }
    val title = if (variant != null) "GPT Image $version · $variant" else "GPT Image $version"
    return CoverModelDisplayInfo(title = title, hostTag = host, rawId = raw, isFormatted = true)
}

@Composable
internal fun ZineCoverModelSettings(
    store: MediaConfigStore,
    mediaApi: MediaApi,
    stored: StoredSettings?,
    manageConnections: Boolean = false,
    enabled: Boolean = true,
) {
    if (stored == null) return
    val colors = LocalChatColors.current
    val result by remember(store) {
        store.flow.map { Result.success(it) }.catch { emit(Result.failure(it)) }
    }.collectAsStateWithLifecycle(initialValue = null)
    if (result?.isFailure == true) {
        Text(
            text = stringResource(R.string.media_err_config_unreadable),
            style = MaterialTheme.typography.bodySmall,
            color = colors.dangerText,
        )
        return
    }
    val config = result?.getOrNull() ?: return
    val saved = config.monetwlCover
    val routes = remember(stored, saved, manageConnections) {
        MonetwlCoverConfig.routes(stored).coverModelRoutes(saved, manageConnections)
    }
    val savedRoute = routes.firstOrNull { it.matchesCover(saved) }
    val unsupported = saved != null && !saved.isSupportedModel()
    val savedDisplay = remember(saved?.model) { saved?.model?.let(::formatCoverModelLabel) }
    val canOpen = manageConnections || savedRoute != null
    var open by remember(manageConnections, savedRoute, saved, enabled) { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .then(if (canOpen) Modifier.clickable(enabled = enabled, role = Role.Button) { open = true } else Modifier)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = stringResource(if (manageConnections) R.string.zine_cover_service_title else R.string.zine_cover_model_title),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                when {
                    saved != null -> ModelVendorBadge(
                        modelId = saved.model,
                        size = 18.dp,
                        iconSize = 11.dp,
                        fallbackIcon = AppIcons.Palette,
                    )
                    config.seedreamCoverEnabled -> ModelVendorBadge(
                        modelId = Seedream55Model,
                        fallback = ModelVendor.BYTEDANCE,
                        size = 18.dp,
                        iconSize = 11.dp,
                        fallbackIcon = AppIcons.Palette,
                    )
                }
                Text(
                    text = when {
                        saved != null && config.seedreamCoverEnabled ->
                            stringResource(R.string.zine_cover_model_both, savedDisplay?.summaryText ?: saved.model)
                        saved != null ->
                            stringResource(R.string.zine_cover_model_monetwl, savedDisplay?.summaryText ?: saved.model)
                        config.seedreamCoverEnabled -> stringResource(R.string.zine_cover_model_seedream)
                        else -> stringResource(R.string.zine_cover_model_original)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (config.seedreamCoverEnabled && !config.seedreamCoverAvailable) {
                Text(stringResource(R.string.zine_cover_seedream_missing), style = MaterialTheme.typography.bodySmall, color = colors.dangerText)
            }
            if (saved != null && savedRoute == null) {
                Text(stringResource(R.string.zine_magazine_route_missing), style = MaterialTheme.typography.bodySmall, color = colors.dangerText)
            }
            if (unsupported) {
                Text(stringResource(R.string.zine_cover_model_unsupported), style = MaterialTheme.typography.bodySmall, color = colors.dangerText)
            }
            Text(
                text = if (manageConnections) stringResource(R.string.zine_cover_save_independently)
                    else stringResource(R.string.zine_cover_service_location, stringResource(R.string.settings_services)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (canOpen) Icon(
            imageVector = AppIcons.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
    if (open && enabled && canOpen) {
        CoverModelDialog(
            config = config,
            routes = routes,
            savedRoute = savedRoute,
            fetchModels = mediaApi::fetchMonetwlModels,
            saveCover = store::saveMagazineCover,
            onDismiss = { open = false },
            manageConnections = manageConnections,
        )
    }
}

@Composable
internal fun CoverModelDialog(
    config: MediaConfig,
    routes: List<MonetwlCoverRoute>,
    savedRoute: MonetwlCoverRoute?,
    fetchModels: suspend (String, String) -> Result<List<String>>,
    saveCover: suspend (MonetwlCoverConfig?, Boolean) -> Unit,
    onDismiss: () -> Unit,
    manageConnections: Boolean = true,
) {
    val colors = LocalChatColors.current
    val scope = rememberCoroutineScope()
    val saved = config.monetwlCover
    var choice by remember { mutableStateOf(if (saved == null) routes.firstOrNull() else savedRoute) }
    val route = routes.firstOrNull { it == choice }
    var enteredKey by remember(route?.profileId, route?.baseUrl) { mutableStateOf("") }
    var revealKey by remember(route?.profileId, route?.baseUrl) { mutableStateOf(false) }
    val connection = CoverConnectionDraft(routes, saved, route, enteredKey)
    val key = connection.key
    var models by remember(route, key) { mutableStateOf(emptyList<String>()) }
    var selected by remember(route, key) {
        mutableStateOf(saved?.model?.takeIf(MonetwlCoverConfig::isSupportedModel).orEmpty())
    }
    var remove by remember { mutableStateOf(false) }
    var editingConnection by remember { mutableStateOf(saved == null || savedRoute == null) }
    var fetching by remember(route, key) { mutableStateOf(false) }
    var fetchJob by remember { mutableStateOf<Job?>(null) }
    var saving by remember { mutableStateOf(false) }
    var fetchError by remember(route, key) { mutableStateOf<Int?>(null) }
    var saveError by remember(route, key) { mutableStateOf<Int?>(null) }
    val busy = fetching || saving
    val modelReady = route != null && selected in models
    val keepSaved = enteredKey.isBlank() && (saved == null || route == savedRoute)
    var seedreamChoice by remember { mutableStateOf<Boolean?>(null) }
    val channels = CoverChannelSelection(
        config = config,
        modelReady = modelReady,
        hasSavedRoute = savedRoute != null,
        remove = remove,
        seedreamChoice = seedreamChoice,
    )
    val canSave = if (manageConnections) {
        remove || modelReady || (keepSaved && channels.useSeedream != config.seedreamCoverEnabled)
    } else {
        modelReady && connection.sameRoute && selected != saved?.model
    }

    DisposableEffect(route, key) {
        onDispose { fetchJob?.cancel() }
    }

    JournalDialog(
        onDismissRequest = {
            if (!saving) {
                fetchJob?.cancel()
                onDismiss()
            }
        },
        properties = DialogProperties(decorFitsSystemWindows = false),
    ) {
        val focus = LocalFocusManager.current

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .background(colors.capsuleSelected, SketchShapes.Small),
                contentAlignment = Alignment.Center,
            ) {
                Icon(AppIcons.Brush, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.zine_cover_model_title),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = stringResource(R.string.zine_cover_model_subtitle),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            HelpInfoButton(
                title = stringResource(R.string.zine_cover_model_title),
                message = stringResource(R.string.zine_cover_model_hint, stringResource(R.string.zine_cover_privacy)),
            )
        }

        Spacer(Modifier.size(12.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            MonetwlChannelCard(
                manageConnections = manageConnections,
                saved = saved,
                routes = routes,
                savedRoute = savedRoute,
                connection = connection,
                revealKey = revealKey,
                remove = remove,
                editingConnection = editingConnection,
                fetching = fetching,
                fetchError = fetchError,
                busy = busy,
                models = models,
                selected = selected,
                onSelectRoute = { choice = it },
                onEnteredKeyChange = { enteredKey = it },
                onToggleRevealKey = { revealKey = !revealKey },
                onToggleRemove = {
                    remove = !remove
                    fetchError = null
                    saveError = null
                },
                onToggleEditingConnection = { editingConnection = !editingConnection },
                onFetchModels = {
                    val activeRoute = route ?: return@MonetwlChannelCard
                    val activeKey = key
                    focus.clearFocus()
                    fetchJob?.cancel()
                    fetching = true
                    fetchError = null
                    saveError = null
                    fetchJob = scope.launch {
                        try {
                            val response = fetchModels(activeRoute.baseUrl, activeKey)
                            models = MonetwlCoverConfig.supportedModels(response.getOrNull().orEmpty())
                            selected = models.firstOrNull { it == selected } ?: models.firstOrNull().orEmpty()
                            fetchError = when {
                                response.isFailure -> R.string.zine_cover_model_fetch_failed
                                models.isEmpty() -> R.string.zine_cover_model_empty
                                else -> null
                            }
                            if (response.isFailure) editingConnection = true
                        } finally {
                            fetching = false
                        }
                    }
                },
                onSelectModel = { selected = it },
            )

            if (manageConnections) SeedreamChannelCard(
                useSeedream = channels.useSeedream,
                available = config.seedreamCoverAvailable,
                isFallback = channels.hasPrimary && channels.useSeedream,
                busy = busy,
                onToggle = {
                    seedreamChoice = it
                    saveError = null
                },
            )

            saveError?.let {
                Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = colors.dangerText)
            }
        }

        Spacer(Modifier.size(12.dp))

        if (canSave) {
            Text(
                text = stringResource(channels.summaryRes),
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            Spacer(Modifier.size(6.dp))
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            JournalDialogAction(
                text = stringResource(R.string.action_cancel),
                onClick = {
                    fetchJob?.cancel()
                    onDismiss()
                },
                enabled = !saving,
            )
            JournalDialogAction(
                text = stringResource(R.string.action_save),
                primary = true,
                enabled = !busy && canSave,
                onClick = {
                    val next = when {
                        !manageConnections -> saved?.copy(model = selected) ?: return@JournalDialogAction
                        remove -> null
                        modelReady -> MonetwlCoverConfig(key, selected, route.profileId, route.baseUrl)
                        keepSaved -> saved
                        else -> return@JournalDialogAction
                    }
                    saving = true
                    scope.launch {
                        try {
                            saveCover(next, channels.useSeedream)
                            onDismiss()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            saveError = R.string.zine_cover_model_save_failed
                            saving = false
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun SeedreamChannelCard(
    useSeedream: Boolean,
    available: Boolean,
    isFallback: Boolean,
    busy: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    val colors = LocalChatColors.current
    val haptic = LocalHapticFeedback.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ZineInnerCardShape)
            .background(if (useSeedream) colors.capsuleSelected.copy(alpha = 0.45f) else colors.pageBackground, ZineInnerCardShape)
            .border(if (useSeedream) 1.2.dp else 1.dp, if (useSeedream) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f) else colors.outline, ZineInnerCardShape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .toggleable(
                    value = useSeedream,
                    enabled = !busy,
                    role = Role.Switch,
                    onValueChange = { next ->
                        haptic.performToggle(next)
                        onToggle(next)
                    },
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ModelVendorBadge(
                modelId = Seedream55Model,
                fallback = ModelVendor.BYTEDANCE,
                selected = useSeedream,
                size = 24.dp,
                iconSize = 14.dp,
                fallbackIcon = AppIcons.Palette,
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.zine_cover_model_seedream),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    when {
                        !available -> CoverStatusTag(stringResource(R.string.zine_cover_status_unconfigured), danger = useSeedream)
                        isFallback -> CoverStatusTag(stringResource(R.string.zine_cover_status_fallback), accent = useSeedream)
                        else -> CoverStatusTag(stringResource(R.string.zine_cover_status_ready), accent = useSeedream)
                    }
                }
                Text(
                    text = stringResource(R.string.zine_cover_seedream_sub, stringResource(R.string.settings_services), stringResource(R.string.services_group_image)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            AppSwitch(checked = useSeedream, onCheckedChange = null, enabled = !busy)
        }
        if (useSeedream && !available) {
            Text(stringResource(R.string.zine_cover_seedream_missing), style = MaterialTheme.typography.bodySmall, color = colors.dangerText)
        }
    }
}
