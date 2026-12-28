package com.simplechat.app.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.ChatComposerPill
import com.simplechat.app.ui.common.DashedDivider
import com.simplechat.app.ui.common.MenuShape
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.TopBarCircleButton
import com.simplechat.app.ui.common.WobblyCircleShape
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.SimpleChatTheme
import com.simplechat.app.ui.theme.ThemeMode

// ══════════════════════════════════════════════════════════
//  1. 「更多」设置页顶部入口效果
// ══════════════════════════════════════════════════════════

@Preview(
    name = "1. More settings entry · day",
    locale = "zh",
    widthDp = 390,
    heightDp = 844,
    showBackground = true,
)
@Composable
private fun PreviewSettingsEntryInMorePage() {
    SimpleChatTheme(themeMode = ThemeMode.LIGHT) {
        val colors = LocalChatColors.current
        Column(
            modifier = Modifier
                .fillMaxSize()
                .paper(),
        ) {
            SettingsTopBar(title = stringResource(R.string.tab_more))

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
            ) {
                Spacer(Modifier.size(4.dp))
                SettingsSearchAssistantBar(
                    query = "",
                    onQueryChange = {},
                    hits = emptyList(),
                    onOpenAssistant = {},
                    onNavigate = { _, _ -> },
                    issueCount = 1,
                )

                SettingsSectionLabel(stringResource(R.string.settings_group_models))

                SettingsCard {
                    SettingsActionRow(
                        label = stringResource(R.string.services_import),
                        hint = stringResource(R.string.services_import_hint),
                        onClick = {},
                    )
                }

                Spacer(Modifier.size(12.dp))

                SettingsCard {
                    SettingsNavRow(
                        icon = AppIcons.Server,
                        label = stringResource(R.string.settings_api),
                        value = "DeepSeek · deepseek-chat",
                        onClick = {},
                    )
                    RowDivider()
                    SettingsNavRow(
                        icon = AppIcons.Key,
                        label = stringResource(R.string.settings_services),
                        value = null,
                        onClick = {},
                    )
                    RowDivider()
                    SettingsNavRow(
                        icon = AppIcons.Network,
                        label = stringResource(R.string.settings_network),
                        value = "全部直连",
                        onClick = {},
                    )
                    RowDivider()
                    SettingsNavRow(
                        icon = AppIcons.Sliders,
                        label = stringResource(R.string.settings_mcp),
                        value = "3 个工具",
                        onClick = {},
                    )
                    RowDivider()
                    SettingsNavRow(
                        icon = AppIcons.Wallet,
                        label = stringResource(R.string.balance_title),
                        value = "¥42.80",
                        onClick = {},
                    )
                }

                SettingsSectionLabel(stringResource(R.string.settings_group_chat))

                SettingsCard {
                    SettingsNavRow(
                        icon = AppIcons.Prompt,
                        label = stringResource(R.string.settings_presets),
                        value = "2 套",
                        onClick = {},
                    )
                    RowDivider()
                    SettingsSwitchRow(
                        icon = AppIcons.Collapse,
                        label = stringResource(R.string.settings_auto_compact),
                        hint = "估算接近 96K 时自动压缩",
                        checked = true,
                        onCheckedChange = {},
                    )
                }
            }

            PreviewBottomTabBar(selectedIndex = 3, outline = colors.outline)
        }
    }
}

// ══════════════════════════════════════════════════════════
//  2. 聊天页入口（顶栏菜单 + 报错排查/回退 Banner + /setting 浮条）
// ══════════════════════════════════════════════════════════

