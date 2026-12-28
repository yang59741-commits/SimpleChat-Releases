package com.simplechat.app.zine

import android.graphics.PathMeasure
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidPath
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max

// ══════════════════════════════════════════════════════════
//  压平的轮廓：等距折线 + 累积弧长
// ══════════════════════════════════════════════════════════

internal class FlatContour(
    private val xs: FloatArray,
    private val ys: FloatArray,
    private val cum: FloatArray,
    val closed: Boolean,
) {
    val length: Float get() = cum[cum.size - 1]
    val pointCount: Int get() = xs.size
    fun x(i: Int): Float = xs[i]
    fun y(i: Int): Float = ys[i]

    /** 按弧长取点：out = [x, y, 切线 x, 切线 y]。 */
    fun pos(distance: Float, out: FloatArray) {
        val n = cum.size
        val d = distance.coerceIn(0f, length)
        var lo = 0
        var hi = n - 1
        while (hi - lo > 1) {
            val mid = (lo + hi) ushr 1
            if (cum[mid] <= d) lo = mid else hi = mid
        }
        val seg = cum[hi] - cum[lo]
        val t = if (seg > 0f) (d - cum[lo]) / seg else 0f
        val dx = xs[hi] - xs[lo]
        val dy = ys[hi] - ys[lo]
        out[0] = xs[lo] + dx * t
        out[1] = ys[lo] + dy * t
        if (seg > 0f) {
            out[2] = dx / seg
            out[3] = dy / seg
        } else {
            out[2] = 1f
            out[3] = 0f
        }
    }

    /** 取弧长 [a, b] 一段（闭合轮廓可跨过起点绕回），按 [spacing] 等距采样成 x0,y0,x1,y1…。 */
    fun sampleArc(a: Float, b: Float, spacing: Float): FloatArray {
        val span = b - a
        val n = max(2, ceil(abs(span) / spacing).toInt() + 1)
        val out = FloatArray(n * 2)
        val tmp = FloatArray(4)
        val total = length
        for (i in 0 until n) {
            var d = a + span * i / (n - 1)
            if (closed && total > 0f) d = ((d % total) + total) % total
            pos(d, tmp)
            out[i * 2] = tmp[0]
            out[i * 2 + 1] = tmp[1]
        }
        return out
    }
}

internal fun Path.flatContours(spacing: Float): List<FlatContour> {
    val result = ArrayList<FlatContour>(2)
    val measure = PathMeasure(asAndroidPath(), false)
    val pos = FloatArray(2)
    do {
        val len = measure.length
        if (len <= 0f) continue
        val n = max(2, ceil(len / spacing).toInt() + 1)
        val xs = FloatArray(n)
        val ys = FloatArray(n)
        val cum = FloatArray(n)
        for (i in 0 until n) {
            measure.getPosTan(len * i / (n - 1), pos, null)
            xs[i] = pos[0]
            ys[i] = pos[1]
            if (i > 0) cum[i] = cum[i - 1] + hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1])
        }
        result += FlatContour(xs, ys, cum, measure.isClosed)
    } while (measure.nextContour())
    return result
}

/** 由顶点表 x0,y0,x1,y1… 连成的折线（[close] 时闭合）。 */
internal fun polylinePath(points: FloatArray, close: Boolean = false): Path = Path().apply {
    moveTo(points[0], points[1])
    for (i in 1 until points.size / 2) lineTo(points[i * 2], points[i * 2 + 1])
    if (close) close()
}
