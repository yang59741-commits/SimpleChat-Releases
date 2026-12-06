package com.simplechat.app.ui.common

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 过程动画里的纯数学：循环要首尾相接、取值要在约定范围内。
 * 画出来好不好看靠肉眼，但「会不会跳一下」「会不会越界」这两件事能在这里钉死。
 */
class ProcessAnimationsTest {

    private val eps = 1e-4f

    @Test
    fun whaleFlutter_loopsSeamlessly_andStaysInRange() {
        assertEquals(whaleFlutter(0f), whaleFlutter(1f), eps)
        var maxAbs = 0f
        for (i in 0..300) maxAbs = maxOf(maxAbs, kotlin.math.abs(whaleFlutter(i / 300f)))
        assertTrue("颤动量不该超过 ±1", maxAbs <= 1.0001f)
        assertTrue("一圈里应当真的在动", maxAbs > 0.5f)
    }

    @Test
    fun whaleWarp_leavesStemBaseFixed_andMovesTipsMore() {
        // 尾柄根部（y=14）不动
        assertEquals(6.2f, whaleWarpX(6.2f, 14f, 1f), eps)
        assertEquals(14f, whaleWarpY(14f, 1f), eps)
        // 越靠上位移越大
        val low = whaleWarpX(7f, 10f, 1f) - 7f
        val high = whaleWarpX(7f, 2f, 1f) - 7f
        assertTrue(high > low && low > 0f)
        // bend 为 0 时完全不动
        assertEquals(3.3f, whaleWarpX(3.3f, 1.5f, 0f), eps)
        assertEquals(1.5f, whaleWarpY(1.5f, 0f), eps)
    }

    @Test
    fun shimmerCenter_sweepsThenRests() {
        assertEquals(-0.5f, shimmerCenter(0f), eps)
        assertEquals(0.5f, shimmerCenter(ShimmerSweepFraction / 2f), eps)
        assertEquals(1.5f, shimmerCenter(ShimmerSweepFraction), eps)
        // 停着的后 1/3：光带留在文字右侧之外
        assertEquals(1.5f, shimmerCenter(0.9f), eps)
        assertEquals(1.5f, shimmerCenter(1f), eps)
    }

    @Test
    fun globeGlow_peaksOnScanLine_andFadesAway() {
        assertEquals(1f, globeGlow(0.3f, 0.3f), eps)
        assertTrue(globeGlow(0.3f, 0.6f) < 0.3f)
        assertTrue(globeGlow(-1f, 1f) < 0.001f)
    }

    @Test
    fun dotGridLevel_staysInUnitRange_andLoops() {
        for (r in 0 until DotGridSide) for (c in 0 until DotGridSide) {
            assertEquals(dotGridLevel(r, c, 0f), dotGridLevel(r, c, 1f), eps)
            for (i in 0..50) {
                val v = dotGridLevel(r, c, i / 50f)
                assertTrue("($r,$c) @${i / 50f} = $v", v in 0f..1f)
            }
        }
    }

    @Test
    fun dotGridLevel_ringExpandsFromCenter() {
        // 相位 0.75：p = 0，中心最亮
        assertEquals(1f, dotGridLevel(2, 2, 0.75f), eps)
        // 此时角上的点是暗的
        assertEquals(0f, dotGridLevel(0, 0, 0.75f), eps)
    }

    @Test
    fun voiceBarScale_inRange_loops_andStaggers() {
        for (i in 0 until VoiceBarCount) {
            assertEquals(voiceBarScale(i, 0f), voiceBarScale(i, 1f), eps)
            for (k in 0..40) {
                val v = voiceBarScale(i, k / 40f)
                assertTrue("bar $i = $v", v in 0.1999f..1.0001f)
            }
        }
        // 同一时刻各条高度不同 —— 否则就成了整齐划一的伸缩
        assertNotEquals(voiceBarScale(0, 0.3f), voiceBarScale(1, 0.3f), eps)
        // 第 1 根比第 0 根晚 0.12 个周期
        assertEquals(voiceBarScale(0, 0.4f), voiceBarScale(1, 0.52f), eps)
    }

