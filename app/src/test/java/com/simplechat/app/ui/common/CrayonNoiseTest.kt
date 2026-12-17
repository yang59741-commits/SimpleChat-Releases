package com.simplechat.app.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 蜡笔抖动用的噪声：必须确定（同一个形状每次画出来一样，不会随重组闪），
 * 值域有界（偏移量不会超过给定幅度），纸面颗粒那一版必须能无缝平铺。
 */
class CrayonNoiseTest {

    @Test
    fun largeBottleSeedsKeepSecondOctaveInterpolationBounded() {
        val sea = kotlin.math.abs("sample-0|sample-1|sample-2".hashCode()) + 17
        for (seed in listOf(sea + 15, sea + 52, sea + 89, Int.MIN_VALUE, Int.MAX_VALUE)) {
            val x = seed * 0.7f
            assertTrue(CrayonNoise.sample(x, 0.2f, seed) in -1f..1f)
            assertTrue(CrayonNoise.sample(0.2f, x, seed) in -1f..1f)
        }
    }

    @Test
    fun `同样的输入永远得到同样的值`() {
        for (i in 0 until 200) {
            val x = i * 0.37f
            val y = i * -0.91f
            assertEquals(CrayonNoise.sample(x, y, 7), CrayonNoise.sample(x, y, 7), 0f)
        }
    }

    @Test
    fun `值域在正负一以内`() {
        for (i in 0 until 5000) {
            val v = CrayonNoise.sample(i * 0.173f, i * 0.051f - 40f, 3)
            assertTrue("v=$v", v in -1f..1f)
        }
    }

    @Test
    fun `平滑：相邻取样差得不多`() {
        var prev = CrayonNoise.sample(0f, 0f, 7)
        for (i in 1 until 1000) {
            val v = CrayonNoise.sample(i * 0.01f, 0f, 7)
            assertTrue(kotlin.math.abs(v - prev) < 0.1f)
            prev = v
        }
    }

    @Test
    fun `换种子换花样`() {
        val a = (0 until 50).map { CrayonNoise.sample(it * 0.5f, 1.3f, 7) }
        val b = (0 until 50).map { CrayonNoise.sample(it * 0.5f, 1.3f, 8) }
        assertTrue(a != b)
    }

    @Test
    fun `周期噪声左右上下首尾相接`() {
        val period = 96
        for (i in 0 until period) {
            val t = i.toFloat()
            assertEquals(CrayonNoise.periodic(0f, t, period, 41), CrayonNoise.periodic(period.toFloat(), t, period, 41), 1e-6f)
            assertEquals(CrayonNoise.periodic(t, 0f, period, 41), CrayonNoise.periodic(t, period.toFloat(), period, 41), 1e-6f)
        }
    }
}
