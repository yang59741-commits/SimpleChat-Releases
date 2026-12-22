package com.simplechat.app.zine

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.simplechat.app.ui.common.CrayonNoise
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

// ══════════════════════════════════════════════════════════
//  调色：日间 / 夜间两盒蜡笔
// ══════════════════════════════════════════════════════════

private class SeaInk(
    val waterLight: Color,
    val waterMid: Color,
    val waterDeep: Color,
    val waterAlpha: Float,
    val bandFill: Color,
    val horizon: Color,
    val waveMark: Color,
    val crest: Color,
    val foam: Color,
    val sky: Color,
    val moon: Color,
    val star: Color,
    val gull: Color,
)

private val SeaInkDay = SeaInk(
    waterLight = Color(0xFF8FCAE3),
    waterMid = Color(0xFF66ACCE),
    waterDeep = Color(0xFF3F86B0),
    waterAlpha = 0.92f,
    bandFill = Color(0xFF7FC0DC),
    horizon = Color(0xFF4F8FB4),
    waveMark = Color(0xFF3F80A8),
    crest = Color(0xFF2A6890),
    foam = Color.White,
    sky = Color(0xFFD9EEF5),
    moon = Color(0xFFF3D98E),
    star = Color(0xFFF5E2A8),
    gull = Color(0xFF55798C),
)

private val SeaInkNight = SeaInk(
    waterLight = Color(0xFF2B4A63),
    waterMid = Color(0xFF23405A),
    waterDeep = Color(0xFF1B3349),
    waterAlpha = 0.95f,
    bandFill = Color(0xFF2A4963),
    horizon = Color(0xFF7FA9C4),
    waveMark = Color(0xFF86B4D1),
    crest = Color(0xFF9CC6DE),
    foam = Color(0xFFD6EBF5),
    sky = Color(0xFF26374A),
    moon = Color(0xFFF3D98E),
    star = Color(0xFFF5E2A8),
    gull = Color(0xFF9FB9C9),
)

/** 夜空小星：横向比例、相对地平线的纵向比例、半径 dp。 */
private val NightStars = arrayOf(
    floatArrayOf(0.12f, 0.42f, 2.6f),
    floatArrayOf(0.30f, 0.62f, 2.0f),
    floatArrayOf(0.62f, 0.34f, 2.4f),
    floatArrayOf(0.72f, 0.70f, 1.7f),
    floatArrayOf(0.45f, 0.22f, 1.5f),
)

/** 日间海鸥：横向比例、y dp、半翼展 dp。 */
private val DayGulls = arrayOf(floatArrayOf(0.13f, 13f, 6.5f), floatArrayOf(0.21f, 20f, 4.8f), floatArrayOf(0.84f, 12f, 6f))

// ══════════════════════════════════════════════════════════
//  海面
// ══════════════════════════════════════════════════════════

