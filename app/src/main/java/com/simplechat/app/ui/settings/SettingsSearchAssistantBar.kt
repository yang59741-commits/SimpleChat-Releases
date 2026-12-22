package com.simplechat.app.ui.settings

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.SheetButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.booleanResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.settings.catalog.AppSettingRoute
import com.simplechat.app.settings.catalog.SettingCatalogSearchHit
import com.simplechat.app.settings.catalog.SettingDescriptor
import com.simplechat.app.settings.catalog.SettingRiskLevel
import com.simplechat.app.settings.catalog.SettingScope
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.DarkAvatarFilterSoft
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.theme.CrayonGrapeDark
import com.simplechat.app.ui.theme.CrayonGrapeLight
import com.simplechat.app.ui.theme.CrayonMossDark
import com.simplechat.app.ui.theme.CrayonMossLight
import com.simplechat.app.ui.theme.CrayonSkyDark
import com.simplechat.app.ui.theme.CrayonSkyLight
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme

private val SlashBannerShape = SketchShape(14.dp to 14.dp, 16.dp to 16.dp, 13.dp to 13.dp, 17.dp to 17.dp)
private val MicroBadgeShape = RoundedCornerShape(6.dp)

/** 设置助手专属 Q 版工程帽人物头像（兼容日/夜主题，外圈可选蜡笔手绘边框）。 */
@Composable
internal fun SettingsAssistantAvatar(
    size: Dp,
    modifier: Modifier = Modifier,
    framed: Boolean = true,
) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val tintFilter = if (dark) DarkAvatarFilterSoft else null
    if (framed) {
        Box(
            modifier = modifier
                .size(size)
                .clip(CircleShape)
                .paper(colors.pageBackground)
                .crayonBorder(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.65f),
                    width = 1.4.dp,
                    seed = 23,
                )
                .padding(2.dp),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(R.drawable.settings_assistant_engineer),
                contentDescription = stringResource(R.string.settings_assistant_title),
                contentScale = ContentScale.Fit,
                colorFilter = tintFilter,
                modifier = Modifier
                    .size(size - 4.dp)
                    .clip(CircleShape),
            )
        }
    } else {
        Image(
            painter = painterResource(R.drawable.settings_assistant_engineer),
            contentDescription = stringResource(R.string.settings_assistant_title),
            contentScale = ContentScale.Fit,
            colorFilter = tintFilter,
            modifier = modifier
                .size(size)
                .clip(CircleShape),
        )
    }
}

