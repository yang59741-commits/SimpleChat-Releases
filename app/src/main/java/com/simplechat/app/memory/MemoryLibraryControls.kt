package com.simplechat.app.memory

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.FieldThickness
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.settings.RowDivider
import com.simplechat.app.ui.settings.SettingsActionRow
import com.simplechat.app.ui.settings.SettingsCard
import com.simplechat.app.ui.settings.SettingsSectionLabel
import com.simplechat.app.ui.settings.SettingsSwitchRow
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme

internal val ChipShape = SketchShape(11.dp to 11.dp, 13.dp to 13.dp, 10.dp to 10.dp, 12.dp to 12.dp)
internal val SearchBoxShape = SketchShape(14.dp to 14.dp, 16.dp to 16.dp, 13.dp to 13.dp, 15.dp to 15.dp)

@Composable
internal fun StaleGoalsBannerCard(
    count: Int,
    reviewing: Boolean,
    showReview: Boolean,
    enabled: Boolean,
    onReview: () -> Unit,
    onArchiveAll: () -> Unit,
) {
    val colors = LocalChatColors.current
    Spacer(Modifier.size(10.dp))
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.warning.copy(alpha = 0.10f), SearchBoxShape)
            .crayonBorder(SearchBoxShape, color = colors.warning.copy(alpha = 0.55f), seed = 67)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = AppIcons.Info,
                contentDescription = null,
                tint = colors.warningText,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = stringResource(R.string.memory_stale_banner_title, count),
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = colors.warningText,
            )
        }
        Text(
            text = stringResource(R.string.memory_stale_banner_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (showReview) Text(
                text = stringResource(if (reviewing) R.string.memory_category_all else R.string.memory_stale_action_review),
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                color = colors.warningText,
                modifier = Modifier
                    .crayonPressable(
                        shape = ChipShape,
                        background = colors.card,
                        onClick = onReview,
                        enabled = enabled,
                        shadow = false,
                        borderWidth = 1.dp,
                        borderColor = colors.warning.copy(alpha = 0.55f),
                        seed = 69,
                    )
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                maxLines = 1,
                softWrap = false,
            )
            Text(
                text = stringResource(R.string.memory_stale_action_archive_all),
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .crayonPressable(
                        shape = ChipShape,
                        background = colors.warning.copy(alpha = 0.16f),
                        onClick = onArchiveAll,
                        enabled = enabled,
                        shadow = false,
                        borderWidth = 1.dp,
                        borderColor = colors.warning.copy(alpha = 0.55f),
                        seed = 71,
                    )
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
internal fun MemoryFilterBar(
    query: String,
    onQueryChange: (String) -> Unit,
    selectedFilter: String,
    onSelectFilter: (String) -> Unit,
    hasPinned: Boolean,
    hasStaleGoals: Boolean = false,
) {
    val colors = LocalChatColors.current
    var filterMenuOpen by remember { mutableStateOf(false) }
    val filters = buildList {
        add("all" to stringResource(R.string.memory_category_all))
        add("pending" to stringResource(R.string.memory_filter_pending))
        add("manual" to stringResource(R.string.memory_filter_manual))
        add("chat" to stringResource(R.string.memory_filter_chat))
        add("voice" to stringResource(R.string.memory_filter_voice))
        if (hasPinned || selectedFilter == "pinned") add("pinned" to stringResource(R.string.memory_category_pinned))
        if (hasStaleGoals || selectedFilter == "stale") add("stale" to stringResource(R.string.memory_category_stale))
        add("preference" to stringResource(R.string.memory_category_preference))
        add("profile" to stringResource(R.string.memory_category_profile))
        add("goal" to stringResource(R.string.memory_category_goal))
        add("agreement" to stringResource(R.string.memory_category_agreement))
        add("daily" to stringResource(R.string.memory_category_daily_filter))
    }
    val selectedLabel = filters.firstOrNull { it.first == selectedFilter }?.second
        ?: stringResource(R.string.memory_category_all)
    val filteringCategory = selectedFilter != "all"

    Spacer(Modifier.size(10.dp))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 42.dp)
            .background(colors.fieldBackground, SearchBoxShape)
            .crayonBorder(SearchBoxShape, color = colors.outline, width = 1.2.dp, seed = 23)
            .padding(start = 12.dp, end = 6.dp, top = FieldThickness - 5.dp, bottom = FieldThickness - 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(AppIcons.Search, contentDescription = null, tint = colors.placeholder, modifier = Modifier.size(16.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) {
                Text(
                    text = stringResource(R.string.memory_search_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.placeholder,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier.fillMaxWidth(),
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                singleLine = true,
            )
        }
        if (query.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .clickable { onQueryChange("") },
                contentAlignment = Alignment.Center,
            ) {
                Icon(AppIcons.Close, contentDescription = stringResource(R.string.action_clear), tint = colors.placeholder, modifier = Modifier.size(14.dp))
            }
        }
        Box(
            modifier = Modifier
                .width(1.dp)
                .height(16.dp)
                .background(colors.outline.copy(alpha = 0.6f)),
        )
        Box {
            Row(
                modifier = Modifier
                    .clip(ChipShape)
                    .background(if (filteringCategory) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else Color.Transparent)
                    .clickable(role = Role.DropdownList) { filterMenuOpen = true }
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = selectedLabel,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = if (filteringCategory) FontWeight.SemiBold else FontWeight.Normal,
                    ),
                    color = if (filteringCategory) MaterialTheme.colorScheme.primary else colors.processText,
                    maxLines = 1,
                    softWrap = false,
                )
                Icon(
                    imageVector = AppIcons.ChevronDown,
                    contentDescription = stringResource(R.string.memory_category_filter),
                    tint = if (filteringCategory) MaterialTheme.colorScheme.primary else colors.placeholder,
                    modifier = Modifier.size(14.dp),
                )
            }
            AppMenu(
                expanded = filterMenuOpen,
                onDismissRequest = { filterMenuOpen = false },
                alignEnd = true,
            ) {
                filters.forEach { (key, label) ->
                    AppMenuItem(
                        label = label,
                        selected = selectedFilter == key,
                    ) {
                        filterMenuOpen = false
                        onSelectFilter(key)
                    }
                }
            }
        }
    }
}

@Composable
internal fun MemorySearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onClose: () -> Unit,
    leafPainter: Painter,
    modifier: Modifier = Modifier,
    autoFocus: Boolean = true,
    animateEnter: Boolean = true,
) {
    val colors = LocalChatColors.current
    val motion = rememberMotionEnabled()
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val shouldAnimateEnter = animateEnter && motion
    val enterProgress = remember { Animatable(if (shouldAnimateEnter) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (shouldAnimateEnter) {
            enterProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = 280,
                    easing = CubicBezierEasing(0.3f, 1.4f, 0.5f, 1f),
                ),
            )
        }
    }
    LaunchedEffect(Unit) {
        if (autoFocus) {
            withFrameNanos { }
            if (focusRequester.requestFocus()) keyboardController?.show()
        }
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                val p = enterProgress.value
                translationY = (-10.dp).toPx() * (1f - p)
                rotationZ = -1.2f * (1f - p)
                alpha = p.coerceIn(0f, 1f)
            }
            .heightIn(min = 44.dp)
            .hardShadow(SearchBoxShape, offsetX = 1.5.dp, offsetY = 2.5.dp)
            .background(colors.card, SearchBoxShape)
            .crayonBorder(SearchBoxShape, color = colors.outline, width = 1.2.dp, seed = 23)
            .padding(start = 6.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Image(
            painter = leafPainter,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            colorFilter = memoryNightArtworkFilter(LocalIsDarkTheme.current),
            modifier = Modifier
                .size(34.dp)
                .graphicsLayer {
                    scaleX = -1f
                    rotationZ = 8f
                },
        )
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier
                .weight(1f)
                .focusRequester(focusRequester),
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { keyboardController?.hide() }),
            decorationBox = { innerTextField ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (query.isEmpty()) {
                        Text(
                            text = stringResource(R.string.memory_search_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.placeholder,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    innerTextField()
                }
            },
        )
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onClose),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = AppIcons.Close,
                contentDescription = stringResource(R.string.memory_search_close),
                tint = colors.placeholder,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
