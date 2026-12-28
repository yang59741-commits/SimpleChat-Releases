package com.simplechat.app.ui.markdown

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State as ComposeState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mikepenz.markdown.annotator.AnnotatorSettings
import com.mikepenz.markdown.annotator.annotatorSettings
import com.mikepenz.markdown.annotator.buildMarkdownAnnotatedString
import com.mikepenz.markdown.compose.extendedspans.ExtendedSpans
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownColor
import com.mikepenz.markdown.m3.markdownTypography
import com.mikepenz.markdown.model.DefaultMarkdownAnimation
import com.mikepenz.markdown.model.DefaultMarkdownExtendedSpans
import com.mikepenz.markdown.model.DefaultMarkdownInlineContent
import com.mikepenz.markdown.model.MarkdownAnimations
import com.mikepenz.markdown.model.MarkdownColors
import com.mikepenz.markdown.model.MarkdownExtendedSpans
import com.mikepenz.markdown.model.MarkdownInlineContent
import com.mikepenz.markdown.model.MarkdownPadding
import com.mikepenz.markdown.model.MarkdownTypography
import com.mikepenz.markdown.model.ReferenceLinkHandlerImpl
import com.mikepenz.markdown.model.State
import com.mikepenz.markdown.model.markdownAnimations
import com.mikepenz.markdown.model.markdownAnnotator
import com.mikepenz.markdown.model.markdownPadding
import com.mikepenz.markdown.model.parseMarkdown
import com.simplechat.app.data.LocaleHelper
import com.simplechat.app.ui.common.QuillLoopMs
import com.simplechat.app.ui.common.QuillWritingCursor
import com.simplechat.app.ui.common.rememberLoopPhase
import com.simplechat.app.ui.common.rememberMessageLinePart
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.theme.CodeTextStyle
import com.simplechat.app.ui.theme.CrayonGrapeDark
import com.simplechat.app.ui.theme.CrayonGrapeLight
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import com.simplechat.app.ui.theme.MarkdownHeadingStyles
import com.simplechat.app.ui.theme.MarkdownInlineCodeStyle
import com.simplechat.app.ui.theme.MarkdownMarkerStyle
import com.simplechat.app.ui.theme.MarkdownTableStyle
import com.simplechat.app.ui.theme.SimpleChatTypography
import com.simplechat.app.ui.theme.markdownBodyStyle
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.getTextInNode

/**
 * AI 正文的 Markdown 渲染。
 *
 * ### 为什么改成实时渲染（原先是"流式纯文本 → 定稿才渲染"两阶段）
 *
 * 两阶段的问题是**版式会跳**：流式时纯文本、定稿后 markdown，
 * 两者的段落间距、对齐方式、标题字重都不一样，定稿那一瞬间整段内容重排。
 * 更要命的是纯文本里"空行"是实打实的一整行，而 markdown 的块间距只有几个 dp ——
 * 用户看到的就是"渲染完段落之间的空没了"。
 *
 * 现在两个阶段**用同一套渲染**，版式从头到尾一致，也就不存在跳变。
 *
 * ### 那性能怎么办（两道闸）
 *
 * **一、控股频率**：markdown 库每次内容变化都会重新解析整篇文档。这里的做法是
 * **匀速出字 + 帧对齐 + 按帧耗时自适应**（见 [rememberStreamPresentation]）——
 * 与官方 Chat Demo 的 `useThrottleMarkdownRender` 同一套思路：
 * 预算够就每帧提交，一帧被拖长了就按拖长的倍数冷却。
 * 定稿后不再节流（内容已经不动了）。
 *
 * **二、降单次量**：真正的大头是"每次提交都重解析**整篇**"。切块渲染
 * （见 [MarkdownTextBlocks]）之后，已完成的块文本不变 → Compose 跳过重组 →
 * 解析器不重解析，只有尾块随 token 变。解析量从 O(全文) 降到 O(尾块)。
 *
 * 两者叠加：频率决定"多久动一次"，分块决定"每次要做多少"。
 * 定稿前后**像素级一致**由"两阶段用同一套渲染"保证，不靠降级。
 */
@Composable
fun MarkdownText(
    content: String,
    modifier: Modifier = Modifier,
    streaming: Boolean = false,
    cursor: Boolean = streaming,
) {
    MarkdownBody(content, modifier, streaming, cursor, emptyMap(), completedProse = null)
}

