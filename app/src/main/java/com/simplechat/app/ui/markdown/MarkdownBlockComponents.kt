package com.simplechat.app.ui.markdown

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.mikepenz.markdown.annotator.AnnotatorSettings
import com.mikepenz.markdown.annotator.annotatorSettings
import com.mikepenz.markdown.annotator.buildMarkdownAnnotatedString
import com.mikepenz.markdown.compose.LocalMarkdownColors
import com.mikepenz.markdown.compose.LocalMarkdownDimens
import com.mikepenz.markdown.compose.LocalMarkdownExtendedSpans
import com.mikepenz.markdown.compose.LocalMarkdownInlineContent
import com.mikepenz.markdown.compose.components.MarkdownComponent
import com.mikepenz.markdown.compose.components.MarkdownComponentModel
import com.mikepenz.markdown.compose.components.MarkdownComponents
import com.mikepenz.markdown.compose.components.markdownComponents
import com.mikepenz.markdown.compose.elements.MarkdownBulletList
import com.mikepenz.markdown.compose.elements.MarkdownHeader
import com.mikepenz.markdown.compose.elements.MarkdownOrderedList
import com.mikepenz.markdown.compose.elements.MarkdownParagraph
import com.mikepenz.markdown.compose.elements.listDepth
import com.mikepenz.markdown.compose.elements.material.MarkdownBasicText
import com.mikepenz.markdown.compose.extendedspans.ExtendedSpans
import com.mikepenz.markdown.compose.extendedspans.drawBehind
import com.mikepenz.markdown.model.DefaultMarkdownInlineContent
import com.mikepenz.markdown.model.MarkdownDimens
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.MarkMessageBlock
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.MarkdownMarkerStyle
import kotlin.math.ceil
import org.intellij.markdown.IElementType
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.ast.getTextInNode

private val DefaultMarkdownComponents: MarkdownComponents by lazy { markdownComponents() }

@Composable
private fun UnderlinedHeading(content: @Composable () -> Unit) {
    val ink = MaterialTheme.colorScheme.primary
    Box(Modifier.drawBehind {
        val y = size.height - 1.dp.toPx()
        val w = minOf(size.width, 124.dp.toPx())
        drawLine(ink.copy(alpha = .57f), Offset(0f, y), Offset(w, y - 1.dp.toPx()), 2.8.dp.toPx(), StrokeCap.Round)
        drawLine(ink.copy(alpha = .35f), Offset(w * .06f, y - 2.dp.toPx()), Offset(w * .81f, y), 1.5.dp.toPx(), StrokeCap.Round)
    }) { content() }
}

// 保留原有的嵌套引用、链接、公式和选字处理，只替换左边那一笔。
private val journalQuote: MarkdownComponent = { model ->
    val base = LocalMarkdownDimens.current
    val dims = remember(base) { object : MarkdownDimens by base { override val blockQuoteThickness = 0.dp } }
    val ink = MaterialTheme.colorScheme.primary
    CompositionLocalProvider(LocalMarkdownDimens provides dims) {
        Box(Modifier.drawBehind {
            val x = 3.dp.toPx()
            val pad = minOf(size.height * .15f, 5.dp.toPx())
            drawLine(ink.copy(alpha = .65f), Offset(x, pad), Offset(x * .68f, size.height - pad), x, StrokeCap.Round)
            drawLine(ink.copy(alpha = .28f), Offset(x * 1.75f, pad), Offset(x, size.height * .77f), x * .48f, StrokeCap.Round)
        }) { DefaultMarkdownComponents.blockQuote(model) }
    }
}

