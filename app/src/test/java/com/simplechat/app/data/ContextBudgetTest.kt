package com.simplechat.app.data

import com.simplechat.app.net.ModelInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextBudgetTest {

    @Test
    fun `autoWorkingWindow 按已知性与模型窗口分档平衡`() {
        // 未知窗口回落保守 32K
        assertEquals(32_000, ContextBudget.autoWorkingWindow(modelWindow = 64_000, isKnownWindow = false))
        assertEquals(32_000, ContextBudget.autoWorkingWindow(modelWindow = 1_000_000, isKnownWindow = false))
        assertEquals(32_000, ContextBudget.autoWorkingWindow(modelWindow = 0, isKnownWindow = true))
        // <= 36K 直接取模型窗口
        assertEquals(16_384, ContextBudget.autoWorkingWindow(modelWindow = 16_384, isKnownWindow = true))
        assertEquals(32_768, ContextBudget.autoWorkingWindow(modelWindow = 32_768, isKnownWindow = true))
        // 36K..72K 封顶 48K
        assertEquals(40_000, ContextBudget.autoWorkingWindow(modelWindow = 40_000, isKnownWindow = true))
        assertEquals(48_000, ContextBudget.autoWorkingWindow(modelWindow = 64_000, isKnownWindow = true))
        // 72K..140K 取 64K
        assertEquals(64_000, ContextBudget.autoWorkingWindow(modelWindow = 128_000, isKnownWindow = true))
        // > 140K（200K / 262K / 1M）均衡取 96K
        assertEquals(96_000, ContextBudget.autoWorkingWindow(modelWindow = 200_000, isKnownWindow = true))
        assertEquals(96_000, ContextBudget.autoWorkingWindow(modelWindow = 1_000_000, isKnownWindow = true))
    }

    @Test
    fun `effectiveWindow 支持自动、模型上限与手动档位`() {
        // AUTO_CAP (0)
        assertEquals(96_000, ContextBudget.effectiveWindow(1_000_000, true, ContextBudget.AUTO_CAP))
        assertEquals(32_000, ContextBudget.effectiveWindow(64_000, false, ContextBudget.AUTO_CAP))
        // MODEL_MAX_CAP (-1)
        assertEquals(1_000_000, ContextBudget.effectiveWindow(1_000_000, true, ContextBudget.MODEL_MAX_CAP))
        assertEquals(ModelInfo.DEFAULT_CONTEXT_WINDOW, ContextBudget.effectiveWindow(0, false, ContextBudget.MODEL_MAX_CAP))
        // 手动档位：大窗口封顶，小窗口按自身窗口
        assertEquals(128_000, ContextBudget.effectiveWindow(1_000_000, true, 128_000))
        assertEquals(64_000, ContextBudget.effectiveWindow(64_000, true, 128_000))
        assertEquals(128_000, ContextBudget.effectiveWindow(0, false, 128_000))
        // 非法负值回退到 AUTO
        assertEquals(96_000, ContextBudget.effectiveWindow(1_000_000, true, -99))
    }

    @Test
    fun `plan 正确扣除输出预留与安全余量并计算三级阈值`() {
        val deepSeek = ModelInfo(
            id = "deepseek-flash",
            supportsThinking = true,
            contextWindow = 1_000_000,
            maxOutputTokens = 64_000,
            isKnownWindow = true,
        )
        val autoThinking = ContextBudget.plan(deepSeek, ContextBudget.AUTO_CAP, thinkingEnabled = true, userMaxTokens = null)
        assertEquals(1_000_000, autoThinking.modelWindow)
        assertTrue(autoThinking.isKnownWindow)
        assertEquals(96_000, autoThinking.effectiveWindow)
        assertEquals(24_000, autoThinking.outputReserve)
        assertEquals(7_680, autoThinking.safetyMargin)
        assertEquals(64_320, autoThinking.inputCeiling)
        assertEquals((64_320 * 0.78).toInt(), autoThinking.softCompactThreshold)
        assertEquals((64_320 * 0.95).toInt(), autoThinking.hardGuardThreshold)
        assertEquals((64_320 * 0.70).toInt(), autoThinking.attachmentPruneThreshold)
        assertFalse(autoThinking.pricingCliffWarning)

        // 非思考默认预留 8,192
        val autoNormal = ContextBudget.plan(deepSeek, ContextBudget.AUTO_CAP, thinkingEnabled = false, userMaxTokens = null)
        assertEquals(8_192, autoNormal.outputReserve)
        assertEquals(96_000 - 8_192 - 7_680, autoNormal.inputCeiling)

        // 模型上限超过 200K 触发阶梯计价警告
        val modelMax = ContextBudget.plan(deepSeek, ContextBudget.MODEL_MAX_CAP, thinkingEnabled = false, userMaxTokens = null)
        assertEquals(1_000_000, modelMax.effectiveWindow)
        assertTrue(modelMax.pricingCliffWarning)
    }

    @Test
    fun `plan 在未知小窗口或超高 userMaxTokens 下不饿死输入`() {
        val unknown = ModelInfo(id = "unknown-model")
        val plan = ContextBudget.plan(unknown, ContextBudget.AUTO_CAP, thinkingEnabled = true, userMaxTokens = 65_536)
        assertEquals(32_000, plan.effectiveWindow)
        assertEquals(16_384, plan.requestMaxTokens)
        assertEquals(16_384, plan.outputReserve)
        assertEquals(2_560, plan.safetyMargin)
        assertEquals(32_000 - 16_384 - 2_560, plan.inputCeiling)
        assertFalse(plan.pricingCliffWarning)

        // 4,096 小窗口扣除输出预留与安全余量，不再虚报超过窗口的 4,096 输入上限
        val tiny = ModelInfo(id = "tiny", contextWindow = 4_096, maxOutputTokens = 2_048, isKnownWindow = true)
        val tinyPlan = ContextBudget.plan(tiny, ContextBudget.AUTO_CAP, thinkingEnabled = false, userMaxTokens = 256)
        assertEquals(256, tinyPlan.outputReserve)
        assertEquals(256, tinyPlan.requestMaxTokens)
        assertEquals(1_024, tinyPlan.safetyMargin)
        assertEquals(2_816, tinyPlan.inputCeiling)
    }

    @Test
    fun `plan 在 4096 窗口下精确满足 outputReserve + safetyMargin + inputCeiling = 4096`() {
        val small4k = ModelInfo(id = "small-4k", contextWindow = 4_096, maxOutputTokens = 4_096, isKnownWindow = true)
        for (cap in listOf(ContextBudget.AUTO_CAP, ContextBudget.MODEL_MAX_CAP)) {
            val plan = ContextBudget.plan(small4k, cap = cap, thinkingEnabled = false, userMaxTokens = null)
            assertEquals(4_096, plan.effectiveWindow)
            assertEquals(1_433, plan.outputReserve)
            assertEquals(1_024, plan.safetyMargin)
            assertEquals(1_639, plan.inputCeiling)
            assertEquals(4_096, plan.outputReserve + plan.safetyMargin + plan.inputCeiling)
        }

        // 更小窗口（2,048）同样按比例收缩，不越过窗口上限
        val micro2k = ModelInfo(id = "micro-2k", contextWindow = 2_048, maxOutputTokens = 2_048, isKnownWindow = true)
        val microPlan = ContextBudget.plan(micro2k, cap = ContextBudget.AUTO_CAP, thinkingEnabled = false, userMaxTokens = null)
        assertEquals(716, microPlan.outputReserve)
        assertEquals(307, microPlan.safetyMargin)
        assertEquals(1_025, microPlan.inputCeiling)
        assertEquals(2_048, microPlan.outputReserve + microPlan.safetyMargin + microPlan.inputCeiling)
    }

    @Test
    fun `maxCompactionTranscriptChars 对 8K 与 4K 模型不再强制 16000 字符下限`() {
        val small8k = ModelInfo(id = "small-8k", contextWindow = 8_192, maxOutputTokens = 4_096, isKnownWindow = true)
        val dsChars = ContextBudget.maxCompactionTranscriptChars(small8k, cjkTokensPerChar = 0.75)
        val openAiChars = ContextBudget.maxCompactionTranscriptChars(small8k, cjkTokensPerChar = 1.45)
        val claudeChars = ContextBudget.maxCompactionTranscriptChars(small8k, cjkTokensPerChar = 1.6)
        assertTrue("8K 模型 DeepSeek 压缩字符上限应远小于 16,000：$dsChars", dsChars in 1_200..4_500)
        assertTrue("8K 模型 OpenAI 压缩字符上限应远小于 16,000：$openAiChars", openAiChars in 1_200..3_000)
        assertTrue("8K 模型 Claude 压缩字符上限应远小于 16,000：$claudeChars", claudeChars in 1_200..3_000)
        assertTrue(dsChars < 16_000 && openAiChars < 16_000 && claudeChars < 16_000)

        val small4k = ModelInfo(id = "small-4k", contextWindow = 4_096, maxOutputTokens = 4_096, isKnownWindow = true)
        assertEquals(665, ContextBudget.maxCompactionTranscriptChars(small4k, cjkTokensPerChar = 1.6))
        assertEquals(1_433, ContextBudget.compactionPlan(small4k).requestMaxTokens)

        val huge200k = ModelInfo(id = "huge-200k", contextWindow = 200_000, maxOutputTokens = 64_000, isKnownWindow = true)
        assertEquals(120_000, ContextBudget.maxCompactionTranscriptChars(huge200k, cjkTokensPerChar = 0.75))
    }

    @Test
    fun `effectiveMaxOutputTokens 与 outputPresetsFor 按模型输出上限统一钳位和筛选`() {
        val gpt4o = ModelInfo(id = "gpt-4o", contextWindow = 128_000, maxOutputTokens = 16_384, isKnownWindow = true)
        val deepSeek = ModelInfo(id = "deepseek-flash", contextWindow = 1_000_000, maxOutputTokens = 64_000, isKnownWindow = true)
        val gemini = ModelInfo(id = "gemini-2.5-pro", contextWindow = 1_048_576, maxOutputTokens = 65_536, isKnownWindow = true)
        val tinyOut = ModelInfo(id = "tiny-out", contextWindow = 8_192, maxOutputTokens = 2_048, isKnownWindow = true)
        val unsetOut = ModelInfo(id = "unset-out", contextWindow = 64_000, maxOutputTokens = 0, isKnownWindow = false)

        assertNull(ContextBudget.effectiveMaxOutputTokens(gpt4o, null))
        assertNull(ContextBudget.effectiveMaxOutputTokens(gpt4o, 0))
        assertNull(ContextBudget.effectiveMaxOutputTokens(gpt4o, -10))
        assertEquals(4_096, ContextBudget.effectiveMaxOutputTokens(gpt4o, 4_096))
        assertEquals(16_384, ContextBudget.effectiveMaxOutputTokens(gpt4o, 65_536))
        assertEquals(64_000, ContextBudget.effectiveMaxOutputTokens(deepSeek, 65_536))
        assertEquals(32_768, ContextBudget.effectiveMaxOutputTokens(unsetOut, 32_768))

        assertEquals(listOf(0, 4_096, 8_192, 16_384), ContextBudget.outputPresetsFor(gpt4o))
        assertEquals(listOf(0, 4_096, 8_192, 16_384, 32_768, 64_000), ContextBudget.outputPresetsFor(deepSeek))
        assertEquals(listOf(0, 4_096, 8_192, 16_384, 32_768, 65_536), ContextBudget.outputPresetsFor(gemini))
        assertEquals(listOf(0, 2_048), ContextBudget.outputPresetsFor(tinyOut))
        assertEquals(listOf(0, 4_096, 8_192, 16_384, 28_928), ContextBudget.outputPresetsFor(unsetOut))
    }

    @Test
    fun `manual limits and mandatory automatic limits fit the working window`() {
        val gateway = ModelInfo("claude-gateway", contextWindow = 32_000, maxOutputTokens = 4_096, isKnownWindow = true)
        val auto = ContextBudget.plan(gateway, requiresOutputLimit = true)
        assertEquals(4_096, auto.requestMaxTokens)
        assertEquals(auto.outputReserve, auto.requestMaxTokens)
        assertNull(ContextBudget.plan(gateway).requestMaxTokens)

        for (window in listOf(1, 2, 256, 1024, 4096, 32_000)) {
            val model = gateway.copy(contextWindow = window, maxOutputTokens = 65_536)
            for (requested in listOf(null, 256, 16_384, 65_536)) {
                val plan = ContextBudget.plan(model, cap = 16_000, userMaxTokens = requested, requiresOutputLimit = true)
                assertEquals(plan.outputReserve, plan.requestMaxTokens)
                assertEquals(minOf(window, 16_000), plan.inputCeiling + plan.safetyMargin + plan.outputReserve)
                assertTrue(plan.inputCeiling >= 0)
            }
        }
    }

    @Test
    fun `defaultOutputReserve 按思考模式、用户设置与模型输出上限约束`() {
        val smallOut = ModelInfo(id = "claude-3-5-sonnet", maxOutputTokens = 8_192, isKnownWindow = true)
        val largeOut = ModelInfo(id = "claude-opus-4-6", maxOutputTokens = 64_000, isKnownWindow = true)
        assertEquals(8_192, ContextBudget.defaultOutputReserve(smallOut, thinkingEnabled = true, userMaxTokens = null))
        assertEquals(24_000, ContextBudget.defaultOutputReserve(largeOut, thinkingEnabled = true, userMaxTokens = null))
        assertEquals(8_192, ContextBudget.defaultOutputReserve(largeOut, thinkingEnabled = false, userMaxTokens = null))
        assertEquals(32_768, ContextBudget.defaultOutputReserve(largeOut, thinkingEnabled = false, userMaxTokens = 32_768))
        assertEquals(8_192, ContextBudget.defaultOutputReserve(smallOut, thinkingEnabled = false, userMaxTokens = 32_768))
    }

    @Test
    fun `三级触发线边界严格精确`() {
        val ceiling = 100_000
        assertEquals(78_000, ContextBudget.compactThreshold(ceiling))
        assertFalse(ContextBudget.shouldPruneAttachments(69_999, ceiling))
        assertTrue(ContextBudget.shouldPruneAttachments(70_000, ceiling))

        assertFalse(ContextBudget.shouldCompact(77_999, ceiling))
        assertTrue(ContextBudget.shouldCompact(78_000, ceiling))

        assertFalse(ContextBudget.shouldHardGuard(94_999, ceiling))
        assertTrue(ContextBudget.shouldHardGuard(95_000, ceiling))

        // 上限 <= 0 时不触发
        assertEquals(0, ContextBudget.compactThreshold(0))
        assertFalse(ContextBudget.shouldCompact(1_000_000, 0))
        assertFalse(ContextBudget.shouldHardGuard(1_000_000, 0))
        assertFalse(ContextBudget.shouldPruneAttachments(1_000_000, 0))
    }

    @Test
    fun `snapCap 与旧版档位迁移规则正确`() {
        assertEquals(ContextBudget.AUTO_CAP, ContextBudget.snapCap(ContextBudget.AUTO_CAP))
        assertEquals(ContextBudget.MODEL_MAX_CAP, ContextBudget.snapCap(ContextBudget.MODEL_MAX_CAP))
        assertEquals(ContextBudget.AUTO_CAP, ContextBudget.snapCap(-5))
        assertEquals(16_000, ContextBudget.snapCap(1))
        assertEquals(64_000, ContextBudget.snapCap(50_000))
        assertEquals(96_000, ContextBudget.snapCap(100_000))
        assertEquals(192_000, ContextBudget.snapCap(5_000_000))

        // 选项与预设结构
        assertEquals(listOf(0, 16_000, 32_000, 64_000, 96_000, 128_000, 192_000, -1), ContextBudget.CAP_OPTIONS)
        assertEquals(ContextBudget.AUTO_CAP, ContextBudget.DEFAULT_CAP)

        // 旧版迁移
        assertEquals(ContextBudget.AUTO_CAP, ContextBudget.migrateLegacyCap(300_000))
        assertEquals(128_000, ContextBudget.migrateLegacyCap(150_000))
        assertEquals(128_000, ContextBudget.migrateLegacyCap(100_000))
        assertEquals(192_000, ContextBudget.migrateLegacyCap(450_000))
        assertEquals(192_000, ContextBudget.migrateLegacyCap(600_000))
        assertEquals(ContextBudget.AUTO_CAP, ContextBudget.migrateLegacyCap(0))
    }

    @Test
    fun `displayLimit 兼容入口与 effectiveWindow 保持一致`() {
        assertEquals(96_000, ContextBudget.displayLimit(1_000_000, ContextBudget.AUTO_CAP))
        assertEquals(128_000, ContextBudget.displayLimit(1_000_000, 128_000))
        assertEquals(64_000, ContextBudget.displayLimit(64_000, 128_000))
        assertEquals(32_000, ContextBudget.displayLimit(0, ContextBudget.AUTO_CAP))
        assertEquals(128_000, ContextBudget.displayLimit(0, 128_000))
    }
}
