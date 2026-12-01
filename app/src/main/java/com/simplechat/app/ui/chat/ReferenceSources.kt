package com.simplechat.app.ui.chat

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.dashedBorder
import com.simplechat.app.ui.theme.LocalChatColors
import java.net.URI

/** demo `.rpill` / `.rrow` / `.rall` 的手绘圆角。 */
private val PillRefShape = SketchShape(12.dp to 12.dp, 14.dp to 14.dp, 11.dp to 11.dp, 13.dp to 13.dp)
private val RowRefShape = SketchShape(10.dp to 10.dp, 12.dp to 12.dp, 9.dp to 9.dp, 13.dp to 13.dp)
private val AllRefShape = SketchShape(11.dp to 11.dp, 13.dp to 13.dp, 10.dp to 10.dp, 12.dp to 12.dp)

/**
 * 正文下方的参考来源条（demo `.refs`）：收起是一个浅底胶囊「地球 参考来源（N篇网页）⌄」，
 * 展开是一串「[n] 标题 / 网址」的半透明小卡，最后一个虚线框的「搜索结果」打开完整来源面板。
 */
@Composable
internal fun ReferenceSources(
    sources: List<SourceRef>,
    onOpenSources: (List<SourceRef>) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (sources.isEmpty()) return
    var expanded by rememberSaveable { mutableStateOf(false) }
    val colors = LocalChatColors.current
    val uriHandler = LocalUriHandler.current
    val chevron by animateFloatAsState(if (expanded) 180f else 0f, label = "refsChevron")
    Column(
        modifier = modifier.fillMaxWidth().animateContentSize(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier
                .crayonPressable(
                    shape = PillRefShape,
                    background = colors.fieldBackground,
                    onClick = { expanded = !expanded },
                    shadow = false,
                    borderWidth = 0.dp,
                )
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(AppIcons.Globe, contentDescription = null, tint = colors.processText, modifier = Modifier.size(14.dp))
            Text(
                text = stringResource(R.string.search_references_count, sources.size),
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.5.sp),
                color = colors.processText,
            )
            Icon(
                imageVector = AppIcons.ChevronDown,
                contentDescription = stringResource(if (expanded) R.string.process_collapse else R.string.process_expand),
                tint = colors.processText,
                modifier = Modifier.size(14.dp).rotate(chevron),
            )
        }
        if (expanded) {
            Spacer(Modifier.size(3.dp))
            sources.forEach { source ->
                val canOpen = isWebSourceUrl(source.url)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .crayonPressable(
                            shape = RowRefShape,
                            background = colors.card.copy(alpha = 0.7f),
                            onClick = { runCatching { uriHandler.openUri(source.url) } },
                            shadow = false,
                            borderWidth = 0.dp,
                            enabled = canOpen,
                        )
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                ) {
                    Text(
                        text = buildAnnotatedString {
                            withStyle(SpanStyle(color = colors.sayText, fontSize = 11.5.sp)) {
                                append("[${source.index}] ")
                            }
                            append(source.title)
                        },
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = source.url,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
                        color = colors.processText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(
                modifier = Modifier
                    .padding(top = 2.dp)
                    .dashedBorder(AllRefShape, colors.processText, width = 1.5.dp)
                    .crayonPressable(
                        shape = AllRefShape,
                        background = Color.Transparent,
                        onClick = { onOpenSources(sources) },
                        shadow = false,
                        borderWidth = 0.dp,
                    )
                    .padding(horizontal = 9.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(AppIcons.Search, contentDescription = null, tint = colors.processText, modifier = Modifier.size(12.dp))
                Text(
                    text = stringResource(R.string.search_results),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp),
                    color = colors.processText,
                )
            }
        }
    }
}

internal fun isWebSourceUrl(url: String): Boolean = runCatching {
    val uri = URI(url)
    (uri.scheme.equals("http", ignoreCase = true) || uri.scheme.equals("https", ignoreCase = true)) &&
        !uri.host.isNullOrBlank() && uri.rawUserInfo == null
}.getOrDefault(false)
