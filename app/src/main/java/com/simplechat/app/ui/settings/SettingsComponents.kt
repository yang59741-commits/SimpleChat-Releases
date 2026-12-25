package com.simplechat.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppSwitch
import com.simplechat.app.ui.common.HelpInfoButton
import com.simplechat.app.ui.common.JournalDialogAction
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftLineWidth
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.performToggle
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.SimpleChatTheme
import com.simplechat.app.ui.theme.ThemeMode
import com.simplechat.app.ui.theme.primary

@Composable
internal fun FieldBox(
    shape: Shape = SketchShapes.Chip,
    content: @Composable () -> Unit,
) {
    val colors = LocalChatColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.fieldBackground, shape)
            .crayonBorder(shape, color = colors.outline, width = 1.dp)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        content()
    }
}

@Composable
fun SettingsTopBar(title: String, onBack: (() -> Unit)? = null, action: (@Composable () -> Unit)? = null) {
    val colors = LocalChatColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .paper()
            .statusBarsPadding(),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .widthIn(max = Space.ContentMaxWidth)
                .fillMaxWidth()
                .heightIn(min = 60.dp)
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (onBack != null) {
                val backLabel = stringResource(R.string.action_back)
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .semantics { contentDescription = backLabel }
                        .clickable(role = Role.Button, onClick = onBack),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .hardShadow(CircleShape, offsetX = 2.dp, offsetY = 2.dp)
                            .background(colors.card, CircleShape)
                            .crayonBorder(CircleShape, color = colors.softLine, width = SoftLineWidth),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(AppIcons.ChevronLeft, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                }
            }
            Text(
                text = title,
                style = if (onBack == null) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            action?.invoke()
        }
    }
}

@Composable
fun SettingsSectionLabel(
    text: String,
    help: String? = null,
    settingKey: String? = null,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.settingHighlight(text, settingKey).padding(
            start = 4.dp,
            top = 24.dp,
            bottom = if (help.isNullOrBlank()) 10.dp else 6.dp,
        ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(10.dp, 4.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp)))
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { heading() },
        )
        if (!help.isNullOrBlank()) {
            HelpInfoButton(title = text, message = help)
        }
    }
}

@Composable
fun SettingsCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val colors = LocalChatColors.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .hardShadow(SketchShapes.Card)
            .crayonBorder(SketchShapes.Card, color = colors.softLine, width = SoftLineWidth)
            .clip(SketchShapes.Card)
            .background(colors.card),
    ) {
        content()
    }
}

/**
 * 卡片内的分隔线。
 *
 * 默认缩进 52dp = 行内边距 16 + 图标 21 + 间距 14（取整），让线从**文字**左边缘起，
 * 不切过图标列。二级页的行没有图标，要传 `inset = 16.dp`，否则线和文字对不齐。
 */
@Composable
internal fun RowDivider(inset: androidx.compose.ui.unit.Dp = 52.dp) {
    val colors = LocalChatColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = inset)
            .height(1.dp)
            .drawWithCache {
                val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
                onDrawBehind {
                    drawLine(colors.outline, Offset(0f, center.y), Offset(size.width, center.y), 1.dp.toPx(), pathEffect = dash)
                }
            },
    )
}

/**
 * 卡片下方的说明文字：解释上面那组设置「是什么 / 会怎样」。
 *
 * 和分组小标题同一缩进（4dp），读起来是上一张卡片的脚注，而不是新的一组。
 * 传 [color] 可改成警示色（如保存失败）。
 */
@Composable
internal fun SettingsFootnote(text: String, color: Color? = null) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = color ?: MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 10.dp),
    )
}

/**
 * 一级入口行支持在标题下显示说明，在右侧显示当前值。
 * 图标传 `null` 即为二级页面里的行 —— 二级不配图标。
 */
