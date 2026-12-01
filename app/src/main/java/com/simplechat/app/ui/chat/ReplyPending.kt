package com.simplechat.app.ui.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.DotGridBreath
import androidx.compose.material3.MaterialTheme

/**
 * 请求发出、首字还没回来时的占位：一块 5×5 点阵，由中心向外一圈圈亮起再熄灭。
 *
 * 读屏只念一句「正在等待回复」，点阵本身不进语义树。系统关了动画时点阵静止（见 `DotGridBreath`）。
 */
@Composable
internal fun ReplyPending() {
    val description = stringResource(R.string.reply_waiting)
    Box(
        modifier = Modifier.height(36.dp).clearAndSetSemantics { contentDescription = description },
        contentAlignment = Alignment.CenterStart,
    ) {
        DotGridBreath(color = MaterialTheme.colorScheme.primary, size = 28.dp)
    }
}
