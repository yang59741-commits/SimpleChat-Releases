package com.simplechat.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.dashedBorder
import com.simplechat.app.ui.theme.LocalChatColors

/**
 * 空态（demo 的 `.empty`）：一句招呼、一句自我介绍，下面几个虚线框的建议问题，点一下直接发出去。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EmptyState(
    assistantName: String,
    onSuggestion: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val suggestions = listOf(
        stringResource(R.string.empty_suggest_story),
        stringResource(R.string.empty_suggest_day),
        stringResource(R.string.empty_suggest_weather),
        stringResource(R.string.empty_suggest_memory),
    )
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 24.dp, end = 24.dp, top = 56.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.empty_greeting),
            style = MaterialTheme.typography.titleLarge.copy(fontSize = 22.sp, letterSpacing = 2.sp),
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.empty_intro, assistantName),
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
            color = colors.placeholder,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(22.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            suggestions.forEach { q -> QuickReplyButton(text = q, onClick = { onSuggestion(q) }) }
        }
    }
}

/** demo `.qbtn` 的 `border-radius: 14px 12px 15px 11px`。 */
private val QuickReplyShape = SketchShape(14.dp to 14.dp, 12.dp to 12.dp, 15.dp to 15.dp, 11.dp to 11.dp)

/**
 * 快捷回复（demo 的 `.qbtn`）：墨色虚线框、半透明纸底，前面一个主题色的小 ▶。
 */
@Composable
fun QuickReplyButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = LocalChatColors.current
    val ink = MaterialTheme.colorScheme.onBackground
    Row(
        modifier = modifier
            .background(colors.card.copy(alpha = 0.55f), QuickReplyShape)
            .dashedBorder(QuickReplyShape, ink.copy(alpha = if (enabled) 1f else 0.45f))
            .clip(QuickReplyShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(
            imageVector = AppIcons.Play,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.5.sp),
            color = ink.copy(alpha = if (enabled) 1f else 0.45f),
        )
    }
}