private fun buildMarkdownComponents(hasFormulas: Boolean, streamingTail: Boolean): MarkdownComponents =
    if (!hasFormulas) {
        markdownComponents(
            heading1 = { model -> UnderlinedHeading { DefaultMarkdownComponents.heading1(model) } },
            setextHeading1 = { model -> UnderlinedHeading { DefaultMarkdownComponents.setextHeading1(model) } },
            blockQuote = journalQuote,
            codeFence = { model -> CollapsibleCodeFence(model, streamingTail) },
            codeBlock = messageCodeBlock,
            table = scrollableTable,
            unorderedList = bulletList,
            orderedList = orderedList,
            checkbox = taskCheckbox,
        )
    } else {
        markdownComponents(
            text = { model ->
                ConstrainedInlineFormulas(nodeContent = model.content, node = model.node) {
                    DefaultMarkdownComponents.text(model)
                }
            },
            paragraph = { (content, node, typography) ->
                ConstrainedInlineFormulas(nodeContent = content, node = node) {
                    MarkdownParagraph(content, node, style = typography.paragraph.fittingInlineFormulas(content, node))
                }
            },
            blockQuote = journalQuote,
            heading1 = { model -> UnderlinedHeading { model.headingWithFormulas(model.typography.h1) } },
            heading2 = { it.headingWithFormulas(it.typography.h2) },
            heading3 = { it.headingWithFormulas(it.typography.h3) },
            heading4 = { it.headingWithFormulas(it.typography.h4) },
            heading5 = { it.headingWithFormulas(it.typography.h5) },
            heading6 = { it.headingWithFormulas(it.typography.h6) },
            setextHeading1 = { model -> UnderlinedHeading { model.headingWithFormulas(model.typography.h1, MarkdownTokenTypes.SETEXT_CONTENT) } },
            setextHeading2 = { it.headingWithFormulas(it.typography.h2, MarkdownTokenTypes.SETEXT_CONTENT) },
            codeFence = { model -> CollapsibleCodeFence(model, streamingTail) },
            codeBlock = messageCodeBlock,
            table = scrollableTable,
            unorderedList = bulletList,
            orderedList = orderedList,
            checkbox = taskCheckbox,
        )
    }

internal val LocalFenceContinuation = compositionLocalOf<String?> { null }

internal val PlainComponentsSettled: MarkdownComponents by lazy { buildMarkdownComponents(hasFormulas = false, streamingTail = false) }
internal val PlainComponentsStreaming: MarkdownComponents by lazy { buildMarkdownComponents(hasFormulas = false, streamingTail = true) }
internal val FormulaComponentsSettled: MarkdownComponents by lazy { buildMarkdownComponents(hasFormulas = true, streamingTail = false) }
internal val FormulaComponentsStreaming: MarkdownComponents by lazy { buildMarkdownComponents(hasFormulas = true, streamingTail = true) }

internal fun emphasizedFormulaTokens(
    content: String,
    node: ASTNode,
    formulas: Map<Char, String>,
): Set<Char> {
    if (formulas.isEmpty()) return emptySet()
    var result: MutableSet<Char>? = null
    fun visit(current: ASTNode, inStrong: Boolean) {
        val strong = inStrong || current.type == MarkdownElementTypes.STRONG
        if (strong && current.type == MarkdownTokenTypes.TEXT) {
            val raw = current.getTextInNode(content)
            for (index in raw.indices) {
                val ch = raw[index]
                if (ch in formulas) {
                    if (result == null) result = LinkedHashSet()
                    result.add(ch)
                }
            }
            return
        }
        for (child in current.children) {
            visit(child, strong)
        }
    }
    visit(node, inStrong = false)
    return result ?: emptySet()
}

@Composable
private fun MarkdownComponentModel.headingWithFormulas(
    style: TextStyle,
    contentType: IElementType = MarkdownTokenTypes.ATX_CONTENT,
) {
    ConstrainedInlineFormulas(nodeContent = content, node = node) {
        MarkdownHeader(content, node, style.fittingInlineFormulas(content, node), contentType)
    }
}

@Composable
private fun TextStyle.fittingInlineFormulas(content: String, node: ASTNode): TextStyle {
    val entries = LocalMarkdownInlineContent.current.inlineContent
    if (entries.isEmpty()) return this
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer(cacheSize = 1)
    return remember(this, content, node, entries, density, measurer) {
        val source = node.getTextInNode(content)
        val tallest = entries.maxOf { (id, inline) ->
            if (id in source) with(density) { ceil(inline.placeholder.height.toPx()) } else 0f
        }
        if (tallest == 0f) return@remember this
        // Android reuses the first line's metrics when a paragraph has explicit leading.
        // Let taller placeholders set their own line's ascent and descent after wrapping.
        val natural = copy(lineHeight = TextUnit.Unspecified)
        if (tallest > measurer.measure(" ", style = natural).size.height) natural else this
    }
}

private val InlineFormulaSafeIndentMargin = 120.dp

