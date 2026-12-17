package com.simplechat.app.zine

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.theme.WenKai

@Composable
internal fun ZineClipboardControls(
    index: Int,
    count: Int,
    enabled: Boolean,
    onPrevious: () -> Unit,
    onAdvance: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val last = index == count - 1
    val position = stringResource(R.string.zine_sticky_position, index + 1, count)
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier.fillMaxWidth().height(48.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onPrevious, enabled = enabled && index > 0) {
            Icon(
                AppIcons.ArrowUp,
                contentDescription = stringResource(R.string.zine_sticky_previous),
                modifier = Modifier.size(21.dp).rotate(-95f),
            )
        }
        BasicText(
            text = "${index + 1} / $count",
            modifier = Modifier.weight(1f, fill = false).rotate(-3f)
                .clearAndSetSemantics { contentDescription = position },
            style = TextStyle(fontFamily = WenKai, color = ink),
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = 7.sp, maxFontSize = 15.sp),
        )
        IconButton(onClick = onAdvance, enabled = enabled) {
            Icon(
                if (last) AppIcons.Undo else AppIcons.ArrowUp,
                contentDescription = stringResource(if (last) R.string.zine_sticky_restack else R.string.zine_sticky_next),
                modifier = Modifier.size(21.dp).rotate(if (last) 5f else 87f),
            )
        }
    }
}
