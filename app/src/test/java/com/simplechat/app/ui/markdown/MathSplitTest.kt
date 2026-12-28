package com.simplechat.app.ui.markdown

import com.simplechat.app.markdown.ContentSegment
import com.simplechat.app.markdown.mathSourceRanges
import com.simplechat.app.markdown.splitMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 公式切分。
 *
 * 切错的两种表现都很难定位：**代码块里的 `$PATH` 把后面整篇正文吞进公式**，
 * 或者金额 `$5 和 $10` 被当成公式渲染成一片乱码。所以边界逐条钉。
 */
class MathSplitTest {

    private fun segments(content: String) = splitMath(content)

    @Test fun unitsChemicalsAndDosageRemainPlainInProse() {
        val text = "速度 m/s²，剂量 5 mg/m² 或 50μg；水 H₂O、CO₂ 和 B₁₂。"
        assertEquals(listOf(ContentSegment.Text(text)), segments(text))
    }

    @Test fun englishPriceBeforeAnInlineVariableKeepsBothDelimiters() {
        val text = "Pay \$50 for Basic (\$x+1\$)"
        val parts = segments(text)
        assertEquals(ContentSegment.Text("Pay \$50 for Basic ("), parts.first())
        assertEquals(listOf("x+1"), parts.filterIsInstance<ContentSegment.Formula>().map { it.tex })
    }

    @Test fun displayInListKeepsFollowingProseAndNestedCodeDistinct() {
        val text = "1. Calculation \$\$x+1\$\$\n\n    continuation\n\n        code"
        val parts = markdownMathParts(text)
        assertEquals("\n\ncontinuation\n\n    code", (parts.last() as MathPart.Prose).text)
        assertEquals(parts, StreamingMathSplitter().parts(text))
    }

    @Test
    fun warmedProseReusesFinalBlockTextAndOffsets() {
        val raw = "## Steps\n\nCompute \\(x^2\\) and <b>verify</b>.\nNext line."
        val warmed = MarkdownMathCache.get(raw).single() as MathPart.Prose
        val blocks = warmed.finalBlocks()
        assertTrue(blocks.size > 1)
        assertEquals(finalMarkdownBlocks(warmed.text), blocks)
        val foreground = MarkdownMathCache.get(raw.toCharArray().concatToString()).single() as MathPart.Prose
        assertSame(blocks, foreground.finalBlocks())
    }

    @Test
    fun unlabeledImagesUseTheCurrentLanguageAfterWarmup() {
        val raw = "## Photos\n\n![](photo.jpg) and <img>"
        val prose = MarkdownMathCache.get(raw).single() as MathPart.Prose
        assertEquals("图片 and 图片", prose.finalBlocks { "图片" }.last().text)
        assertEquals("Image and Image", prose.finalBlocks { "Image" }.last().text)
    }

    @Test
    fun expandedReferenceDefinitionsAreRenderedWithoutRetainingLargeBlocks() {
        val raw = "[go][r] ".repeat(24) + "\n\n[r]: https://example.org/" + "long".repeat(50)
        val prose = MarkdownMathCache.get(raw).single() as MathPart.Prose
        val blocks = prose.finalBlocks()
        assertTrue(blocks.sumOf { it.text.length } > raw.length * 2)
        assertEquals(finalMarkdownBlocks(prose.text), blocks)
        assertNotSame(blocks, prose.finalBlocks())
    }

    @Test
    fun completedRepliesReuseTheSamePartsUntilCleared() {
        val source = """**面积 \(x^2\)**。[文档](https://example.org)"""
        val warmed = MarkdownMathCache.get(source)
        assertEquals(markdownMathParts(source), warmed)
        assertSame(warmed, MarkdownMathCache.get(source.toCharArray().concatToString()))

        val edited = source.replace("x^2", "x_1")
        assertEquals(markdownMathParts(edited), MarkdownMathCache.get(edited))
        MarkdownMathCache.clear()
        assertNotSame(warmed, MarkdownMathCache.get(source))
    }

    @Test
    fun completedRepliesAreEvictedByTotalSourceLength() {
        val first = "a".repeat(140_000)
        val second = "b".repeat(140_000)
        val firstParts = MarkdownMathCache.get(first)
        val secondParts = MarkdownMathCache.get(second)
        assertSame(secondParts, MarkdownMathCache.get(second))
        assertNotSame(firstParts, MarkdownMathCache.get(first))
    }