@Composable
internal fun MarkdownBody(
    content: String,
    modifier: Modifier,
    streaming: Boolean,
    cursor: Boolean,
    formulas: Map<Char, String>,
    completedProse: MathPart.Prose?,
) {
    val answerTokens = remember(formulas) { formulas.filterValues(::isAnswerFormula).keys }
    // Keep the theme provider skippable as new tokens arrive. All blocks share its configuration.
    val render by rememberUpdatedState<@Composable (MarkdownAppearance) -> Unit> { appearance ->
        val revealed = if (streaming && !LocalStreamPresentation.current)
            rememberStreamPresentation(rememberUpdatedState(content), ::nextReveal) else content
        val normalizer = remember(streaming) { StreamingMarkdownNormalizer() }
        val blocks = remember(revealed, streaming, completedProse) {
            if (streaming) normalizer.blocks(revealed)
            else completedProse?.finalBlocks() ?: finalMarkdownBlocks(revealed)
        }
        val renderBlocks: @Composable (Modifier) -> Unit = { blocksModifier ->
            MarkdownTextBlocks(blocks, streaming, blocksModifier, MarkdownBlockColumnGap) { block, tail, blockModifier ->
                val display = remember(block, tail, cursor, answerTokens) {
                    if (tail && cursor) withStreamingCursor(block, answerTokens) else block
                }
                val hasStreamingCursor = tail && cursor && display !== block
                val prevFormulasRef = remember { arrayOf(BlockFormulas.Empty) }
                val blockFormulas = remember(block, formulas) {
                    val computed = formulasInBlock(block, formulas)
                    val prev = prevFormulasRef[0]
                    when {
                        computed.isEmpty() -> BlockFormulas.Empty
                        prev.map == computed -> prev
                        else -> BlockFormulas(computed)
                    }.also { prevFormulasRef[0] = it }
                }
                MarkdownBlockView(
                    text = display,
                    modifier = blockModifier,
                    streamingTail = tail,
                    hasStreamingCursor = hasStreamingCursor,
                    formulas = blockFormulas,
                    quillPhase = if (hasStreamingCursor && rememberMotionEnabled()) rememberLoopPhase(QuillLoopMs) else null,
                    appearance = appearance,
                )
            }
        }
        BoxWithConstraints(modifier) {
            val containerWidthPx = if (constraints.hasBoundedWidth) constraints.maxWidth.toFloat() else Float.POSITIVE_INFINITY
            CompositionLocalProvider(LocalInlineFormulaContainerWidthPx provides containerWidthPx) {
                renderBlocks(Modifier)
            }
        }
    }
    CompositionLocalProvider(LocalAnswerFormulaTokens provides answerTokens) {
        ProvideMarkdownAppearance { appearance -> render(appearance) }
    }
}

@Immutable
private data class BlockFormulas(val map: Map<Char, String>) {
    companion object {
        val Empty = BlockFormulas(emptyMap())
    }
}

internal val LocalAnswerFormulaTokens = compositionLocalOf<Set<Char>> { emptySet() }
internal val LocalInlineFormulaContainerWidthPx = compositionLocalOf { Float.POSITIVE_INFINITY }

internal fun formulasInBlock(text: String, formulas: Map<Char, String>): Map<Char, String> {
    if (formulas.isEmpty()) return emptyMap()
    var result: MutableMap<Char, String>? = null
    for (i in text.indices) {
        val token = text[i]
        if (token in '\uE000'..'\uF8FF') {
            formulas[token]?.let {
                if (result == null) result = LinkedHashMap()
                result[token] = it
            }
        }
    }
    return result ?: emptyMap()
}

private val EmptyMarkdownInlineContent: MarkdownInlineContent = DefaultMarkdownInlineContent(emptyMap())
private val StreamingNoOpAnimations: MarkdownAnimations = DefaultMarkdownAnimation { this }

private data class MarkdownAppearance(
    val colors: MarkdownColors,
    val padding: MarkdownPadding,
    val typography: MarkdownTypography,
    val linkStyles: TextLinkStyles,
    val defaultAnimations: MarkdownAnimations,
    val extendedSpans: MarkdownExtendedSpans,
)

internal val LocalReadingBodyStyle = compositionLocalOf<TextStyle?> { null }