@Preview(
    name = "2. Chat slash & top menu · day",
    locale = "zh",
    widthDp = 390,
    heightDp = 844,
    showBackground = true,
)
@Composable
private fun PreviewChatSlashAndTopMenuEntries() {
    SimpleChatTheme(themeMode = ThemeMode.LIGHT) {
        val colors = LocalChatColors.current
        val namePillShape = SketchShape(14.dp to 14.dp, 16.dp to 16.dp, 13.dp to 13.dp, 17.dp to 17.dp)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .paper(),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // ── 复刻 ChatTopBar ──
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 14.dp),
                ) {
                    TopBarCircleButton(
                        icon = AppIcons.MenuShort,
                        contentDescription = "",
                        onClick = {},
                        modifier = Modifier.align(Alignment.TopStart),
                    )

                    Column(
                        modifier = Modifier.align(Alignment.TopCenter),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(68.dp)
                                .hardShadow(CircleShape, offsetX = 2.dp, offsetY = 3.dp)
                                .crayonBorder(CircleShape, width = 1.8.dp, seed = 9),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(CircleShape)
                                    .paper(colors.pageBackground)
                                    .padding(3.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Image(
                                    painter = painterResource(R.drawable.settings_assistant_engineer),
                                    contentDescription = stringResource(R.string.settings_assistant_title),
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxSize().clip(CircleShape),
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .padding(top = 4.dp)
                                .hardShadow(namePillShape, offsetX = 2.dp, offsetY = 3.dp)
                                .background(colors.card, namePillShape)
                                .crayonBorder(namePillShape, width = 1.6.dp, seed = 5)
                                .padding(horizontal = 13.dp, vertical = 3.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.assistant_default_name),
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.align(Alignment.TopEnd),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        TopBarCircleButton(AppIcons.Phone, "", {})
                        TopBarCircleButton(AppIcons.More, "", {})
                    }
                }

                // ── 真实对话内容区 ──
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                        Box(
                            modifier = Modifier
                                .hardShadow(SketchShapes.UserBubble, offsetX = 2.dp, offsetY = 3.dp)
                                .background(colors.userBubble, SketchShapes.UserBubble)
                                .crayonBorder(SketchShapes.UserBubble, color = colors.userBubbleLine, width = 1.4.dp)
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                        ) {
                            Text(
                                text = "帮我把这一章的结尾改得更有悬念一点。",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onUserBubble,
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.86f)
                            .hardShadow(SketchShapes.AiBubble, offsetX = 2.dp, offsetY = 3.dp)
                            .background(colors.aiBubble, SketchShapes.AiBubble)
                            .crayonBorder(SketchShapes.AiBubble, color = colors.crayonLine.copy(alpha = 0.45f), width = 1.3.dp)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        Text(
                            text = "可以在雨声停歇的那一秒，让门外的脚步声反向离去，同时桌上那封未拆的信悄悄滑落一角……",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }

                // ── V3 报错 Banner（含「帮我排查」+「回退上次设置」）──
                ChatTroubleshootBanner(
                    message = "请求失败（400）：当前协议通道不支持所选推理参数",
                    onDismiss = {},
                    onTroubleshoot = {},
                    onRollback = {},
                )

                // ── 输入 /setting 时浮现的斜杠提示条 ──
                ChatSlashSettingBanner(
                    onOpenAssistant = {},
                    extractedPrompt = "帮我配一个省钱又能联网的日常模式",
                    onDismiss = {},
                )

                Spacer(Modifier.size(4.dp))

                // ── 复刻 InputBar 胶囊与输入栏 ──
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 4.dp, end = 4.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PreviewComposerChip(
                            icon = AppIcons.Brain,
                            label = "思考 · high",
                            selected = true,
                            trailingChevron = true,
                        )
                        PreviewComposerChip(
                            icon = AppIcons.Globe,
                            label = stringResource(R.string.web_search),
                            selected = false,
                        )
                        Spacer(Modifier.weight(1f))
                        PreviewComposerChip(
                            icon = AppIcons.Collapse,
                            label = "12%",
                            selected = false,
                        )
                    }

                    ChatComposerPill {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier.size(40.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = AppIcons.Add,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onBackground,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                            Text(
                                text = "/setting 帮我配个省钱日常模式",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .background(MaterialTheme.colorScheme.primary, WobblyCircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = AppIcons.ArrowUp,
                                    contentDescription = null,
                                    tint = colors.card,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.size(8.dp))
                PreviewBottomTabBar(selectedIndex = 0, outline = colors.outline)
            }

            // ── 展开态顶栏「···」菜单（内联绘制以确保 Preview 稳定渲染）──
            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 66.dp, end = 16.dp)
                    .width(188.dp)
                    .hardShadow(MenuShape, offsetX = 3.dp, offsetY = 4.dp)
                    .clip(MenuShape)
                    .background(colors.menuBackground)
                    .crayonBorder(MenuShape, color = colors.crayonLine.copy(alpha = 0.65f), width = 1.4.dp, seed = 23)
                    .padding(vertical = 6.dp),
            ) {
                PreviewMenuItemRow(AppIcons.MessageSquarePlus, stringResource(R.string.topbar_new_chat), accent = false)
                PreviewMenuItemRow(AppIcons.Wand, stringResource(R.string.attach_generate_image), accent = false)
                DashedDivider(modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp), color = colors.divider, width = 1.dp)
                PreviewMenuItemRow(AppIcons.WrenchScrewdriver, stringResource(R.string.settings_assistant_title), accent = true)
            }
        }
    }
}

@Composable
private fun PreviewComposerChip(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    trailingChevron: Boolean = false,
) {
    val colors = LocalChatColors.current
    val fg = if (selected) colors.sayText else MaterialTheme.colorScheme.onBackground
    Row(
        modifier = Modifier
            .background(if (selected) colors.capsuleSelected else colors.card, SketchShapes.Chip)
            .crayonBorder(SketchShapes.Chip, color = colors.crayonLine, width = 1.5.dp, seed = 21)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(14.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp),
            color = fg,
            maxLines = 1,
        )
        if (trailingChevron) {
            Icon(AppIcons.ChevronDown, contentDescription = null, tint = fg, modifier = Modifier.size(12.dp))
        }
    }
}

@Composable
private fun PreviewMenuItemRow(
    icon: ImageVector,
    label: String,
    accent: Boolean,
) {
    val tint = if (accent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = if (accent) FontWeight.SemiBold else FontWeight.Normal,
            ),
            color = tint,
            maxLines = 1,
        )
    }
}

@Composable
private fun PreviewBottomTabBar(
    selectedIndex: Int,
    outline: Color,
) {
    val colors = LocalChatColors.current
    val tabs = listOf(
        AppIcons.TabChat to stringResource(R.string.tab_chat),
        AppIcons.TabMemory to stringResource(R.string.tab_memory),
        AppIcons.TabMedication to stringResource(R.string.tab_medication),
        AppIcons.TabMore to stringResource(R.string.tab_more),
    )
    Column(modifier = Modifier.fillMaxWidth().paper()) {
        DashedDivider(color = outline, width = 1.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEachIndexed { idx, (icon, label) ->
                val selected = idx == selectedIndex
                val fg = if (selected) MaterialTheme.colorScheme.primary else colors.inactiveTab
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(21.dp))
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        ),
                        color = fg,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