    @Test
    fun highlightedAnswersDropTheirOwnPeriodAndKeepSurroundingMarkdown() {
        val source = """**结论 \(\boxed{3.14}\)**。 再看 \(x\)。"""
        val part = markdownMathParts(source).single() as MathPart.Prose
        val (answer, variable) = part.formulas.keys.toList()
        assertEquals("**结论 $answer** 再看 $variable。", part.text)
        assertEquals("""\boxed{3.14}""", part.formulas[answer])
        assertEquals(listOf("""\(\boxed{3.14}\)""", """\(x\)"""), mathSourceRanges(source).map { source.substring(it) })

        val display = markdownMathParts("""\[\fbox{3.14.}\] . Next sentence.""")
        assertEquals(MathPart.Display("""\fbox{3.14}"""), display.first())
        assertEquals(" Next sentence.", (display.last() as MathPart.Prose).text)
        for (suffix in listOf("...", ".5", "，继续。")) {
            val body = markdownMathParts("""\(\boxed{x}\)""" + suffix).single() as MathPart.Prose
            assertTrue(body.text.endsWith(suffix))
        }
    }

    @Test
    fun bareAnswerCommandsRetainTheirWholeArgument() {
        for (box in listOf("boxed", "fbox")) {
            val tex = "\\$box{\\frac{12\\pi}{5}}"
            val parts = markdownMathParts("答案是 $tex。")
            val body = parts.single() as MathPart.Prose
            assertEquals(listOf(tex), body.formulas.values.toList())
            assertEquals("答案是 " + body.formulas.keys.single(), body.text)
        }
    }

    @Test
    fun `source ranges keep delimiters and exclude authored links and code`() {
        val text = "[文档](https://example.org/\$token) [1] `\$x[1]\$` \\(v[1]\\) 与 \$y[2]\$"
        assertEquals(listOf("\\(v[1]\\)", "\$y[2]\$"), mathSourceRanges(text).map { text.substring(it) })
    }

    @Test
    fun `inline math stays inside its Markdown paragraph while display math has its own row`() {
        val parts = markdownMathParts("**面积 \\(x^2\\)**，接着读 \uE000\n\\[z\\]\n结尾")
        assertEquals(3, parts.size)
        val prose = parts[0] as MathPart.Prose
        val (token, tex) = prose.formulas.entries.single()
        assertEquals("x^2", tex)
        assertEquals("**面积 $token**，接着读 \uE000\n", prose.text)
        assertTrue(token != '\uE000')
        assertEquals(MathPart.Display("z"), parts[1])
        assertEquals(MathPart.Prose("\n结尾", emptyMap()), parts[2])
    }

    @Test
    fun `纯文本原样返回单段`() {
        val result = segments("雨是从傍晚开始下的。")
        assertEquals(1, result.size)
        assertEquals(ContentSegment.Text("雨是从傍晚开始下的。"), result.single())
    }

    @Test
    fun `行间公式切成公式段`() {
        val result = segments("前\n$$\na^2 + b^2 = c^2\n$$\n后")
        assertEquals(3, result.size)
        val formula = result[1] as ContentSegment.Formula
        assertEquals("a^2 + b^2 = c^2", formula.tex)
        assertTrue(formula.display)
        assertEquals(ContentSegment.Text("前\n"), result[0])
        assertEquals(ContentSegment.Text("\n后"), result[2])
    }

    @Test
    fun `反斜杠方括号也是行间公式`() {
        val result = segments("\\[\\frac{1}{2}\\]")
        assertEquals(1, result.size)
        val formula = result.single() as ContentSegment.Formula
        assertEquals("\\frac{1}{2}", formula.tex)
        assertTrue(formula.display)
    }

    @Test
    fun `行内公式`() {
        val result = segments("面积是 $\\pi r^2$ 左右")
        assertEquals(3, result.size)
        val formula = result[1] as ContentSegment.Formula
        assertEquals("\\pi r^2", formula.tex)
        assertTrue(!formula.display)
    }

    @Test
    fun `反斜杠圆括号也是行内公式`() {
        val result = segments("设 \\(x=1\\) 即可")
        val formula = result[1] as ContentSegment.Formula
        assertEquals("x=1", formula.tex)
        assertTrue(!formula.display)
    }

    @Test
    fun `金额不被当成公式`() {
        // 闭引号前面是空格 → 不成对
        val result = segments("苹果 $5 和香蕉 $10")
        assertEquals(1, result.size)
        assertTrue(result.single() is ContentSegment.Text)
    }

    @Test
    fun `开引号后紧跟空白不算公式`() {
        val result = segments("价格 $ 100 $ 元")
        assertEquals(1, result.size)
    }

    @Test
    fun `没闭合的公式按纯文本`() {
        val result = segments("算一下 $$\na+b")
        assertEquals(1, result.size)
        assertTrue(result.single() is ContentSegment.Text)
    }

    @Test
    fun `围栏代码块里的美元号不切`() {
        val content = """
            看看这段：

            ```
            echo ${'$'}PATH 和 ${'$'}HOME
            ```

            完毕。
        """.trimIndent()
        val result = segments(content)
        assertEquals(1, result.size)
        assertTrue(result.single() is ContentSegment.Text)
    }

