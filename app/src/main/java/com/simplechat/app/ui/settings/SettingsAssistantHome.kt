package com.simplechat.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.settings.assistant.SettingsAssistantUiState
import com.simplechat.app.settings.catalog.AppSettingRoute
import com.simplechat.app.settings.catalog.SettingHealthItem
import com.simplechat.app.settings.catalog.SettingHealthSeverity
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.DashedDivider
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.dashedBorder
import com.simplechat.app.ui.theme.CrayonGrapeDark
import com.simplechat.app.ui.theme.CrayonGrapeLight
import com.simplechat.app.ui.theme.CrayonMossDark
import com.simplechat.app.ui.theme.CrayonMossLight
import com.simplechat.app.ui.theme.CrayonSkyDark
import com.simplechat.app.ui.theme.CrayonSkyLight
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AssistantHeader(
    state: SettingsAssistantUiState,
    isCjk: Boolean,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val mossColor = if (dark) CrayonMossDark else CrayonMossLight
    val grapeColor = if (dark) CrayonGrapeDark else CrayonGrapeLight

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 12.dp, top = 4.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SettingsAssistantAvatar(size = 42.dp, framed = true)

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = stringResource(R.string.settings_assistant_title),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = stringResource(R.string.settings_assistant_subtitle),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.processText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (state.messages.isNotEmpty() || state.localSearchQuery.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .crayonPressable(
                            shape = SketchShapes.Chip,
                            background = colors.fieldBackground,
                            onClick = onClear,
                            shadow = false,
                            borderWidth = 1.dp,
                            borderColor = colors.outline,
                            seed = 15,
                        )
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.settings_assistant_clear),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            IconCircleButton(
                icon = AppIcons.Close,
                contentDescription = stringResource(R.string.settings_assistant_close),
                onClick = onDismiss,
                size = 34.dp,
                iconSize = 17.dp,
                background = colors.card,
                outlined = true,
                outlineColor = colors.outline,
            )
        }

        // 状态与关联上下文轻徽章行
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (state.hasApiKey && state.activeModelLabel.isNotBlank()) {
                MicroBadge(text = state.activeModelLabel, tint = mossColor)
            } else if (!state.hasApiKey) {
                MicroBadge(
                    text = if (isCjk) "离线模式 · 本地体检可用" else "Offline · Local tools ready",
                    tint = colors.warningText,
                )
            }
            state.activeConversationTitle?.takeIf { it.isNotBlank() }?.let { title ->
                val prefix = if (isCjk) "关联会话：" else "Chat: "
                MicroBadge(
                    text = "$prefix${title.take(18)}",
                    tint = grapeColor,
                )
            }
        }
    }
}

@Composable
internal fun OfflineNoticeCard(
    isCjk: Boolean,
    onOpenApi: () -> Unit,
) {
    val colors = LocalChatColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.capsuleSelected.copy(alpha = 0.72f), SketchShapes.Card)
            .crayonBorder(
                shape = SketchShapes.Card,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                width = 1.3.dp,
                seed = 31,
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                imageVector = AppIcons.Info,
                contentDescription = null,
                tint = colors.sayText,
                modifier = Modifier.padding(top = 2.dp).size(16.dp),
            )
            Text(
                text = stringResource(R.string.settings_assistant_offline_notice),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
        }
        CapsuleButton(
            text = stringResource(R.string.settings_nav_go_prefix, AppSettingRoute.API.localizedLabel(isCjk)),
            leadingIcon = AppIcons.Key,
            selected = true,
            onClick = onOpenApi,
        )
    }
}

