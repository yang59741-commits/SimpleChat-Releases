package com.simplechat.app.ui.markdown

import androidx.compose.ui.graphics.Color
import com.mikepenz.markdown.model.State
import com.mikepenz.markdown.model.parseMarkdown
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.ast.ASTNode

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
internal fun markdownStateOf(text: String): State {
    synchronized(MarkdownStateCache) { MarkdownStateCache[text] }?.let { return it }

    // 0.45.0 的默认入口每次创建自己的解析器和引用表，可在缓存锁外解析。
    val parsed = parseMarkdown(text)
    return putMarkdownState(text, parsed)
}

internal fun putMarkdownState(text: String, state: State): State =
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
