package com.simplechat.app.ui.chat

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.text.HtmlCompat
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.ApplyDialogSystemBars
import com.simplechat.app.ui.common.DashedDivider
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.SegmentedSwitch
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftLineWidth
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.solidEdge
import com.simplechat.app.ui.markdown.SharedGfmFlavour
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.intellij.markdown.html.HtmlGenerator
import org.intellij.markdown.parser.MarkdownParser

/** 聊天和教学共用同一组图标和操作名称。教学只传入本地高亮回调。 */
internal enum class TextBookmarkAction(
    @StringRes private val label: Int,
    @StringRes val shortLabel: Int,
    val icon: ImageVector,
) {
    CLIP(R.string.focus_clip_title, R.string.bookmark_action_clip, AppIcons.NotePen),
    REMEMBER(R.string.focus_remember, R.string.bookmark_action_remember, AppIcons.Brain),
    DRAW(R.string.image_chat_use_text, R.string.bookmark_action_draw, AppIcons.StackedImages);

    fun action(context: Context, onClick: () -> Unit) = MessageAction(
        label = context.getString(label),
        shortLabel = context.getString(shortLabel),
        icon = icon,
        onClick = onClick,
    )
}

/** 长按纸片书签里的一条。点了先收起书签再执行。 */
class MessageAction(
    val label: String,
    val icon: ImageVector,
    val destructive: Boolean = false,
    val shortLabel: String = label,
    val onClick: () -> Unit,
)

/**
 * 全屏复制 / 自由选词浮层：点击气泡下方「复制」图标后直接全屏展开，
 * 支持一键「复制全部」或在手账纸面上自由拖选任意词语、句子或 Markdown 源码。
 */
@Composable
internal fun SelectTextDialog(
    text: String,
    source: String,
    onDismiss: () -> Unit,
    onCopyAll: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val colors = LocalChatColors.current
    var showSource by rememberSaveable { mutableStateOf(false) }
    val plain by produceState<String?>(null, text) {
        value = withContext(Dispatchers.Default) {
            val tree = MarkdownParser(SharedGfmFlavour).buildMarkdownTreeFromString(text)
            val html = HtmlGenerator(text, tree, SharedGfmFlavour).generateHtml()
            HtmlCompat.fromHtml(html, HtmlCompat.FROM_HTML_MODE_COMPACT).toString().trimEnd('\n')
        }
    }
    val displayed = if (showSource) source else plain
    val sourceLabel = stringResource(R.string.chat_select_source)
    val plainLabel = stringResource(R.string.chat_select_plain)
    val copyAllLabel = stringResource(R.string.bookmark_copy_all)
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        ApplyDialogSystemBars()
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = colors.pageBackground,
            contentColor = MaterialTheme.colorScheme.onBackground,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .paper(colors.pageBackground)
                    .safeDrawingPadding(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    modifier = Modifier
                        .widthIn(max = 760.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconCircleButton(
                        icon = AppIcons.Close,
                        contentDescription = stringResource(R.string.action_close),
                        onClick = onDismiss,
                        size = 44.dp,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.bookmark_select_copy_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .semantics { heading() },
                    )
                    Spacer(Modifier.width(8.dp))
                    val ready = displayed != null
                    Row(
                        modifier = Modifier
                            .heightIn(min = 40.dp)
                            .crayonPressable(
                                shape = SketchShapes.Chip,
                                background = if (ready) primary else colors.fieldBackground,
                                borderWidth = SoftLineWidth,
                                borderColor = if (ready) colors.solidEdge(primary, LocalIsDarkTheme.current) else colors.outline,
                                shadow = ready,
                                shadowX = 2.dp,
                                shadowY = 3.dp,
                                seed = 23,
                                enabled = ready,
                                onClickLabel = copyAllLabel,
                                onClick = {
                                    displayed?.let { copied ->
                                        if (onCopyAll != null) onCopyAll(copied) else copyToClipboard(context, copied)
                                    }
                                    onDismiss()
                                },
                            )
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = AppIcons.Copy,
                            contentDescription = null,
                            tint = if (ready) onPrimary else colors.placeholder,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = copyAllLabel,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (ready) onPrimary else colors.placeholder,
                            maxLines = 1,
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .widthIn(max = 760.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    SegmentedSwitch(
                        options = listOf(false, true),
                        selected = showSource,
                        onSelect = { showSource = it },
                        label = { if (it) sourceLabel else plainLabel },
                    )
                }

                DashedDivider(
                    modifier = Modifier
                        .widthIn(max = 760.dp)
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    color = colors.outline,
                    width = 1.dp,
                )

                Box(
                    modifier = Modifier
                        .widthIn(max = 760.dp)
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                ) {
                    if (displayed == null) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    } else {
                        SelectionContainer {
                            Text(
                                text = displayed,
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    fontSize = 16.sp,
                                    lineHeight = 26.sp,
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
    }
}
