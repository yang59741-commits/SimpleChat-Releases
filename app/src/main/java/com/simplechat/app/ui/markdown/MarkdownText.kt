package com.simplechat.app.ui.markdown

import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.geometry.Offset
import com.mikepenz.markdown.model.MarkdownDimens
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.TextButton
import androidx.compose.ui.graphics.Brush
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Build
import android.os.Trace
import android.view.FrameMetrics
import android.view.Window
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.runtime.Immutable
import com.mikepenz.markdown.compose.components.MarkdownComponents
import com.mikepenz.markdown.model.DefaultMarkdownAnimation
import com.mikepenz.markdown.model.DefaultMarkdownExtendedSpans
import com.mikepenz.markdown.model.DefaultMarkdownInlineContent
import com.mikepenz.markdown.model.MarkdownAnimations
import com.mikepenz.markdown.model.MarkdownExtendedSpans
import com.mikepenz.markdown.model.MarkdownInlineContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State as ComposeState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.collectionItemInfo
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mikepenz.markdown.compose.LocalMarkdownColors
import com.mikepenz.markdown.compose.LocalMarkdownDimens
import com.mikepenz.markdown.compose.LocalMarkdownExtendedSpans
import com.mikepenz.markdown.compose.LocalMarkdownInlineContent
import com.mikepenz.markdown.compose.components.MarkdownComponent
import com.mikepenz.markdown.compose.components.MarkdownComponentModel
import com.mikepenz.markdown.compose.components.markdownComponents
import com.mikepenz.markdown.compose.extendedspans.ExtendedSpans
import com.mikepenz.markdown.compose.extendedspans.drawBehind
import com.mikepenz.markdown.compose.elements.LocalTableRowIndex
import com.mikepenz.markdown.compose.elements.highlightedCodeBlock
import com.mikepenz.markdown.compose.LocalMarkdownTypography
import com.mikepenz.markdown.compose.elements.MarkdownBulletList
import com.mikepenz.markdown.compose.elements.MarkdownHeader
import com.mikepenz.markdown.compose.elements.MarkdownOrderedList
import com.mikepenz.markdown.compose.elements.MarkdownParagraph
import com.mikepenz.markdown.compose.elements.MarkdownTable
import com.mikepenz.markdown.compose.elements.listDepth
import com.mikepenz.markdown.compose.elements.material.MarkdownBasicText
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownColor
import com.mikepenz.markdown.m3.markdownTypography
import com.mikepenz.markdown.model.MarkdownColors
import com.mikepenz.markdown.model.MarkdownTypography
import com.mikepenz.markdown.model.MarkdownPadding
import com.mikepenz.markdown.model.State
import com.mikepenz.markdown.model.markdownPadding
import com.mikepenz.markdown.model.markdownAnimations
import com.mikepenz.markdown.model.parseMarkdown
import com.simplechat.app.R
import com.simplechat.app.data.LocaleHelper
import com.simplechat.app.ui.chat.preferHorizontalScroll
import com.simplechat.app.ui.common.AppIcons
import androidx.compose.material3.Icon
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.MarkMessageBlock
import com.simplechat.app.ui.common.rememberMessageLinePart
import com.simplechat.app.ui.common.SoftShape
import com.simplechat.app.ui.theme.CodeTextStyle
import com.simplechat.app.ui.theme.CrayonGrapeDark
import com.simplechat.app.ui.theme.CrayonGrapeLight
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import com.simplechat.app.ui.theme.markdownBodyStyle
import com.simplechat.app.ui.theme.MarkdownHeadingStyles
import com.simplechat.app.ui.theme.MarkdownInlineCodeStyle
import com.mikepenz.markdown.annotator.AnnotatorSettings
import com.mikepenz.markdown.annotator.annotatorSettings
import com.mikepenz.markdown.annotator.buildMarkdownAnnotatedString
import com.mikepenz.markdown.model.ReferenceLinkHandlerImpl
import com.mikepenz.markdown.model.markdownAnnotator
import org.intellij.markdown.IElementType
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.ast.getTextInNode
import org.intellij.markdown.flavours.gfm.GFMTokenTypes
import androidx.compose.ui.text.withStyle
import com.simplechat.app.ui.theme.MarkdownMarkerStyle
import com.simplechat.app.ui.theme.MarkdownTableStyle
import com.simplechat.app.ui.theme.SimpleChatTypography
import kotlin.math.ceil
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import com.simplechat.app.ui.common.QuillLoopMs
import com.simplechat.app.ui.common.QuillWritingCursor
import com.simplechat.app.ui.common.rememberLoopPhase
import com.simplechat.app.ui.common.rememberMotionEnabled
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull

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

