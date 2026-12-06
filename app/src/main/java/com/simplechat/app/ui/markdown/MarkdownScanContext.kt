package com.simplechat.app.ui.markdown

import java.util.Locale
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.parser.MarkdownParser

/** Reusable GFM flavour descriptor; stateless across parses. */
internal val SharedGfmFlavour = GFMFlavourDescriptor()

internal data class GfmLinkDefinition(
    val range: IntRange,
    val label: String?,
)

internal class GfmProtectionData(
    val codeRanges: List<IntRange>,
    val baseProtectedRanges: List<IntRange>,
    val linkDefinitions: List<GfmLinkDefinition>,
    val fullRefLinks: List<Pair<IntRange, String>>,
    val inlineLinks: List<IntRange>,
) {
    companion object {
        val Empty = GfmProtectionData(
            codeRanges = emptyList(),
            baseProtectedRanges = emptyList(),
            linkDefinitions = emptyList(),
            fullRefLinks = emptyList(),
            inlineLinks = emptyList(),
        )
    }
}

private class CombinedAstSnapshot(
    val protection: GfmProtectionData,
    val mathLiterals: List<IntRange>?,
)

/**
 * Shared per-document Markdown scan context so citation parsing, sticker protection, and math
 * splitting reuse one GFM AST traversal and one math-range scan on the same text.
 */
internal class MarkdownScanContext(val text: String) {
    @Volatile private var astSnapshot: CombinedAstSnapshot? = null
    @Volatile private var crlfMathLiterals: List<IntRange>? = null
    @Volatile private var cachedMathSourceRanges: List<IntRange>? = null

    fun codeRanges(): List<IntRange> {
        if (!needsGfmAstForCodeOnly(text)) return emptyList()
        return ensureAstSnapshot().protection.codeRanges
    }

    fun protectionData(): GfmProtectionData {
        if (!needsGfmAstForLinksOrCode(text)) return GfmProtectionData.Empty
        return ensureAstSnapshot().protection
    }

    fun mathLiteralRanges(): List<IntRange> {
        if (!needsGfmAstForMath(text)) return emptyList()
        if ("\r\n" !in text) {
            return ensureAstSnapshot().mathLiterals ?: emptyList()
        }
        crlfMathLiterals?.let { return it }
        return synchronized(this) {
            crlfMathLiterals ?: computeCrlfMathLiteralRanges(text).also { crlfMathLiterals = it }
        }
    }

    fun mathSourceRanges(): List<IntRange> {
        cachedMathSourceRanges?.let { return it }
        return synchronized(this) {
            cachedMathSourceRanges ?: computeMathSourceRanges(text, this).also { cachedMathSourceRanges = it }
        }
    }

    private fun ensureAstSnapshot(): CombinedAstSnapshot {
        astSnapshot?.let { return it }
        return synchronized(this) {
            astSnapshot ?: buildAstSnapshot(text).also { astSnapshot = it }
        }
    }
}

internal object MarkdownScanCache {
    private const val MaxEntries = 48
    private const val MaxSourceChars = 256 * 1024
    private val entries = LinkedHashMap<String, MarkdownScanContext>(16, 0.75f, true)
    private var sourceChars = 0

    fun get(text: String): MarkdownScanContext {
        if (text.length > MaxSourceChars) return MarkdownScanContext(text)
        synchronized(entries) {
            entries[text]?.let { return it }
            val created = MarkdownScanContext(text)
            entries[text] = created
            sourceChars += text.length
            while (entries.size > MaxEntries || sourceChars > MaxSourceChars) {
                val oldest = entries.keys.first()
                entries.remove(oldest)
                sourceChars -= oldest.length
            }
            return created
        }
    }

    fun clear() {
        synchronized(entries) {
            entries.clear()
            sourceChars = 0
        }
    }
}

internal fun needsGfmAstForCodeOnly(content: String): Boolean =
    '`' in content || "~~~" in content || "    " in content || '\t' in content

internal fun needsGfmAstForLinksOrCode(content: String): Boolean =
    needsGfmAstForCodeOnly(content) || "](" in content || "]:" in content || "![" in content || '<' in content

internal fun needsGfmAstForMath(content: String): Boolean {
    val possibleTable = '|' in content && '\n' in content && '-' in content
    return possibleTable || '`' in content || "~~~" in content || "](" in content || "]:" in content ||
        '<' in content || "://" in content || "www." in content || "    " in content || '\t' in content
}

private fun buildAstSnapshot(content: String): CombinedAstSnapshot {
    val parser = MarkdownParser(SharedGfmFlavour)
    val tree = parser.buildMarkdownTreeFromString(content)
    val protection = collectProtectionData(content, tree)
    val mathLiterals = if ("\r\n" !in content && needsGfmAstForMath(content)) {
        collectMathLiteralRangesFromTree(content, tree, parser)
    } else null
    return CombinedAstSnapshot(protection, mathLiterals)
}

private fun collectProtectionData(content: String, tree: ASTNode): GfmProtectionData {
    val codeRanges = mutableListOf<IntRange>()
    val baseProtectedRanges = mutableListOf<IntRange>()
    val linkDefinitions = mutableListOf<GfmLinkDefinition>()
    val fullRefLinks = mutableListOf<Pair<IntRange, String>>()
    val inlineLinks = mutableListOf<IntRange>()

    fun linkLabel(node: ASTNode): String? = node.children.lastOrNull { it.type == MarkdownElementTypes.LINK_LABEL }
        ?.let { content.substring(it.startOffset + 1, it.endOffset - 1).trim().lowercase(Locale.ROOT) }

    fun visit(node: ASTNode, insideProtected: Boolean) {
        val type = node.type
        val range = node.startOffset until node.endOffset
        if (type == MarkdownElementTypes.CODE_SPAN ||
            type == MarkdownElementTypes.CODE_BLOCK ||
            type == MarkdownElementTypes.CODE_FENCE
        ) {
            codeRanges += range
            if (!insideProtected) baseProtectedRanges += range
            return
        }
        if (!insideProtected) {
            when (type) {
                MarkdownElementTypes.LINK_DEFINITION -> {
                    linkDefinitions += GfmLinkDefinition(range, linkLabel(node))
                    baseProtectedRanges += range
                    node.children.forEach { visit(it, insideProtected = true) }
                    return
                }
                MarkdownElementTypes.INLINE_LINK -> {
                    inlineLinks += range
                    baseProtectedRanges += range
                    node.children.forEach { visit(it, insideProtected = true) }
                    return
                }
                MarkdownElementTypes.IMAGE,
                MarkdownElementTypes.AUTOLINK,
                MarkdownElementTypes.HTML_BLOCK -> {
                    baseProtectedRanges += range
                    node.children.forEach { visit(it, insideProtected = true) }
                    return
                }
                MarkdownElementTypes.FULL_REFERENCE_LINK -> {
                    linkLabel(node)?.let { fullRefLinks += range to it }
                }
            }
        }
        node.children.forEach { visit(it, insideProtected) }
    }

    visit(tree, insideProtected = false)
    return GfmProtectionData(
        codeRanges = codeRanges,
        baseProtectedRanges = baseProtectedRanges,
        linkDefinitions = linkDefinitions,
        fullRefLinks = fullRefLinks,
        inlineLinks = inlineLinks,
    )
}
