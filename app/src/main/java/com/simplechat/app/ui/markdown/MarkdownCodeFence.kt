package com.simplechat.app.ui.markdown

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mikepenz.markdown.compose.LocalMarkdownTypography
import com.mikepenz.markdown.compose.components.MarkdownComponent
import com.mikepenz.markdown.compose.components.MarkdownComponentModel
import com.mikepenz.markdown.compose.elements.highlightedCodeBlock
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.MarkMessageBlock
import com.simplechat.app.ui.common.SoftShape
import com.simplechat.app.ui.theme.LocalChatColors
import kotlinx.coroutines.delay

// ══════════════════════════════════════════════════════════
//  代码块：语言标签 + 复制 + 超长折叠
// ══════════════════════════════════════════════════════════

/** 超过这个行数就收起来，避免一段代码吃掉整屏。 */
internal const val CollapseLineThreshold = 20

/** 收起时代码区保留的高度（约 12 行等宽文字）。 */
private val CollapsedCodeHeight = 300.dp

internal val messageCodeBlock: MarkdownComponent = { model ->
    MarkMessageBlock()
    highlightedCodeBlock(model)
}

@Composable
internal fun CollapsibleCodeFence(model: MarkdownComponentModel, streamingTail: Boolean) {
    MarkMessageBlock()
    val continuation = LocalFenceContinuation.current
    val fence = remember(model.content, model.node, continuation) {
        FenceSource(continuation ?: model.content, model.node, continued = continuation != null)
    }
    if (fence.language.equals("mermaid", ignoreCase = true) && (fence.closed || !streamingTail)) {
        val diagram = remember(fence) { fence.fullSource().trim() }
        MermaidBlock(code = diagram, modifier = Modifier.fillMaxWidth())
    } else {
        CodeFenceCard(model, fence, streaming = streamingTail && !fence.closed)
    }
}

