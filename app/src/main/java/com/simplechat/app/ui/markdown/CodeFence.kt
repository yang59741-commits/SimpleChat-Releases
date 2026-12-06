package com.simplechat.app.ui.markdown

import androidx.compose.foundation.horizontalScroll
import com.simplechat.app.ui.chat.preferHorizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.mikepenz.markdown.compose.LocalMarkdownColors
import com.mikepenz.markdown.compose.LocalMarkdownDimens
import com.mikepenz.markdown.compose.LocalMarkdownPadding
import com.mikepenz.markdown.compose.elements.MarkdownCodeBackground
import com.mikepenz.markdown.compose.elements.material.MarkdownBasicText
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import dev.snipme.highlights.Highlights
import dev.snipme.highlights.model.BoldHighlight
import dev.snipme.highlights.model.CodeHighlight
import dev.snipme.highlights.model.ColorHighlight
import dev.snipme.highlights.model.SyntaxLanguage
import dev.snipme.highlights.model.SyntaxThemes

/** The caller supplies the visible, dedented source. The gutter stays outside the scroll container. */
@Composable
internal fun CodeFenceText(
    shown: String,
    language: String?,
    style: TextStyle,
    modifier: Modifier = Modifier,
    streaming: Boolean = false,
) {
    val colors = LocalMarkdownColors.current
    val cornerSize = LocalMarkdownDimens.current.codeBackgroundCornerSize
    val blockPadding = LocalMarkdownPadding.current.codeBlock

    val dark = LocalIsDarkTheme.current
    val highlighter = remember { IncrementalHighlight() }
    val highlighted = remember(shown, language, dark, streaming) {
        if (streaming) {
            highlighter.of(shown, language, dark)
        } else {
            CodeHighlightCache.get(shown, language, dark)
                ?: highlighter.of(shown, language, dark).also {
                    CodeHighlightCache.put(shown, language, dark, it)
                }
        }
    }
    val density = LocalDensity.current
    val scrollState = rememberScrollState()
    val codeBg = colors.codeBackground

    // 行号栏：只编一次号，行数变了才重算
    val lines = remember(shown) { shown.count { it == '\n' } + 1 }
    val gutter = remember(lines) { (1..lines).joinToString("\n") }

    MarkdownCodeBackground(
        color = codeBg,
        shape = RoundedCornerShape(cornerSize),
        modifier = modifier.fillMaxWidth().padding(vertical = 8.dp),
        showHeader = false,
        language = language,
        code = shown,
    ) {
        Row(modifier = Modifier.padding(blockPadding)) {
            /*
             * 行号栏。三件事是刻意的：
             *
             * 1. **一个 Text 装下所有行号**（`"1\n2\n3…"`），而不是每行一个 composable ——
             *    既省组合，行高又天然等于"一行"；几百行也只是两个 Text 节点。
             * 2. 放在横向滚动**外面** —— 代码左右滚动时行号不动，始终看得见。
             * 3. 和代码用**同一个** `MarkdownBasicText` —— 连 font padding 都一致，
             *    否则第一行基线就会差一点，越往下越明显。
             */
            if (lines > 1) {
                MarkdownBasicText(
                    text = AnnotatedString(gutter),
                    style = style,
                    color = LocalChatColors.current.placeholder,
                    textAlign = TextAlign.End,
                    modifier = Modifier.padding(end = GutterGap),
                )
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .drawWithCache {
                        val fadeWidth = 20.dp.toPx().coerceAtMost(size.width * 0.25f)
                        val fadeStart = size.width - fadeWidth
                        val fadeBrush = if (fadeWidth > 0f) {
                            Brush.horizontalGradient(
                                colors = listOf(Color.Transparent, codeBg),
                                startX = fadeStart,
                                endX = size.width,
                            )
                        } else null
                        val topLeft = Offset(fadeStart, 0f)
                        val fadeSize = Size(fadeWidth, size.height)
                        onDrawWithContent {
                            drawContent()
                            if (fadeBrush != null && scrollState.canScrollForward) {
                                drawRect(
                                    brush = fadeBrush,
                                    topLeft = topLeft,
                                    size = fadeSize,
                                )
                            }
                        }
                    },
            ) {
                Box(
                    modifier = Modifier
                        // 横滚优先于消息索引的左滑（§34.4）
                        .preferHorizontalScroll()
                        .horizontalScroll(scrollState),
                ) {
                    MarkdownBasicText(
                        text = highlighted,
                        style = style,
                        softWrap = false,
                        modifier = Modifier.widthIn(max = with(density) { 16384.toDp() }),
                    )
                }
            }
        }
    }
}

