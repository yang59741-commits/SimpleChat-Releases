package com.simplechat.app.ui.markdown

import com.simplechat.app.markdown.ContentSegment
import com.simplechat.app.markdown.convertBareMathToLatex
import com.simplechat.app.markdown.convertBareSlashesToFractions
import com.simplechat.app.markdown.extractBareMath
import com.simplechat.app.markdown.mathSourceRanges
import com.simplechat.app.markdown.normalizeFormulaTex
import org.junit.Assert.assertEquals
import org.junit.Test

class BareMathNormalizerRegressionTest {
    @Test fun multiplicationFollowingDivisionStaysOutsideTheDenominator() {
        assertEquals("\\frac{a}{b}*c", convertBareSlashesToFractions("a/b*c"))
        assertEquals("\\frac{a}{b*c}", convertBareSlashesToFractions("a/(b*c)"))
    }

    @Test fun covarianceComponentsAndPowersRemainGreekLetters() {
        assertEquals("\\Sigma_{ij} = \\rho\\sigma_{i}\\sigma_{j}",
            normalizeFormulaTex("Σ_{ij} = ρσᵢσⱼ"))
        assertEquals("\\Sigma_i + \\Sigma^2 - \\Sigma", normalizeFormulaTex("Σ_i + Σ^2 - Σ"))
        assertEquals("\\sum_{i=1}^{n} x_{i}", normalizeFormulaTex("Σ_{i=1}^{n} xᵢ"))
        assertEquals("\\varepsilon+\\epsilon+\\varphi+\\phi", normalizeFormulaTex("ε+ϵ+φ+ϕ"))
    }

    @Test fun integralDifferentialsLeaveTextCommandsUntouched() {
        assertEquals("\\text{in dx} + \\int f\\,dx", convertBareMathToLatex("\\text{in dx} + ∫ f dx"))
    }

    @Test fun separatedCitationLabelsRemainOutsideMathRanges() {
        for (label in listOf("[1]", "[1, 2]", "[C1]", "[[cite: 1]]", "【１，２】", "【【１】】")) {
            val prefix = "Σ_{k=1}^n a_k"
            val source = "$prefix $label"
            val ranges = mathSourceRanges(source)
            assertEquals(listOf(0 until prefix.length), ranges)
        }
        val indexed = "x² = a[1]"
        assertEquals(listOf(indexed.indices), mathSourceRanges(indexed))
    }

    @Test fun proseAndUnitsRemainContiguousAroundTheActualFormula() {
        val prefix = ("- 普通中文，面积 10 m²，详见 https://example.test/notes\n").repeat(1600)
        val text = prefix + "**结论**：x²。"
        val out = mutableListOf<ContentSegment>()
        val ranges = mutableListOf<IntRange>()
        extractBareMath(text, 0, text.length, out) { ranges += it }
        assertEquals(listOf(ContentSegment.Text(prefix + "**结论**："), ContentSegment.Formula("x^{2}", false),
            ContentSegment.Text("。")), out)
        assertEquals(listOf(text.indexOf("x²") until text.indexOf("x²") + 2), ranges)
    }
}