    @Test
    fun `行内代码里的美元号不切`() {
        val result = segments("用 `echo \$HOME` 就行")
        assertEquals(1, result.size)
        assertTrue(result.single() is ContentSegment.Text)
    }

    @Test
    fun displayFormulaOwnsItsIndentedLinesAndMarkdownLookingLabels() {
        val content = "\\[\nA[1]\n\n    a + b\n\n[1]: value\n\n\\]\n\n[1]"
        val range = mathSourceRanges(content).single()
        assertEquals(content.substringBeforeLast("\n\n[1]"), content.substring(range))
        assertTrue((segments(content).first() as ContentSegment.Formula).tex.contains("a + b"))
    }

    @Test
    fun `多个公式交替切分`() {
        val result = segments("\$a\$\$b\$")
        // `$a$` 与 `$b$` 相邻
        assertEquals(2, result.size)
        assertEquals("a", (result[0] as ContentSegment.Formula).tex)
        assertEquals("b", (result[1] as ContentSegment.Formula).tex)
    }

    @Test
    fun `空正文返回空列表`() {
        assertTrue(segments("").isEmpty())
    }

    @Test
    fun `没有公式标记时不做多余工作`() {
        val result = segments("一段没有公式的很长的正文。".repeat(50))
        assertEquals(1, result.size)
    }

    @Test
    fun `公式两侧斜杠转义的美元号不被当成闭合`() {
        val result = segments("""$\$5$""")
        val formula = result.single() as ContentSegment.Formula
        assertEquals("""\$5""", formula.tex)
    }

    // ── Delimited LaTeX hardening ─────────────────────────────────────────────

    @Test
    fun `bare display environments without dollar delimiters are extracted`() {
        val content = """
            前文
            \begin{align*}
            a &= \frac{1}{2} \\
            b &= \sum_{k=1}^{n} k
            \end{align*}
            后文
        """.trimIndent()
        val result = segments(content)
        val formulas = result.filterIsInstance<ContentSegment.Formula>()
        assertEquals(1, formulas.size)
        assertTrue(formulas.single().display)
        assertTrue(formulas.single().tex.startsWith("\\begin{align*}"))
        assertTrue(formulas.single().tex.endsWith("\\end{align*}"))
        assertEquals(listOf(content.substring(content.indexOf("\\begin"), content.indexOf("\\end{align*}") + "\\end{align*}".length)),
            mathSourceRanges(content).map { content.substring(it) })
    }

    @Test
    fun `nested display environments match outer closing tag`() {
        val content = """
            \begin{cases}
            \begin{pmatrix} 1 & 0 \\ 0 & 1 \end{pmatrix}, & x > 0 \\
            0, & x \le 0
            \end{cases}
        """.trimIndent()
        val result = segments(content)
        val formula = result.single() as ContentSegment.Formula
        assertTrue(formula.display)
        assertEquals(content, formula.tex)
    }

    @Test
    fun `inline dollar math allows inner boundary spaces when math cues are present`() {
        val result = segments("分式 \$ \\frac{1}{2} \$ 和 \$ a_n = 1 \$ 以及 \$ x + y \$")
        val formulas = result.filterIsInstance<ContentSegment.Formula>()
        assertEquals(listOf("\\frac{1}{2}", "a_n = 1", "x + y"), formulas.map { it.tex })
        assertTrue(formulas.all { !it.display })
    }

    @Test
    fun `currency strings remain rejected even with operators or spaces`() {
        val cases = listOf(
            "苹果 \$5 和香蕉 \$10",
            "价格 \$ 100 \$ 元",
            "预算 \$100 USD",
            "合计 \$5 + \$10 共 15 美元",
            "区间 \$10 to \$20",
            "从 \$5到\$10 不等",
        )
        for (sample in cases) {
            val result = segments(sample)
            assertTrue("Expected no formula in: $sample, got $result",
                result.none { it is ContentSegment.Formula })
        }
    }

    @Test
    fun `escaped dollar before real inline formula does not swallow prose`() {
        val result = segments("花费 \\\$5，而 \$x+1\$ 成立")
        val formulas = result.filterIsInstance<ContentSegment.Formula>()
        assertEquals(1, formulas.size)
        assertEquals("x+1", formulas.single().tex)
    }

    @Test
    fun `blockquote prefixes are stripped inside quoted display equations but math greater-than is kept`() {
        val quoted = "> 引理：\n> $$\n> \\sum_{k=1}^n a_k = 0\n> $$\n> 完"
        val quotedParts = segments(quoted)
        val quotedFormula = quotedParts.filterIsInstance<ContentSegment.Formula>().single()
        assertTrue(quotedFormula.display)
        assertEquals("\\sum_{k=1}^n a_k = 0", quotedFormula.tex)
        assertFalse(quotedFormula.tex.contains(">"))

        val unquoted = "$$\nf(x)\n> 0\n$$"
        val unquotedFormula = segments(unquoted).filterIsInstance<ContentSegment.Formula>().single()
        assertTrue(unquotedFormula.display)
        assertTrue(unquotedFormula.tex.contains("> 0"))
    }

