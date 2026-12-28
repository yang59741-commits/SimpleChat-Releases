package com.simplechat.app.media

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.settings.RowDivider
import com.simplechat.app.ui.settings.SettingsCard
import com.simplechat.app.ui.settings.SettingsSectionLabel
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
        // 从角色工坊进入时，定位到实际填写密钥的位置，避免只露出标题和上方的搜索密钥。
        Column(Modifier.settingHighlight(
            stringResource(R.string.services_group_image),
            highlight.takeIf { it.startsWith("media.image") },
        )) {
            SiteRow(MediaService.IMAGE, draft.imageBaseUrl)
            RowDivider(inset = 16.dp)
            KeyRow(draft.imageApiKey, stringResource(R.string.services_image_key_slot, 1)) { c, v -> c.copy(imageApiKey = v) }
            RowDivider(inset = 16.dp)
            KeyRow(draft.imageApiKey2, stringResource(R.string.services_image_key_slot, 2)) { c, v -> c.copy(imageApiKey2 = v) }
            RowDivider(inset = 16.dp)
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.services_image_preferred_account),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CapsuleButton(
                    text = stringResource(R.string.services_image_account_1),
                    selected = draft.imageActiveKeySlot != 1,
                    enabled = editable,
                    onClick = { draft = draft.copy(imageActiveKeySlot = 0) },
                )
                CapsuleButton(
                    text = stringResource(R.string.services_image_account_2),
                    selected = draft.imageActiveKeySlot == 1,
                    enabled = editable,
                    onClick = { draft = draft.copy(imageActiveKeySlot = 1) },
                )
            }
            val selectedBlankWithFallback = if (draft.imageActiveKeySlot == 1) {
                draft.imageApiKey2.isBlank() && draft.imageApiKey.isNotBlank()
            } else {
                draft.imageApiKey.isBlank() && draft.imageApiKey2.isNotBlank()
            }
            if (selectedBlankWithFallback) {
                Text(
                    text = stringResource(R.string.services_image_slot_fallback_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        RowDivider(inset = 16.dp)
        ServiceModelField(MediaService.IMAGE, services.mediaApi, draft.imageBaseUrl, draft.effectiveImageApiKey,
            draft.imageModel, editable) { draft = draft.copy(imageModel = it) }
        if (serviceBase(draft.imageBaseUrl, "image") == ArkImageBaseUrl) FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            CapsuleButton(
                text = stringResource(R.string.services_image_model_latest),
                selected = draft.imageModel == Seedream55Model,
                enabled = editable,
                onClick = { draft = draft.copy(imageModel = Seedream55Model) },
            )
            CapsuleButton(
                text = stringResource(R.string.services_image_model_pro),
                selected = draft.imageModel == SeedreamPro,
                enabled = editable,
                onClick = { draft = draft.copy(imageModel = SeedreamPro) },
            )
        }
    }

    Spacer(Modifier.size(12.dp))
    SettingsCard {
        Column(Modifier.settingHighlight(stringResource(R.string.zine_cover_service_title),
            highlight.takeIf { it == "zine.cover_model" }).padding(horizontal = 16.dp, vertical = 12.dp)) {
            ZineCoverModelSettings(services.mediaConfigStore, services.mediaApi, storedSettings, manageConnections = true, enabled = editable)
        }
    }
}
