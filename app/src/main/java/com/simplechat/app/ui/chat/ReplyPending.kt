package com.simplechat.app.ui.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.CoffeeBrewing
import com.simplechat.app.ui.theme.LocalChatColors

/**
 * 请求发出、首字还没回来时的占位：极简线条茶托、矮茶杯与缓缓升腾的热气。
 *
 * 读屏只念一句「正在等待回复」，线条动画本身不进语义树。系统关了动画时热气静止（见 `CoffeeBrewing`）。
 */
@Composable
internal fun ReplyPending() {
    val description = stringResource(R.string.reply_waiting)
    val colors = LocalChatColors.current
    Box(
        modifier = Modifier.height(36.dp).clearAndSetSemantics { contentDescription = description },
        contentAlignment = Alignment.CenterStart,
    ) {
        CoffeeBrewing(
            cupColor = colors.processText,
            steamColor = MaterialTheme.colorScheme.primary,
        )
    }
}
