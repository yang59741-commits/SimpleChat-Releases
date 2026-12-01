package com.simplechat.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextBudgetTest {

    @Test
    fun `压缩线恰好是展示上限的三分之二`() {
        ContextBudget.CAP_PRESETS.forEach { cap ->
            val threshold = ContextBudget.compactThreshold(cap)
            // 展示上限 = 压缩线 × 3/2
            assertEquals(cap, threshold * 3 / 2)
        }
        assertEquals(200_000, ContextBudget.compactThreshold(300_000))
        assertEquals(100_000, ContextBudget.compactThreshold(150_000))
    }

    @Test
    fun `大窗口模型被用户上限封顶`() {
        assertEquals(300_000, ContextBudget.displayLimit(modelWindow = 1_000_000, cap = 300_000))
        assertEquals(600_000, ContextBudget.displayLimit(modelWindow = 1_048_576, cap = 600_000))
    }

    @Test
    fun `小窗口模型按自己的窗口算`() {
        assertEquals(262_144, ContextBudget.displayLimit(262_144, 300_000))
        assertEquals(202_752, ContextBudget.displayLimit(202_752, 300_000))
        // 压缩线也随之下移：202,752 × 2/3 = 135,168
        assertEquals(135_168, ContextBudget.compactThreshold(202_752))
    }

    @Test
    fun `窗口未知或上限非法时有兜底`() {
        assertEquals(300_000, ContextBudget.displayLimit(0, 300_000))
        assertEquals(300_000, ContextBudget.displayLimit(-1, 300_000))
        assertEquals(300_000, ContextBudget.displayLimit(1_000_000, 0))
        assertEquals(0, ContextBudget.compactThreshold(0))
    }

    @Test
    fun `到线才触发 差一点不触发`() {
        assertFalse(ContextBudget.shouldCompact(199_999, 300_000))
        assertTrue(ContextBudget.shouldCompact(200_000, 300_000))
        assertTrue(ContextBudget.shouldCompact(250_000, 300_000))
        // 展示上限为 0（没有窗口信息）时永不触发，避免空设置下每轮都压缩
        assertFalse(ContextBudget.shouldCompact(1_000_000, 0))
    }

    @Test
    fun `非档位的存值吸附到最近一档`() {
        assertEquals(300_000, ContextBudget.snapToPreset(280_000))
        assertEquals(150_000, ContextBudget.snapToPreset(1))
        assertEquals(600_000, ContextBudget.snapToPreset(5_000_000))
        assertEquals(450_000, ContextBudget.snapToPreset(450_000))
    }
}