    @Test
    fun `indented list continuations with math are not misclassified as code blocks`() {
        val listItem = "    - 子项 \$\\frac{1}{2}\$"
        val listFormulas = segments(listItem).filterIsInstance<ContentSegment.Formula>()
        assertEquals(listOf("\\frac{1}{2}"), listFormulas.map { it.tex })

        val continuation = "1. 第一条\n\n    续行 \$x^2\$ 成立"
        val contFormulas = segments(continuation).filterIsInstance<ContentSegment.Formula>()
        assertEquals(listOf("x^2"), contFormulas.map { it.tex })

        val realCode = "看代码：\n\n    echo \$PATH and \$HOME"
        assertTrue(segments(realCode).none { it is ContentSegment.Formula })
    }

    @Test fun referenceLinksProtectTextOnlyWhenTheirLabelResolves() {
        val source = "[cost \$x\$][Ref] and [x₀][] and [x₀] and [unresolved \$y\$].\n\n[ref]: /a\n[x₀]: /b"
        assertEquals(listOf("\$y\$"), mathSourceRanges(source).map(source::substring))
    }

    @Test fun indentedBulletsKeepInlineCodeAndIndentedCodeRemainsLiteral() {
        val source = "    - use ``code ` \$hidden\$ `` then \$x\$\n        print(\"\$code\$\")\n\n" +
            "1. real list\n\n        val name = \"\$value\$\"\n\n\$\$a\$\$\n\n    print(\"\$literal\$\")"
        assertEquals(listOf("\$x\$", "\$\$a\$\$"), mathSourceRanges(source).map(source::substring))
    }

    @Test fun currencyAndUnclosedDelimitersDoNotConsumeTheFollowingFormula() {
        val currency = "It costs \$10/mo and \$x\$ is a variable."
        assertEquals(listOf("\$x\$"), mathSourceRanges(currency).map(currency::substring))
        val streaming = "\\(unfinished\nnext \\(x\\)"
        assertEquals(listOf("\\(x\\)"), mathSourceRanges(streaming).map(streaming::substring))
        val escaped = "\$\$x+\\\$\$\$\nnext \$y\$"
        assertEquals(listOf("\$\$x+\\\$\$\$", "\$y\$"), mathSourceRanges(escaped).map(escaped::substring))
    }

    @Test fun quoteMarkersAreRemovedOnlyToTheDepthOfTheOpener() {
        val ordinary = "\$\$\n> 0\n\$\$"
        assertEquals("> 0", (segments(ordinary).single() as ContentSegment.Formula).tex)
        val quoted = "> \$\$\n> f(x)\n> > 0\n> \$\$"
        assertEquals("f(x)\n> 0", (segments(quoted).single() as ContentSegment.Formula).tex)
    }


    @Test fun webAddressesAndHtmlAttributesAreLiteralEvenWhenTheyContainDollars() {
        val source = "Go to https://example.org/\$url\$/page or <span title='\$attr\$'>see \$x\$</span>."
        assertEquals(listOf("\$x\$"), mathSourceRanges(source).map(source::substring))
    }

    @Test fun gfmTableWithoutOuterPipesKeepsBareMathInsideEachCell() {
        val source = "a | b\n--- | ---\nx² = 1 | y² = 2"
        val prose = markdownMathParts(source).single() as MathPart.Prose
        assertEquals(listOf("x^{2} = 1", "y^{2} = 2"), prose.formulas.values.toList())
        assertEquals("a | b\n--- | ---\n# | #", prose.text.map { if (it in prose.formulas) '#' else it }.joinToString(""))
        assertEquals(listOf("x² = 1", "y² = 2"), mathSourceRanges(source).map(source::substring))
    }

    @Test fun crlfTablesAndFollowingFormulasKeepOriginalSourceOffsets() {
        for (newline in listOf("\n", "\r\n")) {
            val source = listOf("a | b", "--- | ---", "x² = 1 | y² = 2", "", "then \\(z\\)").joinToString(newline)
            val expected = listOf("x² = 1", "y² = 2", "\\(z\\)")
            assertEquals(expected.map { source.indexOf(it) until source.indexOf(it) + it.length }, mathSourceRanges(source))
            val prose = markdownMathParts(source).single() as MathPart.Prose
            assertEquals(source.replace("x² = 1", "#").replace("y² = 2", "#").replace("\\(z\\)", "#"),
                prose.text.map { if (it in prose.formulas) '#' else it }.joinToString(""))
        }
    }
}