/** 跨 item 复用的代码块语法高亮缓存：避免列表滚动回收、搜索跳转或主题回切时在主线程重复高亮。 */
internal object CodeHighlightCache {
    private const val MaxEntries = 128
    private data class Key(val code: String, val language: String?, val dark: Boolean)
    private val cache = LinkedHashMap<Key, AnnotatedString>(16, 0.75f, true)

    fun get(code: String, language: String?, dark: Boolean): AnnotatedString? =
        synchronized(cache) { cache[Key(code, language, dark)] }

    fun put(code: String, language: String?, dark: Boolean, value: AnnotatedString) {
        if (code.length > 64_000) return
        val key = Key(code, language, dark)
        synchronized(cache) {
            cache[key] = value
            if (cache.size > MaxEntries) {
                cache.remove(cache.keys.first())
            }
        }
    }

    /** 后台预热单段代码高亮（锁外计算，避免阻塞主线程读缓存）。 */
    fun warm(code: String, language: String?, dark: Boolean): AnnotatedString {
        if (code.isEmpty()) return AnnotatedString("")
        get(code, language, dark)?.let { return it }
        val built = IncrementalHighlight().of(code, language, dark)
        put(code, language, dark, built)
        return built
    }

    fun clear() {
        synchronized(cache) { cache.clear() }
    }
}

/**
 * 收起时最多渲染多少行。
 *
 * 折叠高度是 300dp（约 12 行等宽文字），这里给四倍余量 ——
 * 字体放大到极限也盖得住，同时把排版量钉在上限内。
 */
internal const val CollapsedRenderLines = 60

/** 行号栏与代码之间的间距。 */
private val GutterGap = 12.dp

/** 只保留前 [n] 行（截在行尾换行之后）。行数不足则原样返回。 */
internal fun String.truncatedToLines(n: Int): String {
    var index = 0
    var line = 0
    while (line < n) {
        val next = indexOf('\n', index)
        if (next < 0) return this
        index = next + 1
        line++
    }
    return substring(0, index)
}

/** 一条已定位的高亮。用自有的类型，便于单测直接比对。 */
internal data class HighlightSpan(val start: Int, val end: Int, val style: SpanStyle)

/**
 * 增量高亮。
 *
 * ### 为什么不用库自己的快照机制
 *
 * `Highlights` 内部确实有增量（`CodeAnalyzer.analyze(code, language, snapshot)` +
 * `CodeComparator`），但它的 `code` 在 Kotlin 侧是 **private**、语言与主题是
 * **只读** —— 每帧只能 `Builder().build()` 一个新实例（库自己就是这么用的），
 * 新实例的 snapshot 是空的，等于整段重算。这也正是报告里那句
 * "mikepenz 不给增量接口"的由来。所以边界自己划。
 *
 * ### 稳定前缀怎么划
 *
 * 新代码若是旧代码的**纯追加**（流式就是这个形态），则除**最后一行**以外的
 * 高亮全部复用 —— 最后一行的 token 可能延伸到新追加的内容里，必须重算。
 *
 * 代码以换行结尾时最后一行是空的，等价于"整段都稳定"，正好是流式里最常见的
 * 时刻（刚换行）。
 *
 * ### 为什么不用库的 `CodeHighlight`
 *
 * 它只给了读取用的字段，没有带偏移的构造入口。转成自有的 [HighlightSpan]
 * （顺手把偏移补上）之后，"复用"就只是列表拼接。
 */
