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
import androidx.compose.runtime.key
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
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.theme.LocalChatColors
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal const val InlineSourceCap = 6

/** 展开内联来源时最多直接挂载 [cap] 条，超出后由完整来源面板承载。 */
internal fun inlineReferenceSources(
    sources: List<SourceRef>,
    hasOpenAll: Boolean,
    cap: Int = InlineSourceCap,
): Pair<List<SourceRef>, Boolean> {
    val hasOverflow = hasOpenAll && sources.size > cap
    return (if (hasOverflow) sources.take(cap) else sources) to hasOverflow
}

/** demo `.rpill` / `.rrow` / `.rall` 的手绘圆角。 */
private val PillRefShape = SketchShape(12.dp to 12.dp, 14.dp to 14.dp, 11.dp to 11.dp, 13.dp to 13.dp)
private val RowRefShape = SketchShape(10.dp to 10.dp, 12.dp to 12.dp, 9.dp to 9.dp, 13.dp to 13.dp)
private val AllRefShape = SketchShape(11.dp to 11.dp, 13.dp to 13.dp, 10.dp to 10.dp, 12.dp to 12.dp)

/**
 * 正文下方的参考来源条（demo `.refs`）：收起是一个浅底胶囊「地球 参考来源（N篇网页）⌄」，
 * 展开是一串「[n] 标题 / 网址」的半透明小卡，最后一个虚线框打开完整来源面板。
 */
@Composable
internal fun ReferenceSources(
    sources: List<SourceRef>,
    onOpenSources: (List<SourceRef>) -> Unit,
    modifier: Modifier = Modifier,
    onFoldToggle: () -> Unit = {},
    onOpenAll: ((List<SourceRef>) -> Unit)? = null,
) {
    if (sources.isEmpty()) return
    var expanded by rememberSaveable { mutableStateOf(false) }
    val colors = LocalChatColors.current
    val uriHandler = LocalUriHandler.current
    val motion = rememberMotionEnabled()
    val chevron by animateFloatAsState(if (expanded) 180f else 0f, label = "refsChevron")
    val chevronAngle = if (motion) chevron else if (expanded) 180f else 0f
    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(if (motion) Modifier.animateContentSize() else Modifier),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier
                .crayonPressable(
                    shape = PillRefShape,
                    background = colors.fieldBackground,
                    onClick = {
                        expanded = !expanded
                        onFoldToggle()
                    },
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
                modifier = Modifier.size(14.dp).rotate(chevronAngle),
            )
        }
        if (expanded) {
            val (visibleSources, hasOverflow) = inlineReferenceSources(sources, hasOpenAll = onOpenAll != null)
            Spacer(Modifier.size(3.dp))
            visibleSources.forEach { source ->
                key(source.index, source.url) {
                    val openUrl = normalizeWebSourceUrl(source.url)
                    val canOpen = openUrl != null
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .crayonPressable(
                                shape = RowRefShape,
                                background = colors.card.copy(alpha = 0.7f),
                                onClick = { if (openUrl != null) runCatching { uriHandler.openUri(openUrl) } },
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
            }
            Row(
                modifier = Modifier
                    .padding(top = 2.dp)
                    .dashedBorder(AllRefShape, colors.processText, width = 1.5.dp)
                    .crayonPressable(
                        shape = AllRefShape,
                        background = Color.Transparent,
                        onClick = {
                            if (hasOverflow) onOpenAll?.invoke(sources) else onOpenSources(sources)
                        },
                        shadow = false,
                        borderWidth = 0.dp,
                    )
                    .padding(horizontal = 9.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(AppIcons.Search, contentDescription = null, tint = colors.processText, modifier = Modifier.size(12.dp))
                Text(
                    text = if (hasOverflow) {
                        stringResource(R.string.search_view_all_pages, sources.size)
                    } else {
                        stringResource(R.string.search_results)
                    },
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp),
                    color = colors.processText,
                )
            }
        }
    }
}

private val WebSchemePrefix = Regex("""^https?://[^/?#\\]""", RegexOption.IGNORE_CASE)
private val NormalizedUrlCache = BoundedLruCache<String, String?>(512)

internal fun normalizeWebSourceUrl(url: String): String? = NormalizedUrlCache.getOrPut(url) {
    val trimmed = url.trim()
    if (!WebSchemePrefix.containsMatchIn(trimmed)) return@getOrPut null
    if (trimmed.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return@getOrPut null
    val authority = trimmed.substringAfter("://").takeWhile { it !in "/?#" }
    if ('@' in authority) return@getOrPut null
    val parsed = trimmed.toHttpUrlOrNull() ?: return@getOrPut null
    if (!parsed.scheme.equals("http", ignoreCase = true) && !parsed.scheme.equals("https", ignoreCase = true)) {
        return@getOrPut null
    }
    if (parsed.host.isBlank() || parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return@getOrPut null
    parsed.toString()
}

internal fun isWebSourceUrl(url: String): Boolean = normalizeWebSourceUrl(url) != null
