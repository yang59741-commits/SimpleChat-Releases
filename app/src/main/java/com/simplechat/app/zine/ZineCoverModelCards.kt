package com.simplechat.app.zine

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.media.MonetwlCoverConfig
import com.simplechat.app.media.MonetwlCoverRoute
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.ModelVendorBadge
import com.simplechat.app.ui.settings.EyeOpenIcon
import com.simplechat.app.ui.settings.FieldBox
import com.simplechat.app.ui.settings.pulseSettingIntoView
import com.simplechat.app.ui.theme.LocalChatColors

@Composable
internal fun MonetwlChannelCard(
    saved: MonetwlCoverConfig?,
    routes: List<MonetwlCoverRoute>,
    savedRoute: MonetwlCoverRoute?,
    connection: CoverConnectionDraft,
    revealKey: Boolean,
    remove: Boolean,
    editingConnection: Boolean,
    fetching: Boolean,
    fetchError: Int?,
    busy: Boolean,
    models: List<String>,
    selected: String,
    onSelectRoute: (MonetwlCoverRoute) -> Unit,
    onEnteredKeyChange: (String) -> Unit,
    onToggleRevealKey: () -> Unit,
    onToggleRemove: () -> Unit,
    onToggleEditingConnection: () -> Unit,
    onFetchModels: () -> Unit,
    onSelectModel: (String) -> Unit,
) {
    val colors = LocalChatColors.current
    val needsAttention = saved != null && (savedRoute == null || !saved.isSupportedModel())
    val canFetch = !connection.invalid && connection.key.isNotEmpty()
    val needsFetchHighlight = !fetching && canFetch && models.isEmpty() &&
        (saved == null || !connection.sameRoute || connection.enteredKey.isNotBlank() || !saved.isSupportedModel())

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.pageBackground, ZineInnerCardShape)
            .border(1.dp, colors.outline, ZineInnerCardShape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = stringResource(R.string.zine_cover_channel_monetwl),
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface,
            )
            when {
                remove -> CoverStatusTag(stringResource(R.string.zine_cover_status_removing), danger = true)
                connection.changed -> CoverStatusTag(stringResource(R.string.zine_cover_status_unsaved), accent = true)
                needsAttention -> CoverStatusTag(stringResource(R.string.zine_cover_status_fix_needed), danger = true)
                saved != null -> CoverStatusTag(stringResource(R.string.zine_cover_status_configured), accent = true)
                else -> CoverStatusTag(stringResource(R.string.zine_cover_status_primary))
            }
            Spacer(Modifier.weight(1f))
            if (saved != null) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (remove) colors.capsuleSelected else colors.danger.copy(alpha = 0.10f))
                        .clickable(enabled = !busy, role = Role.Button, onClick = onToggleRemove)
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = if (remove) AppIcons.Undo else AppIcons.Trash,
                        contentDescription = null,
                        tint = if (remove) MaterialTheme.colorScheme.primary else colors.dangerText,
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        text = stringResource(if (remove) R.string.zine_cover_action_undo else R.string.zine_cover_action_remove),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = if (remove) MaterialTheme.colorScheme.primary else colors.dangerText,
                    )
                }
            }
        }

        if (remove) {
            Text(
                text = stringResource(R.string.zine_cover_removing_notice),
                style = MaterialTheme.typography.bodySmall,
                color = colors.processText,
            )
        } else {
            if (connection.route == null && saved != null) {
                Text(stringResource(R.string.zine_magazine_route_missing), style = MaterialTheme.typography.bodySmall, color = colors.dangerText)
            }
            if (saved != null && !saved.isSupportedModel()) {
                Text(stringResource(R.string.zine_cover_model_unsupported), style = MaterialTheme.typography.bodySmall, color = colors.dangerText)
            }

            MonetwlConnectionSection(
                routes = routes,
                connection = connection,
                revealKey = revealKey,
                hasSavedRoute = savedRoute != null,
                editingConnection = editingConnection,
                busy = busy,
                onSelectRoute = onSelectRoute,
                onEnteredKeyChange = onEnteredKeyChange,
                onToggleRevealKey = onToggleRevealKey,
                onToggleEditor = onToggleEditingConnection,
            )

            if (connection.route != null) {
                DashedDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val loaded = !fetching && models.isNotEmpty()
                    Text(
                        text = if (loaded) stringResource(R.string.zine_cover_models_loaded, models.size)
                            else stringResource(R.string.zine_cover_models_section),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = if (loaded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    CapsuleButton(
                        text = stringResource(if (fetching) R.string.models_refreshing else R.string.zine_cover_model_fetch),
                        leadingIcon = AppIcons.Refresh,
                        selected = needsFetchHighlight,
                        enabled = !busy && canFetch,
                        onClick = onFetchModels,
                    )
                }

                if (fetchError != null) {
                    Text(
                        text = stringResource(fetchError),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.dangerText,
                        modifier = Modifier.pulseSettingIntoView(fetchError).semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                when {
                    fetching -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    models.isNotEmpty() -> Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (model in models) {
                            CoverModelOptionRow(
                                modelId = model,
                                selected = selected == model,
                                enabled = !busy,
                                selectable = true,
                                onClick = { onSelectModel(model) },
                            )
                        }
                    }
                    saved != null && connection.sameRoute && connection.enteredKey.isBlank() -> {
                        val supported = saved.isSupportedModel()
                        CoverModelOptionRow(
                            modelId = saved.model,
                            selected = supported,
                            enabled = !busy,
                            selectable = false,
                            statusTag = stringResource(
                                if (supported) R.string.zine_cover_status_current else R.string.zine_cover_status_unsupported,
                            ),
                            danger = !supported,
                            onClick = {},
                        )
                    }
                    fetchError == null -> Text(
                        text = stringResource(R.string.zine_cover_models_fetch_prompt),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.placeholder,
                    )
                }
            }
        }
    }
}

