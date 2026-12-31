package com.simplechat.app.media

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.ui.common.CardChoices
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.settings.RowDivider
import com.simplechat.app.ui.settings.SettingsCard
import com.simplechat.app.ui.settings.SettingsSectionLabel
import com.simplechat.app.ui.settings.SettingsSwitchRow
import com.simplechat.app.ui.settings.settingHighlight
import com.simplechat.app.zine.ZineCoverModelSettings

private const val SeedreamPro = "doubao-seedream-5-0-pro-260628"
@Composable
internal fun ServiceFields.ImageServiceSettings(storedSettings: StoredSettings?) {
    SettingsSectionLabel(
        modifier = Modifier.guideAnchor(GuideTarget.ServicesImage),
        text = stringResource(R.string.services_group_image),
        help = stringResource(R.string.services_image_hint),
    )
    SettingsCard {
        var use by rememberSaveable { mutableStateOf(DrawingUse.GENERAL) }
        CardChoices(
            options = listOf(
                DrawingUse.GENERAL to stringResource(R.string.drawing_general),
                DrawingUse.STICKER to stringResource(R.string.drawing_stickers),
                DrawingUse.REWARD to stringResource(R.string.drawing_rewards),
            ),
            selected = use,
            onSelect = { use = it },
            modifier = Modifier.padding(horizontal = 16.dp),
            enabled = editable,
        )
        RowDivider(inset = 16.dp)
        key(use) { DrawingFields(use) }
    }

    Spacer(Modifier.size(12.dp))
    SettingsCard {
        Column(Modifier.settingHighlight(stringResource(R.string.zine_cover_service_title),
            highlight.takeIf { it == "zine.cover_model" }).padding(horizontal = 16.dp, vertical = 12.dp)) {
            ZineCoverModelSettings(services.mediaConfigStore, services.mediaApi, storedSettings, manageConnections = true, enabled = editable)
        }
    }
}

@Composable
private fun ServiceFields.DrawingFields(use: DrawingUse) {
    val service = draft.drawingService(use)
    fun update(value: DrawingService) { draft = draft.withDrawingService(use, value) }
    if (use != DrawingUse.GENERAL) {
        SettingsSwitchRow(
            label = stringResource(R.string.drawing_separate),
            hint = if (service.enabled) stringResource(R.string.drawing_separate_hint) else
                stringResource(R.string.drawing_follow, draft.imageModel.ifBlank { "—" }),
            checked = service.enabled,
            onCheckedChange = { update(service.copy(enabled = it)) },
            enabled = editable,
        )
        if (!service.enabled) return
        RowDivider(inset = 16.dp)
    }
    Column(Modifier.settingHighlight(
        stringResource(R.string.services_group_image),
        highlight.takeIf { it.startsWith("media.image") },
    )) {
        ServiceSiteRow(MediaService.IMAGE, service.baseUrl, savedSites, editable) { update(service.changeSite(it)) }
        RowDivider(inset = 16.dp)
        KeyRow(service.apiKey, stringResource(R.string.services_image_key_slot, 1)) { current, value ->
            current.withDrawingService(use, current.drawingService(use).copy(apiKey = value))
        }
        RowDivider(inset = 16.dp)
        KeyRow(service.apiKey2, stringResource(R.string.services_image_key_slot, 2)) { current, value ->
            current.withDrawingService(use, current.drawingService(use).copy(apiKey2 = value))
        }
        RowDivider(inset = 16.dp)
    }
    val effective = when (use) {
        DrawingUse.GENERAL -> draft
        DrawingUse.STICKER -> draft.forStickerDrawing()
        DrawingUse.REWARD -> draft.forRewardDrawing()
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.services_image_preferred_account), style = MaterialTheme.typography.titleSmall)
        CardChoices(
            options = listOf(
                0 to stringResource(R.string.services_image_account_1),
                1 to stringResource(R.string.services_image_account_2),
            ),
            selected = service.preferred,
            onSelect = { update(service.copy(preferred = it)) },
            enabled = editable,
        )
        val preferredKey = if (service.preferred == 1) service.apiKey2 else service.apiKey
        if (preferredKey.isBlank() && effective.hasImageApiKey) {
            Text(stringResource(R.string.services_image_slot_fallback_note),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    RowDivider(inset = 16.dp)
    ServiceModelField(MediaService.IMAGE, services.mediaApi, service.baseUrl, effective.effectiveImageApiKey,
        service.model, editable) { update(service.copy(model = it)) }
    if (serviceBase(service.baseUrl, "image") == ArkImageBaseUrl) {
        CardChoices(
            options = listOf(
                Seedream55Model to stringResource(R.string.services_image_model_latest),
                SeedreamPro to stringResource(R.string.services_image_model_pro),
            ),
            selected = service.model,
            onSelect = { update(service.copy(model = it)) },
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            enabled = editable,
        )
    }
}