internal class IncrementalHighlight {

    private var code: String = ""
    private var language: String? = null
    private var dark: Boolean = false
    private var spans: List<HighlightSpan> = emptyList()

    private var builder: Highlights.Builder? = null
    private var builderLanguage: String? = null
    private var builderDark: Boolean? = null

    /** 取 [code] 的高亮结果。同一份内容重复调用不重算。 */
    fun of(code: String, language: String?, dark: Boolean): AnnotatedString {
        val spans = spansFor(code, language, dark)
        return buildAnnotatedString {
            append(code)
            spans.forEach { addStyle(it.style, it.start, it.end) }
        }
    }

    /** 拆出来是为了单测能直接比对"增量结果 vs 整段重算"。 */
    internal fun spansFor(code: String, language: String?, dark: Boolean): List<HighlightSpan> {
        if (code == this.code && language == this.language && dark == this.dark) return spans

        spans = when {
            // 不是纯追加（换版本 / 换语言 / 换主题 / 编辑）→ 整段重算
            language != this.language || dark != this.dark || !code.startsWith(this.code) ->
                compute(code, language, dark, 0)

            else -> {
                // 稳定前缀 = 上一版的**最后一行之前**；最后一行可能还在延伸，一起重算
                val from = this.code.lastIndexOf('\n') + 1
                spans.filter { it.end <= from } + compute(code, language, dark, from)
            }
        }
            /*
             * 按起点排序。
             *
             * 库返回的顺序是**定位器的顺序**（标点、数字、关键字、字符串…），
             * 而增量结果是"前缀片段 + 后缀片段"，两者顺序天然不同。
             * 高亮片段互不重叠（前缀的 `end <= from`，后缀从 `from` 起），
             * 所以顺序**不影响渲染**；排一下是为了结果确定、也便于单测逐条比对。
             */
            .sortedBy { it.start }
        this.code = code
        this.language = language
        this.dark = dark
        return spans
    }

    /** 高亮 [code] 从 [from] 起的后半段，并把偏移补回去。 */
    private fun compute(code: String, language: String?, dark: Boolean, from: Int): List<HighlightSpan> {
        if (from >= code.length) return emptyList()
        val syntaxLanguage = language?.let { SyntaxLanguage.getByName(it) }
        val raw = builderFor(language, dark)
            .code(code.substring(from))
            .let { if (syntaxLanguage != null) it.language(syntaxLanguage) else it }
            .build()
            .getHighlights()
        return raw.map { it.toSpan(from) }
    }

    /** 主题与语言只影响配色/分词，按需重建一次并缓存。 */
    private fun builderFor(language: String?, dark: Boolean): Highlights.Builder {
        val existing = builder
        if (existing != null && builderLanguage == language && builderDark == dark) return existing
        return Highlights.Builder()
            .theme(SyntaxThemes.default(darkMode = dark))
            .also {
                builder = it
                builderLanguage = language
                builderDark = dark
            }
    }

    private fun CodeHighlight.toSpan(offset: Int) = HighlightSpan(
        start = location.start + offset,
        end = location.end + offset,
        style = when (this) {
            /*
             * ⚠️ **必须补 alpha。**
             *
             * 库给的 `rgb` 高位是 0，`Color(rgb)` 解出来是**全透明**的 ——
             * 高亮的字符会直接看不见。实测：CSS 块里 `{` `:` `;` `}` 整批消失，
             * 只剩下没被高亮的标识符（库自己写的是 `Color(it.rgb).copy(alpha = 1f)`）。
             */
            is ColorHighlight -> SpanStyle(color = Color(rgb).copy(alpha = 1f))
            is BoldHighlight -> SpanStyle(fontWeight = FontWeight.Bold)
        },
    )
}