@Composable
private fun MonetwlConnectionSection(
    routes: List<MonetwlCoverRoute>,
    connection: CoverConnectionDraft,
    revealKey: Boolean,
    hasSavedRoute: Boolean,
    editingConnection: Boolean,
    busy: Boolean,
    onSelectRoute: (MonetwlCoverRoute) -> Unit,
    onEnteredKeyChange: (String) -> Unit,
    onToggleRevealKey: () -> Unit,
    onToggleEditor: () -> Unit,
) {
    val colors = LocalChatColors.current
    if (routes.isEmpty()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.fieldBackground, ZineSmallCardShape)
                .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(AppIcons.Server, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(15.dp))
            Text(stringResource(R.string.zine_cover_route_add), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }

    val route = connection.route
    val maskedKey = connection.maskedKey
    val enteredKey = connection.enteredKey
    val canCollapse = hasSavedRoute && route != null && maskedKey != null
    val collapsed = !editingConnection && canCollapse
    if (collapsed) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(ZineSmallCardShape)
                .background(colors.card, ZineSmallCardShape)
                .border(1.dp, colors.outline, ZineSmallCardShape)
                .clickable(enabled = !busy, role = Role.Button, onClick = onToggleEditor)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(AppIcons.Key, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(15.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(route.name, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium), color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(maskedKey, style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace), color = colors.placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(stringResource(R.string.action_edit), style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium), color = MaterialTheme.colorScheme.primary)
        }
    }

    AnimatedVisibility(visible = !collapsed) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!connection.showRoutePicker) {
                val single = routes.first()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.card, ZineSmallCardShape)
                        .border(1.dp, colors.outline, ZineSmallCardShape)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(AppIcons.Server, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(15.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(single.name, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium), color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(single.baseUrl, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (canCollapse) CollapseToggle(enabled = !busy, onClick = onToggleEditor)
                }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.zine_cover_route_title), style = MaterialTheme.typography.labelMedium, color = colors.processText, modifier = Modifier.weight(1f))
                    if (canCollapse) CollapseToggle(enabled = !busy, onClick = onToggleEditor)
                }
                Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (item in routes) {
                        val isSelected = route == item
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(ZineSmallCardShape)
                                .background(if (isSelected) colors.capsuleSelected else colors.card)
                                .border(if (isSelected) 1.2.dp else 1.dp, if (isSelected) MaterialTheme.colorScheme.primary else colors.outline, ZineSmallCardShape)
                                .selectable(isSelected, enabled = !busy, role = Role.RadioButton) { onSelectRoute(item) }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(AppIcons.Server, contentDescription = null, tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(15.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(item.name, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal), color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(item.baseUrl, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (isSelected) Icon(AppIcons.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            if (route != null) {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.zine_cover_model_key), style = MaterialTheme.typography.labelMedium, color = colors.processText, modifier = Modifier.weight(1f))
                        if (connection.sameRoute && enteredKey.isBlank() && maskedKey != null) {
                            Text(maskedKey, style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace), color = colors.placeholder)
                        }
                    }
                    FieldBox {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            BasicTextField(
                                value = enteredKey,
                                onValueChange = onEnteredKeyChange,
                                modifier = Modifier.weight(1f),
                                enabled = !busy,
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface, fontFamily = FontFamily.Monospace),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                visualTransformation = if (revealKey) VisualTransformation.None else PasswordVisualTransformation(),
                                decorationBox = { inner ->
                                    Box {
                                        if (enteredKey.isEmpty()) {
                                            Text(
                                                text = if (connection.sameRoute) stringResource(R.string.zine_cover_model_keep) else "sk-...",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = colors.placeholder,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        inner()
                                    }
                                },
                            )
                            if (enteredKey.isNotEmpty() && !busy) {
                                FieldIconAction(AppIcons.Close, stringResource(R.string.action_clear), 15.dp, true) {
                                    onEnteredKeyChange("")
                                }
                            }
                            FieldIconAction(
                                icon = if (revealKey) AppIcons.EyeOff else EyeOpenIcon,
                                contentDescription = stringResource(if (revealKey) R.string.a11y_hide_secret else R.string.a11y_show_secret),
                                iconSize = 17.dp,
                                enabled = !busy,
                                onClick = onToggleRevealKey,
                            )
                        }
                    }
                    if (connection.invalid) {
                        Text(stringResource(R.string.zine_cover_model_invalid), style = MaterialTheme.typography.bodySmall, color = colors.dangerText)
                    }
                }
            }
        }
    }
}

