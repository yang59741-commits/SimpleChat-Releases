package com.simplechat.app.ui.chat

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.AssistantAvatar
import com.simplechat.app.ui.common.AssistantProfile
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.TopBarCircleButton
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.theme.LocalChatColors

/** demo `.namepill` 的 `border-radius: 14px 16px 13px 17px`。 */
private val NamePillShape = SketchShape(14.dp to 14.dp, 16.dp to 16.dp, 13.dp to 13.dp, 17.dp to 17.dp)

/** 头像直径（demo `.who .ava` 是 76dp；这里放大了，更醒目）。 */
private val AvatarSize = 104.dp

/**
 * 对话页顶栏（demo 的 `.top`）：左 ☰ 历史；中间助手头像 + 名字胶囊；右 语音聊天、更多。
 *
 * **浮在消息列表上面**：背景是纸色往下渐隐（上 78% 实色），正文滚上去会从它底下化开。
 * 本身不拦触摸 —— 只有几个按钮可点，渐隐那一截底下的消息照样点得到。
 *
 * 点头像或名字打开角色名片。
 */
@Composable
fun ChatTopBar(
    profile: AssistantProfile,
    onMenu: () -> Unit,
    onOpenCard: () -> Unit,
    onVoiceChat: () -> Unit,
    onNewChat: () -> Unit,
    onGenerateImage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val bg = colors.pageBackground
    val avatarSize = if (LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE) 56.dp else AvatarSize
    var moreOpen by remember { mutableStateOf(false) }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .drawBehind {
                drawRect(
                    Brush.verticalGradient(
                        0f to bg,
                        0.78f to bg,
                        1f to bg.copy(alpha = 0f),
                    ),
                )
            }
            .statusBarsPadding()
            .padding(start = 16.dp, end = 16.dp, bottom = 22.dp),
    ) {
        TopBarCircleButton(
            icon = AppIcons.MenuShort,
            contentDescription = stringResource(R.string.topbar_history),
            onClick = onMenu,
            modifier = Modifier.align(Alignment.TopStart).padding(top = 8.dp),
        )

        // 中间：头像，名字胶囊往上叠 10dp 压在头像下沿
        Box(
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 12.dp),
            contentAlignment = Alignment.TopCenter,
        ) {
            AssistantAvatar(
                avatar = profile.avatar,
                size = avatarSize,
                contentDescription = profile.name,
                onClick = onOpenCard,
            )
            Row(
                modifier = Modifier
                    .padding(top = avatarSize - 10.dp)
                    .crayonPressable(
                        shape = NamePillShape,
                        background = colors.card,
                        onClick = onOpenCard,
                        borderWidth = 1.8.dp,
                        seed = 5,
                        shadowX = 2.dp,
                        shadowY = 3.dp,
                    )
                    .padding(horizontal = 13.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = profile.name,
                    style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 150.dp),
                )
            }
        }

        Row(
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TopBarCircleButton(AppIcons.Phone, stringResource(R.string.voice_chat), onVoiceChat)
            Box {
                TopBarCircleButton(AppIcons.More, stringResource(R.string.topbar_more), onClick = { moreOpen = true })
                AppMenu(expanded = moreOpen, onDismissRequest = { moreOpen = false }, width = 184.dp) {
                    AppMenuItem(
                        label = stringResource(R.string.topbar_new_chat),
                        icon = AppIcons.MessageSquarePlus,
                        onClick = {
                            moreOpen = false
                            onNewChat()
                        },
                    )
                    AppMenuItem(
                        label = stringResource(R.string.attach_generate_image),
                        icon = AppIcons.Wand,
                        onClick = {
                            moreOpen = false
                            onGenerateImage()
                        },
                    )
                }
            }
        }
    }
}