@Composable
private fun ProvideMarkdownAppearance(content: @Composable (MarkdownAppearance) -> Unit) {
    val colors = LocalChatColors.current
    val scheme = MaterialTheme.colorScheme
    // 正文样式按语种分档（多语言 §4：中西文均左对齐，行高与断行分档）。
    // 两份样式都是常量，不产生分配；也不进参数 —— 参数变了就不会跳过重组。
    val defaultBodyStyle = LocalReadingBodyStyle.current ?: markdownBodyStyle(LocaleHelper.isCjkUi(LocalContext.current))

    // demo `.bub code{background:#e7dcc8}`：比气泡底深一档，在 AI 气泡里看得出来
    val codeBackground = colors.processBar
    val linkStyles = remember(colors.sayText) {
        TextLinkStyles(style = SpanStyle(color = colors.sayText, textDecoration = TextDecoration.Underline))
    }
    val markdownColors = markdownColor(
        text = scheme.onBackground,
        codeBackground = codeBackground,
        inlineCodeBackground = codeBackground,
        dividerColor = colors.divider,
        tableBackground = colors.card,
    )
    val padding = markdownPadding(block = MarkdownBlockGap)
    val typography = markdownTypography(
        h1 = MarkdownHeadingStyles[0],
        h2 = MarkdownHeadingStyles[1],
        h3 = MarkdownHeadingStyles[2],
        h4 = MarkdownHeadingStyles[3],
        h5 = MarkdownHeadingStyles[4],
        h6 = MarkdownHeadingStyles[5],
        // 正文与流式阶段用**同一个**样式，否则定稿瞬间字号会跳一下
        text = defaultBodyStyle,
        paragraph = defaultBodyStyle,
        quote = defaultBodyStyle,
        ordered = MarkdownMarkerStyle,
        bullet = MarkdownMarkerStyle,
        list = defaultBodyStyle,
        table = MarkdownTableStyle,
        code = CodeTextStyle,
        // 这两个曾经是 `XxxStyle.copy(fontSize = 15.sp)` —— 写死的字号
        // 不跟着全局基准走，改字号时必然漏掉。现在都从 Typography 派生。
        inlineCode = MarkdownInlineCodeStyle,
        alertTitle = SimpleChatTypography.titleSmall,
        textLink = linkStyles,
    )
    val defaultAnimations = markdownAnimations()
    val memoryAccent = if (LocalIsDarkTheme.current) CrayonGrapeDark else CrayonGrapeLight
    val citationInk = MaterialTheme.colorScheme.onSurfaceVariant
    val onWebCitation = LocalWebCitationPreview.current
    val extendedSpans = remember(citationInk, colors.processText, colors.sayText, memoryAccent, onWebCitation) {
        DefaultMarkdownExtendedSpans {
            // 渲染库在每个正文节点的 onTextLayout 分发这里的 painter，包括没有行内代码的纯文本。
            val part = rememberMessageLinePart()
            remember(citationInk, colors.processText, colors.sayText, memoryAccent, onWebCitation, part) {
                ExtendedSpans(
                    RoundedInlineCodePainter(onLineCount = part?.let { it::update }),
                    CitationSpanPainter(
                        foreground = citationInk,
                        onWebCitation = onWebCitation,
                        background = citationInk.copy(alpha = 0.10f),
                        memoryForeground = memoryAccent,
                        memoryBackground = memoryAccent.copy(alpha = 0.16f),
                        conversationForeground = colors.sayText,
                        conversationBackground = colors.sayText.copy(alpha = 0.16f),
                    ),
                )
            }
        }
    }
    val appearance = remember(markdownColors, padding, typography, linkStyles, defaultAnimations, extendedSpans) {
        MarkdownAppearance(markdownColors, padding, typography, linkStyles, defaultAnimations, extendedSpans)
    }
    content(appearance)
}

