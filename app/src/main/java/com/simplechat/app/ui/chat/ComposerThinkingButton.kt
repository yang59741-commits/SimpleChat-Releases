package com.simplechat.app.ui.chat

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.theme.LocalChatColors

@Composable
internal fun ComposerThinkingButton(
    level: ReasoningLevel,
    expanded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val description = "${stringResource(R.string.input_thinking)}: ${level.label}"
    val tint = if (level.enabled || expanded) LocalChatColors.current.sayText else MaterialTheme.colorScheme.onBackground
    Row(
        modifier = modifier
            .height(44.dp)
            .guideAnchor(GuideTarget.ThinkingEntry)
            .semantics { contentDescription = description }
            .crayonPressable(
                shape = CircleShape,
                background = Color.Transparent,
                onClick = onClick,
                shadow = false,
                borderWidth = 0.dp,
            ),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painter = painterResource(level.thinkingIcon),
            contentDescription = null,
            modifier = Modifier.size(28.dp),
        )
        BasicText(
            text = level.label,
            style = MaterialTheme.typography.labelLarge.copy(color = tint),
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 13.5.sp),
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}