/**
 * 放置在「更多」设置页顶部的本地搜索 + 设置助手入口栏。
 *
 * - 纯状态入参，不依赖 `AppContainer`，既用于真实 `SettingsRootPage`，也便于独立 `@Preview`；
 * - 输入关键词时即时展示离线搜索结果（含当前脱敏值、作用域与风险标），点击直达对应设置页；
 * - 无命中或需要排错/联动配置时，一键把当前关键词带入独立隔离的「设置助手 Sheet」。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsSearchAssistantBar(
    query: String,
    onQueryChange: (String) -> Unit,
    hits: List<SettingCatalogSearchHit>,
    onOpenAssistant: (initialPrompt: String?) -> Unit,
    onNavigate: (route: AppSettingRoute, highlightKey: String?) -> Unit,
    modifier: Modifier = Modifier,
    issueCount: Int = 0,
) {
    val colors = LocalChatColors.current
    val isCjk = booleanResource(R.bool.ui_is_cjk)
    val trimmed = query.trim()

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // ── 纸面蜡笔搜索框 ──
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp)
                    .hardShadow(SketchShapes.CardNeat, offsetX = 2.dp, offsetY = 3.dp)
                    .background(colors.card, SketchShapes.CardNeat)
                    .crayonBorder(
                        shape = SketchShapes.CardNeat,
                        color = colors.crayonLine.copy(alpha = 0.55f),
                        width = 1.4.dp,
                        seed = 19,
                    )
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = AppIcons.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(17.dp),
                )
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    modifier = Modifier.weight(1f),
                    enabled = !LocalInspectionMode.current,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (query.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.settings_assistant_search_placeholder),
                                    style = MaterialTheme.typography.bodyMedium,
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
                        size = 24.dp,
                        iconSize = 14.dp,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // ── 右侧「问助手」纯文本手账胶囊入口 ──
            Box {
                Row(
                    modifier = Modifier
                        .heightIn(min = 44.dp)
                        .crayonPressable(
                            shape = SketchShapes.Chip,
                            background = colors.capsuleSelected,
                            onClick = { onOpenAssistant(trimmed.takeIf { it.isNotEmpty() }) },
                            shadow = true,
                            borderWidth = 1.6.dp,
                            borderColor = MaterialTheme.colorScheme.primary,
                            seed = 29,
                            shadowX = 2.dp,
                            shadowY = 3.dp,
                        )
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.settings_assistant_entry_pill),
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.sayText,
                        maxLines = 1,
                    )
                }
                if (issueCount > 0) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 1.dp, end = 1.dp)
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(colors.danger),
                    )
                }
            }
        }

        // ── 实时离线本地搜索结果卡片 ──
        if (trimmed.isNotEmpty()) {
            SettingsCard {
                if (hits.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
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
                            onClick = { onOpenAssistant(trimmed) },
                        )
                    }
                } else {
                    hits.forEachIndexed { index, hit ->
                        if (index > 0) RowDivider(inset = 16.dp)
                        SettingsCatalogSearchHitRow(
                            hit = hit,
                            isCjk = isCjk,
                            onClick = { onNavigate(hit.descriptor.route, hit.descriptor.key) },
                        )
                    }
                    RowDivider(inset = 16.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.Button) { onOpenAssistant(trimmed) }
                            .padding(horizontal = 16.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = AppIcons.MessageCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = stringResource(R.string.settings_assistant_search_ask_btn, trimmed),
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            imageVector = AppIcons.ChevronRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsCatalogSearchHitRow(
    hit: SettingCatalogSearchHit,
    isCjk: Boolean,
    onClick: () -> Unit,
) {
    val descriptor = hit.descriptor
    val title = descriptor.localizedTitle(isCjk)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SettingScopeBadge(scope = descriptor.scope)
                SettingRiskBadge(riskLevel = descriptor.riskLevel, isCjk = isCjk, compact = true)
                Text(
                    text = descriptor.route.localizedLabel(isCjk),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (hit.currentDisplay.isNotBlank()) {
            Text(
                text = hit.currentDisplay,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
                modifier = Modifier.widthIn(max = 108.dp),
            )
        }
        Icon(
            imageVector = AppIcons.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(15.dp),
        )
    }
}

/**
 * 聊天页输入框输入 `/` 或 `help setting` 时浮现在 `InputBar` 上方的轻量斜杠提示条。
 *
 * 视觉语言对齐 `MemoryCheckInBanner` 与 `ToastShape`：不阻塞输入，点击即打开独立设置助手 Sheet。
 */
