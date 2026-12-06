package com.simplechat.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TokenCalibrationTest {

    @Test
    fun `首个大样本直接作为系数 中等样本平滑冷收敛`() {
        assertEquals(12_000, TokenCalibration.FULL_WEIGHT_SAMPLE_TOKENS)
        // 估算 100K（>= 12K），服务端说 120K → 直接采纳 1.2
        assertEquals(1.2f, TokenCalibration.next(null, 100_000, 120_000)!!, 0.001f)
        // 估算刚好达到 12K → 直接采纳
        assertEquals(1.5f, TokenCalibration.next(null, 12_000, 18_000)!!, 0.001f)
        // 估算 4K（门槛处）：w = 0.35 → 1.0 * 0.65 + 1.5 * 0.35 = 1.175
        assertEquals(1.175f, TokenCalibration.next(null, 4_000, 6_000)!!, 0.001f)
        // 估算 8K（中点）：w = 0.35 + 0.65 * 0.5 = 0.675 → 1.0 * 0.325 + 1.5 * 0.675 = 1.3375
        assertEquals(1.3375f, TokenCalibration.next(null, 8_000, 12_000)!!, 0.001f)
    }

    @Test
    fun `后续样本按规模加权强阻尼 不被单次抖动带跑`() {
        assertEquals(0.10f, TokenCalibration.MIN_NEW_WEIGHT, 0.0001f)
        assertEquals(0.25f, TokenCalibration.MAX_NEW_WEIGHT, 0.0001f)
        assertEquals(0.15f, TokenCalibration.MAX_STEP_RATIO, 0.0001f)

        // 大样本（>= 12K）：weight = 0.25 → 1.0 * 0.75 + 1.2 * 0.25 = 1.05
        val bigNext = TokenCalibration.next(previous = 1.0f, estimated = 100_000, real = 120_000)!!
        assertEquals(1.05f, bigNext, 0.001f)

        // 门槛样本（4K）：weight = 0.10 → 1.0 * 0.90 + 1.2 * 0.10 = 1.02
        val minNext = TokenCalibration.next(previous = 1.0f, estimated = 4_000, real = 4_800)!!
        assertEquals(1.02f, minNext, 0.001f)

        // 中等样本（8K）：progress = 0.5 → weight = 0.175 → 1.0 * 0.825 + 1.2 * 0.175 = 1.035
        val midNext = TokenCalibration.next(previous = 1.0f, estimated = 8_000, real = 9_600)!!
        assertEquals(1.035f, midNext, 0.001f)
    }

    @Test
    fun `小样本不采纳 达到新门槛 4000 才生效`() {
        assertEquals(4_000, TokenCalibration.MIN_SAMPLE_TOKENS)
        assertNull(TokenCalibration.next(null, 1_500, 3_000))
        assertNull(TokenCalibration.next(null, 3_999, 6_000))
        assertNull(TokenCalibration.next(1.1f, TokenCalibration.MIN_SAMPLE_TOKENS - 1, 20_000))
        // 达到 4,000 后生效（首个样本按平滑权重 0.35 从 1.0 过渡到 1.5）
        assertEquals(1.175f, TokenCalibration.next(null, 4_000, 6_000)!!, 0.001f)
    }

    @Test
    fun `4k到12k短样本对20k长会话抗抖动 不会从20k瞬跳18k`() {
        val longSessionRaw = 20_000
        val initialFactor = 1.0f
        assertEquals("20k", TokenEstimate.format(TokenCalibration.apply(longSessionRaw, initialFactor)))

        // 短会话（4K）因固定开销口径差出现 -20% 偏低样本（ratio = 0.80）
        val after4k = TokenCalibration.next(previous = initialFactor, estimated = 4_000, real = 3_200)!!
        val appliedAfter4k = TokenCalibration.apply(longSessionRaw, after4k)
        assertEquals(19_600, appliedAfter4k)
        assertEquals("20k", TokenEstimate.format(appliedAfter4k))

        // 中短会话（8K）出现 -14% 偏低样本（ratio = 0.86）
        val after8k = TokenCalibration.next(previous = initialFactor, estimated = 8_000, real = 6_880)!!
        val appliedAfter8k = TokenCalibration.apply(longSessionRaw, after8k)
        assertTrue("Expected >= 19_500 but was $appliedAfter8k", appliedAfter8k >= 19_500)
        assertEquals("20k", TokenEstimate.format(appliedAfter8k))
    }

    @Test
    fun `单次极端异常样本受正负百分之15步进限幅保护`() {
        // 极端拉高：ratio = 2.5，未限幅时 blended = 1.0 * 0.75 + 2.5 * 0.25 = 1.375，被夹在 1.15
        val spikedUp = TokenCalibration.next(previous = 1.0f, estimated = 20_000, real = 50_000)!!
        assertEquals(1.15f, spikedUp, 0.0001f)

        // 极端拉低：previous = 2.0，ratio = 0.5，未限幅时 blended = 2.0 * 0.75 + 0.5 * 0.25 = 1.625，被夹在 1.70
        val spikedDown = TokenCalibration.next(previous = 2.0f, estimated = 20_000, real = 10_000)!!
        assertEquals(1.70f, spikedDown, 0.0001f)

        // 接近下界时仍遵守全局 MIN_FACTOR
        val clampedFloor = TokenCalibration.next(previous = 0.52f, estimated = 20_000, real = 2_000)!!
        assertTrue(clampedFloor >= TokenCalibration.MIN_FACTOR)
        assertEquals(0.515f, clampedFloor, 0.0001f)
    }

    @Test
    fun `服务端没报用量时不动系数`() {
        assertNull(TokenCalibration.next(1.1f, 100_000, 0))
        assertNull(TokenCalibration.next(1.1f, 100_000, -5))
    }

    @Test
    fun `离谱的系数被夹在 0_5 到 2_5 之间`() {
        assertEquals(0.5f, TokenCalibration.MIN_FACTOR, 0.0001f)
        assertEquals(2.5f, TokenCalibration.MAX_FACTOR, 0.0001f)
        assertEquals(TokenCalibration.MAX_FACTOR, TokenCalibration.next(null, 12_000, 90_000)!!, 0.0001f)
        assertEquals(TokenCalibration.MIN_FACTOR, TokenCalibration.next(null, 100_000, 1_000)!!, 0.0001f)
    }

    @Test
    fun `没有系数时估算原样返回`() {
        assertEquals(123_456, TokenCalibration.apply(123_456, null))
        assertEquals(150_000, TokenCalibration.apply(100_000, 1.5f))
    }

    @Test
    fun `校准让压缩判断从漏触发变成按时触发`() {
        // inputCeiling = 100K → 软压缩线 = 78K；本地估算 70K 未到线，真实 1.15 倍 = 80.5K 应触发
        val raw = 70_000
        val factor = TokenCalibration.next(null, raw, 80_500)
        assertTrue(ContextBudget.shouldCompact(TokenCalibration.apply(raw, factor), 100_000))
        assertFalse(ContextBudget.shouldCompact(raw, 100_000))
    }

    @Test
    fun `持久化编解码会夹紧范围、过滤非法值并限制最大 64 条`() {
        val raw = mapOf(
            "p1:deepseek-flash" to 1.15f,
            "p1:too-low" to 0.1f,
            "p1:too-high" to 9.9f,
            "" to 1.0f,
            "p1:zero" to 0f,
            "p1:neg" to -1.2f,
            "p1:nan" to Float.NaN,
            "p1:inf" to Float.POSITIVE_INFINITY,
        )
        val encoded = TokenCalibration.encodeMap(raw)
        val decoded = TokenCalibration.decodeMap(encoded)
        assertEquals(3, decoded.size)
        assertEquals(1.15f, decoded["p1:deepseek-flash"]!!, 0.001f)
        assertEquals(TokenCalibration.MIN_FACTOR, decoded["p1:too-low"]!!, 0.001f)
        assertEquals(TokenCalibration.MAX_FACTOR, decoded["p1:too-high"]!!, 0.001f)

        // 超过 64 条时仅保留最新的 64 条
        val oversized = LinkedHashMap<String, Float>()
        for (i in 1..80) {
            oversized["model-$i"] = 1.0f + (i % 5) * 0.1f
        }
        val capped = TokenCalibration.decodeMap(TokenCalibration.encodeMap(oversized))
        assertEquals(64, capped.size)
        assertFalse("model-1" in capped)
        assertFalse("model-16" in capped)
        assertTrue("model-17" in capped)
        assertTrue("model-80" in capped)

        // 损坏与空白字符串安全回落空表
        assertTrue(TokenCalibration.decodeMap(null).isEmpty())
        assertTrue(TokenCalibration.decodeMap("").isEmpty())
        assertTrue(TokenCalibration.decodeMap("{broken-json").isEmpty())
    }

    @Test
    fun `非法 previous 系数安全回退首样本路径不抛异常`() {
        for (invalid in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 0f, -1.5f)) {
            assertEquals(1.2f, TokenCalibration.next(invalid, 12_000, 14_400)!!, 0.001f)
        }
    }
}