@Composable
private fun FieldIconAction(
    icon: ImageVector,
    contentDescription: String,
    iconSize: androidx.compose.ui.unit.Dp,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .semantics { this.contentDescription = contentDescription }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(iconSize))
    }
}

@Composable
private fun CollapseToggle(enabled: Boolean, onClick: () -> Unit) {
    Text(
        text = stringResource(R.string.zine_cover_action_collapse),
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp),
    )
}

@Composable
private fun CoverModelOptionRow(
    modelId: String,
    selected: Boolean,
    enabled: Boolean,
    selectable: Boolean,
    statusTag: String? = null,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = LocalChatColors.current
    val info = remember(modelId) { formatCoverModelLabel(modelId) }
    val bg = when {
        danger -> colors.danger.copy(alpha = 0.08f)
        selected -> colors.capsuleSelected
        else -> colors.card
    }
    val borderColor = when {
        danger -> colors.danger.copy(alpha = 0.45f)
        selected -> MaterialTheme.colorScheme.primary
        else -> colors.outline
    }
    val titleColor = when {
        danger -> colors.dangerText
        selected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurface
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(ZineSmallCardShape)
            .background(bg, ZineSmallCardShape)
            .border(if (selected || danger) 1.2.dp else 1.dp, borderColor, ZineSmallCardShape)
            .then(
                if (selectable) Modifier.selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
                else Modifier,
            )
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .alpha(if (enabled) 1f else 0.65f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        ModelVendorBadge(modelId = modelId, selected = selected && !danger, size = 24.dp, iconSize = 14.dp, fallbackIcon = AppIcons.Palette)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (info.isFormatted) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = info.title,
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium),
                        color = titleColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    info.hostTag?.let { CoverStatusTag(it, accent = selected && !danger) }
                }
                Text(
                    text = info.rawId,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontSize = 10.sp),
                    color = colors.placeholder,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Text(
                    text = info.rawId,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    ),
                    color = titleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        when {
            statusTag != null -> CoverStatusTag(statusTag, accent = selected && !danger, danger = danger)
            selected -> Icon(AppIcons.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
internal fun CoverStatusTag(
    text: String,
    accent: Boolean = false,
    danger: Boolean = false,
) {
    val colors = LocalChatColors.current
    val bg = when {
        danger -> colors.danger.copy(alpha = 0.14f)
        accent -> colors.capsuleSelected
        else -> colors.fieldBackground
    }
    val fg = when {
        danger -> colors.dangerText
        accent -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        modifier = Modifier
            .background(bg, RoundedCornerShape(7.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.sp,
                fontWeight = if (accent || danger) FontWeight.SemiBold else FontWeight.Normal,
            ),
            color = fg,
            maxLines = 1,
        )
    }
}
