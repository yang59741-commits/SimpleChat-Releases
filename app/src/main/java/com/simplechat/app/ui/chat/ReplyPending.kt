package com.simplechat.app.ui.chat

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.net.ChatStreamStage
import com.simplechat.app.ui.common.CoffeeBrewing
import com.simplechat.app.ui.theme.LocalChatColors

/**
 * 请求发出、首字还没回来时的占位：极简线条茶托、矮茶杯与缓缓升腾的热气。
 *
 * 无思考面板时显示当前连接阶段。猫猫站开启思考后由思考面板接管首字等待。
 */
@Composable
internal fun ReplyPending(stage: ChatStreamStage?) {
    val description = stringResource(when (stage) {
        ChatStreamStage.CONNECTING -> R.string.net_chat_connecting
        ChatStreamStage.WAITING -> R.string.net_chat_waiting
        ChatStreamStage.RECEIVING -> R.string.net_chat_receiving
        null -> R.string.reply_waiting
    })
    val colors = LocalChatColors.current
    Row(
        modifier = Modifier.height(36.dp).clearAndSetSemantics { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoffeeBrewing(
            cupColor = colors.processText,
            steamColor = MaterialTheme.colorScheme.primary,
        )
        if (stage != null) {
            Text(
                description,
                modifier = Modifier.padding(start = 6.dp),
                style = MaterialTheme.typography.labelMedium,
                color = colors.processText,
            )
        }
    }
}
