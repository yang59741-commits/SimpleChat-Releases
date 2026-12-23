package com.simplechat.app.ui.common

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.db.ConversationEntity
import com.simplechat.app.ui.history.HistoryDrawerContent
import com.simplechat.app.ui.settings.SettingsCard
import com.simplechat.app.ui.settings.SettingsTopBar
import com.simplechat.app.ui.theme.AccentColor
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.SimpleChatTheme
import com.simplechat.app.ui.theme.ThemeMode
import java.time.LocalDate
import java.time.ZoneId

private val PreviewSearchShape = SketchShape(16.dp to 16.dp, 18.dp to 18.dp, 15.dp to 15.dp, 19.dp to 19.dp)

@Composable
private fun PreviewSectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = LocalChatColors.current.processText,
    )
}

@Preview(name = "Outline & switch spec · day", locale = "zh", widthDp = 420)
@Preview(name = "Outline & switch spec · night", locale = "zh", widthDp = 420, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
internal fun OutlineAndSwitchSpecPreview() {
    SimpleChatTheme(themeMode = ThemeMode.SYSTEM) {
        val colors = LocalChatColors.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .paper()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PreviewSectionLabel("切换条，两格带图标，42dp（无外框，选中左格）")
                SegmentedSwitch(
                    options = listOf("普通聊天", "生图聊天"),
                    selected = "普通聊天",
                    onSelect = {},
                    label = { it },
                    icon = { if (it == "普通聊天") AppIcons.MessageCircle else AppIcons.Image },
                    height = 42.dp,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PreviewSectionLabel("选中右格")
                SegmentedSwitch(
                    options = listOf("普通聊天", "生图聊天"),
                    selected = "生图聊天",
                    onSelect = {},
                    label = { it },
                    icon = { if (it == "普通聊天") AppIcons.MessageCircle else AppIcons.Image },
                    height = 42.dp,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PreviewSectionLabel("三格，36dp")
                SegmentedSwitch(
                    options = listOf("全部", "普通聊天", "生图聊天"),
                    selected = "普通聊天",
                    onSelect = {},
                    label = { it },
                    height = 36.dp,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PreviewSectionLabel("四格，36dp")
                SegmentedSwitch(
                    options = listOf("关闭", "low", "high", "max"),
                    selected = "high",
                    onSelect = {},
                    label = { it },
                    height = 36.dp,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PreviewSectionLabel("最矮 34dp")
                SegmentedSwitch(
                    options = listOf("日常", "自制", "收藏"),
                    selected = "日常",
                    onSelect = {},
                    label = { it },
                    height = 34.dp,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PreviewSectionLabel("不可用")
                SegmentedSwitch(
                    options = listOf("关闭", "low", "high", "max"),
                    selected = "high",
                    onSelect = {},
                    label = { it },
                    height = 36.dp,
                    enabled = false,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PreviewSectionLabel("设置线：卡片、面板、菜单、弹窗")
                SettingsCard {
                    Text(
                        text = "1.35dp，墨色 50%",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PreviewSectionLabel("设置线：顶栏返回、圆钮、未选胶囊")
                SettingsTopBar(title = "设置", onBack = {})
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TopBarCircleButton(
                        icon = AppIcons.MessageSquarePlus,
                        contentDescription = "新对话",
                        onClick = {},
                        seed = 7,
                    )
                    TopBarCircleButton(
                        icon = AppIcons.More,
                        contentDescription = "更多",
                        onClick = {},
                        seed = 11,
                    )
                    CapsuleButton(
                        text = "先不画",
                        onClick = {},
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PreviewSectionLabel("同色浅边：米色输入底（1.2dp outline）")
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .crayonPressable(
                            shape = PreviewSearchShape,
                            background = colors.fieldBackground,
                            onClick = {},
                            shadow = false,
                            borderWidth = 1.2.dp,
                            borderColor = colors.outline,
                            seed = 9,
                        )
                        .padding(horizontal = 14.dp, vertical = FieldThickness),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = AppIcons.Search,
                        contentDescription = null,
                        tint = colors.processText,
                        modifier = Modifier.size(17.dp),
                    )
                    Text(
                        text = "搜索普通聊天…",
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                        color = colors.processText,
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PreviewSectionLabel("同色浅边：选中、浅底胶囊、主按钮、危险")
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CapsuleButton(text = "画一张", onClick = {}, selected = true)
                    CapsuleButton(text = "浅底", onClick = {}, tintedPaper = true)
                    JournalDialogAction(text = "确定", onClick = {}, primary = true)
                    JournalDialogAction(text = "删除", onClick = {}, destructive = true)
                }
            }
        }
    }
}

@Preview(name = "Switch accents · day", locale = "zh", widthDp = 420)
@Preview(name = "Switch accents · night", locale = "zh", widthDp = 420, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
internal fun SwitchAccentsPreview() {
    val accents = listOf(
        AccentColor.PERSIMMON to "柿子橙",
        AccentColor.SKY to "天空蓝",
        AccentColor.MOSS to "苔藓绿",
        AccentColor.GRAPE to "葡萄紫",
    )
    SimpleChatTheme(themeMode = ThemeMode.SYSTEM) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .paper()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            accents.forEach { (accent, title) ->
                SimpleChatTheme(themeMode = ThemeMode.SYSTEM, accent = accent) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        PreviewSectionLabel(title)
                        SegmentedSwitch(
                            options = listOf("普通聊天", "生图聊天"),
                            selected = "普通聊天",
                            onSelect = {},
                            label = { it },
                            icon = { if (it == "普通聊天") AppIcons.MessageCircle else AppIcons.Image },
                            height = 42.dp,
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CapsuleButton(text = "画一张", onClick = {}, selected = true)
                            JournalDialogAction(text = "确定", onClick = {}, primary = true)
                        }
                    }
                }
            }
        }
    }
}

@Preview(name = "History drawer new · day", locale = "zh", widthDp = 320, heightDp = 700)
@Preview(name = "History drawer new · night", locale = "zh", widthDp = 320, heightDp = 700, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
internal fun HistoryDrawerNewPreview() {
    val today = LocalDate.of(2026, 12, 22)
    val zone = ZoneId.systemDefault()
    fun at(daysAgo: Long, hour: Int, minute: Int): Long =
        today.minusDays(daysAgo).atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    val mockConversations = remember {
        listOf(
            ConversationEntity("c1", "周末去哪儿散步", "ROLEPLAY", "DEEPSEEK", "deepseek-chat", null, at(0, 17, 10), at(0, 17, 22)),
            ConversationEntity("c2", "读书笔记怎么整理", "ROLEPLAY", "DEEPSEEK", "deepseek-chat", null, at(0, 16, 40), at(0, 17, 1)),
            ConversationEntity("c3", "晚饭想吃热汤面", "ROLEPLAY", "DEEPSEEK", "deepseek-chat", null, at(0, 11, 20), at(0, 11, 39)),
            ConversationEntity("c4", "给阳台选几盆绿植", "ROLEPLAY", "DEEPSEEK", "deepseek-chat", null, at(0, 0, 30), at(0, 0, 52)),
            ConversationEntity("c5", "旅行清单", "ROLEPLAY", "DEEPSEEK", "deepseek-chat", null, at(1, 20, 10), at(1, 20, 45)),
            ConversationEntity("c6", "英文邮件润色", "ROLEPLAY", "DEEPSEEK", "deepseek-chat", null, at(1, 15, 0), at(1, 15, 30)),
            ConversationEntity("c7", "毛衣要怎么洗", "ROLEPLAY", "DEEPSEEK", "deepseek-chat", null, at(1, 10, 0), at(1, 10, 15)),
            ConversationEntity("c8", "生日惊喜点子", "ROLEPLAY", "DEEPSEEK", "deepseek-chat", null, at(1, 8, 20), at(1, 8, 50)),
        )
    }

    SimpleChatTheme(themeMode = ThemeMode.SYSTEM) {
        ProvideAssistantProfile(stored = StoredSettings()) {
            HistoryDrawerContent(
                conversations = mockConversations,
                imageChats = false,
                searchHint = "搜索普通聊天…",
                onImageChatsChange = {},
                currentConversationId = "c1",
                selectionMode = false,
                selectedIds = emptyList(),
                today = today,
                onSelectVisible = {},
                onSearchClick = {},
                onClick = {},
                onEnterSelection = {},
                onToggleSelection = {},
                onRename = {},
                onTogglePin = {},
                onDelete = {},
                onExitSelection = {},
                onPinSelected = {},
                onDeleteSelected = {},
                onOpenSettings = {},
                onClose = {},
            )
        }
    }
}

@Preview(name = "Switch large font EN · day", locale = "en", fontScale = 1.35f, widthDp = 360)
@Preview(name = "Switch large font EN · night", locale = "en", fontScale = 1.35f, widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
internal fun SwitchLargeFontEnglishPreview() {
    SimpleChatTheme(themeMode = ThemeMode.SYSTEM) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .paper()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PreviewSectionLabel("4-tab · 36dp · fontScale 1.35")
                SegmentedSwitch(
                    options = listOf("Off", "low", "high", "max"),
                    selected = "high",
                    onSelect = {},
                    label = { it },
                    height = 36.dp,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PreviewSectionLabel("2-tab icons · 42dp · left selected")
                SegmentedSwitch(
                    options = listOf("Chats", "Images"),
                    selected = "Chats",
                    onSelect = {},
                    label = { it },
                    icon = { if (it == "Chats") AppIcons.MessageCircle else AppIcons.Image },
                    height = 42.dp,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PreviewSectionLabel("2-tab icons · 42dp · right selected")
                SegmentedSwitch(
                    options = listOf("Chats", "Images"),
                    selected = "Images",
                    onSelect = {},
                    label = { it },
                    icon = { if (it == "Chats") AppIcons.MessageCircle else AppIcons.Image },
                    height = 42.dp,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PreviewSectionLabel("3-tab · 36dp")
                SegmentedSwitch(
                    options = listOf("All", "Chats", "Images"),
                    selected = "Chats",
                    onSelect = {},
                    label = { it },
                    height = 36.dp,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PreviewSectionLabel("Disabled 4-tab · 36dp")
                SegmentedSwitch(
                    options = listOf("Off", "low", "high", "max"),
                    selected = "high",
                    onSelect = {},
                    label = { it },
                    height = 36.dp,
                    enabled = false,
                )
            }
        }
    }
}

@Preview(name = "Dialogs & panel · day", locale = "zh", widthDp = 390)
@Preview(name = "Dialogs & panel · night", locale = "zh", widthDp = 390, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
internal fun DialogAndPanelPreview() {
    SimpleChatTheme(themeMode = ThemeMode.SYSTEM) {
        val colors = LocalChatColors.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .paper()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            // 重命名弹窗（设置线 + 米色输入底 + 主题实心按钮同色浅边）
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .hardShadow(SketchShapes.Card)
                    .background(colors.menuBackground, SketchShapes.Card)
                    .crayonBorder(SketchShapes.Card, color = colors.softLine, width = SoftLineWidth, seed = 17)
                    .padding(18.dp),
            ) {
                Text(
                    text = "重命名",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.fieldBackground, SketchShapes.Small)
                        .crayonBorder(SketchShapes.Small, color = colors.outline, width = 1.2.dp, seed = 13)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = "周末去哪儿散步",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    JournalDialogAction(text = "取消", onClick = {})
                    JournalDialogAction(text = "确定", onClick = {}, primary = true)
                }
            }

            // 危险确认弹窗（设置线 + 危险同色浅边）
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .hardShadow(SketchShapes.Card)
                    .background(colors.menuBackground, SketchShapes.Card)
                    .crayonBorder(SketchShapes.Card, color = colors.softLine, width = SoftLineWidth, seed = 23)
                    .padding(18.dp),
            ) {
                Text(
                    text = "删除对话",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "删除后，该对话将不可恢复",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    JournalDialogAction(text = "取消", onClick = {})
                    JournalDialogAction(text = "删除该对话", onClick = {}, destructive = true)
                }
            }

            // 输入面板（设置线 + 无外框四格切换条）
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .hardShadow(SketchShapes.Card)
                    .background(colors.card, SketchShapes.Card)
                    .crayonBorder(SketchShapes.Card, color = colors.softLine, width = SoftLineWidth, seed = 11)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PreviewSectionLabel("思考档位")
                SegmentedSwitch(
                    options = listOf("关闭", "low", "high", "max"),
                    selected = "high",
                    onSelect = {},
                    label = { it },
                    height = 36.dp,
                )
            }
        }
    }
}
