package com.simplechat.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TokenCalibrationTest {

    @Test
    fun `首个样本直接作为系数`() {
        // 估算 100K，服务端说 120K → 本地偏低 20%
        assertEquals(1.2f, TokenCalibration.next(null, 100_000, 120_000)!!, 0.001f)
    }

    @Test
    fun `后续样本按权重平滑 不被单次抖动带跑`() {
        val next = TokenCalibration.next(previous = 1.0f, estimated = 100_000, real = 120_000)!!
        // 1.0 × 0.3 + 1.2 × 0.7 = 1.14
        assertEquals(1.14f, next, 0.001f)
    }

    @Test
    fun `小样本不采纳 固定开销会把系数拉高`() {
        // 估算 2K、真实 5K：多出来的是工具定义等固定开销，不是分词偏差
        assertNull(TokenCalibration.next(null, 2_000, 5_000))
        assertNull(TokenCalibration.next(1.1f, TokenCalibration.MIN_SAMPLE_TOKENS - 1, 20_000))
    }

    @Test
    fun `服务端没报用量时不动系数`() {
        assertNull(TokenCalibration.next(1.1f, 100_000, 0))
        assertNull(TokenCalibration.next(1.1f, 100_000, -5))
    }

    @Test
    fun `离谱的系数被夹住`() {
        assertEquals(TokenCalibration.MAX_FACTOR, TokenCalibration.next(null, 10_000, 90_000)!!, 0.0001f)
        assertEquals(TokenCalibration.MIN_FACTOR, TokenCalibration.next(null, 100_000, 1_000)!!, 0.0001f)
    }

    @Test
    fun `没有系数时估算原样返回`() {
        assertEquals(123_456, TokenCalibration.apply(123_456, null))
        assertEquals(150_000, TokenCalibration.apply(100_000, 1.5f))
    }

    @Test
    fun `校准让压缩判断从漏触发变成按时触发`() {
        // 本地估算 190K（没到 200K 线），但服务端实际 1.15 倍 = 218K，应当已经触发
        val raw = 190_000
        val factor = TokenCalibration.next(null, raw, 218_500)
        assertEquals(true, ContextBudget.shouldCompact(TokenCalibration.apply(raw, factor), 300_000))
        assertEquals(false, ContextBudget.shouldCompact(raw, 300_000))
    }
}