internal fun DrawScope.drawCrayonSeaBackdrop(
    isDark: Boolean,
    seed: Int,
    spots: List<BottleSpot>,
) {
    val ink = if (isDark) SeaInkNight else SeaInkDay
    val w = size.width
    val h = size.height
    val horizon = SeaHorizon.toPx()
    val edge = 2.5.dp.toPx()
    // 底色笔触整片随涌浪起伏：近地平线处轻、越往下越明显
    val swell = ScribbleSwell(ampTop = 1.2.dp.toPx(), ampBottom = 2.8.dp.toPx(), scaleU = 24.dp.toPx(), scaleV = 30.dp.toPx())

    // 1. 天空：零星几笔淡色斜涂，大半留给纸面
    crayonLayer(CrayonTooth.Light.onPaper(isDark), alpha = if (isDark) 0.75f else 0.8f) {
        for (i in 0 until 9) {
            val x = unitNoise(i * 1.7f, seed * 0.11f, seed + 301) * w
            val y = 4.dp.toPx() + unitNoise(i * 2.3f, seed * 0.17f, seed + 307) * (horizon - 10.dp.toPx())
            val len = (14f + 26f * unitNoise(i * 0.9f, seed * 0.2f, seed + 311)).dp.toPx()
            val stroke = Path().apply {
                moveTo(x - len / 2f, y + 1.5.dp.toPx())
                lineTo(x + len / 2f, y - 1.5.dp.toPx())
            }
            crayonStroke(stroke, 3.2.dp.toPx(), ink.sky, seed + 320 + i, taper = 5.dp.toPx(), minTaper = 0.25f)
        }
    }

    // 2. 水体底色：大面积横向来回涂，左右两侧留出参差的纸边
    crayonLayer(CrayonTooth.Medium.onPaper(isDark), alpha = ink.waterAlpha) {
        val region = Path().apply {
            for (i in 0..12) {
                val x = (i / 12f * w).coerceIn(edge, w - edge)
                val y = horizon + CrayonNoise.sample(i * 0.8f, seed * 0.13f, seed + 331) * 2.5.dp.toPx()
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
            lineTo(w - edge, h - 2.dp.toPx())
            lineTo(edge, h - 2.dp.toPx())
            close()
        }
        crayonScribbleFill(
            region, ink.waterLight, angleDeg = -4f, spacing = 3.1.dp.toPx(), width = 4.dp.toPx(), seed = seed + 341,
            extend = 2.2.dp.toPx(), wobble = 0.9.dp.toPx(), passAlphaMin = 0.62f, swell = swell,
        )
    }

    // 3. 深水：下半部分再叠一层（上缘参差），海面上浅下深
    crayonLayer(CrayonTooth.Medium.onPaper(isDark), alpha = 0.9f) {
        val topY = horizon + (h - horizon) * 0.42f
        val region = Path().apply {
            for (i in 0..10) {
                val x = edge + i / 10f * (w - edge * 2f)
                val y = topY + CrayonNoise.sample(i * 0.9f, seed * 0.21f, seed + 345) * 14.dp.toPx()
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
            lineTo(w - edge, h - 2.dp.toPx())
            lineTo(edge, h - 2.dp.toPx())
            close()
        }
        crayonScribbleFill(
            region, ink.waterMid, angleDeg = -3f, spacing = 3.4.dp.toPx(), width = 3.6.dp.toPx(), seed = seed + 347,
            extend = 3.dp.toPx(), wobble = 0.9.dp.toPx(), passAlphaMin = 0.25f, passAlphaMax = 0.75f, skip = 0.12f,
            swell = swell,
        )
    }

    // 4. 满海涌浪：一排排错落的长浪线（远小近大），浪下压暗、部分浪顶一笔白；瓶身背后与瓶前小浪处留空
    drawSeaSwells(buildSeaSwells(horizon, seed, SwellBlockers(this, spots)), seed, isDark, ink)

    // 5. 地平线（分三笔，笔间留缝）
    crayonLayer(CrayonTooth.Heavy.onPaper(isDark), alpha = 0.9f) {
        val horizonPts = FloatArray(34)
        for (i in 0..16) {
            horizonPts[2 * i] = 4.dp.toPx() + i / 16f * (w - 8.dp.toPx())
            horizonPts[2 * i + 1] = horizon + CrayonNoise.sample(i * 0.6f, seed * 0.19f, seed + 371) * 1.6.dp.toPx()
        }
        val line = polylinePath(horizonPts).flatContours(0.5.dp.toPx()).firstOrNull()
        if (line != null) {
            for (k in 0 until 3) {
                val a = line.length * k / 3f - if (k == 0) 0f else 3.dp.toPx()
                val b = line.length * (k + 1) / 3f - (4f + 6f * unitNoise(k.toFloat(), seed * 0.3f, seed + 373)).dp.toPx()
                crayonRibbon(
                    line.sampleArc(a, b, 0.9.dp.toPx()), 1.25.dp.toPx(), ink.horizon, seed + 380 + k,
                    taper = 6.dp.toPx(), minTaper = 0.2f,
                )
            }
        }
    }

    // 6. 远景：日间海鸥；夜间弯月与十字小星
    crayonLayer(CrayonTooth.Medium.onPaper(isDark), alpha = 0.95f) {
        if (isDark) {
            val mx = w * 0.86f
            val my = 16.dp.toPx()
            val mr = 7.5.dp.toPx()
            val crescent = Path().apply {
                for (i in 0..20) {
                    val a = (-PI * 0.62 + i / 20.0 * PI * 1.24).toFloat()
                    val x = mx - cos(a) * mr * 0.95f
                    val y = my + sin(a) * mr
                    if (i == 0) moveTo(x, y) else lineTo(x, y)
                }
                for (i in 20 downTo 0) {
                    val a = (-PI * 0.62 + i / 20.0 * PI * 1.24).toFloat()
                    lineTo(mx - cos(a) * mr * 0.38f - 1.2.dp.toPx(), my + sin(a) * mr * 0.86f)
                }
                close()
            }
            crayonScribbleFill(
                crescent, ink.moon, angleDeg = -60f, spacing = 1.3.dp.toPx(), width = 1.7.dp.toPx(), seed = seed + 601,
                extend = 0.5.dp.toPx(),
            )
            crayonClosedOutline(crescent, 1.1.dp.toPx(), ink.moon, seed + 607, strokes = 2)
            NightStars.forEachIndexed { i, star ->
                val x = w * star[0]
                val y = horizon * star[1]
                val r = star[2].dp.toPx()
                val across = Path().apply {
                    moveTo(x - r, y)
                    lineTo(x + r, y)
                }
                val down = Path().apply {
                    moveTo(x, y - r)
                    lineTo(x, y + r)
                }
                crayonStroke(across, 0.9.dp.toPx(), ink.star, seed + 620 + i, wobble = 0.15.dp.toPx(), taper = 1.5.dp.toPx(), minTaper = 0.3f)
                crayonStroke(down, 0.9.dp.toPx(), ink.star, seed + 630 + i, wobble = 0.15.dp.toPx(), taper = 1.5.dp.toPx(), minTaper = 0.3f)
            }
        } else {
            DayGulls.forEachIndexed { i, gull ->
                val x = w * gull[0]
                val y = gull[1].dp.toPx()
                val s = gull[2].dp.toPx()
                val wings = Path().apply {
                    moveTo(x - s, y + s * 0.1f)
                    quadraticTo(x - s * 0.5f, y - s * 0.62f, x, y + s * 0.12f)
                    quadraticTo(x + s * 0.48f, y - s * 0.55f, x + s, y - s * 0.02f)
                }
                crayonStroke(wings, 1.3.dp.toPx(), ink.gull, seed + 640 + i, wobble = 0.2.dp.toPx(), taper = 2.5.dp.toPx(), minTaper = 0.3f)
            }
        }
    }
}

/** 一节浪峰：起止 x / 两端 y、浪高、前倾比例，以及给本节取样用的噪声值 [n]。 */
private class WaveHump(
    val x0: Float,
    val x1: Float,
    val y0: Float,
    val y1: Float,
    val lift: Float,
    val lean: Float,
    val n: Float,
)

/** 一段长涌浪线：折线点 x0,y0,x1,y1…；[t] 为远近（0 = 地平线，1 = 海域底边），[amp] 浪高，[lam] 波长。 */
private class SeaSwell(val pts: FloatArray, val t: Float, val amp: Float, val lam: Float)

/** 可增长的折线点表。 */
private class FloatPoints {
    private var data = FloatArray(128)
    var size = 0
        private set

    fun add(x: Float, y: Float) {
        if (size + 2 > data.size) data = data.copyOf(data.size * 2)
        data[size++] = x
        data[size++] = y
    }

    fun clear() {
        size = 0
    }

    fun toArray(): FloatArray = data.copyOf(size)
}

/** 涌浪的避让区：瓶身背后，以及瓶前小浪与两侧涟漪所在的一圈（px）。 */
private class SwellBlockers(density: Density, spots: List<BottleSpot>) {
    private val data = FloatArray(spots.size * 3).also { out ->
        with(density) {
            spots.forEachIndexed { i, spot ->
                out[3 * i] = spot.centerX.toPx()
                out[3 * i + 1] = spot.top.toPx()
                out[3 * i + 2] = spot.waterY.toPx()
            }
        }
    }
    private val bodyHalfW = with(density) { 21.dp.toPx() }
    private val bodyTopPad = with(density) { 20.dp.toPx() }
    private val ringRx = with(density) { 54.dp.toPx() }
    private val ringRy = with(density) { 17.dp.toPx() }
    private val ringDrop = with(density) { 4.dp.toPx() }

    fun blocked(x: Float, y: Float): Boolean {
        var i = 0
        while (i < data.size) {
            val dx = x - data[i]
            val waterY = data[i + 2]
            if (abs(dx) < bodyHalfW && y > data[i + 1] + bodyTopPad && y < waterY) return true
            val ex = dx / ringRx
            val ey = (y - waterY - ringDrop) / ringRy
            if (ex * ex + ey * ey < 1f) return true
            i += 3
        }
        return false
    }
}

/**
 * 满海涌浪：自远而近一排排（越近波长越长、浪越高、排距越宽），每排断成长短不一的几段，段间留空、排与排错开；
 * 浪形浪顶圆阔、浪谷收窄（∩∩，与瓶前小浪同一种画法），沿途波长与浪高随噪声缓缓变化，不是等距正弦；
 * 碰到瓶身与瓶前小浪的范围就断开。
 */
private fun DrawScope.buildSeaSwells(horizon: Float, seed: Int, blockers: SwellBlockers): List<SeaSwell> {
    val w = size.width
    val h = size.height
    val ds = 1.2.dp.toPx()
    val twoPi = 2f * PI.toFloat()
    val swells = ArrayList<SeaSwell>()
    val buf = FloatPoints()
    var y = horizon + 8.dp.toPx()
    var k = 0
    while (y < h - 6.dp.toPx()) {
        val t = ((y - horizon) / (h - horizon)).coerceIn(0f, 1f)
        val lam = (22f + 38f * t).dp.toPx() * (0.85f + 0.3f * unitNoise(k * 1.37f, seed * 0.11f, seed + 701))
        val amp = (1.1f + 2.5f * t).dp.toPx()
        var x = -lam * 1.5f * unitNoise(k * 2.71f, seed * 0.07f, seed + 703)
        var r = 0
        while (x < w) {
            val len = lam * (0.8f + 1.5f * unitNoise(k * 3.1f + r * 1.7f, seed * 0.13f, seed + 707))
            val phase = unitNoise(k * 1.9f + r * 2.3f, seed * 0.19f, seed + 711) * twoPi
            val yOff = CrayonNoise.sample(k * 0.7f + r * 1.3f, seed * 0.17f, seed + 713) * 2.5.dp.toPx()
            val ampR = amp * (0.75f + 0.5f * unitNoise(k * 1.1f + r * 0.9f, seed * 0.37f, seed + 715))
            val q = 0.42f + 0.2f * unitNoise(k * 0.7f + r * 2.9f, seed * 0.41f, seed + 721)
            val sid = k * 7.3f + r * 3.1f
            var theta = phase
            var s = 0f
            buf.clear()
            while (s <= len) {
                val local = 1f + 0.28f * CrayonNoise.sample(s / (lam * 1.1f), sid, seed + 723)
                val a = ampR * (0.65f + 0.7f * unitNoise(s / (lam * 1.4f), sid, seed + 727))
                val px = x + s + lam / twoPi * q * sin(theta)
                val py = y + yOff - a * cos(theta)
                if (blockers.blocked(px, py)) {
                    if (buf.size >= 16) swells += SeaSwell(buf.toArray(), t, ampR, lam)
                    buf.clear()
                } else {
                    buf.add(px, py)
                }
                theta += twoPi / lam * local * ds
                s += ds
            }
            if (buf.size >= 16) swells += SeaSwell(buf.toArray(), t, ampR, lam)
            x += len + lam * (0.7f + 1.8f * unitNoise(k * 2.3f + r * 3.7f, seed * 0.23f, seed + 717))
            r++
        }
        y += (11f + 19f * t).dp.toPx() * (0.8f + 0.4f * unitNoise(k * 0.83f, seed * 0.29f, seed + 719))
        k++
    }
    return swells
}

/** 涌浪三层：浪下宽而淡的暗面 → 浪线（远处淡而细、近处深而粗）→ 部分浪顶一笔白。 */
private fun DrawScope.drawSeaSwells(swells: List<SeaSwell>, seed: Int, isDark: Boolean, ink: SeaInk) {
    crayonLayer(CrayonTooth.Light.onPaper(isDark), alpha = 0.6f) {
        swells.forEachIndexed { i, swell ->
            val n = swell.pts.size / 2
            val a = (n * 0.1f).toInt()
            val b = ceil(n * 0.9f).toInt().coerceAtMost(n)
            if (b - a < 2) return@forEachIndexed
            val drop = swell.amp + (1.8f + 1.5f * swell.t).dp.toPx()
            val shift = swell.lam * 0.06f
            val pts = FloatArray((b - a) * 2)
            for (j in a until b) {
                pts[(j - a) * 2] = swell.pts[2 * j] + shift
                pts[(j - a) * 2 + 1] = swell.pts[2 * j + 1] + drop
            }
            crayonRibbon(
                pts, (2.4f + 2.2f * swell.t).dp.toPx(), ink.waterMid, seed + 730 + i,
                wobble = 0.5.dp.toPx(), taper = 8.dp.toPx(), minTaper = 0.1f,
            )
        }
    }
    crayonLayer(CrayonTooth.Heavy.onPaper(isDark), alpha = 0.85f) {
        swells.forEachIndexed { i, swell ->
            crayonRibbon(
                swell.pts, (0.95f + 0.6f * swell.t).dp.toPx(),
                mixSrgb(ink.waterMid, ink.waveMark, (0.35f + swell.t * 1.1f).coerceIn(0f, 1f)), seed + 760 + i,
                wobble = 0.3.dp.toPx(), taper = (6f + 6f * swell.t).dp.toPx(), minTaper = 0.12f,
            )
        }
    }
    crayonLayer(CrayonTooth.Medium.onPaper(isDark), alpha = if (isDark) 0.6f else 0.9f) {
        val capLift = 1.dp.toPx()
        swells.forEachIndexed { i, swell ->
            val n = swell.pts.size / 2
            val half = max(2, (swell.lam * 0.11f / 1.2.dp.toPx()).roundToInt())
            for (j in half until n - half) {
                val y = swell.pts[2 * j + 1]
                // 只在浪顶（局部最高点）落笔
                if (!(y <= swell.pts[2 * j - 1] && y < swell.pts[2 * j + 3])) continue
                if (unitNoise(i * 1.31f + j * 0.37f, seed * 0.31f, seed + 790) < 0.45f - 0.15f * swell.t) continue
                val pts = FloatArray((2 * half + 1) * 2)
                for (m in j - half..j + half) {
                    val o = (m - j + half) * 2
                    pts[o] = swell.pts[2 * m]
                    pts[o + 1] = swell.pts[2 * m + 1] + capLift
                }
                crayonRibbon(
                    pts, (1.1f + 0.7f * swell.t).dp.toPx(), ink.foam, seed + 800 + i * 5 + j,
                    wobble = 0.25.dp.toPx(), taper = 3.dp.toPx(), minTaper = 0.2f,
                )
            }
        }
    }
}

/** 一串浪峰连成的浪脊线。 */
private fun crestPath(humps: List<WaveHump>): Path = Path().apply {
    moveTo(humps[0].x0, humps[0].y0)
    for (h in humps) {
        val w = h.x1 - h.x0
        val top = min(h.y0, h.y1)
        cubicTo(h.x0 + w * h.lean * 0.55f, top - h.lift, h.x0 + w * (h.lean + 0.28f), top - h.lift * 0.9f, h.x1, h.y1)
    }
}

/** 顺着浪峰弧度、压在浪脊下方 [drop] 处的一笔（浪的背光面），取本节 [a]~[b] 一段。 */
private fun underCrestPath(h: WaveHump, a: Float, b: Float, drop: Float, liftK: Float): Path {
    val pts = FloatArray(18)
    for (s in 0..8) {
        val t = a + (b - a) * s / 8f
        pts[2 * s] = h.x0 + (h.x1 - h.x0) * t
        pts[2 * s + 1] = max(h.y0, h.y1) - h.lift * sin(PI.toFloat() * t) * liftK + drop
    }
    return polylinePath(pts)
}

/** 贴着浪脊内侧的一笔白（浪尖受光），取本节 [a]~[b] 一段。 */
private fun DrawScope.foamCapPath(h: WaveHump, a: Float, b: Float, below: Float): Path {
    val top = min(h.y0, h.y1)
    val pts = FloatArray(18)
    for (s in 0..8) {
        val t = a + (b - a) * s / 8f
        val bump = sin(PI.toFloat() * ((t - 0.02f) / 0.96f).coerceIn(0f, 1f))
        pts[2 * s] = h.x0 + (h.x1 - h.x0) * t
        pts[2 * s + 1] = top + (1f - bump) * 1.8.dp.toPx() - h.lift * bump * 0.74f + below
    }
    return polylinePath(pts)
}

/** 两色在 sRGB 下按比例混合（与实验台一致；Compose 自带的 lerp 走 Oklab，中间色会偏）。 */
private fun mixSrgb(a: Color, b: Color, t: Float): Color = Color(
    red = a.red + (b.red - a.red) * t,
    green = a.green + (b.green - a.green) * t,
    blue = a.blue + (b.blue - a.blue) * t,
    alpha = a.alpha + (b.alpha - a.alpha) * t,
)

/**
 * 一只漂流瓶身前的小浪（[centerX] 瓶身中心、[waterY] 它的水线，都是本画布内的 px；[depth] 为水线远近 0~1）：
 * 三节浪峰，中间一节最高、正挡在瓶身前；浪身半透明横涂盖过瓶底，颜色随远近压暗、两端收进水里；
 * 浪脊分两笔画完，两侧各荡开两圈涟漪，浪顶点白、中间一节带小卷浪和水珠。
 */
internal fun DrawScope.drawCrayonBottleWake(
    centerX: Float,
    waterY: Float,
    depth: Float,
    seed: Int,
    isDark: Boolean,
) {
    val ink = if (isDark) SeaInkNight else SeaInkDay
    fun n(i: Int): Float = unitNoise(i * 1.37f + 0.2f, seed * 0.13f, seed + 801)
    val left = (30f + 13f * n(1)).dp.toPx()
    val right = (30f + 13f * n(2)).dp.toPx()
    val centerOffset = (-5f + 10f * n(3)).dp.toPx()
    val centerW = (25f + 9f * n(4)).dp.toPx()
    val endDip = 2.5.dp.toPx()
    val xs = floatArrayOf(centerX - left, centerX + centerOffset - centerW / 2f, centerX + centerOffset + centerW / 2f, centerX + right)
    val ys = floatArrayOf(
        waterY + endDip,
        waterY + CrayonNoise.sample(1.7f, seed * 0.3f, seed + 809) * 1.3.dp.toPx(),
        waterY + CrayonNoise.sample(3.1f, seed * 0.3f, seed + 809) * 1.3.dp.toPx(),
        waterY + endDip,
    )
    val lifts = floatArrayOf((3.6f + 2.4f * n(5)).dp.toPx(), (8.2f + 2.8f * n(6)).dp.toPx(), (3.6f + 2.4f * n(7)).dp.toPx())
    val humps = List(3) { i -> WaveHump(xs[i], xs[i + 1], ys[i], ys[i + 1], lifts[i], 0.38f + 0.2f * n(8 + i), n(11 + i)) }
    val crest = crestPath(humps)
    val bodyDepth = (14f + 4f * n(14)).dp.toPx()
    val body = Path().apply {
        addPath(crest)
        for (i in 12 downTo 0) {
            val tt = i / 12f
            // sin(π) 在 Float 下是个极小的负数，先夹到 0 再开方，免得得到 NaN
            val s = sin(PI.toFloat() * tt).coerceAtLeast(0f).pow(0.75f)
            val noiseY = CrayonNoise.sample(i * 0.9f, seed * 0.2f, seed + 821) * 1.8.dp.toPx()
            lineTo(xs[0] + (xs[3] - xs[0]) * tt, waterY + endDip + s * (bodyDepth + noiseY))
        }
        close()
    }
    // 越往下海水越深：浪身跟着周围水色压暗，免得成了一块亮斑
    val bodyColor = mixSrgb(ink.bandFill, ink.waterMid, ((depth - 0.35f) * 1.2f).coerceIn(0f, 0.5f))

    // 1. 浪身半透明横涂 + 浪峰下的弧形暗笔
    crayonLayer(CrayonTooth.Medium.onPaper(isDark)) {
        crayonScribbleFill(
            body, bodyColor, angleDeg = -3f, spacing = 2.4.dp.toPx(), width = 3.1.dp.toPx(), seed = seed + 823,
            extend = 1.2.dp.toPx(), wobble = 0.5.dp.toPx(), passAlphaMin = 0.6f, passAlphaMax = 0.92f,
        )
        humps.forEachIndexed { i, h ->
            val reps = if (i == 1) 2 else 1
            for (rr in 1..reps) {
                val a = 0.14f + 0.12f * h.n
                val b = 0.86f - 0.12f * (1f - h.n) - (rr - 1) * 0.16f
                crayonStroke(
                    underCrestPath(h, a, b, (2.4f + 3f * rr).dp.toPx(), 0.8f), 1.5.dp.toPx(),
                    if (rr == 1) ink.waterMid else ink.waterDeep, seed + 830 + i * 3 + rr,
                    wobble = 0.4.dp.toPx(), taper = 5.dp.toPx(), minTaper = 0.2f,
                )
            }
        }
    }

    // 2. 浪脊：分两笔画完，两笔在接口处略错开
    crayonLayer(CrayonTooth.Heavy.onPaper(isDark), alpha = 0.95f) {
        val line = crest.flatContours(0.5.dp.toPx()).firstOrNull()
        if (line != null) {
            val total = line.length
            val cut = total * (0.38f + 0.24f * n(15))
            crayonRibbon(
                line.sampleArc(0f, cut + 2.dp.toPx(), 0.9.dp.toPx()), 1.7.dp.toPx(), ink.crest, seed + 841,
                taper = 7.dp.toPx(), minTaper = 0.15f, offset = -0.3.dp.toPx(),
            )
            crayonRibbon(
                line.sampleArc(cut - 2.5.dp.toPx(), total, 0.9.dp.toPx()), 1.7.dp.toPx(), ink.crest, seed + 843,
                taper = 7.dp.toPx(), minTaper = 0.15f, offset = 0.35.dp.toPx(),
            )
        }
    }

    // 3. 两侧各荡开两圈涟漪（压扁的椭圆弧，外圈更淡）
    crayonLayer(CrayonTooth.Medium.onPaper(isDark), alpha = 0.85f) {
        for (side in intArrayOf(-1, 1)) {
            for (j in 0 until 2) {
                val rx = (if (side < 0) left else right) + (4f + 9f * j + 2f * n(16 + j)).dp.toPx()
                val ry = (3.4f + 2f * j).dp.toPx()
                val a0 = if (side > 0) -0.5f else PI.toFloat() - 0.62f
                val a1 = if (side > 0) 0.62f else PI.toFloat() + 0.5f
                val pts = FloatArray(22)
                for (s in 0..10) {
                    val a = a0 + (a1 - a0) * s / 10f
                    pts[2 * s] = centerX + cos(a) * rx
                    pts[2 * s + 1] = waterY + 1.5.dp.toPx() + sin(a) * ry
                }
                crayonStroke(
                    polylinePath(pts), (1.35f - 0.3f * j).dp.toPx(), ink.waveMark.copy(alpha = 1f - 0.3f * j),
                    seed + 850 + j * 2 + (if (side > 0) 1 else 0),
                    wobble = 0.25.dp.toPx(), taper = 3.dp.toPx(), minTaper = 0.2f,
                )
            }
        }
    }

    // 4. 浪顶点白，中间一节带小卷浪和水珠
    crayonLayer(CrayonTooth.Medium.onPaper(isDark), alpha = if (isDark) 0.8f else 0.95f) {
        humps.forEachIndexed { i, h ->
            if (i != 1 && n(20 + i) < 0.4f) return@forEachIndexed
            val a = 0.14f + 0.1f * h.n
            val b = 0.56f + 0.2f * n(23 + i)
            crayonStroke(
                foamCapPath(h, a, b, 1.8.dp.toPx()), (if (i == 1) 2.3f else 1.6f).dp.toPx(), ink.foam, seed + 860 + i,
                wobble = 0.3.dp.toPx(), taper = 4.dp.toPx(), minTaper = 0.25f,
            )
        }
        val h = humps[1]
        val cx = h.x0 + (h.x1 - h.x0) * (h.lean + 0.1f)
        val cy = min(h.y0, h.y1) - h.lift * 0.74f
        val curl = Path().apply {
            moveTo(cx - 4.dp.toPx(), cy + 1.dp.toPx())
            quadraticTo(cx + 1.5.dp.toPx(), cy - 4.2.dp.toPx(), cx + 4.5.dp.toPx(), cy - 0.2.dp.toPx())
            quadraticTo(cx + 2.4.dp.toPx(), cy + 1.6.dp.toPx(), cx + 0.8.dp.toPx(), cy - 0.4.dp.toPx())
        }
        crayonStroke(curl, 1.2.dp.toPx(), ink.foam, seed + 870, wobble = 0.2.dp.toPx(), taper = 2.dp.toPx(), minTaper = 0.3f)
        crayonBlob(Offset(cx + 7.5.dp.toPx(), cy - 3.2.dp.toPx()), 0.9.dp.toPx(), ink.foam, seed + 871)
        crayonBlob(Offset(cx - 6.5.dp.toPx(), cy - 2.dp.toPx()), 0.7.dp.toPx(), ink.foam, seed + 872)
    }
}