    @Test
    fun coffeeSteamFrame_loopsSeamlessly_staysInRange_andStaggers() {
        for (i in 0 until CoffeeSteamCount) {
            val start = coffeeSteamFrame(i, 0f)
            val end = coffeeSteamFrame(i, 1f)
            assertEquals(start.alpha, end.alpha, eps)
            assertEquals(start.rise, end.rise, eps)
            assertEquals(start.segStart, end.segStart, eps)
            assertEquals(start.segEnd, end.segEnd, eps)
            var peakAlpha = 0f
            for (k in 0..50) {
                val f = coffeeSteamFrame(i, k / 50f)
                assertTrue("alpha $i = ${f.alpha}", f.alpha in 0f..1f)
                assertTrue("rise $i = ${f.rise}", f.rise in 0f..1f)
                assertTrue("seg $i = ${f.segStart}..${f.segEnd}", f.segStart in 0f..1f && f.segEnd in 0f..1f)
                assertTrue("segStart < segEnd at ${k / 50f}", f.segStart < f.segEnd)
                peakAlpha = maxOf(peakAlpha, f.alpha)
            }
            assertTrue("热气应当有明显的淡入高峰", peakAlpha > 0.9f)
        }
        // 第 0 缕在局部起点完全透明，避免循环跳变
        assertEquals(0f, coffeeSteamFrame(0, 0f).alpha, eps)
        // 相邻两缕错峰 1/3 周期
        val a = coffeeSteamFrame(0, 0.25f)
        val b = coffeeSteamFrame(1, 0.25f + 1f / CoffeeSteamCount)
        assertEquals(a.alpha, b.alpha, eps)
        assertEquals(a.rise, b.rise, eps)
        assertNotEquals(a.rise, coffeeSteamFrame(1, 0.25f).rise, eps)
    }

    @Test
    fun quillWritingFrame_loopsSeamlessly_staysInRange_andMoves() {
        val start = quillWritingFrame(0f)
        val end = quillWritingFrame(1f)
        assertEquals(start.angleDeg, end.angleDeg, eps)
        assertEquals(start.dx, end.dx, eps)
        assertEquals(start.dy, end.dy, eps)
        assertEquals(start.inkAlpha, end.inkAlpha, eps)

        var minAngle = Float.POSITIVE_INFINITY
        var maxAngle = Float.NEGATIVE_INFINITY
        var minDx = Float.POSITIVE_INFINITY
        var maxDx = Float.NEGATIVE_INFINITY
        var minDy = Float.POSITIVE_INFINITY
        var maxDy = Float.NEGATIVE_INFINITY
        var minInk = Float.POSITIVE_INFINITY
        var maxInk = Float.NEGATIVE_INFINITY

        for (i in 0..200) {
            val f = quillWritingFrame(i / 200f)
            assertTrue("角度不该超过 ±10.5°: ${f.angleDeg}", f.angleDeg in -10.5f..10.5f)
            assertTrue("横向微移不该超过 ±1.6: ${f.dx}", f.dx in -1.6f..1.6f)
            assertTrue("纵向落笔不该超过 ±1.2: ${f.dy}", f.dy in -1.2f..1.2f)
            assertTrue("墨点透明度应在 0.5..1.0: ${f.inkAlpha}", f.inkAlpha in 0.5f..1.0f)
            minAngle = minOf(minAngle, f.angleDeg)
            maxAngle = maxOf(maxAngle, f.angleDeg)
            minDx = minOf(minDx, f.dx)
            maxDx = maxOf(maxDx, f.dx)
            minDy = minOf(minDy, f.dy)
            maxDy = maxOf(maxDy, f.dy)
            minInk = minOf(minInk, f.inkAlpha)
            maxInk = maxOf(maxInk, f.inkAlpha)
        }

        assertTrue("羽毛笔应有明显左右轻摆: $minAngle..$maxAngle", maxAngle - minAngle > 12f)
        assertTrue("笔尖应有横向书写位移: $minDx..$maxDx", maxDx - minDx > 1.8f)
        assertTrue("笔尖应有纵向落笔起伏: $minDy..$maxDy", maxDy - minDy > 1.4f)
        assertTrue("墨点应随落笔产生明暗呼吸: $minInk..$maxInk", maxInk - minInk > 0.35f)
    }

    @Test
    fun thinkingColors_followTheme_andShimmerContrastsWithLabel() {
        val primary = Color(0xFF4D6BFE)
        val light = thinkingColors(primary, dark = false)
        val dark = thinkingColors(primary, dark = true)
        fun lum(c: Color) = 0.2126f * c.red + 0.7152f * c.green + 0.0722f * c.blue
        // 官方浅色：扫光比文字更深；深色：扫光比文字更亮
        assertTrue(lum(light.shimmer) < lum(light.label))
        assertTrue(lum(dark.shimmer) > lum(dark.label))
        // 换主题色，思考行跟着变
        val green = thinkingColors(Color(0xFF2E9E5B), dark = false)
        assertNotEquals(light.label, green.label)
    }
}