@Composable
fun SettingsNavRow(
    icon: ImageVector?,
    label: String,
    value: String?,
    onClick: () -> Unit,
    settingKey: String? = null,
    hint: String? = null,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .settingHighlight(label, settingKey)
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(21.dp),
            )
        }
        BoxWithConstraints(Modifier.weight(1f)) {
            val stacked = maxWidth < 240.dp || (LocalDensity.current.fontScale >= 1.2f && maxWidth < 360.dp)
            val title: @Composable (Modifier) -> Unit = { modifier ->
                if (hint.isNullOrBlank()) {
                    Text(label, modifier, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                } else {
                    SettingsRowTitleAndHint(
                        label = label,
                        labelColor = MaterialTheme.colorScheme.onSurface,
                        hint = hint,
                        collapseLongHint = false,
                        modifier = modifier,
                    )
                }
            }
            if (value.isNullOrBlank()) {
                title(Modifier)
            } else if (stacked) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    title(Modifier)
                    Text(
                        value, style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                val valueWidth = (maxWidth * 0.42f).coerceAtMost(190.dp)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    title(Modifier.weight(1f))
                    Text(
                        value, style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.End, modifier = Modifier.widthIn(max = valueWidth),
                    )
                }
            }
        }
        Icon(
            imageVector = AppIcons.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp),
        )
    }
}

/**
 * 标题 + 说明：说明超过两行时自动收拢到标题旁的圆圈「?」按钮中，减少卡片内视觉密度。
 */
@Composable
internal fun SettingsRowTitleAndHint(
    label: String,
    labelColor: Color,
    hint: String?,
    help: String? = null,
    collapseLongHint: Boolean = true,
    modifier: Modifier = Modifier,
    estimatedReservedWidth: Dp = 64.dp,
) {
    val hintStyle = MaterialTheme.typography.labelSmall
    val nonBlankHint = hint?.takeIf { it.isNotBlank() }
    val needsFoldCheck = collapseLongHint && nonBlankHint != null
    var measuredWidthPx by remember { mutableIntStateOf(0) }
    val foldHintToHelp = if (collapseLongHint && nonBlankHint != null) {
        val textMeasurer = rememberTextMeasurer()
        val density = LocalDensity.current
        val windowWidthPx = LocalWindowInfo.current.containerSize.width
        val estimatedWidthPx = with(density) {
            (windowWidthPx.toDp().coerceAtMost(Space.ContentMaxWidth) - estimatedReservedWidth)
                .coerceAtLeast(1.dp)
                .roundToPx()
        }
        val shouldFold by remember(nonBlankHint, hintStyle, textMeasurer, estimatedWidthPx) {
            derivedStateOf {
                val maxWidth = if (measuredWidthPx > 0) measuredWidthPx else estimatedWidthPx
                maxWidth > 0 && textMeasurer.measure(
                    text = nonBlankHint,
                    style = hintStyle,
                    maxLines = 3,
                    constraints = Constraints(maxWidth = maxWidth),
                ).lineCount > 2
            }
        }
        shouldFold
    } else {
        false
    }
    val effectiveHelp = when {
        !help.isNullOrBlank() && foldHintToHelp && nonBlankHint != null -> "$nonBlankHint\n\n$help"
        !help.isNullOrBlank() -> help
        foldHintToHelp -> nonBlankHint
        else -> null
    }
    val inlineHint = if (foldHintToHelp) null else hint
    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (needsFoldCheck) {
                    Modifier.onSizeChanged { size ->
                        if (size.width > 0 && size.width != measuredWidthPx) {
                            measuredWidthPx = size.width
                        }
                    }
                } else {
                    Modifier
                },
            ),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                color = labelColor,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (!effectiveHelp.isNullOrBlank()) {
                HelpInfoButton(title = label, message = effectiveHelp)
            }
        }
        if (!inlineHint.isNullOrBlank()) {
            Text(
                text = inlineHint,
                style = hintStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 二级页面的动作行：标题 +（可选）说明，无图标。 */
@Composable
internal fun SettingsActionRow(
    label: String,
    hint: String?,
    onClick: () -> Unit,
    destructive: Boolean = false,
    /** 导入进行中之类的"暂时不能点"。 */
    enabled: Boolean = true,
    icon: ImageVector? = null,
    help: String? = null,
    collapseLongHint: Boolean = true,
    settingKey: String? = null,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    Row(
        modifier = modifier
            .settingHighlight(label, settingKey)
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = when {
                    !enabled -> colors.placeholder
                    destructive -> colors.danger
                    else -> MaterialTheme.colorScheme.onSurface
                },
                modifier = Modifier.size(20.dp),
            )
        }
        SettingsRowTitleAndHint(
            label = label,
            // 不能点时标题一起变灰 —— 只靠"点了没反应"来表达禁用，用户会以为是卡住了
            labelColor = when {
                !enabled -> colors.placeholder
                destructive -> colors.danger
                else -> MaterialTheme.colorScheme.onSurface
            },
            hint = hint,
            help = help,
            collapseLongHint = collapseLongHint,
            modifier = Modifier.weight(1f),
            estimatedReservedWidth = if (icon != null) 96.dp else 64.dp,
        )
    }
}