@Composable
internal fun OfflineHealthCard(
    items: List<SettingHealthItem>,
    onNavigate: (AppSettingRoute) -> Unit,
) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val mossColor = if (dark) CrayonMossDark else CrayonMossLight
    val skyColor = if (dark) CrayonSkyDark else CrayonSkyLight

    SettingsCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Box(
                    Modifier
                        .size(9.dp, 4.dp)
                        .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp)),
                )
                Text(
                    text = stringResource(R.string.settings_assistant_health_title),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            if (items.isEmpty()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(mossColor))
                    Text(
                        text = stringResource(R.string.settings_assistant_health_all_good),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                items.forEachIndexed { idx, item ->
                    if (idx > 0) DashedDivider(color = colors.divider, width = 1.dp)
                    val dotColor = when (item.severity) {
                        SettingHealthSeverity.ERROR -> colors.danger
                        SettingHealthSeverity.WARNING -> colors.warning
                        SettingHealthSeverity.INFO -> skyColor
                        SettingHealthSeverity.OK -> mossColor
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .padding(top = 6.dp)
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(dotColor),
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                if (item.detail.isNotBlank()) {
                                    Text(
                                        text = item.detail,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        if (item.actionLabel.isNotBlank()) {
                            Box(modifier = Modifier.padding(start = 16.dp)) {
                                CapsuleButton(
                                    text = item.actionLabel,
                                    trailingIcon = AppIcons.ChevronRight,
                                    selected = item.severity == SettingHealthSeverity.ERROR,
                                    onClick = { onNavigate(item.route) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AssistantLocalSearchBlock(
    query: String,
    hits: List<com.simplechat.app.settings.catalog.SettingCatalogSearchHit>,
    isCjk: Boolean,
    onQueryChange: (String) -> Unit,
    onNavigate: (AppSettingRoute, String?) -> Unit,
    onAsk: (String) -> Unit,
) {
    val colors = LocalChatColors.current
    val trimmed = query.trim()

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 42.dp)
                .background(colors.card, SketchShapes.Small)
                .crayonBorder(SketchShapes.Small, color = colors.outline, width = 1.2.dp, seed = 27)
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = AppIcons.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier.weight(1f),
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                decorationBox = { inner ->
                    Box {
                        if (query.isEmpty()) {
                            Text(
                                text = stringResource(R.string.settings_assistant_search_placeholder),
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
            if (query.isNotEmpty()) {
                IconCircleButton(
                    icon = AppIcons.Close,
                    contentDescription = stringResource(R.string.action_clear),
                    onClick = { onQueryChange("") },
                    size = 22.dp,
                    iconSize = 13.dp,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (trimmed.isNotEmpty()) {
            SettingsCard {
                if (hits.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.settings_assistant_search_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        CapsuleButton(
                            text = stringResource(R.string.settings_assistant_search_ask_btn, trimmed),
                            leadingIcon = AppIcons.MessageCircle,
                            selected = true,
                            onClick = { onAsk(trimmed) },
                        )
                    }
                } else {
                    hits.forEachIndexed { idx, hit ->
                        if (idx > 0) RowDivider(inset = 16.dp)
                        SettingsCatalogSearchHitRow(
                            hit = hit,
                            isCjk = isCjk,
                            onClick = { onNavigate(hit.descriptor.route, hit.descriptor.key) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun QuickPromptsBlock(
    onRecipe: ((Int, String) -> Unit)?,
    enabled: Boolean,
    onPick: (String) -> Unit,
) {
    val colors = LocalChatColors.current
    val prompts = listOf(
        stringResource(R.string.settings_assistant_quick_1),
        stringResource(R.string.settings_assistant_quick_2),
        stringResource(R.string.settings_assistant_quick_3),
        stringResource(R.string.settings_assistant_quick_4),
    )
    val recipes = listOf(
        Triple(R.string.sw_recipe_offline, R.string.sw_offline_recipe, AppIcons.Sliders),
        Triple(R.string.sw_recipe_writing, R.string.sw_writing_recipe, AppIcons.Feather),
        Triple(R.string.sw_recipe_night, R.string.sw_night_recipe, AppIcons.Moon),
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            recipes.forEachIndexed { index, (title, body, icon) ->
                val recipe = stringResource(body)
                val label = stringResource(title)
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .background(colors.fieldBackground.copy(alpha = 0.72f), SketchShapes.Chip)
                        .crayonBorder(
                            shape = SketchShapes.Chip,
                            color = colors.outline,
                            width = 1.dp,
                            seed = 41 + index * 7,
                        )
                        .clip(SketchShapes.Chip)
                        .clickable(enabled = enabled, role = Role.Button) {
                            if (onRecipe != null) onRecipe(index, label) else onPick(recipe)
                        }
                        .padding(horizontal = 8.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        prompts.forEachIndexed { index, prompt ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.card, SketchShapes.Chip)
                    .dashedBorder(
                        shape = SketchShapes.Chip,
                        color = colors.crayonLine.copy(alpha = 0.42f),
                        width = 1.3.dp,
                    )
                    .clickable(enabled = enabled, role = Role.Button) { onPick(prompt) }
                    .padding(horizontal = 13.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = AppIcons.HexNut,
                    contentDescription = null,
                    tint = if (index == 1) MaterialTheme.colorScheme.primary else colors.processText,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = prompt,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = AppIcons.ChevronRight,
                    contentDescription = null,
                    tint = colors.placeholder,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}
