package com.simplechat.app.ui.markdown

import com.hrm.latex.parser.LatexParser
import com.simplechat.app.markdown.ContentSegment
import com.simplechat.app.markdown.convertBareMathToLatex
import com.simplechat.app.markdown.convertBareSlashesToFractions
import com.simplechat.app.markdown.mathSourceRanges
import com.simplechat.app.markdown.normalizeFormulaTex
import com.simplechat.app.markdown.splitMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BareMathSplitTest {
    private fun segments(content: String) = splitMath(content)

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
}
