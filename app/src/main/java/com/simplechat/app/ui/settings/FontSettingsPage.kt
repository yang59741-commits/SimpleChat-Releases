package com.simplechat.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.ui.common.AppSlider
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.SimpleChatTheme
import com.simplechat.app.ui.theme.ThemeMode
import kotlin.math.roundToInt

/** 字号档位。与官方一致：中间一档为「标准」。 */
internal val fontSizeSteps = listOf(
    0.85f to R.string.font_step_small,
    0.925f to R.string.font_step_smaller,
    1.0f to R.string.font_step_standard,
    1.10f to R.string.font_step_larger,
    1.20f to R.string.font_step_large,
    1.30f to R.string.font_step_largest,
)

@Composable
internal fun FontPage(
    stored: StoredSettings,
    onFollowSystem: (Boolean) -> Unit,
    onScaleCommit: (Float) -> Unit,
) {
    val colors = LocalChatColors.current
    val follow = stored.followSystemFont

    // 拖动时只改本地状态做即时预览，松手才落盘 —— 否则一次拖动几十次写 DataStore
    var index by remember(stored.fontScale) {
        mutableIntStateOf(
            fontSizeSteps.indexOfFirst { it.first == stored.fontScale }.takeIf { it >= 0 } ?: 2,
        )
    }
    val baseDensity = LocalDensity.current
    val shown = if (follow) 2 else index
    // The page density already includes the saved multiplier. Replace it for the live sample.
    val sampleFontScale = if (follow) baseDensity.fontScale else
        baseDensity.fontScale / stored.fontScale * fontSizeSteps[shown].first

    SettingsSectionLabel(stringResource(R.string.settings_font_size))
    SettingsCard(Modifier.guideAnchor(GuideTarget.FontSize)) {
        SettingsSwitchRow(
            label = stringResource(R.string.value_follow_system),
            icon = null,
            checked = follow,
            onCheckedChange = onFollowSystem,
        )
        RowDivider(inset = 16.dp)
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("A", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    stringResource(fontSizeSteps[shown].second),
                    style = MaterialTheme.typography.labelLarge,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
                Text("A", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            AppSlider(
                value = shown.toFloat(),
                onValueChange = { index = it.roundToInt().coerceIn(0, fontSizeSteps.lastIndex) },
                intervals = fontSizeSteps.lastIndex,
                enabled = !follow,
                valueRange = 0f..fontSizeSteps.lastIndex.toFloat(),
                onValueChangeFinished = { onScaleCommit(fontSizeSteps[index].first) },
                valueLabel = stringResource(fontSizeSteps[shown].second),
            )
        }
    }

    SettingsSectionLabel(stringResource(R.string.font_preview_label))
    SettingsCard(Modifier.guideAnchor(GuideTarget.FontPreview)) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, sampleFontScale)) {
                Text(
                    text = stringResource(R.string.font_preview_label),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onUserBubble,
                    modifier = Modifier.align(Alignment.End)
                        .hardShadow(SketchShapes.UserBubble, offsetX = 2.dp, offsetY = 3.dp)
                        .background(colors.userBubble, SketchShapes.UserBubble)
                        .crayonBorder(SketchShapes.UserBubble, color = colors.userBubbleLine, width = 1.3.dp)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                )
                Text(
                    text = stringResource(R.string.font_scale_hint),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.align(Alignment.Start)
                        .hardShadow(SketchShapes.AiBubble, offsetX = 2.dp, offsetY = 3.dp)
                        .background(colors.aiBubble, SketchShapes.AiBubble)
                        .crayonBorder(SketchShapes.AiBubble, color = colors.crayonLine.copy(alpha = 0.46f), width = 1.3.dp)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }
    }
}

@Preview(name = "Font settings · day", locale = "zh-CN", widthDp = 390)
@Composable
private fun FontSettingsDayPreview() = FontSettingsPreview(ThemeMode.LIGHT)

@Preview(name = "Font settings · night", locale = "zh-CN", widthDp = 390)
@Composable
private fun FontSettingsNightPreview() = FontSettingsPreview(ThemeMode.DARK)

@Composable
private fun FontSettingsPreview(mode: ThemeMode) {
    SimpleChatTheme(themeMode = mode) {
        Column(Modifier.fillMaxWidth().paper()) {
            SettingsTopBar(title = stringResource(R.string.settings_font_size), onBack = {})
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                FontPage(StoredSettings(followSystemFont = false), {}, {})
            }
        }
    }
}