@Composable
private fun ConstrainedInlineFormulas(
    fadeColor: Color = LocalFormulaFadeColor.current ?: MaterialTheme.colorScheme.surface,
    nodeContent: String? = null,
    node: ASTNode? = null,
    knownSafeMaxWidthPx: Float? = null,
    content: @Composable () -> Unit,
) {
    val current = LocalMarkdownInlineContent.current
    val entries = current.inlineContent
    if (entries.isEmpty()) {
        content()
        return
    }
    val answerTokens = LocalAnswerFormulaTokens.current
    val density = LocalDensity.current
    val containerWidthPx = LocalInlineFormulaContainerWidthPx.current
    val needsSubcompose = remember(entries, answerTokens, density, nodeContent, node, knownSafeMaxWidthPx, containerWidthPx) {
        val source = if (nodeContent != null && node != null) node.getTextInNode(nodeContent) else null
        var anyFormulaInNode = false
        var hasAnswer = false
        var widestPx = 0f
        for ((key, inline) in entries) {
            if (key == StreamingCursorInlineId) continue
            if (source != null && key !in source) continue
            anyFormulaInNode = true
            if (answerTokens.isNotEmpty() && key.singleOrNull() in answerTokens) {
                hasAnswer = true
                break
            }
            val w = with(density) { inline.placeholder.width.toPx() }
            if (w > widestPx) widestPx = w
        }
        if (!anyFormulaInNode) {
            false
        } else if (hasAnswer) {
            true
        } else {
            val safeWidthPx = knownSafeMaxWidthPx ?: minOf(
                containerWidthPx - with(density) { InlineFormulaSafeIndentMargin.toPx() },
                containerWidthPx * 0.65f,
            )
            !safeWidthPx.isFinite() || safeWidthPx <= 0f || widestPx > safeWidthPx
        }
    }
    if (!needsSubcompose) {
        content()
        return
    }
    BoxWithConstraints {
        val maxWidthPx = if (constraints.hasBoundedWidth) constraints.maxWidth.toFloat() else Float.POSITIVE_INFINITY
        val constrained = remember(entries, maxWidthPx, density, fadeColor, answerTokens) {
            constrainInlineFormulaMap(entries, maxWidthPx, density, fadeColor, answerTokens)
        }
        if (constrained === entries) {
            content()
        } else {
            val constrainedInline = remember(constrained) { DefaultMarkdownInlineContent(constrained) }
            Box(Modifier.clipToBounds()) {
                CompositionLocalProvider(LocalMarkdownInlineContent provides constrainedInline) {
                    content()
                }
            }
        }
    }
}

/**
 * 表格：包一层横向滚动。
 *
 * 库的表格按内容自然宽度排版，列多或单元格文字长时会超出屏幕被截断，
 * 窄屏尤其明显。包一层 `horizontalScroll` 之后表格按自然宽度布局、由手势
 * 横向查看，不再截断。
 *
 * `horizontalScroll` 会把子项的宽度约束放开，表格才拿得到"自然宽度" ——
 * 外面不能再套一层会收缩宽度的容器。
 *
 * ### ⚠️ 单元格必须允许换行且接通 `ExtendedSpans`
 *
 * 1. 库的 `MarkdownTableHeader` / `MarkdownTableRow` 默认 `maxLines = 1` +
 *    `TextOverflow.Ellipsis`：超出的文字会被"…"吞掉，横滚也救不回来，所以表头与表体都传
 *    `maxLines = Int.MAX_VALUE` 让长文本在列内自动换行。
 * 2. 库内部的 `MarkdownTableBasicText` 直接调 `MarkdownBasicText`，漏掉了
 *    `LocalMarkdownExtendedSpans` —— 导致表格里的行内代码回退成铺满整行行框的直角色块、
 *    跨行时上下粘连，引用角标也会退化成普通链接。这里按单元格独立挂上 `ExtendedSpans`。
 */
private val scrollableTable: MarkdownComponent = { model ->
    MarkMessageBlock()
    val content = remember(model.content) { model.content.replace(TableCellBreak, '\n') }
    val settings = annotatorSettings()
    JournalMarkdownTable(model) { cell, style, availableWidthPx ->
        ConstrainedInlineFormulas(
            fadeColor = LocalMarkdownColors.current.tableBackground,
            nodeContent = content,
            node = cell,
            knownSafeMaxWidthPx = availableWidthPx,
        ) {
            TableCellText(content, cell, style.fittingInlineFormulas(content, cell), settings)
        }
    }
}