@Composable
private fun CodeFenceCard(model: MarkdownComponentModel, fence: FenceSource, streaming: Boolean = false) {
    val lineCount = fence.lineCount
    val collapsible = lineCount > CollapseLineThreshold
    var expanded by remember(model.node.startOffset) { mutableStateOf(false) }
    var previewOpen by remember(model.node.startOffset) { mutableStateOf(false) }
    var wrapLines by remember(model.node.startOffset) { mutableStateOf(false) }
    var reading by remember(model.node.startOffset) { mutableStateOf(false) }
    val previewable = ArtifactSandbox.isPreviewableLanguage(fence.language) && (fence.closed || !streaming)

    if (reading) {
        Dialog(onDismissRequest = { reading = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Column(Modifier.fillMaxSize().background(LocalChatColors.current.fieldBackground)) {
                CodeHeader(fence.language.orEmpty(), fence::fullSource, lineCount)
                FlowRow {
                    TextButton(onClick = { wrapLines = !wrapLines }) {
                        Text(stringResource(if (wrapLines) R.string.code_disable_wrap else R.string.code_enable_wrap))
                    }
                    TextButton(onClick = { reading = false }) { Text(stringResource(R.string.action_close)) }
                }
                val source = remember(fence) { fence.fullSource() }
                SelectionContainer(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    CodeFenceText(source, fence.language, LocalMarkdownTypography.current.code, wrapLines = wrapLines, showNumbers = false)
                }
            }
        }
    }
    if (previewOpen) {
        ArtifactSandboxDialog(
            source = remember(fence) { fence.fullSource() },
            language = fence.language.orEmpty().ifBlank { "html" },
            onDismiss = { previewOpen = false },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            // ⚠️ 不用 `clip`：代码块展开后可能很长，带裁剪的图形层会让下半部分点不动（§31）
            .background(LocalChatColors.current.fieldBackground, SoftShape),
    ) {
        CodeHeader(
            language = fence.language.orEmpty(),
            code = fence::fullSource,
            lineCount = lineCount,
            onPreview = if (previewable) ({ previewOpen = true }) else null,
        )

        if (collapsible && expanded) {
            FlowRow {
                TextButton(onClick = { expanded = false }) { Text(stringResource(R.string.md_collapse)) }
                TextButton(onClick = { wrapLines = !wrapLines }) {
                    Text(stringResource(if (wrapLines) R.string.code_disable_wrap else R.string.code_enable_wrap))
                }
                TextButton(onClick = { reading = true }) { Text(stringResource(R.string.code_fullscreen)) }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (collapsible && !expanded) Modifier.heightIn(max = CollapsedCodeHeight)
                    else Modifier,
                )
                .clipToBounds(),
        ) {
            val shown = remember(fence, expanded) { fence.display(collapsible && !expanded) }
            CodeFenceText(
                shown = shown,
                language = fence.language,
                style = LocalMarkdownTypography.current.code,
                streaming = streaming,
                wrapLines = expanded && wrapLines,
            )
            if (collapsible && !expanded) {
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(32.dp).background(
                    Brush.verticalGradient(listOf(Color.Transparent, LocalChatColors.current.fieldBackground)),
                ))
            }
        }

        if (collapsible) {
            CodeExpandToggle(
                lineCount = lineCount,
                expanded = expanded,
                onToggle = { expanded = !expanded },
            )
        }
    }
}

/**
 * 从 AST 节点切出这一段围栏代码。
 *
 * 节点偏移是相对**整篇文档**的，所以用 `content.substring(...)` 一定对；
 * 各种偏移越界都钳一下（数据异常时宁可退化成空，也不要崩在渲染里）。
 */
internal fun fenceTextOf(model: MarkdownComponentModel): String {
    val text = model.content
    val start = model.node.startOffset.coerceIn(0, text.length)
    val end = model.node.endOffset.coerceIn(start, text.length)
    return text.substring(start, end)
}

/** 语言标签 + 行数（左），预览画板（HTML/SVG 可选）+ 复制（右）。 */
@Composable
private fun CodeHeader(
    language: String,
    code: () -> String,
    lineCount: Int,
    onPreview: (() -> Unit)? = null,
) {
    val colors = LocalChatColors.current
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }

    // 1.5 秒后把「已复制」恢复成复制图标，避免一直挂着一个完成态
    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 6.dp, top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = language.ifBlank { stringResource(R.string.md_code_label) },
            style = MaterialTheme.typography.labelSmall,
            color = colors.processText,
            maxLines = 1,
        )
        // 行数**总是**显示 —— 它同时是"这段有多长"和"折叠了多少"的答案
        Text(
            text = stringResource(R.string.md_line_count, lineCount),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier
                .weight(1f)
                .padding(start = 4.dp),
        )
        if (onPreview != null) {
            ArtifactPreviewChip(
                onClick = onPreview,
                modifier = Modifier.padding(end = 4.dp),
            )
        }
        IconCircleButton(
            icon = if (copied) AppIcons.Check else AppIcons.Copy,
            contentDescription = stringResource(if (copied) R.string.md_copied else R.string.md_copy_code),
            onClick = {
                copyToClipboard(context, code())
                copied = true
            },
            size = 28.dp,
            iconSize = 14.dp,
            tint = if (copied) MaterialTheme.colorScheme.primary else colors.processText,
        )
    }
}

/** 「展开全部」/「收起」。行数在顶栏里已经写着了，这里只在展开时留个"收起来"的出口。 */
@Composable
private fun CodeExpandToggle(
    lineCount: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val colors = LocalChatColors.current

    Spacer(Modifier.size(6.dp))
    Text(
        text = if (expanded) stringResource(R.string.md_collapse) else stringResource(R.string.md_expand_all, lineCount),
        style = MaterialTheme.typography.labelMedium,
        color = colors.processText,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(vertical = 8.dp),
    )
}

/** 复制到系统剪贴板。用平台 API —— Compose 的剪贴板封装近年改过两轮签名。 */
private fun copyToClipboard(context: Context, text: String) {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    manager.setPrimaryClip(ClipData.newPlainText("code", text))
}
