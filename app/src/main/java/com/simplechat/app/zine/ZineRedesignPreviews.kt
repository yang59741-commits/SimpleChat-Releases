package com.simplechat.app.zine

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import com.simplechat.app.ui.theme.SimpleChatTheme
import com.simplechat.app.ui.theme.ThemeMode

private fun sampleZineIssue(voiceMinutes: Int = 0): ZineIssue = ZineIssue(
    id = "2026-W49",
    vol = 1,
    monthGroup = "2026-12",
    weekStartIso = "2026-11-30",
    weekEndIso = "2026-12-06",
    dateRange = "11.30 — 12.06",
    postmarkPlace = "长沙市",
    postmarkDate = "12.06",
    title = "这周聊着「晚间问候」的日子",
    epigraph = "这一周一共聊了 419 轮，盖下 7 枚印章，把零碎日常装订成册。",
    moods = listOf("七日满勤", "新的记忆", "暖灯冬夜"),
    coverFile = null,
    coverCaption = "本周封面插画 · 暖灯冬夜",
    seasonAnimal = "wolf",
    sealed = false,
    stats = ZineStats(
        turns = 419,
        newMemories = 6,
        medDone = 7,
        medTotal = 7,
        voiceMinutes = voiceMinutes,
    ),
    topics = listOf(
        ZineTopic(name = "晚间问候", turns = 33, pct = 100, date = "周二 12.01", quote = "发送了「晚安」表情"),
        ZineTopic(name = "闭区间上连续函数的可微性", turns = 30, pct = 91, date = "周三 12.02", quote = "边界点的单侧导数"),
        ZineTopic(name = "物极必反", turns = 28, pct = 85, date = "周四 12.03", quote = "留一点余地反而顺畅"),
        ZineTopic(name = "Ultra账号数量折算", turns = 26, pct = 79, date = "周五 12.04", quote = "按额度拆开更划算"),
    ),
    memories = listOf(
        ZineMemoryItem(
            id = "mem-1",
            category = "profile",
            topic = "高中写日记的经历",
            content = "用户高中时写过很长一段时间的日记，高考结束后搁置了很久。",
            source = "12.06 · 晚安前的问候与陪伴",
            pinned = true,
        ),
        ZineMemoryItem(
            id = "mem-2",
            category = "preference",
            topic = "偏好使用预制模板辅助描述",
            content = "用户自认不擅长描述，希望在相关工具或流程中加入部分预制模板。",
            source = "12.05 · 深夜AI为何主动催睡",
        ),
        ZineMemoryItem(
            id = "mem-3",
            category = "preference",
            topic = "用 AI 做 App 初版并通过实际使用迭代",
            content = "用户做 App 时倾向于先让 AI 实现功能并做出初版界面，再亲自使用迭代。",
            source = "12.04 · 应用界面细化",
        ),
        ZineMemoryItem(
            id = "mem-4",
            category = "agreement",
            topic = "晚安前的问候与陪伴",
            content = "睡前互道晚安并确认次日计划。",
            source = "12.03 · 深夜闲聊",
        ),
        ZineMemoryItem(
            id = "mem-5",
            category = "goal",
            topic = "保持每日按时打卡",
            content = "每天晚饭后准时完成打卡，争取整周满勤。",
            source = "12.02 · 打卡提醒",
            pinned = true,
        ),
        ZineMemoryItem(
            id = "mem-6",
            category = "preference",
            topic = "偏爱手绘蜡笔与暖纸手账风格",
            content = "希望界面贴合手绘插画感，减少冰冷的矩形数据框。",
            source = "12.01 · 视觉改造讨论",
        ),
    ),
)