internal fun MemoryPreference(
    state: MemoryState,
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onWriteModeChange: (String) -> Unit,
    onRemindersEnabledChange: (Boolean) -> Unit,
    onBackgroundReminderCloudChange: (Boolean) -> Unit,
    onAutoExtractChange: (Boolean) -> Unit = {},
) {
    val colors = LocalChatColors.current
    val activeWriteMode = state.writeMode.takeIf { it in MemoryWriteMode.ALL } ?: MemoryWriteMode.HYBRID
    SettingsSectionLabel(
        text = stringResource(R.string.memory_group_auto),
        help = stringResource(R.string.memory_intro),
    )
    SettingsCard {
        SettingsSwitchRow(
            icon = AppIcons.TabMemory,
            label = stringResource(R.string.memory_auto),
            hint = stringResource(R.string.memory_auto_hint),
            checked = state.enabled,
            enabled = enabled,
            onCheckedChange = onEnabledChange,
        )
        if (state.enabled) {
            SettingsSwitchRow(icon = AppIcons.TabMemory, label = stringResource(R.string.memory_auto_extract),
                hint = stringResource(R.string.memory_auto_extract_hint), checked = state.autoExtractSuggestions,
                enabled = enabled, onCheckedChange = onAutoExtractChange)
            RowDivider(inset = 16.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.memory_mode_label),
                    style = MaterialTheme.typography.titleSmall,
                    color = if (enabled) MaterialTheme.colorScheme.onSurface else colors.placeholder,
                )
                val modes = listOf(
                    MemoryWriteMode.HYBRID to stringResource(R.string.memory_mode_hybrid),
                    MemoryWriteMode.AUTO to stringResource(R.string.memory_mode_auto),
                    MemoryWriteMode.READ_ONLY to stringResource(R.string.memory_mode_read_only),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    modes.forEachIndexed { idx, (mode, label) ->
                        val selected = activeWriteMode == mode
                        Box(
                            modifier = Modifier
                                .crayonPressable(
                                    shape = ChipShape,
                                    background = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.15f) else colors.fieldBackground,
                                    onClick = { if (mode != activeWriteMode) onWriteModeChange(mode) },
                                    enabled = enabled,
                                    shadow = false,
                                    borderWidth = if (selected) 1.4.dp else 1.dp,
                                    borderColor = if (selected) MaterialTheme.colorScheme.primary else colors.crayonLine.copy(alpha = 0.45f),
                                    seed = 49 + idx,
                                )
                                .padding(horizontal = 11.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                ),
                                color = when {
                                    !enabled -> colors.placeholder
                                    selected -> MaterialTheme.colorScheme.primary
                                    else -> colors.processText
                                },
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
                Text(
                    text = stringResource(
                        when (activeWriteMode) {
                            MemoryWriteMode.AUTO -> R.string.memory_mode_auto_hint
                            MemoryWriteMode.READ_ONLY -> R.string.memory_mode_read_only_hint
                            else -> R.string.memory_mode_hybrid_hint
                        },
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            RowDivider(inset = 16.dp)
            SettingsSwitchRow(
                icon = AppIcons.Bell,
                label = stringResource(R.string.memory_reminders_toggle),
                hint = stringResource(R.string.memory_reminders_toggle_hint),
                checked = state.remindersEnabled,
                enabled = enabled,
                onCheckedChange = onRemindersEnabledChange,
            )
            if (state.remindersEnabled) {
                RowDivider()
                SettingsSwitchRow(
                    icon = AppIcons.CloudChat,
                    label = stringResource(R.string.memory_reminder_cloud_toggle),
                    hint = stringResource(R.string.memory_reminder_cloud_toggle_hint),
                    checked = state.backgroundReminderCloud,
                    enabled = enabled,
                    onCheckedChange = onBackgroundReminderCloudChange,
                )
            }
        }
    }
}

@Composable
internal fun MemoryErrorCard(message: String, action: String, enabled: Boolean = true, onAction: () -> Unit) {
    val colors = LocalChatColors.current
    SettingsCard {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(AppIcons.Info, contentDescription = null, tint = colors.dangerText, modifier = Modifier.size(20.dp))
            Text(message, color = colors.dangerText, style = MaterialTheme.typography.bodyMedium)
        }
        RowDivider(inset = 16.dp)
        SettingsActionRow(action, hint = null, onClick = onAction, enabled = enabled)
    }
}