@Composable
private fun TableCellText(
    content: String,
    cell: ASTNode,
    style: TextStyle,
    annotatorSettings: AnnotatorSettings,
) {
    val baseColor = LocalMarkdownColors.current.text
    val inlineContent = LocalMarkdownInlineContent.current.inlineContent
    val extendedSpans = LocalMarkdownExtendedSpans.current.extendedSpans?.invoke()
    val styledText = remember(
        content,
        cell,
        style,
        annotatorSettings.linkTextSpanStyle,
        annotatorSettings.codeSpanStyle,
        annotatorSettings.annotator,
        annotatorSettings.referenceLinkHandler,
        annotatorSettings.linkInteractionListener,
    ) {
        buildAnnotatedString {
            pushStyle(style.toSpanStyle())
            buildMarkdownAnnotatedString(
                content = content,
                node = cell,
                annotatorSettings = annotatorSettings,
            )
            pop()
        }
    }
    val extended = if (extendedSpans != null) {
        remember(styledText, extendedSpans) { extendedSpans.extend(styledText) }
    } else {
        styledText
    }
    val hasLinks = remember(styledText) {
        styledText.getLinkAnnotations(0, styledText.length).isNotEmpty()
    }
    val textModifier = Modifier.fillMaxWidth()
        .let { if (extendedSpans != null) it.drawBehind(extendedSpans) else it }
        .let { if (hasLinks) it.semantics(mergeDescendants = true) {} else it }
    MarkdownBasicText(
        text = extended,
        modifier = textModifier,
        style = style,
        maxLines = Int.MAX_VALUE,
        overflow = TextOverflow.Clip,
        inlineContent = inlineContent,
        onTextLayout = { result ->
            extendedSpans?.onTextLayout(result, baseColor)
        },
    )
}

/**
 * 列表符号列宽：无序圆点、有序序号、任务复选框**共用同一列宽**。
 *
 * 三种标记的自然宽度差很多（`•` 窄、`1.` 宽、复选框更宽），
 * 不定宽的话正文左边界会各不相同 —— 看着就是"列表没对齐"。
 */
private val MarkerColumnWidth = 20.dp

/** 符号相对正文首行的垂直补偿：`•` 与序号的字面中心比汉字中心高。 */
private val MarkerTopOffset = 2.dp

private val bulletList: MarkdownComponent = { model ->
    MarkdownBulletList(
        content = model.content,
        node = model.node,
        style = MarkdownMarkerStyle,
        depth = model.listDepth,
        markerModifier = { Modifier.width(MarkerColumnWidth).padding(top = MarkerTopOffset) },
        listModifier = { Modifier },
    )
}

private val orderedList: MarkdownComponent = { model ->
    MarkdownOrderedList(
        content = model.content,
        node = model.node,
        style = MarkdownMarkerStyle,
        depth = model.listDepth,
        markerModifier = { Modifier.widthIn(min = MarkerColumnWidth).padding(top = MarkerTopOffset) },
        listModifier = { Modifier },
    )
}

/**
 * 任务列表的复选框：自绘方框。
 *
 * 库的默认指示器是**等宽字体的文字** `[ ]` / `[x]` —— 与正文混排时像代码、不像勾选。
 * 这里画一个真正的方框：未勾选只有描边，勾选填主色并打勾。
 *
 * 宽度与垂直位置由上面的 `markerModifier` 统一给定，这里只画方框本身。
 */
private val taskCheckbox: MarkdownComponent = { model ->
    TaskCheckBox(checked = fenceTextOf(model).trim().contains('x', ignoreCase = true))
}

@Composable
private fun TaskCheckBox(checked: Boolean) {
    val colors = LocalChatColors.current
    val accent = MaterialTheme.colorScheme.primary
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            // 与正文首行**光学居中**：15dp 的方框是顶对齐塞进行框里的，
            // 而汉字的视觉中心比行框顶低 —— 实测差 3dp（density 3 下 9px）。
            .padding(top = 3.dp)
            .size(15.dp)
            .background(if (checked) accent else Color.Transparent, TaskBoxShape)
            .border(1.5.dp, if (checked) accent else colors.divider, TaskBoxShape),
    ) {
        if (checked) {
            Icon(
                imageVector = AppIcons.Check, contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(12.dp),
            )
        }
    }
}

private val TaskBoxShape = RoundedCornerShape(4.dp)