private val LocalAnswerFormulaTokens = compositionLocalOf<Set<Char>> { emptySet() }
private val LocalInlineFormulaContainerWidthPx = compositionLocalOf { Float.POSITIVE_INFINITY }

private fun formulasInBlock(text: String, formulas: Map<Char, String>): Map<Char, String> {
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

/** 缓存上限。单块 AST 很小，512 足以覆盖多屏长会话并减少滚动回退冷解析。 */
internal const val MarkdownStateCacheMax = 512

/**
 * 已解析的 Markdown 状态缓存。
 *
 * ### 为什么必须有它
 *
 * 库的 `Markdown(content = …)` 内部走 `rememberMarkdownState(content)`：
 * 它在 `Dispatchers` 上**异步**解析，状态先 `Loading` 再 `Success`
 * （见 `MarkdownStateImpl` / `parseMarkdownFlow`）。
 *
 * 于是条目一进视口，先按 `Loading` 的高度量一次，解析完成才长到真实高度。
 * 实测同一条消息：**2946px → 13431px → 23355px**，第一次只有真实高度的 **10%**
 * （真实高度 ≈ 1.7px/字，第一次 ≈ 0.17px/字，两者都严格跟字数成正比）。
 *
 * 而 LazyList 的锚点是 `(下标, 偏移)`，**偏移是内容里的绝对像素位置** ——
 * 内容从 10% 长到 100% 时，同一个偏移落到完全不同的地方，视口就跳。
 * 表现就是「向上滑有概率飞到很上面」，长消息（解析久）更容易中。
 *
 * ### 解法
 *
 * 用库的**同步**入口 [parseMarkdown] 自己解析，再走 `Markdown(state = …)` 重载渲染：
 * 高度**第一次测量就是真实的**，没有 `Loading` 那一帧，也就没有那次增长。
 *
 * 同步解析的代价落在主线程，所以再加一层**按块文本的缓存**：同一条消息滚出去
 * 再滚回来、或同一段文字出现在别处，都直接命中，不重复解析。
 * 键是**块文本**（切块后内容稳定），命中率很高。
 */
private val MarkdownStateCache = LinkedHashMap<String, State>(16, 0.75f, true)

/** 取（没有就同步解析）一段文本的 Markdown 状态。 */
private fun markdownStateOf(text: String): State {
    synchronized(MarkdownStateCache) { MarkdownStateCache[text] }?.let { return it }

    // 0.45.0 的默认入口每次创建自己的解析器和引用表，可在缓存锁外解析。
    val parsed = parseMarkdown(text)
    return putMarkdownState(text, parsed)
}

private fun putMarkdownState(text: String, state: State): State =
    synchronized(MarkdownStateCache) {
        MarkdownStateCache[text] ?: state.also {
            if (MarkdownStateCache.size >= MarkdownStateCacheMax) {
                MarkdownStateCache.remove(MarkdownStateCache.keys.first())
            }
            MarkdownStateCache[text] = it
        }
    }

internal fun clearMarkdownStateCache() {
    synchronized(MarkdownStateCache) { MarkdownStateCache.clear() }
    MarkdownMathCache.clear()
}

/**
 * 预热一段正文的缓存 —— **在后台线程调用**。
 *
 * 沿用 [MarkdownWithMath] 的公式切分和 [MarkdownText] 的归一化、分块，
 * 返回本次预热路径首次访问的不同块数，重复段落共用一个缓存位。
 *
 * 见 `ChatScreen` 里那个预热 effect 与 [MarkdownStateCache] 的说明。
 */
internal suspend fun warmMarkdownCache(
    content: String,
    maxBlocks: Int,
    visited: MutableSet<String>,
    renderer: FormulaRenderer? = null,
    warmCodeDark: Boolean? = null,
    emphasizedColor: Color? = null,
): Int {
    val context = currentCoroutineContext()
    context.ensureActive()
    if (content.isBlank()) return 0
    var warmedBlocks = 0
    for (segment in MarkdownMathCache.get(content)) {
        context.ensureActive()
        if (segment is MathPart.Display) renderer?.warm(segment)
        if (segment is MathPart.Prose) {
            for (block in segment.finalBlocks()) {
                context.ensureActive()
                val newBlock = visited.add(block.text)
                val formulas = if (renderer == null) emptyMap() else formulasInBlock(block.text, segment.formulas)
                if (!newBlock && formulas.isEmpty()) continue
                val state = markdownStateOf(block.text)
                if (renderer != null && formulas.isNotEmpty()) {
                    val emphasized = if (emphasizedColor != null && state is State.Success) {
                        emphasizedFormulaTokens(state.content, state.node, formulas)
                    } else emptySet()
                    for ((token, tex) in formulas) {
                        renderer.prepare(tex, display = false, inkColor = if (token in emphasized) emphasizedColor else null)
                    }
                }
                // Identical placeholder text may stand for different equations in another message.
                if (!newBlock) continue
                if (warmCodeDark != null && state is State.Success) {
                    warmCodeFencesInAst(state.content, state.node, warmCodeDark)
                }
                warmedBlocks++
                if (warmedBlocks == maxBlocks) return warmedBlocks
            }
        }
    }
    return warmedBlocks
}

private suspend fun warmCodeFencesInAst(content: String, node: ASTNode, dark: Boolean) {
    val context = currentCoroutineContext()
    context.ensureActive()
    if (node.type == MarkdownElementTypes.CODE_FENCE) {
        val fence = FenceSource(content, node)
        if (!fence.language.equals("mermaid", ignoreCase = true)) {
            val shown = fence.display(fence.lineCount > CollapseLineThreshold)
            CodeHighlightCache.warm(shown, fence.language, dark)
        }
        return
    }
    for (child in node.children) {
        warmCodeFencesInAst(content, child, dark)
    }
}

private val EmptyMarkdownInlineContent: MarkdownInlineContent = DefaultMarkdownInlineContent(emptyMap())
private val StreamingNoOpAnimations: MarkdownAnimations = DefaultMarkdownAnimation { this }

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

private val LocalFenceContinuation = compositionLocalOf<String?> { null }

private val PlainComponentsSettled: MarkdownComponents by lazy { buildMarkdownComponents(hasFormulas = false, streamingTail = false) }
private val PlainComponentsStreaming: MarkdownComponents by lazy { buildMarkdownComponents(hasFormulas = false, streamingTail = true) }
private val FormulaComponentsSettled: MarkdownComponents by lazy { buildMarkdownComponents(hasFormulas = true, streamingTail = false) }
private val FormulaComponentsStreaming: MarkdownComponents by lazy { buildMarkdownComponents(hasFormulas = true, streamingTail = true) }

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

/**
 * 一帧的预算（毫秒）。60Hz 是 16.7ms，取 16 留一点余量给排版抖动。
 *
 * 一帧没被拖过这个数，就说明"渲染追得上"，不需要额外冷却。
 */
private const val FrameBudgetMs = 16L

/**
 * 自适应冷却的上限。
 *
 * 只有"文档大到渲染一次要几百毫秒"才会碰到（几万字 + 表格 + 代码块）。
 * 那时宁可一秒只更新两次，也比每一帧都超时、整屏卡死要好。
 */
private const val MaxCooldownMs = 2_000L

/** Cool down only when the measured work exceeds the frame budget. */
internal fun adaptiveCooldownMs(frameCostMs: Long): Long {
    val over = frameCostMs - FrameBudgetMs
    return if (over <= 0L) 0L else (over * 2).coerceAtMost(MaxCooldownMs)
}

/** 匀速出字的节拍（毫秒）与每拍追赶比例。 */
private const val RevealTickMs = 32L
private const val RevealRatio = 0.3f

internal val LocalStreamPresentation = staticCompositionLocalOf { false }

internal fun nextReveal(shown: String, target: String): String {
    if (target.length <= shown.length || !target.startsWith(shown)) return target
    val backlog = target.length - shown.length
    var end = shown.length + ceil(backlog * RevealRatio).toInt().coerceIn(1, backlog)
    if (end < target.length && target[end - 1].isHighSurrogate() && target[end].isLowSurrogate()) end++
    return if (end == target.length) target else target.substring(0, end)
}

/** Only the frame coroutine observes new packets. Publishing and anchoring precede the same layout. */
@Composable
internal fun <T> rememberStreamPresentation(
    source: androidx.compose.runtime.State<T>,
    advance: (T, T) -> T,
    isUrgent: (T, T) -> Boolean = { _, _ -> false },
    beforeLayout: (() -> Unit)? = null,
): T {
    var shown by remember(source) { mutableStateOf(Snapshot.withoutReadObservation { source.value }) }
    val onBatch by rememberUpdatedState(beforeLayout)
    val latestIsUrgent by rememberUpdatedState(isUrgent)
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window ?: LocalActivity.current?.window
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(source, window, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // Both the Window listener and the reveal coroutine run on the main thread.
            var workMs = 0L
            val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
                val nanos = metrics.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION) +
                    metrics.getMetric(FrameMetrics.DRAW_DURATION) +
                    metrics.getMetric(FrameMetrics.SYNC_DURATION) +
                    metrics.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION)
                workMs = nanos.coerceAtLeast(0L) / 1_000_000
            }
            window?.addOnFrameMetricsAvailableListener(listener, Handler(Looper.getMainLooper()))
            var tracing = false
            val cookie = System.identityHashCode(source)
            try {
                while (isActive) {
                    if (source.value == shown) snapshotFlow { source.value }.first { it != shown }
                    val frameTime = withFrameNanos { frame ->
                        val target = source.value
                        if (shown != target) {
                            if (!tracing && Build.VERSION.SDK_INT >= 29 && Trace.isEnabled()) {
                                Trace.beginAsyncSection("SimpleChat.streamReveal", cookie)
                                tracing = true
                            }
                            Trace.beginSection("SimpleChat.streamBatch")
                            try {
                                shown = advance(shown, target)
                                onBatch?.invoke()
                            } finally {
                                Trace.endSection()
                            }
                        }
                        frame
                    }
                    val elapsedMs = ((System.nanoTime() - frameTime) / 1_000_000).coerceAtLeast(0)
                    val cooldownMs = (RevealTickMs + adaptiveCooldownMs(workMs) - elapsedMs).coerceAtLeast(0)
                    if (cooldownMs > 0L) {
                        withTimeoutOrNull(cooldownMs) {
                            snapshotFlow { source.value }.first { latestIsUrgent(shown, it) }
                        }
                    }
                }
            } finally {
                if (tracing && Build.VERSION.SDK_INT >= 29) Trace.endAsyncSection("SimpleChat.streamReveal", cookie)
                window?.removeOnFrameMetricsAvailableListener(listener)
            }
        }
    }
    return shown
}

// ══════════════════════════════════════════════════════════
//  代码块：语言标签 + 复制 + 超长折叠
// ══════════════════════════════════════════════════════════

/** 超过这个行数就收起来，避免一段代码吃掉整屏。 */
private const val CollapseLineThreshold = 20

/** 收起时代码区保留的高度（约 12 行等宽文字）。 */
private val CollapsedCodeHeight = 300.dp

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

private val messageCodeBlock: MarkdownComponent = { model ->
    MarkMessageBlock()
    highlightedCodeBlock(model)
}

@Composable
private fun CollapsibleCodeFence(model: MarkdownComponentModel, streamingTail: Boolean) {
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
private fun fenceTextOf(model: MarkdownComponentModel): String {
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

/** 流式光标占位符（在行内替换为羽毛笔写字动画 [QuillWritingCursor]）。 */
private const val StreamingCursor = '\u258D'
private const val StreamingCursorInlineId = "streaming_quill_cursor"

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
