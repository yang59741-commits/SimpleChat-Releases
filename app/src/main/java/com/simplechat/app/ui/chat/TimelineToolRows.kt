package com.simplechat.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.lensWobble
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.ProcessTextStyle

@Composable
internal fun OpenStepRow(step: TimelineStep.Open, onOpenSources: (List<SourceRef>) -> Unit) {
    val colors = LocalChatColors.current
    val allFailed = step.pages.isNotEmpty() && step.pages.all { it.failed }
    ToolRow(icon = AppIcons.Globe, active = step.active, failed = allFailed) {
        if (allFailed) {
            Text(
                text = stringResource(R.string.search_open_failed),
                style = ProcessTextStyle,
                color = colors.processText,
            )
            return@ToolRow
        }
        val scroll = rememberScrollState()
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.preferHorizontalScroll { scroll.canScrollBackward || scroll.canScrollForward }
                .horizontalScroll(scroll),
        ) {
            Text(
                text = stringResource(
                    if (step.pages.size == 1) R.string.search_open_one else R.string.search_open_many,
                    step.pages.size,
                ),
                style = ProcessTextStyle,
                color = colors.processText,
            )
            step.pages.take(MaxToolChips).forEachIndexed { index, page ->
                key(index, page.url) { PageChip(page) }
            }
            if (step.pages.size > MaxToolChips) {
                Text(
                    text = stringResource(R.string.chat_more_pages, step.pages.size - MaxToolChips),
                    modifier = Modifier.clickable {
                        onOpenSources(step.pages.mapIndexed { index, page ->
                            SourceRef(index + 1, page.url, page.title, "", null, null, null)
                        })
                    }.padding(6.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
internal fun FindStepRow(step: TimelineStep.Find) {
    val colors = LocalChatColors.current
    val allFailed = step.patterns.isNotEmpty() && step.patterns.all { it.failed }
    ToolRow(icon = AppIcons.Globe, active = step.active, failed = allFailed) {
        if (allFailed) {
            Text(
                text = stringResource(R.string.search_find_failed),
                style = ProcessTextStyle,
                color = colors.processText,
            )
            return@ToolRow
        }
        val scroll = rememberLazyListState()
        LazyRow(
            state = scroll,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.preferHorizontalScroll { scroll.canScrollBackward || scroll.canScrollForward },
        ) {
            item {
                Text(
                    text = stringResource(R.string.search_find_keyword),
                    style = ProcessTextStyle,
                    color = colors.processText,
                )
            }
            itemsIndexed(step.patterns, key = { index, pattern -> "$index:${pattern.pattern}" }) { _, pattern ->
                Chip(
                    text = pattern.pattern,
                    failed = pattern.failed,
                    leadingCheck = !pattern.failed,
                )
            }
        }
    }
}

@Composable
internal fun ReadLinkStepRow(step: TimelineStep.ReadLink) {
    val colors = LocalChatColors.current
    ToolRow(icon = AppIcons.MessageSquare, active = true) {
        val scroll = rememberLazyListState()
        LazyRow(
            state = scroll,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.preferHorizontalScroll { scroll.canScrollBackward || scroll.canScrollForward },
        ) {
            item {
                Text(
                    text = stringResource(R.string.search_reading),
                    style = ProcessTextStyle,
                    color = colors.processText,
                )
            }
            itemsIndexed(step.links, key = { index, page -> "$index:${page.url}" }) { _, page ->
                PageChip(page)
            }
        }
    }
}

/** 工具行外壳：左侧图标 + 可换行内容；[onClick] 非空时整行可点。 */
@Composable
internal fun ToolRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    failed: Boolean = false,
    onClick: (() -> Unit)? = null,
    active: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colors = LocalChatColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick) else Modifier)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (active) {
            // 进行中：demo `.lens` —— 主题色放大镜在原地晃着找
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(15.dp).lensWobble(),
            )
        } else {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (failed) colors.danger else colors.processText,
                modifier = Modifier.size(15.dp),
            )
        }
        Box(modifier = Modifier.weight(1f)) { content() }
    }
}

@Composable
private fun PageChip(page: PageRef) {
    val uri = LocalUriHandler.current
    val openUrl = if (page.failed) null else normalizeWebSourceUrl(page.url)
    Chip(
        text = page.title,
        failed = page.failed,
        onClick = if (openUrl == null) null else ({ runCatching { uri.openUri(openUrl) } }),
    )
}

@Composable
private fun Chip(
    text: String,
    failed: Boolean = false,
    leadingCheck: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val colors = LocalChatColors.current
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(colors.card)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (leadingCheck) {
            Icon(
                imageVector = if (failed) AppIcons.Close else AppIcons.Check,
                contentDescription = null,
                tint = if (failed) colors.danger else colors.processText,
                modifier = Modifier.size(12.dp),
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = if (failed) colors.danger else colors.processText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