/**
 * 开关行。整行都是点击区（不只是右边那颗开关），无障碍上整行读作一个开关。
 *
 * [hint] 超过两行时会自动收拢到标题旁的「?」说明按钮，避免开关卡片变成大段说明墙。
 */
@Composable
internal fun SettingsSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    icon: ImageVector? = null,
    hint: String? = null,
    enabled: Boolean = true,
    help: String? = null,
    collapseLongHint: Boolean = true,
    settingKey: String? = null,
) {
    val colors = LocalChatColors.current
    val haptic = LocalHapticFeedback.current
    Row(
        modifier = Modifier
            .settingHighlight(label, settingKey)
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = { on ->
                    haptic.performToggle(on)
                    onCheckedChange(on)
                },
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(21.dp),
            )
        }
        SettingsRowTitleAndHint(
            label = label,
            labelColor = if (enabled) MaterialTheme.colorScheme.onSurface else colors.placeholder,
            hint = hint,
            help = help,
            collapseLongHint = collapseLongHint,
            modifier = Modifier.weight(1f),
            estimatedReservedWidth = if (icon != null) 154.dp else 118.dp,
        )
        /*
         * 开关本身不再单独接点击：整行已经是 toggleable，
         * 再让 AppSwitch 也吃点击，读屏会把同一个开关念两遍。
         */
        AppSwitch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
internal fun TextAction(
    text: String,
    onClick: () -> Unit,
    primary: Boolean = false,
    destructive: Boolean = false,
    enabled: Boolean = true,
) {
    JournalDialogAction(text, onClick, primary, destructive, enabled)
}

internal fun maskKey(key: String): String {
    if (key.length <= 8) return "••••"
    return key.take(4) + "••••" + key.takeLast(4)
}

@Preview(name = "Journal settings · day", locale = "zh-CN", widthDp = 390)
@Composable
private fun SettingsComponentsDayPreview() = SettingsComponentsPreview(ThemeMode.LIGHT)

@Preview(name = "Journal settings · night", locale = "zh-CN", widthDp = 390)
@Composable
private fun SettingsComponentsNightPreview() = SettingsComponentsPreview(ThemeMode.DARK)

@Composable
private fun SettingsComponentsPreview(mode: ThemeMode) {
    SimpleChatTheme(themeMode = mode) {
        Column(Modifier.fillMaxWidth().paper()) {
            SettingsTopBar(title = stringResource(R.string.tab_more))
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 18.dp)) {
                SettingsSectionLabel(stringResource(R.string.settings_group_models))
                SettingsCard {
                    SettingsNavRow(AppIcons.Server, stringResource(R.string.settings_api), "DeepSeek", {})
                    RowDivider()
                    SettingsSwitchRow(
                        icon = AppIcons.Search,
                        label = stringResource(R.string.settings_conversation_summaries),
                        hint = stringResource(R.string.settings_conversation_summaries_hint),
                        checked = true,
                        onCheckedChange = {},
                    )
                    RowDivider(inset = 16.dp)
                    SettingsActionRow(stringResource(R.string.services_import), null, {})
                }
                SettingsFootnote(stringResource(R.string.services_import_hint))
            }
        }
    }
}
