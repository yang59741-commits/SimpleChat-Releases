package com.simplechat.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.CrayonSheet
import com.simplechat.app.ui.common.SheetButton
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.theme.LocalChatColors

/** demo `.sitem` 的 `border-radius: 14px 16px 13px 15px`。 */
private val SourceItemShape = SketchShape(14.dp to 14.dp, 16.dp to 16.dp, 13.dp to 13.dp, 15.dp to 15.dp)

/** 站点首字小圆的底色：按站点名取一个固定色，同一站点每次都一样。 */
internal val SiteColors = listOf(
    Color(0xFF4A7FB5), Color(0xFFD9822B), Color(0xFF5E9E6E), Color(0xFF9B6BB3),
    Color(0xFFC2584E), Color(0xFF3F9AA6), Color(0xFF8A7A4F),
)
internal val PaperInk = Color(0xFFFFFDF8)

/**
 * 来源列表面板（demo `srcSheetHTML`）：底部手账面板，标题「地球图标 + 参考来源 + N 篇网页」，
 * 每条一张浅底小卡：编号 · 站点首字 · 站点名 · 外链箭头 / 标题 / 摘要。
 *
 * 点「已阅读 N 个网页」或正文下方的来源条都会打开它 —— 一处列表、两种入口，
 * 不再各写一套。编号与正文角标对齐，用户能立刻把「正文里那个 ³」对上「第 3 条」。
 *
 * 点一行直接交给系统浏览器（`LocalUriHandler`）。刻意**不做内置 WebView**：
 * 那等于把一个浏览器塞进 APK，与本项目「轻量」的第一要义冲突。
 */
@Composable
fun SourceSheet(
    sources: List<SourceRef>,
    onDismiss: () -> Unit,
) {
    val colors = LocalChatColors.current
    val uri = LocalUriHandler.current

    CrayonSheet(onDismiss = onDismiss) {
        Row(
            modifier = Modifier.padding(start = 2.dp, end = 2.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Icon(
                imageVector = AppIcons.Globe,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = stringResource(R.string.search_results),
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = if (sources.size == 1) stringResource(R.string.search_read_one)
                    else stringResource(R.string.search_read_many, sources.size),
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.5.sp),
                color = colors.processText,
            )
        }

        if (sources.isEmpty()) {
            Text(
                text = stringResource(R.string.search_panel_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.placeholder,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 12.dp),
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    // 再多也别把整屏占满：给「关闭」留一条退路
                    .heightIn(max = 430.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(sources, key = { idx, source -> "${source.index}:${source.url}#$idx" }) { _, source ->
                    SourceRow(source, uri::openUri)
                }
            }
        }

        SheetButton(
            text = stringResource(R.string.action_close),
            onClick = onDismiss,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 14.dp),
        )
    }
}

@Composable
private fun SourceRow(source: SourceRef, onOpenUrl: (String) -> Unit) {
    val colors = LocalChatColors.current
    val openUrl = normalizeWebSourceUrl(source.url)
    val site = source.siteName.ifBlank { source.url.substringAfter("://").substringBefore('/') }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .crayonPressable(
                shape = SourceItemShape,
                background = colors.fieldBackground,
                enabled = openUrl != null,
                onClick = { if (openUrl != null) runCatching { onOpenUrl(openUrl) } },
                shadow = false,
                borderWidth = 0.dp,
            )
            .padding(horizontal = 12.dp, vertical = 9.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // 编号：与正文角标一一对应（demo `.sh em`：墨色圆底、纸色字）
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .background(MaterialTheme.colorScheme.onSurface, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = source.index.toString(),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 11.sp, lineHeight = 11.sp, fontWeight = FontWeight.Bold,
                    ),
                    color = colors.card,
                )
            }
            // 站点首字（demo `.sh i`）
            if (site.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .size(18.dp)
                        .background(SiteColors[Math.floorMod(site.hashCode(), SiteColors.size)], CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = site.take(1).uppercase(),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.5.sp, lineHeight = 10.5.sp, fontWeight = FontWeight.Bold,
                        ),
                        color = PaperInk,
                    )
                }
            }
            Text(
                text = listOfNotNull(site.takeIf { it.isNotBlank() }, source.pageAge?.take(10)).joinToString(" · "),
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.5.sp),
                color = colors.processText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = AppIcons.ExternalLink,
                contentDescription = null,
                tint = colors.processText,
                modifier = Modifier.size(14.dp),
            )
        }
        Spacer(Modifier.size(5.dp))
        Text(
            text = source.title,
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.5.sp, fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        source.snippet?.takeIf { it.isNotBlank() }?.let { snippet ->
            Spacer(Modifier.size(2.dp))
            Text(
                text = snippet,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 20.sp),
                color = colors.processText,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