@Composable
fun ChatSlashSettingBanner(
    onOpenAssistant: () -> Unit,
    modifier: Modifier = Modifier,
    extractedPrompt: String? = null,
    onDismiss: (() -> Unit)? = null,
) {
    val colors = LocalChatColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp)
            .hardShadow(SlashBannerShape, offsetX = 2.dp, offsetY = 3.dp)
            .background(colors.capsuleSelected, SlashBannerShape)
            .crayonBorder(
                shape = SlashBannerShape,
                color = MaterialTheme.colorScheme.primary,
                width = 1.5.dp,
                seed = 37,
            )
            .clickable(role = Role.Button, onClick = onOpenAssistant)
            .padding(start = 11.dp, end = 8.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        SettingsAssistantAvatar(size = 38.dp, framed = true)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = stringResource(R.string.settings_assistant_slash_title),
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = extractedPrompt?.takeIf { it.isNotBlank() }
                    ?: stringResource(R.string.settings_assistant_slash_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.primary)
                .padding(horizontal = 10.dp, vertical = 5.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.settings_assistant_entry_pill),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onPrimary,
                maxLines = 1,
            )
        }
        if (onDismiss != null) {
            IconCircleButton(
                icon = AppIcons.Close,
                contentDescription = stringResource(R.string.chat_banner_close),
                onClick = onDismiss,
                size = 24.dp,
                iconSize = 13.dp,
                background = Color.Transparent,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 聊天报错常驻，可查看完整错误、关闭或进入排查。 */
@Composable
fun ChatTroubleshootBanner(
    message: String,
    onDismiss: () -> Unit = {},
    modifier: Modifier = Modifier,
    onTroubleshoot: (() -> Unit)? = null,
    onRollback: (() -> Unit)? = null,
) {
    val ink = MaterialTheme.colorScheme.onSurface
    val paper = LocalChatColors.current.card
    val primary = MaterialTheme.colorScheme.primary
    val hasActions = onTroubleshoot != null || onRollback != null

    val details = remember(message) { mutableStateOf(false) }
    if (details.value) {
        JournalDialog(onDismissRequest = { details.value = false }) {
            Text(stringResource(R.string.chat_error_details), style = MaterialTheme.typography.titleMedium)
            Text(message, Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(vertical = 8.dp))
            SheetButton(stringResource(R.string.action_close), { details.value = false })
        }
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(ink, SlashBannerShape)
                .padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.labelMedium,
                    color = paper,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).clickable(role = Role.Button) { details.value = true },
                )
                IconCircleButton(
                    icon = AppIcons.Close,
                    contentDescription = stringResource(R.string.chat_banner_close),
                    onClick = onDismiss,
                    size = 40.dp,
                    iconSize = 16.dp,
                    tint = paper,
                )
            }
            if (hasActions) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (onRollback != null) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(paper.copy(alpha = 0.16f))
                                .clickable(role = Role.Button, onClick = onRollback)
                                .padding(horizontal = 9.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = AppIcons.Refresh,
                                contentDescription = null,
                                tint = paper,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = stringResource(R.string.settings_assistant_banner_rollback),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = paper,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    if (onTroubleshoot != null) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(primary)
                                .clickable(role = Role.Button, onClick = onTroubleshoot)
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = AppIcons.CrossedNails,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = stringResource(R.string.settings_assistant_banner_troubleshoot),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onPrimary,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
    }
}

// ── 共享作用域 / 风险徽章与本地化标签辅助 ──────────────────────────

internal fun SettingDescriptor.localizedTitle(isCjk: Boolean): String =
    if (isCjk) titleZh else titleEn

internal fun AppSettingRoute.localizedLabel(isCjk: Boolean): String =
    if (isCjk) labelZh else labelEn

@Composable
internal fun SettingScopeBadge(scope: SettingScope) {
    val dark = LocalIsDarkTheme.current
    val colors = LocalChatColors.current
    val (label, tint) = when (scope) {
        SettingScope.GLOBAL -> stringResource(R.string.settings_proposal_scope_global) to
            (if (dark) CrayonSkyDark else CrayonSkyLight)
        SettingScope.CONVERSATION -> stringResource(R.string.settings_proposal_scope_conversation) to
            (if (dark) CrayonGrapeDark else CrayonGrapeLight)
        SettingScope.EPHEMERAL -> stringResource(R.string.settings_proposal_scope_ephemeral) to
            colors.processText
    }
    MicroBadge(text = label, tint = tint)
}

@Composable
internal fun SettingRiskBadge(
    riskLevel: SettingRiskLevel,
    isCjk: Boolean,
    compact: Boolean = false,
) {
    val dark = LocalIsDarkTheme.current
    val colors = LocalChatColors.current
    val pair: Pair<String, Color>? = when (riskLevel) {
        SettingRiskLevel.L1_SAFE -> if (compact) {
            null
        } else {
            stringResource(R.string.settings_proposal_risk_l1) to (if (dark) CrayonMossDark else CrayonMossLight)
        }
        SettingRiskLevel.L2_IMPACT -> stringResource(R.string.settings_proposal_risk_l2) to colors.warningText
        SettingRiskLevel.L3_FORBIDDEN -> (if (isCjk) "仅手动" else "Manual only") to colors.dangerText
        SettingRiskLevel.L0_DIAGNOSTIC -> if (compact) {
            (if (isCjk) "只读" else "Read-only") to colors.processText
        } else {
            null
        }
    }
    if (pair != null) {
        MicroBadge(text = pair.first, tint = pair.second)
    }
}

@Composable
internal fun MicroBadge(
    text: String,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall.copy(
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
        ),
        color = tint,
        maxLines = 1,
        modifier = modifier
            .background(tint.copy(alpha = 0.13f), MicroBadgeShape)
            .padding(horizontal = 6.dp, vertical = 1.5.dp),
    )
}
