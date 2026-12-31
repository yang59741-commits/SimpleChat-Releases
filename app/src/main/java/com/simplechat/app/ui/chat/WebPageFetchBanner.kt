package com.simplechat.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.data.WebPageExtractor
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftLineWidth
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.theme.LocalChatColors

internal fun shouldKeepFetchingWebUrl(fetchingUrl: String?, draftUrls: List<String>): Boolean =
    fetchingUrl != null && fetchingUrl in draftUrls

internal fun activeWebFetchBannerUrl(
    fetchingUrl: String?,
    draftUrls: List<String>,
    dismissedUrls: Set<String>,
): String? = fetchingUrl?.takeIf { it in draftUrls } ?: draftUrls.firstOrNull { it !in dismissedUrls }

/**
 * 检测到输入框粘贴了网页链接时浮现的轻量胶囊：一键抓取正文并附带为文本附件。
 */
@Composable
internal fun WebPageFetchBanner(
    url: String,
    fetching: Boolean,
    attached: Boolean,
    allowProxy: Boolean = false,
    onProxyChange: (Boolean) -> Unit = {},
    onFetch: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val motion = rememberMotionEnabled()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(SketchShapes.PillNeat)
            .background(colors.card)
            .crayonBorder(SketchShapes.PillNeat, color = colors.softLine, width = SoftLineWidth, seed = 29, wobble = 0.35f)
            .clickable(enabled = !fetching, onClick = onFetch)
            .padding(start = 12.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
    ) {
        if (fetching) {
            if (motion) {
                CircularProgressIndicator(
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
            } else {
                Icon(
                    imageVector = AppIcons.Globe,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.65f),
                    modifier = Modifier.size(16.dp),
                )
            }
        } else {
            Icon(
                imageVector = AppIcons.Globe,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(
                    when {
                        fetching -> R.string.webpage_fetching
                        attached -> R.string.webpage_attached_preview
                        else -> R.string.webpage_fetch_prompt
                    },
                ),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
            Text(
                text = WebPageExtractor.shortLabel(url),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!attached) {
            Row(
                modifier = Modifier
                    .toggleable(
                        value = allowProxy,
                        enabled = !fetching,
                        role = Role.Checkbox,
                        onValueChange = onProxyChange,
                    )
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    if (allowProxy) AppIcons.CircleCheck else AppIcons.Circle,
                    contentDescription = null,
                    tint = if (allowProxy && !fetching) MaterialTheme.colorScheme.primary else colors.placeholder,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.di_system_proxy),
                    style = MaterialTheme.typography.labelMedium,
                    color = when {
                        fetching -> colors.placeholder
                        allowProxy -> colors.sayText
                        else -> MaterialTheme.colorScheme.onSurface
                    },
                )
            }
        }
        IconCircleButton(
            icon = AppIcons.Close,
            contentDescription = stringResource(R.string.action_close),
            onClick = onDismiss,
            size = 26.dp,
            iconSize = 14.dp,
            tint = colors.placeholder,
        )
    }
}