/** 已完成的块共用预热缓存；流式尾块只记住当前的 AST，定稿时写入共享缓存。 */
@Composable
private fun MarkdownBlockView(
    text: String,
    modifier: Modifier,
    streamingTail: Boolean,
    hasStreamingCursor: Boolean,
    formulas: BlockFormulas,
    quillPhase: ComposeState<Float>?,
    appearance: MarkdownAppearance,
) {
    val formulaMap = formulas.map
    val colors = LocalChatColors.current
    val scheme = MaterialTheme.colorScheme

    val codeBackground = colors.processBar
    val linkStyles = appearance.linkStyles
    // demo `.bub b{color:var(--say)}`：加粗 = 说出口的重点，染成「说话」色
    val annotatorSettingsRef = remember { arrayOfNulls<AnnotatorSettings>(1) }
    val highlighter = colors.emphasisHighlight
    val annotator = remember(colors.sayText, scheme.onBackground, highlighter, formulas, hasStreamingCursor) {
        val say = colors.sayText
        markdownAnnotator { content, child ->
            val settings = annotatorSettingsRef[0]
            if (child.type == MarkdownElementTypes.STRONG && settings != null) {
                // 只标记短语，整段粗体和含行内代码、公式的强调保留干净底色。
                val mark = child.endOffset - child.startOffset <= 52 &&
                    child.children.all { it.type == MarkdownTokenTypes.TEXT || it.type == MarkdownTokenTypes.EMPH || it.type == MarkdownTokenTypes.WHITE_SPACE } &&
                    (formulaMap.isEmpty() || child.getTextInNode(content).none { it in formulaMap })
                withStyle(SpanStyle(
                    fontWeight = FontWeight.Bold,
                    color = if (mark) lerp(say, scheme.onBackground, .34f) else say,
                    background = if (mark) highlighter else Color.Unspecified,
                )) {
                    buildMarkdownAnnotatedString(content, child, settings)
                }
                true
            } else if (child.type == MarkdownTokenTypes.TEXT) {
                if (!hasStreamingCursor && formulaMap.isEmpty()) {
                    false
                } else {
                    // The streaming cursor sentinel renders as an inline animated quill pen without
                    // triggering block recomposition during animation ticks.
                    val raw = child.getTextInNode(content).toString()
                    val cursorIndex = if (
                        hasStreamingCursor &&
                        child.endOffset == content.length &&
                        raw.endsWith(StreamingCursor)
                    ) raw.lastIndex else -1
                    if (cursorIndex < 0 && raw.none { it in formulaMap }) {
                        false
                    } else {
                        var start = 0
                        raw.forEachIndexed { i, character ->
                            if (i >= start && (i == cursorIndex || character in formulaMap)) {
                                append(raw.substring(start, i))
                                val tex = formulaMap[character]
                                if (tex != null) {
                                    appendInlineContent(character.toString(), tex)
                                    start = i + 1
                                } else {
                                    appendInlineContent(StreamingCursorInlineId, StreamingCursor.toString())
                                    start = i + 1
                                }
                            }
                        }
                        append(raw.substring(start))
                        true
                    }
                }
            } else {
                false
            }
        }
    }
    val referenceLinkHandler = remember { ReferenceLinkHandlerImpl() }
    // 加粗里面的内容还要按 Markdown 继续拼（链接、行内代码……），这份设置供上面递归用
    annotatorSettingsRef[0] = annotatorSettings(
        linkTextSpanStyle = linkStyles,
        codeSpanStyle = remember(codeBackground) {
            MarkdownInlineCodeStyle.toSpanStyle().copy(background = codeBackground)
        },
        annotator = annotator,
        referenceLinkHandler = referenceLinkHandler,
    )

    // 同步解析（见 MarkdownStateCache 的说明）：高度第一次测量就是真实的。
    val lastTailStateRef = remember { arrayOfNulls<Pair<String, State>>(1) }
    // 仅复用结构稳定的单个开围栏。渲染、行数、复制、展开仍读取当前批次的完整文本。
    val head = if (streamingTail && formulaMap.isEmpty()) streamingFenceHead(text) else null
    val parsedText = head ?: text
    val state = remember(parsedText, streamingTail) {
        if (streamingTail) {
            parseMarkdown(parsedText).also { lastTailStateRef[0] = parsedText to it }
        } else {
            val previousTail = lastTailStateRef[0]
            lastTailStateRef[0] = null
            if (previousTail != null && previousTail.first == text) {
                putMarkdownState(text, previousTail.second)
            } else {
                markdownStateOf(text)
            }
        }
    }
    val emphasizedTokens = remember(state, formulas) {
        if (formulaMap.isEmpty() || state !is State.Success) emptySet()
        else emphasizedFormulaTokens(state.content, state.node, formulaMap)
    }
    val formulaInlineContent = if (formulaMap.isEmpty()) {
        emptyMap()
    } else {
        rememberFormulaInlineContent(
            formulas = formulaMap,
            emphasizedTokens = emphasizedTokens,
            emphasizedColor = colors.sayText,
        )
    }
    val quillInlineContent = if (hasStreamingCursor) {
        val baseFontSize = appearance.typography.paragraph.fontSize.takeIf { it.isSp } ?: 16.sp
        val cursorColor = scheme.primary
        remember(cursorColor, baseFontSize, quillPhase) {
            InlineTextContent(
                placeholder = Placeholder(
                    width = (baseFontSize.value * 1.15f).sp,
                    height = baseFontSize,
                    placeholderVerticalAlign = PlaceholderVerticalAlign.TextBottom,
                ),
            ) {
                QuillWritingCursor(
                    nibColor = cursorColor,
                    modifier = Modifier.fillMaxSize(),
                    phaseState = quillPhase,
                )
            }
        }
    } else {
        null
    }
    val inlineMap = remember(formulaInlineContent, quillInlineContent) {
        when {
            formulaInlineContent.isEmpty() && quillInlineContent == null -> emptyMap()
            formulaInlineContent.isEmpty() -> mapOf(StreamingCursorInlineId to quillInlineContent!!)
            quillInlineContent == null -> formulaInlineContent
            else -> formulaInlineContent + (StreamingCursorInlineId to quillInlineContent)
        }
    }
    val inlineContent = remember(inlineMap) {
        if (inlineMap.isEmpty()) EmptyMarkdownInlineContent else DefaultMarkdownInlineContent(inlineMap)
    }
    val components = when {
        formulaMap.isEmpty() && streamingTail -> PlainComponentsStreaming
        formulaMap.isEmpty() -> PlainComponentsSettled
        streamingTail -> FormulaComponentsStreaming
        else -> FormulaComponentsSettled
    }

    CompositionLocalProvider(LocalFenceContinuation provides if (head == null) null else text) {
        Markdown(
            state,
            modifier = modifier,
            colors = appearance.colors,
            // The reveal already paces the tail. A second size animation would remeasure
            // the previous batch between packets and postpone its actual bottom position.
            animations = if (streamingTail) StreamingNoOpAnimations else appearance.defaultAnimations,
            padding = appearance.padding,
            extendedSpans = appearance.extendedSpans,
            typography = appearance.typography,
            annotator = annotator,
            inlineContent = inlineContent,
            components = components,
        )
    }
}

