package com.simplechat.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.SheetButton
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.theme.LocalChatColors

private val SlashBannerShape = SketchShape(14.dp to 14.dp, 16.dp to 16.dp, 13.dp to 13.dp, 17.dp to 17.dp)

/**
 * 聊天页输入框输入 `/` 或 `help setting` 时浮现在 `InputBar` 上方的轻量斜杠提示条。
 *
 * 视觉语言对齐 `MemoryCheckInBanner` 与 `ToastShape`：不阻塞输入，点击即打开独立设置助手 Sheet。
 */
@Composable
fun ChatSlashSettingBanner(
    onOpenAssistant: () -> Unit,
    modifier: Modifier = Modifier,
    extractedPrompt: String? = null,
    onDismiss: (() -> Unit)? = null,
) {
    val colors = LocalChatColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp)
            .hardShadow(SlashBannerShape, offsetX = 2.dp, offsetY = 3.dp)
            .background(colors.capsuleSelected, SlashBannerShape)
            .crayonBorder(
                shape = SlashBannerShape,
                color = MaterialTheme.colorScheme.primary,
                width = 1.5.dp,
                seed = 37,
            )
            .clickable(role = Role.Button, onClick = onOpenAssistant)
            .padding(start = 11.dp, end = 8.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        SettingsAssistantAvatar(size = 38.dp, framed = true)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = stringResource(R.string.settings_assistant_slash_title),
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = extractedPrompt?.takeIf { it.isNotBlank() }
                    ?: stringResource(R.string.settings_assistant_slash_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.primary)
                .padding(horizontal = 10.dp, vertical = 5.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.settings_assistant_entry_pill),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onPrimary,
                maxLines = 1,
            )
        }
        if (onDismiss != null) {
            IconCircleButton(
                icon = AppIcons.Close,
                contentDescription = stringResource(R.string.chat_banner_close),
                onClick = onDismiss,
                size = 24.dp,
                iconSize = 13.dp,
                background = Color.Transparent,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 聊天报错常驻，可查看完整错误、关闭或进入排查。 */
@Composable
fun ChatTroubleshootBanner(
    message: String,
    onDismiss: () -> Unit = {},
    modifier: Modifier = Modifier,
    onTroubleshoot: (() -> Unit)? = null,
    onRollback: (() -> Unit)? = null,
) {
    val ink = MaterialTheme.colorScheme.onSurface
    val paper = LocalChatColors.current.card
    val primary = MaterialTheme.colorScheme.primary
    val hasActions = onTroubleshoot != null || onRollback != null

    val details = remember(message) { mutableStateOf(false) }
    if (details.value) {
        JournalDialog(onDismissRequest = { details.value = false }) {
            Text(stringResource(R.string.chat_error_details), style = MaterialTheme.typography.titleMedium)
            Text(message, Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(vertical = 8.dp))
            SheetButton(stringResource(R.string.action_close), { details.value = false })
        }
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(ink, SlashBannerShape)
                .padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.labelMedium,
                    color = paper,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).clickable(role = Role.Button) { details.value = true },
                )
                IconCircleButton(
                    icon = AppIcons.Close,
                    contentDescription = stringResource(R.string.chat_banner_close),
                    onClick = onDismiss,
                    size = 40.dp,
                    iconSize = 16.dp,
                    tint = paper,
                )
            }
            if (hasActions) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (onRollback != null) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(paper.copy(alpha = 0.16f))
                                .clickable(role = Role.Button, onClick = onRollback)
                                .padding(horizontal = 9.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = AppIcons.Refresh,
                                contentDescription = null,
                                tint = paper,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = stringResource(R.string.settings_assistant_banner_rollback),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = paper,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    if (onTroubleshoot != null) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(primary)
                                .clickable(role = Role.Button, onClick = onTroubleshoot)
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = AppIcons.CrossedNails,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = stringResource(R.string.settings_assistant_banner_troubleshoot),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onPrimary,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
    }
}
