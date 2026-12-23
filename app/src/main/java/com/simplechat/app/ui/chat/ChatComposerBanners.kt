package com.simplechat.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.memory.MemoryCheckInLaunch
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.theme.LocalChatColors

/** demo `.toast` 的 `border-radius: 14px 16px 13px 17px`。 */
private val ToastShape = SketchShape(14.dp to 14.dp, 16.dp to 16.dp, 13.dp to 13.dp, 17.dp to 17.dp)

/** 自动消失的轻量成功气泡（如「已存入 N 条记忆」），无手动关闭按钮，5 秒后自动收起。 */
@Composable
internal fun TransientBannerToast(message: String) {
    val ink = MaterialTheme.colorScheme.onSurface
    val paper = LocalChatColors.current.card
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .background(ink, ToastShape)
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 14.sp, lineHeight = 20.sp),
                color = paper,
            )
        }
    }
}

/**
 * 输入栏上方的提示条（demo `.toast`）：墨色底、纸色字、居中、宽度随内容。
 * 与 demo 的一闪而过不同，这里是错误 / 提醒，所以留一个 ✕ 由用户手动关掉。
 */
@Composable
internal fun BannerBar(message: String, onDismiss: () -> Unit) = BannerBar(message, onDismiss) {}

@Composable
internal fun BannerBar(message: String, onDismiss: () -> Unit, action: @Composable () -> Unit) {
    val ink = MaterialTheme.colorScheme.onSurface
    val paper = LocalChatColors.current.card
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .background(ink, ToastShape)
                .padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 14.sp, lineHeight = 20.sp),
                color = paper,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .padding(vertical = 4.dp),
            )
            action()
            Spacer(Modifier.size(4.dp))
            IconCircleButton(
                icon = AppIcons.Close,
                contentDescription = stringResource(R.string.chat_banner_close),
                onClick = onDismiss,
                size = 26.dp,
                iconSize = 14.dp,
                background = androidx.compose.ui.graphics.Color.Transparent,
                tint = paper.copy(alpha = 0.75f),
            )
        }
    }
}

/** 主动记忆轻触达通知点进聊天页后的轻量问候条。 */
@Composable
internal fun MemoryCheckInBanner(
    checkIn: MemoryCheckInLaunch,
    onReply: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalChatColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp)
            .background(colors.capsuleSelected, ToastShape)
            .border(1.3.dp, MaterialTheme.colorScheme.primary, ToastShape)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = AppIcons.TabMemory,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            if (checkIn.topic.isNotBlank()) {
                Text(
                    text = checkIn.topic,
                    style = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.primary),
                    maxLines = 1,
                )
            }
            Text(
                text = checkIn.greeting.ifBlank { checkIn.content },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
            )
        }
        Box(
            modifier = Modifier
                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(10.dp))
                .clickable(onClick = onReply)
                .padding(horizontal = 9.dp, vertical = 5.dp),
        ) {
            Text(
                text = stringResource(R.string.memory_checkin_reply_btn),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onPrimary,
            )
        }
        IconCircleButton(
            icon = AppIcons.Close,
            contentDescription = stringResource(R.string.chat_banner_close),
            onClick = onDismiss,
            size = 24.dp,
            iconSize = 13.dp,
            background = Color.Transparent,
            tint = colors.processText,
        )
    }
}
