package com.simplechat.app.ui.markdown

import com.hrm.latex.parser.LatexParser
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

    // ── TeX normalization inside delimited formulas ───────────────────────────

    @Test
    fun `normalizeFormulaTex converts unicode math symbols and unsupported integral commands`() {
        assertEquals("x_{0} + a_{n} + u_{n}'", normalizeFormulaTex("x₀ + aₙ + uₙ′"))
        assertEquals("(-1)^{n} + n^{2}", normalizeFormulaTex("(-1)ⁿ + n²"))
        assertEquals("\\sum_{k=1}^{n-1} a_{k} \\le \\int_{x_{0}}^{x} \\varepsilon\\,dt",
            normalizeFormulaTex("Σ_{k=1}^{n−1} aₖ ⩽ ∫_{x₀}^{x} ε\\,dt"))
        assertEquals("\\Sigma^{-1} + \\Sigma^T", normalizeFormulaTex("Σ^{-1} + Σ^T"))
        assertEquals("\\prod \\iint \\iiint \\oint", normalizeFormulaTex("∏ ∬ ∭ ∮"))
        assertEquals("\\int\\!\\!\\int\\!\\!\\int\\!\\!\\int f", normalizeFormulaTex("\\iiiint f"))
        assertEquals("\\int\\cdots\\int f", normalizeFormulaTex("\\idotsint f"))
        assertEquals("\\le \\ge \\ne \\approx \\Rightarrow \\to \\infty \\in \\cdot \\times \\pm \\partial \\nabla \\forall \\exists",
            normalizeFormulaTex("⩽ ⩾ ≠ ≈ ⇒ → ∞ ∈ · × ± ∂ ∇ ∀ ∃"))
        assertEquals("\\sigma + \\delta + \\pi + \\varepsilon", normalizeFormulaTex("σ + δ + π + ε"))
    }

    // ── Real standalone & inline bare math snippets from device (#6 / #9) ────

    @Test
    fun `standalone bare equations from device render as display math`() {
        val abel = "σₙ = Aₙbₙ + Σ_{k=1}^{n−1} Aₖ(bₖ − b_{k+1}),"
        val abelSegs = segments(abel)
        val abelFormula = abelSegs.single() as ContentSegment.Formula
        assertTrue(abelFormula.display)
        assertEquals("\\sigma_{n} = A_{n}b_{n} + \\sum_{k=1}^{n-1} A_{k}(b_{k} - b_{k+1}),", abelFormula.tex)
        assertEquals(listOf(abel), mathSourceRanges(abel).map { abel.substring(it) })

        val integral = "Σuₙ(x) − Σuₙ(x₀) = ∫_{x₀}^{x} Σ uₙ′(t) dt = ∫_{x₀}^{x} g(t) dt,"
        val intSegs = segments(integral)
        val intFormula = intSegs.single() as ContentSegment.Formula
        assertTrue(intFormula.display)
        assertEquals(
            "\\sum u_{n}(x) - \\sum u_{n}(x_{0}) = \\int_{x_{0}}^{x} \\sum u_{n}'(t)\\,dt = \\int_{x_{0}}^{x} g(t)\\,dt,",
            intFormula.tex,
        )
        // Ensures CommonMark never sees bare `_` pairs around ∫_{x₀}^{x}.
        val intParts = markdownMathParts(integral)
        assertEquals(1, intParts.size)
        assertTrue(intParts.single() is MathPart.Display)

        val product = "Σ aₙ(x) bₙ(x)"
        val prodFormula = segments(product).single() as ContentSegment.Formula
        assertTrue(prodFormula.display)
        assertEquals("\\sum a_{n}(x) b_{n}(x)", prodFormula.tex)
    }

    @Test
    fun `inline bare summations subscripts and fractions from device extract cleanly`() {
        val line1 = "1. 部分和 Aₙ(x) = Σ_{k=1}^{n} aₖ(x) 在 I 上**一致有界**：存在 M，使 |Aₙ(x)| ⩽ M 对所有 n、x 成立；"
        val f1 = segments(line1).filterIsInstance<ContentSegment.Formula>()
        assertEquals(listOf("A_{n}(x) = \\sum_{k=1}^{n} a_{k}(x)", "|A_{n}(x)| \\le M"), f1.map { it.tex })
        assertTrue(f1.all { !it.display })
        assertTrue(segments(line1).filterIsInstance<ContentSegment.Text>().none { '_' in it.text })

        val line2 = "记 σₙ = Σ_{k=1}^n aₖbₖ，用 Aₖ 改写，"
        val f2 = segments(line2).filterIsInstance<ContentSegment.Formula>()
        assertEquals(listOf("\\sigma_{n} = \\sum_{k=1}^n a_{k}b_{k}", "A_{k}"), f2.map { it.tex })

        val line3 = """再用 Cauchy 准则加"bₖ − b_{k+1} ⩾ 0 且总和有界"就能压住尾巴。"""
        val f3 = segments(line3).filterIsInstance<ContentSegment.Formula>()
        assertEquals(listOf("b_{k} - b_{k+1} \\ge 0"), f3.map { it.tex })

        val line4 = "要求 bₖ − b_{k+1} 不变号"
        val f4 = segments(line4).filterIsInstance<ContentSegment.Formula>()
        assertEquals(listOf("b_{k} - b_{k+1}"), f4.map { it.tex })

        val line5 = "**典型用法**：aₙ = sin(nx) 或 cos(nx)，它的部分和有界（|Σ sin kx| ⩽ 1/|sin(x/2)|，在远离 2kπ 的区间上一致有界），bₙ = 1/n 递减趋于 0。"
        val f5 = segments(line5).filterIsInstance<ContentSegment.Formula>()
        assertEquals(
            listOf(
                "a_{n} = \\sin(nx)",
                "|\\sum \\sin kx| \\le \\frac{1}{|\\sin(x/2)|}",
                "2k\\pi",
                "b_{n} = \\frac{1}{n}",
            ),
            f5.map { it.tex },
        )

        val line6 = "Σ sin(nx)/n、Σ cos(nx)/n 在任一 [δ, 2π−δ] 上一致收敛"
        val f6 = segments(line6).filterIsInstance<ContentSegment.Formula>()
        assertEquals(
            listOf(
                "\\sum \\frac{\\sin(nx)}{n}",
                "\\sum \\frac{\\cos(nx)}{n}",
                "[\\delta, 2\\pi-\\delta]",
            ),
            f6.map { it.tex },
        )

        val line7 = "**典型用法**：Σ (−1)ⁿ/n · arctan(nx) 之类——先有 Σ(−1)ⁿ/n 收敛（或 Σ aₙ 一致收敛）"
        val f7 = segments(line7).filterIsInstance<ContentSegment.Formula>()
        assertEquals(
            listOf(
                "\\sum \\frac{(-1)^{n}}{n} \\cdot \\arctan(nx)",
                "\\sum \\frac{(-1)^{n}}{n}",
                "\\sum a_{n}",
            ),
            f7.map { it.tex },
        )

        val line8 = "**反例提醒**：Σ sin(n²x)/n² 处处连续但导数级数未必一致收敛；Σ x/(1+n²x²) 说明逐项求导失败的情形。"
        val f8 = segments(line8).filterIsInstance<ContentSegment.Formula>()
        assertEquals(
            listOf(
                "\\sum \\frac{\\sin(n^{2}x)}{n^{2}}",
                "\\sum \\frac{x}{1+n^{2}x^{2}}",
            ),
            f8.map { it.tex },
        )

        val line9 = "**结论**：Σ aₙ(x)bₙ(x) 在 I 上一致收敛。1. Σ aₙ(x) 在 I 上一致收敛；设 Σuₙ′ 一致收敛到 g；改用 Σ cos(nx)"
        val f9 = segments(line9).filterIsInstance<ContentSegment.Formula>()
        assertEquals(
            listOf(
                "\\sum a_{n}(x)b_{n}(x)",
                "\\sum a_{n}(x)",
                "\\sum u_{n}'",
                "\\sum \\cos(nx)",
            ),
            f9.map { it.tex },
        )
    }

    @Test
    fun `long inline inequality chain splits into wrap-friendly chunks without leaking underscores`() {
        val text = "设 N 使余项 sup|R_N(x)| < ε/3（一致收敛给的），则 |S(x) − S(x₀)| ⩽ |S_N(x) − S_N(x₀)| + |R_N(x)| + |R_N(x₀)| < |S_N(x) − S_N(x₀)| + 2ε/3，"
        val segs = segments(text)
        val formulas = segs.filterIsInstance<ContentSegment.Formula>()
        val texts = segs.filterIsInstance<ContentSegment.Text>()

        // No bare underscore left in prose for CommonMark to eat as italics.
        assertTrue("Leaked underscore in text segments: $texts", texts.none { '_' in it.text })
        assertTrue(formulas.all { !it.display })
        assertEquals("\\sup|R_N(x)| < \\frac{\\varepsilon}{3}", formulas.first().tex)
        // Chain must split into multiple compact wrap-friendly chunks (at least 4 chunks after sup|R_N(x)|).
        assertTrue("Expected wrap-friendly split, got ${formulas.size}: ${formulas.map { it.tex }}", formulas.size >= 5)
        assertTrue(formulas.any { it.tex.contains("\\frac{2\\varepsilon}{3}") })
        // Source ranges must match exact substrings in original text and stay compact.
        val ranges = mathSourceRanges(text)
        assertEquals(formulas.size, ranges.size)
        for (r in ranges) {
            assertTrue("Inline math chunk too wide to wrap nicely: '${text.substring(r)}'", (r.last - r.first + 1) <= 30)
        }
    }

    @Test
    fun `continuity paragraph snippets extract S_N and epsilon fractions cleanly`() {
        val intro = "**连续性**（标准 ε/3 手法）：取 x₀ ∈ I，任给 ε>0，"
        val fIntro = segments(intro).filterIsInstance<ContentSegment.Formula>()
        assertEquals(listOf("\\frac{\\varepsilon}{3}", "x_{0} \\in I", "\\varepsilon>0"), fIntro.map { it.tex })

        val tail = "而 S_N 是有限和、连续，取 δ 使 |x−x₀| <δ 时 |S_N(x) − S_N(x₀)| < ε/3，就得到 < ε。"
        val fTail = segments(tail).filterIsInstance<ContentSegment.Formula>()
        assertEquals(
            listOf("S_N", "|x-x_{0}| <\\delta", "|S_N(x) - S_N(x_{0})| < \\frac{\\varepsilon}{3}"),
            fTail.map { it.tex },
        )
        assertTrue(segments(tail).filterIsInstance<ContentSegment.Text>().none { '_' in it.text })

        val deriv = "两边除以 x−x₀ 令 x→x₀，就得到 S′(x₀) = g(x₀)。把 Σaₙ 的尾巴拆开，且 lim_{n→∞} bₙ = 0。"
        val fDeriv = segments(deriv).filterIsInstance<ContentSegment.Formula>()
        assertEquals(
            listOf("x-x_{0}", "x\\to x_{0}", "S'(x_{0}) = g(x_{0})", "\\sum a_{n}", "\\lim_{n\\to\\infty} b_{n} = 0"),
            fDeriv.map { it.tex },
        )
    }

    @Test
    fun `bare tex commands outside dollar signs are extracted and incomplete streaming braces stay text`() {
        val text = "计算 \\frac{1}{2} + \\dfrac{a+b}{c} 和 \\sum_{k=1}^{n} a_k 与 \\int_{0}^{1} x^2 dx 还有 \\sqrt[3]{x+1} 及 \\lim_{n \\to \\infty} a_n"
        val formulas = segments(text).filterIsInstance<ContentSegment.Formula>()
        assertTrue(formulas.any { it.tex == "\\frac{1}{2} + \\dfrac{a+b}{c}" })
        assertTrue(formulas.any { it.tex == "\\sum_{k=1}^{n} a_k" })
        assertTrue(formulas.any { it.tex == "\\int_{0}^{1} x^2\\,dx" })
        assertTrue(formulas.any { it.tex == "\\sqrt[3]{x+1}" })
        assertTrue(formulas.any { it.tex == "\\lim_{n \\to \\infty} a_n" })

        // Unclosed streaming brace stays plain text.
        val streaming = "正在输出 \\frac{1}{"
        assertTrue(segments(streaming).none { it is ContentSegment.Formula })
    }

    @Test
    fun `bold emphasis around bare math keeps markdown delimiters intact`() {
        val text = "分工是：**aₙ(x) 管\"大小和振荡\"（部分和要有界），bₙ(x) 管\"单调趋于零\"**。"
        val parts = markdownMathParts(text)
        val prose = parts.single() as MathPart.Prose
        assertEquals(2, prose.formulas.size)
        assertTrue(prose.text.contains("**"))
        assertEquals(listOf("a_{n}(x)", "b_{n}(x)"), prose.formulas.values.toList())
    }

    @Test
    fun `false positive guards protect prose slashes snake_case dates counts URLs and markdown emphasis`() {
        val nonMathCases = listOf(
            "证明骨架（Abel 分部求和 / 求和公式）：",
            "字段名 foo_bar 和 version_code 与 MAX_RETRY_COUNT 以及 test_1 和 log_file、max_retry、min_height",
            "日期 2026/12/02，本次对话 6/6 条消息，已启用 0/3 预设，支持 24/7 服务",
            "做一次 A/B 测试，检查 I/O 吞吐、N/A 项和 UI/UX 细节",
            "布尔值 true/false、选项 yes/no 或 and/or，协议 HTTP/1.1，速度 10 km/h 或 5 m/s",
            "访问 https://example.com/a_b/x^2/1/n 查看路径 /usr/bin/a_b",
            "这是 _斜体_ 和 _italic_ 与 **加粗** 文本",
            "代码里的 `Σ_{k=1}^{n} aₖ` 和 `sin(nx)/n` 不应被切分",
            "```\nΣ_{k=1}^{n} aₖ(x)\n∫_{x₀}^{x} g(t) dt\n```",
            "表头 | A | B |\n| --- | --- |\n| 1 | 2 |",
        )
        for (sample in nonMathCases) {
            val result = segments(sample)
            assertTrue("False positive formula in '$sample': $result",
                result.none { it is ContentSegment.Formula })
        }
    }

    @Test
    fun `all normalized formulas from device parse cleanly with LatexParser`() {
        val samples = listOf(
            "σₙ = Aₙbₙ + Σ_{k=1}^{n−1} Aₖ(bₖ − b_{k+1}),",
            "Σuₙ(x) − Σuₙ(x₀) = ∫_{x₀}^{x} Σ uₙ′(t) dt = ∫_{x₀}^{x} g(t) dt,",
            "Σ aₙ(x) bₙ(x)",
            "1. 部分和 Aₙ(x) = Σ_{k=1}^{n} aₖ(x) 在 I 上一致有界：存在 M，使 |Aₙ(x)| ⩽ M",
            "记 σₙ = Σ_{k=1}^n aₖbₖ，用 Aₖ 改写，bₖ − b_{k+1} ⩾ 0",
            "（|Σ sin kx| ⩽ 1/|sin(x/2)|，在远离 2kπ），bₙ = 1/n",
            "Σ sin(nx)/n、Σ cos(nx)/n 在任一 [δ, 2π−δ] 上一致收敛",
            "Σ (−1)ⁿ/n · arctan(nx) 与 Σ(−1)ⁿ/n 与 Σ sin(n²x)/n² 与 Σ x/(1+n²x²)",
            "设 sup|R_N(x)| < ε/3，则 |S(x) − S(x₀)| ⩽ |S_N(x) − S_N(x₀)| + |R_N(x)| + |R_N(x₀)| < |S_N(x) − S_N(x₀)| + 2ε/3",
        )
        val parser = LatexParser()
        var formulaCount = 0
        for (sample in samples) {
            for (seg in segments(sample)) {
                if (seg is ContentSegment.Formula) {
                    formulaCount++
                    val parsed = parser.parseWithDiagnostics(seg.tex)
                    assertTrue("LatexParser errors for '${seg.tex}': ${parsed.diagnostics}",
                        parsed.diagnostics.isEmpty())
                }
            }
        }
        assertTrue(formulaCount >= 20)
    }

    // ── Regression tests from code-auditor review (#16) ──────────────────────

    @Test
    fun `unclosed streaming delimited and bare math never leaks partial formulas`() {
        val streamingCases = listOf(
            "算一下 $$\n\\frac{1}{2}",
            "\$\$a + b\$",
            "计算 \$\\frac{1}{2} + x",
            "\\(\\sum_{k=1}^n a_k",
            "\\begin{align*}\na &= \\frac{1}{2}",
            "σₙ = Aₙbₙ + Σ_{k=1}^{",
            "σₙ = Aₙbₙ + Σ_{k=1}^{n",
            "σₙ = Aₙbₙ + Σ_{k=1}^",
            "正在计算 a + \\frac{1}{",
        )
        for (sample in streamingCases) {
            val result = segments(sample)
            assertEquals("Expected single plain Text segment for streaming '$sample', got $result", 1, result.size)
            assertEquals(ContentSegment.Text(sample), result.single())
        }

        // Currency `$5` on the same line must NOT suppress real bare math after it.
        val currencyThenMath = "苹果 \$5，Σ aₙ 收敛"
        val formulas = segments(currencyThenMath).filterIsInstance<ContentSegment.Formula>()
        assertEquals(listOf("\\sum a_{n}"), formulas.map { it.tex })
    }

    @Test
    fun `prose false positives guard unit rates non-equation standalone lines and hyphenated greek`() {
        val unitRatesAndLabels = listOf(
            "帧率 60/s，周期 3/d，时薪 100/h，剂量 5/g，每周 2/w，每年 10/y，编号 p/1",
            "补充 ω-3 脂肪酸，检查 α-1 受体与 β-2 指标",
            "房间面积 100m² 或体积 20m³",
        )
        for (sample in unitRatesAndLabels) {
            val result = segments(sample)
            assertTrue("False positive in '$sample': $result",
                result.none { it is ContentSegment.Formula })
        }

        // Non-equation standalone lines must NOT promote to centered DisplayFormula cards.
        for (standalone in listOf("H₂O", "CO₂", "100m²", "x₀")) {
            val result = segments(standalone)
            assertTrue("Should not promote '$standalone' to display formula: $result",
                result.none { it is ContentSegment.Formula && it.display })
        }
    }

    @Test
    fun `medium edge cases sqrt multi-digit mathrm indented env close and sin squared denominator`() {
        assertEquals("\\sqrt{10} + \\sqrt{25} + \\sqrt{x_{0}} + \\sqrt{\\pi}",
            normalizeFormulaTex("√10 + √25 + √x₀ + √π"))
        assertEquals("\\mathrm{sin} + \\operatorname{log}",
            convertBareMathToLatex("\\mathrm{sin} + \\operatorname{log}"))
        assertEquals("\\frac{1}{\\sin^2 x} + \\frac{\\sin^2 x}{2}",
            convertBareSlashesToFractions("1/\\sin^2 x + \\sin^2 x/2"))

        val indentedEndEnv = "\\begin{align*}\na &= 1\n\n    \\end{align*}"
        val envFormulas = segments(indentedEndEnv).filterIsInstance<ContentSegment.Formula>()
        assertEquals(1, envFormulas.size)
        assertTrue(envFormulas.single().display)
        assertEquals(indentedEndEnv, envFormulas.single().tex)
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
