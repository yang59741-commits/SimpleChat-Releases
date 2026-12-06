package com.simplechat.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechTablePlanTest {

    @Test
    fun `non-table message keeps exact prepareForSpeech output`() {
        val markdown = "（轻笑）先设总用量 = 1 亿 token，具体看 [文档](https://example.com)[1]。"
        val blocks = planSpeechBlocks(markdown, filterStageDirections = true, normalizeProsody = true)
        assertEquals(1, blocks.size)
        val prose = blocks.single() as SpeechBlock.Prose
        assertEquals(
            prepareForSpeech(markdown, filterStageDirections = true, normalizeProsody = true),
            prose.text,
        )
    }

    @Test
    fun `splits prose and table with surrounding context while preserving table parentheses`() {
        val markdown = """
            ### 一亿 token 的钱，要看把 85% 怎么算

            先设总用量 = 1 亿 token，其中 85% 走缓存、15% 按原价。

            | 情形 | 算式 | 合计 |
            | --- | --- | --- |
            | ① 缓存写入（1h TTL），这 1 亿确实是最初写进缓存 | ${'$'}8500\text{万}\times 16 + 1500\text{万}\times 8${'$'} | 1480 美元 |
            | ② 缓存写入（5min TTL） | ${'$'}8500\text{万}\times 10 + 1500\text{万}\times 8${'$'} | 970 美元 |
            | ③ 缓存命中（后续请求反复重读） | ${'$'}8500\text{万}\times 0.20 + 1500\text{万}\times 8${'$'} | 137 美元 |

            换算成人民币（按 1 美元 ≈ 7.2 元粗算）差距非常明显。
        """.trimIndent()

        val blocks = planSpeechBlocks(markdown, filterStageDirections = true, normalizeProsody = true)
        assertEquals(3, blocks.size)
        val before = blocks[0] as SpeechBlock.Prose
        val table = blocks[1] as SpeechBlock.Table
        val after = blocks[2] as SpeechBlock.Prose

        assertTrue(before.text.contains("先设总用量 = 1 亿 token"))
        assertEquals(listOf("情形", "算式", "合计"), table.table.headers)
        assertEquals(3, table.table.rows.size)
        assertTrue(table.table.rows[0][0].contains("（1h TTL）"))
        assertTrue(table.table.rows[1][0].contains("（5min TTL）"))
        assertTrue(table.contextBefore.contains("先设总用量"))
        assertTrue(table.contextAfter.contains("换算成人民币"))
        // 正文里的圆括号仍遵循 filterStageDirections=true
        assertFalse(after.text.contains("7.2"))
        // 复杂多列+算式表应走 Flash 口语化摘要而非简单直读
        assertFalse(isSimpleSpokenTable(table.table))
    }

    @Test
    fun `pipes inside fenced code blocks are never parsed as tables`() {
        val markdown = """
            先看示例：

            ```markdown
            | A | B |
            | --- | --- |
            | 1 | 2 |
            ```

            结束。
        """.trimIndent()

        val blocks = planSpeechBlocks(markdown)
        assertEquals(1, blocks.size)
        val prose = blocks.single() as SpeechBlock.Prose
        assertTrue(prose.text.contains("先看示例"))
        assertTrue(prose.text.contains("结束"))
        assertFalse(prose.text.contains("|"))
    }

    @Test
    fun `supports bare pipe tables escaped pipes and inline code pipes`() {
        val markdown = """
            参数 | 说明
            --- | ---
            `a|b` | 按位或
            转义\|符号 | 原样保留
        """.trimIndent()

        val blocks = planSpeechBlocks(markdown)
        assertEquals(1, blocks.size)
        val table = (blocks.single() as SpeechBlock.Table).table
        assertEquals(listOf("参数", "说明"), table.headers)
        assertEquals(listOf("`a|b`", "按位或"), table.rows[0])
        assertEquals(listOf("转义|符号", "原样保留"), table.rows[1])
    }

    @Test
    fun `header-only table is skipped and surrounding prose merges cleanly`() {
        val markdown = """
            前一段。

            | 项 | 值 |
            | --- | --- |

            后一段。
        """.trimIndent()

        val blocks = planSpeechBlocks(markdown)
        assertEquals(1, blocks.size)
        val prose = blocks.single() as SpeechBlock.Prose
        assertTrue(prose.text.contains("前一段"))
        assertTrue(prose.text.contains("后一段"))
        assertTrue(planSpeechBlocks("字段 | 数值\n--- | ---").isEmpty())
    }

    @Test
    fun bareUnicodeKeepsItsValueAndSimpleTablesRemainLocal() {
        val markdown = """
            | 项 | 值 |
            | --- | --- |
            | 平方 | x² |
            | 面积 | 10 m² |
            | 角度 | θ=π |
        """.trimIndent()
        val table = (planSpeechBlocks(markdown).single() as SpeechBlock.Table).table
        assertTrue(isSimpleSpokenTable(table))
        assertEquals("平方是x²；面积是10 m²；角度是θ=π。", renderSimpleTableForSpeech(table))
    }

    @Test
    fun mixedCellsRetainBareUnicodeAndVerbalizeExplicitMath() {
        assertEquals("x²；θ=π；9的平方根", cleanTableCellForSpeech("""x²；θ=π；$\sqrt{9}$""", cjk = true))
        assertEquals("x² and the square root of 9", cleanTableCellForSpeech("""x² and $\sqrt{9}$"""))
        assertEquals("θ=π", cleanTableCellForSpeech("\$θ=π\$"))
        assertFalse(isSimpleSpokenTable(MarkdownTable("", listOf("Value"), listOf(listOf("""$\sqrt{9}$""")))))
    }

    @Test
    fun `simple two-column table renders locally without triggering formula detector on currency`() {
        val markdown = """
            | 方案 | 价格 |
            | --- | --- |
            | 基础版 | $10 |
            | 专业版 | $20 |
        """.trimIndent()

        val table = (planSpeechBlocks(markdown).single() as SpeechBlock.Table).table
        assertTrue(isSimpleSpokenTable(table))
        val spoken = renderSimpleTableForSpeech(table)
        assertEquals("基础版的价格是$10；专业版的价格是$20。", spoken)
    }

    @Test
    fun `fallback verbalizes compact formula table and bridges oversized table`() {
        val compact = """
            | 情形 | 算式 |
            | --- | --- |
            | 缓存写入（1h TTL） | ${'$'}8500\text{万}\times 16${'$'} |
            | 缓存命中 | ${'$'}8500\text{万}\times 0.20${'$'} |
        """.trimIndent()
        val compactTable = (planSpeechBlocks(compact).single() as SpeechBlock.Table).table
        val compactFallback = fallbackTableForSpeech(compactTable)
        assertTrue(compactFallback.contains("1h TTL"))
        assertTrue(compactFallback.contains("乘以"))
        assertFalse(compactFallback.contains("\\times"))
        assertFalse(compactFallback.contains("$"))

        val big = buildString {
            appendLine("| 型号 | 价格 | 续航 | 重量 | 备注 |")
            appendLine("| --- | --- | --- | --- | --- |")
            repeat(6) { i ->
                appendLine("| 机型${i + 1} | ${3000 + i * 500}元 | ${12 + i}小时 | ${180 + i * 5}克 | 综合配置表现均衡适合日常使用 |")
            }
        }
        val bigTable = (planSpeechBlocks(big).single() as SpeechBlock.Table).table
        val bigFallback = fallbackTableForSpeech(bigTable)
        assertTrue(bigFallback.contains("对比表格"))
        assertTrue(bigFallback.contains("6项"))
        assertTrue(bigFallback.contains("查看屏幕"))
    }

    @Test
    fun `local math fallback preserves operators emphasis and other row values`() {
        assertEquals("2 times 3 times 4", cleanTableCellForSpeech("2 * 3 * 4"))
        assertEquals("The total is 2 times 3 times 4.", cleanTableCellForSpeech("The **total** is 2*3*4."))
        assertEquals("see the formula in the table", cleanTableCellForSpeech("""$\lesssim{9}$"""))
        val markdown = """
            | 项目 | 算式 | 结果 |
            | --- | --- | --- |
            | 根号 | $\sqrt{9}$ | 3 |
            | 边界 | $1\leq2\geq1$ | 成立 |
            | 未知 | $\geqslant{4}$ | 保留数值42 |
        """.trimIndent()
        val table = (planSpeechBlocks(markdown).single() as SpeechBlock.Table).table
        val spoken = fallbackTableForSpeech(table)
        assertTrue(spoken, spoken.contains("9的平方根"))
        assertTrue(spoken, spoken.contains("1小于等于2大于等于1"))
        assertTrue(spoken, spoken.contains("公式见表格"))
        assertTrue(spoken, spoken.contains("保留数值42"))
    }

    @Test
    fun `sanitizeTableSummaryForSpeech strips markdown prefixes parentheses and caps length`() {
        val raw = """
            ```text
            表格总结：**分为三种情形**（含税）
            - 第一种是 1 小时缓存写入，约 1480 美元[1]
            - 第二种是缓存命中（反复重读），只要 137 美元。
            ```
        """.trimIndent()

        val cleaned = sanitizeTableSummaryForSpeech(raw)
        assertFalse(cleaned.contains("```"))
        assertFalse(cleaned.contains("**"))
        assertFalse(cleaned.contains("("))
        assertFalse(cleaned.contains("（"))
        assertFalse(cleaned.contains("[1]"))
        assertFalse(cleaned.startsWith("表格总结"))
        assertTrue(cleaned.contains("含税"))
        assertTrue(cleaned.contains("1480 美元"))
        assertTrue(cleaned.contains("137 美元"))
    }

    @Test
    fun `long summaries keep complete sentences without cutting a decimal price`() {
        val summary = "首项已完成。另一项的单价为123.45元，包含配送和包装。"
        assertEquals("首项已完成。", sanitizeTableSummaryForSpeech(summary, maxChars = 19))
        assertEquals("", sanitizeTableSummaryForSpeech("该项价格为123.45元，含税包邮。", maxChars = 10))
    }

    @Test
    fun `local fallback does not send an oversized header to speech synthesis`() {
        val header = "描述".repeat(2_000)
        val block = planSpeechBlocks("| 项目 | $header | 总计 |\n|---|---|---|\n| 甲 | 3 | 6 |")
            .filterIsInstance<SpeechBlock.Table>().single()
        val spoken = fallbackTableForSpeech(block.table)
        assertTrue(spoken.isNotBlank() && spoken.length <= MAX_TABLE_SUMMARY_CHARS)
    }
}