/**
 * 块间距（**库内那一层**）：每个元素自己的下边距。
 *
 * ⚠️ 它和 [MarkdownBlockColumnGap] 是**两个来源、叠加生效**，改一个必须一起看。
 * 实测（同一会话同一段落序列，密度 3.0）：
 *
 * | 配置 | 段落间距 |
 * |---|---|
 * | 改造前（整篇一次渲染） | 108px |
 * | 切块 + `block = 0` + Column 12dp | 36px ← 段落会明显挤在一起 |
 * | 切块 + `block = 12dp` + Column 12dp | 72px |
 * | 切块 + `block = 12dp` + Column 24dp | 108px ✓ |
 *
 * 差的那一层来自库的**段落元素自身外边距**：整篇渲染时它出现在元素之间，
 * 切块之后每块只有一个元素，它就不再出现了 —— 只能由外层 Column 补回来。
 *
 * 取约两行高：够看出"分段了"，又不会把一段正文拆得七零八落。
 * 想更紧凑，把这两个常量按 1:2 一起调小即可。
 *
 * 当前 8dp + 16dp = 24dp（约 72px）：真机核对时把原先的 12dp + 24dp
 * 一起收紧了一档 —— 那一档是"与改造前一致"的中立值，但聊天界面里偏空。
 */
internal val MarkdownBlockGap = 8.dp

/** 块间距（**外层 Column 那一层**），见 [MarkdownBlockGap] 的实测表。 */
private val MarkdownBlockColumnGap = 16.dp

/** 流式光标占位符（在行内替换为羽毛笔写字动画 [QuillWritingCursor]）。 */
private const val StreamingCursor = '\u258D'
internal const val StreamingCursorInlineId = "streaming_quill_cursor"

/**
 * 在正文末尾接上流式光标。代码块没收口、或停在表格行上时不加 —— 那里的 ▍ 会被当成代码 / 表格内容。
 */
internal fun withStreamingCursor(text: String, answerTokens: Set<Char> = emptySet()): String {
    if (isSingleOpenFence(text)) return text
    val body = text.trimEnd('\n', '\r')
    if (body.isBlank()) return text
    // A completed answer already occupies the whole last line.
    if (answerTokens.isNotEmpty() && body.lastOrNull { !it.isWhitespace() && it !in "*_~" } in answerTokens) return text
    if (("```" in body || "~~~" in body) && body.lineSequence().fold(null as String?, ::nextFence) != null) return text
    val lastLine = body.substringAfterLast('\n').trimStart()
    if (lastLine.startsWith("|") || fenceMarkerOf(lastLine) != null) return text
    return body + StreamingCursor
}
