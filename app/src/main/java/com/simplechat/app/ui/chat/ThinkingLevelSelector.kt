package com.simplechat.app.ui.chat

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.common.SegmentedSwitch
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor

@get:DrawableRes
internal val ReasoningLevel.thinkingIcon: Int
    get() = when (this) {
        ReasoningLevel.OFF -> R.drawable.composer_thinking_off
        ReasoningLevel.LOW -> R.drawable.composer_thinking
        ReasoningLevel.MEDIUM -> R.drawable.composer_thinking_medium
        ReasoningLevel.HIGH -> R.drawable.composer_thinking_high
        ReasoningLevel.MAX -> R.drawable.composer_thinking_max
    }

@Composable
internal fun ThinkingLevelSelector(level: ReasoningLevel, onSelect: (ReasoningLevel) -> Unit) {
    val haptic = LocalHapticFeedback.current
    val caption = when (level) {
        ReasoningLevel.OFF -> R.string.thinking_art_off
        ReasoningLevel.LOW -> R.string.thinking_art_low
        ReasoningLevel.MEDIUM -> R.string.thinking_art_medium
        ReasoningLevel.HIGH -> R.string.thinking_art_high
        ReasoningLevel.MAX -> R.string.thinking_art_max
    }
    Column(
        modifier = Modifier.fillMaxWidth().guideAnchor(GuideTarget.Reasoning),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Image(painterResource(level.thinkingIcon), contentDescription = null, modifier = Modifier.size(60.dp))
            Text(
                text = stringResource(caption),
                // 不同档位描述换行时，切换条仍停在同一高度。
                modifier = Modifier.heightIn(max = 60.dp),
                maxLines = 2,
                autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 14.sp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        SegmentedSwitch(
            options = ReasoningLevel.sliderOrder,
            selected = level,
            label = { it.label },
            labelAutoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 14.sp),
            height = 40.dp,
            onSelect = { next ->
                if (next != level) {
                    haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    onSelect(next)
                }
            },
        )
    }
}