@Preview(name = "Zine Cover · 3 leaves (day)", locale = "zh", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun PreviewZineCoverBotanicalsDay() {
    SimpleChatTheme(themeMode = ThemeMode.LIGHT) {
        PreviewZineShell(activePage = 0, issue = sampleZineIssue(voiceMinutes = 0)) {
            ZinePageCover(
                issue = sampleZineIssue(voiceMinutes = 0),
                redrawing = false,
                onUnseal = {},
                onRedrawCover = {},
                onOpenCoverPreview = {},
            )
        }
    }
}

@Preview(name = "Zine Cover · 4 leaves (night)", locale = "zh", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun PreviewZineCoverBotanicalsNight() {
    SimpleChatTheme(themeMode = ThemeMode.DARK) {
        PreviewZineShell(activePage = 0, issue = sampleZineIssue(voiceMinutes = 18)) {
            ZinePageCover(
                issue = sampleZineIssue(voiceMinutes = 18),
                redrawing = false,
                onUnseal = {},
                onRedrawCover = {},
                onOpenCoverPreview = {},
            )
        }
    }
}

@Preview(name = "Zine Memory Sea · day", locale = "zh", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun PreviewZineMemorySeaDay() {
    SimpleChatTheme(themeMode = ThemeMode.LIGHT) {
        PreviewZineShell(activePage = 2, issue = sampleZineIssue()) {
            ZinePageTopicsMemories(
                issue = sampleZineIssue(),
                onOpenMemory = {},
            )
        }
    }
}

@Preview(name = "Zine Memory Sea · night", locale = "zh", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun PreviewZineMemorySeaNight() {
    SimpleChatTheme(themeMode = ThemeMode.DARK) {
        PreviewZineShell(activePage = 2, issue = sampleZineIssue()) {
            ZinePageTopicsMemories(
                issue = sampleZineIssue(),
                onOpenMemory = {},
            )
        }
    }
}

@Composable
private fun PreviewZineShell(
    activePage: Int,
    issue: ZineIssue,
    pageContent: @Composable () -> Unit,
) {
    val colors = LocalChatColors.current
    val isDark = LocalIsDarkTheme.current
    val zinePageColor = if (isDark) Color(0xFF2B241E) else Color(0xFFFFFCF4)
    val labels = listOf(
        stringResource(R.string.zine_tab_cover),
        stringResource(R.string.zine_tab_stamps),
        stringResource(R.string.zine_tab_memories),
        stringResource(R.string.zine_tab_voice),
        stringResource(R.string.zine_tab_letter),
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .paper()
            .padding(top = 12.dp, bottom = 10.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconCircleButton(icon = AppIcons.ChevronLeft, contentDescription = null, onClick = {})
            Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = stringResource(R.string.zine_reader_vol, issue.vol),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = issue.dateRange,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconCircleButton(icon = AppIcons.Download, contentDescription = null, onClick = {})
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            labels.forEachIndexed { idx, label ->
                val selected = idx == activePage
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (selected) colors.capsuleSelected else colors.fieldBackground)
                        .border(
                            1.3.dp,
                            if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                            RoundedCornerShape(10.dp),
                        )
                        .padding(vertical = 5.dp, horizontal = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "${idx + 1} $label",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        ),
                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .offset(x = 4.dp, y = 5.dp)
                    .rotate(1.0f)
                    .background(colors.fieldBackground, ZineCardShape)
                    .border(1.dp, colors.outline, ZineCardShape),
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .hardShadow(ZineCardShape, offsetX = 2.5.dp, offsetY = 3.5.dp)
                    .clip(ZineCardShape)
                    .background(zinePageColor, ZineCardShape)
                    .border(1.1.dp, colors.outline, ZineCardShape),
            ) {
                Canvas(
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(12.dp)
                        .align(Alignment.CenterStart),
                ) {
                    var py = 14f
                    while (py < size.height - 14f) {
                        drawRoundRect(
                            color = colors.outline.copy(alpha = 0.65f),
                            topLeft = Offset(3f, py),
                            size = Size(5f, 8f),
                            cornerRadius = CornerRadius(2.5f, 2.5f),
                        )
                        py += 26f
                    }
                    drawLine(
                        color = colors.outline.copy(alpha = 0.6f),
                        start = Offset(size.width - 1f, 0f),
                        end = Offset(size.width - 1f, size.height),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)),
                    )
                }
                pageContent()
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                modifier = Modifier
                    .background(colors.fieldBackground, ZinePillShape)
                    .border(1.dp, colors.outline, ZinePillShape)
                    .padding(horizontal = 14.dp, vertical = 7.dp),
            ) {
                Text(stringResource(R.string.zine_prev_page), style = MaterialTheme.typography.labelLarge, color = colors.placeholder)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                repeat(5) { idx ->
                    val active = idx == activePage
                    Box(
                        modifier = Modifier
                            .height(8.dp)
                            .width(if (active) 22.dp else 8.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (active) MaterialTheme.colorScheme.primary else colors.outline),
                    )
                }
            }
            Box(
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.primary, ZinePillShape)
                    .padding(horizontal = 14.dp, vertical = 7.dp),
            ) {
                Text(
                    stringResource(R.string.zine_next_page),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            }
        }
    }
}
