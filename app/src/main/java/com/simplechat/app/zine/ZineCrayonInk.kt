package com.simplechat.app.zine

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.PathMeasure
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.simplechat.app.ui.common.CrayonNoise
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * 周刊插画的「蜡笔上纸」绘制原语：
 * - 纸齿：程序生成的平铺颗粒遮罩。一层蜡笔整层画完后用 DstOut 镂空，露出底下的纸面；
 *   颗粒沿主笔势略微拉长，读起来是蜡笔拖过纸面的细碎留白，而不是网格排布的圆点；
 * - 笔触：沿路径变宽的色带（压力起伏 + 毛边 + 钝头收笔）。闭合轮廓拆成 2~3 笔、
 *   笔与笔之间错位重叠；多边形按边分笔、交角处冒头；
 * - 涂色：扫描线求交后来回之字形涂抹，每一来回压力不同（叠涂处更深），
 *   端点随机出界或留白，颜色与轮廓线不严丝合缝。
 * 所有随机量都来自固定种子的 CrayonNoise，同一张图每次重绘完全一致。
 */

/** 纸齿疏密：越往后留白越少（压得越重）。 */
internal enum class CrayonTooth(val holeFraction: Float) {
    Light(0.24f),
    Medium(0.17f),
    Heavy(0.10f),
    Faint(0.06f),
    ;

    /** 深色纸上的浅色蜡笔，留白处露出暗纸会格外扎眼，夜间统一减一档。 */
    fun onPaper(isDark: Boolean): CrayonTooth = if (!isDark) {
        this
    } else {
        when (this) {
            Light -> Medium
            Medium -> Heavy
            Heavy, Faint -> Faint
        }
    }
}

/** 纸齿遮罩小图：各档疏密共用同一张高度场，按分位数取阈值；首次使用时生成（128² 约数毫秒）。 */
internal object CrayonToothTiles {
    private const val TILE = 128

    /** 一个纹素约 0.45dp：再细在手机上就糊成一层灰，再粗会像做旧的颗粒滤镜。 */
    private const val TEXEL_DP = 0.45f

    private var field: FloatArray? = null
    private val bitmaps = arrayOfNulls<Bitmap>(CrayonTooth.entries.size)
    private val brushes = HashMap<Long, ShaderBrush>()

    /** 启动后在后台线程预生成纸齿高度场与各档遮罩图，避免首次打开抽屉或手账时在主线程同步算噪声。 */
    fun warmAll() {
        // 先预热切换条在日夜模式用到的两档，再补齐其余档位。
        bitmap(CrayonTooth.Medium)
        bitmap(CrayonTooth.Heavy)
        for (kind in CrayonTooth.entries) bitmap(kind)
    }

    @Synchronized
    fun brush(kind: CrayonTooth, density: Float, angleDeg: Float): ShaderBrush {
        val angle = ((angleDeg % 360f + 360f) % 360f).roundToInt()
        val key = (kind.ordinal.toLong() shl 40) or ((density * 100f).roundToInt().toLong() shl 12) or angle.toLong()
        brushes[key]?.let { return it }
        val shader = BitmapShader(
            bitmap(kind),
            android.graphics.Shader.TileMode.REPEAT,
            android.graphics.Shader.TileMode.REPEAT,
        ).apply {
            setLocalMatrix(
                Matrix().apply {
                    setScale(density * TEXEL_DP, density * TEXEL_DP)
                    postRotate(angle.toFloat())
                },
            )
        }
        return object : ShaderBrush() {
            override fun createShader(size: Size): Shader = shader
        }.also { brushes[key] = it }
    }

    @Synchronized
    private fun bitmap(kind: CrayonTooth): Bitmap {
        bitmaps[kind.ordinal]?.let { return it }
        val f = field ?: buildField().also { field = it }
        val threshold = quantile(f, 1f - kind.holeFraction)
        val pixels = IntArray(TILE * TILE)
        for (i in pixels.indices) {
            val t = ((f[i] - (threshold - 0.03f)) / 0.06f).coerceIn(0f, 1f)
            pixels[i] = (t * t * (3f - 2f * t) * 255f).roundToInt() shl 24
        }
        return Bitmap.createBitmap(pixels, TILE, TILE, Bitmap.Config.ARGB_8888)
            .also { bitmaps[kind.ordinal] = it }
    }

    /** 纸面高度场：横向拉长的细颗粒为主，叠极弱的低频起伏；各轴按格取模，平铺无缝。 */
    private fun buildField(): FloatArray {
        val n = TILE
        return FloatArray(n * n) { i ->
            val x = (i % n).toFloat()
            val y = (i / n).toFloat()
            0.45f * octave(x / 2f, y, 911, n / 2, n) +
                0.35f * octave(x, y, 913, n, n) +
                0.20f * octave(x / 4f, y / 2f, 915, n / 4, n / 2) +
                0.08f * octave(x / 16f, y / 16f, 917, n / 16, n / 16)
        }
    }

    private fun octave(x: Float, y: Float, seed: Int, periodX: Int, periodY: Int): Float {
        val x0 = floor(x).toInt()
        val y0 = floor(y).toInt()
        val fx = smoothStep(x - x0)
        val fy = smoothStep(y - y0)
        val xa = Math.floorMod(x0, periodX)
        val xb = Math.floorMod(x0 + 1, periodX)
        val ya = Math.floorMod(y0, periodY)
        val yb = Math.floorMod(y0 + 1, periodY)
        val a = lattice(xa, ya, seed)
        val b = lattice(xb, ya, seed)
        val c = lattice(xa, yb, seed)
        val d = lattice(xb, yb, seed)
        val top = a + (b - a) * fx
        val bottom = c + (d - c) * fx
        return top + (bottom - top) * fy
    }

    private fun lattice(x: Int, y: Int, seed: Int): Float {
        var h = x * 374761393 + y * 668265263 + seed * 1442695041
        h = (h xor (h ushr 13)) * 1274126177
        h = h xor (h ushr 16)
        return (h and 0xFFFF) / 32767.5f - 1f
    }

    /** 直方图求分位数，免去整张高度场排序。 */
    private fun quantile(values: FloatArray, q: Float): Float {
        var lo = Float.MAX_VALUE
        var hi = -Float.MAX_VALUE
        for (v in values) {
            if (v < lo) lo = v
            if (v > hi) hi = v
        }
        val bins = 2048
        val hist = IntArray(bins)
        val scale = (bins - 1) / (hi - lo).coerceAtLeast(1e-6f)
        for (v in values) hist[((v - lo) * scale).toInt()]++
        val target = (q * values.size).toInt()
        var acc = 0
        for (b in 0 until bins) {
            acc += hist[b]
            if (acc >= target) return lo + b / scale
        }
        return hi
    }
}

private fun smoothStep(t: Float): Float = t * t * (3f - 2f * t)

/** 0~1 区间的噪声（CrayonNoise 原本约为 -1~1）。 */
internal fun unitNoise(x: Float, y: Float, seed: Int): Float = CrayonNoise.sample(x, y, seed) * 0.5f + 0.5f

/**
 * 一层蜡笔：[block] 里的笔触按不透明度正常叠画，整层画完后用纸齿遮罩镂空，再按 [alpha] 合成到下层。
 *
 * @param grainAngle 纸齿拉长方向，跟这一层的主笔势一致。
 * @param bleed 图层四周外扩的余量：手绘笔触的出头会略微越过画布边界。
 */
internal inline fun DrawScope.crayonLayer(
    tooth: CrayonTooth?,
    alpha: Float = 1f,
    grainAngle: Float = 0f,
    bleed: Float = 0f,
    block: DrawScope.() -> Unit,
) {
    val bounds = Rect(-bleed, -bleed, size.width + bleed, size.height + bleed)
    val canvas = drawContext.canvas
    canvas.saveLayer(bounds, Paint().apply { this.alpha = alpha })
    block()
    if (tooth != null) {
        drawRect(
            brush = CrayonToothTiles.brush(tooth, density, grainAngle),
            topLeft = bounds.topLeft,
            size = bounds.size,
            blendMode = BlendMode.DstOut,
        )
    }
    canvas.restore()
}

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

// ══════════════════════════════════════════════════════════
//  变宽蜡笔笔触
// ══════════════════════════════════════════════════════════

/**
 * 沿折线 [pts]（x0,y0,x1,y1…，间距约 1dp）画一笔蜡笔：
 * 中线按噪声轻微游走，宽度随压力起伏并带细碎毛边，两端收成钝头。
 */
internal fun DrawScope.crayonRibbon(
    pts: FloatArray,
    width: Float,
    color: Color,
    seed: Int,
    wobble: Float = 0.5.dp.toPx(),
    taper: Float = 4.5.dp.toPx(),
    minTaper: Float = 0.4f,
    offset: Float = 0f,
    blendMode: BlendMode = BlendMode.SrcOver,
) {
    val n = pts.size / 2
    if (n < 2) return
    val s = FloatArray(n)
    for (i in 1 until n) s[i] = s[i - 1] + hypot(pts[2 * i] - pts[2 * i - 2], pts[2 * i + 1] - pts[2 * i - 1])
    val total = s[n - 1]
    if (total <= 0f) return
    val ramp = min(taper, total * 0.34f)
    val wobbleFreq = 1f / 14.dp.toPx()
    val pressureFreq = 1f / 13.dp.toPx()
    val raggedFreq = 1f / 1.6.dp.toPx()
    val minHalf = 0.25.dp.toPx()
    val left = FloatArray(n * 2)
    val right = FloatArray(n * 2)
    var startX = 0f
    var startY = 0f
    var startR = 0f
    var endX = 0f
    var endY = 0f
    var endR = 0f
    for (i in 0 until n) {
        val i0 = max(0, i - 1)
        val i1 = min(n - 1, i + 1)
        var tx = pts[2 * i1] - pts[2 * i0]
        var ty = pts[2 * i1 + 1] - pts[2 * i0 + 1]
        val tl = hypot(tx, ty).takeIf { it > 0f } ?: 1f
        tx /= tl
        ty /= tl
        val nx = -ty
        val ny = tx
        val off = CrayonNoise.sample(s[i] * wobbleFreq, seed * 0.37f, seed) * wobble + offset
        val x = pts[2 * i] + nx * off
        val y = pts[2 * i + 1] + ny * off
        val pressure = 0.78f + 0.44f * unitNoise(s[i] * pressureFreq, seed * 0.21f, seed + 11)
        val ragged = 1f + 0.16f * CrayonNoise.sample(s[i] * raggedFreq, seed * 0.53f, seed + 23)
        val edge = min((s[i] / ramp).coerceIn(0f, 1f), ((total - s[i]) / ramp).coerceIn(0f, 1f))
        val tp = minTaper + (1f - minTaper) * smoothStep(edge)
        val half = max(minHalf, width * 0.5f * pressure * ragged * tp)
        left[2 * i] = x + nx * half
        left[2 * i + 1] = y + ny * half
        right[2 * i] = x - nx * half
        right[2 * i + 1] = y - ny * half
        if (i == 0) {
            startX = x
            startY = y
            startR = half
        }
        if (i == n - 1) {
            endX = x
            endY = y
            endR = half
        }
    }
    val path = Path().apply {
        moveTo(left[0], left[1])
        for (i in 1 until n) lineTo(left[2 * i], left[2 * i + 1])
        for (i in n - 1 downTo 0) lineTo(right[2 * i], right[2 * i + 1])
        close()
    }
    drawPath(path, color, blendMode = blendMode)
    drawCircle(color, startR, Offset(startX, startY), blendMode = blendMode)
    drawCircle(color, endR, Offset(endX, endY), blendMode = blendMode)
}

/** 闭合轮廓：随机处起笔，拆成 [strokes] 笔，相邻两笔错位重叠（手画的收口不会严丝合缝）。 */
internal fun DrawScope.crayonClosedOutline(
    shape: Path,
    width: Float,
    color: Color,
    seed: Int,
    strokes: Int = 0,
    misregister: Float = 0.6.dp.toPx(),
    wobble: Float = 0.5.dp.toPx(),
    taper: Float = 4.5.dp.toPx(),
    minTaper: Float = 0.4f,
) {
    val spacing = 0.9.dp.toPx()
    for (contour in shape.flatContours(0.5.dp.toPx())) {
        val total = contour.length
        if (!contour.closed) {
            crayonRibbon(contour.sampleArc(0f, total, spacing), width, color, seed, wobble, taper, minTaper)
            continue
        }
        val k = if (strokes > 0) strokes else if (total > 110.dp.toPx()) 3 else 2
        val start = total * unitNoise(seed * 0.131f, 0.5f, seed)
        val overlap = max(2.2.dp.toPx(), total * 0.06f)
        for (j in 0 until k) {
            val jn = CrayonNoise.sample(j * 1.7f + 0.3f, seed * 0.29f, seed + 5)
            val a = start + total * j / k - overlap * (0.55f + 0.35f * jn)
            val b = start + total * (j + 1) / k + overlap * (0.45f - 0.3f * jn)
            crayonRibbon(
                contour.sampleArc(a, b, spacing), width, color, seed + j * 13,
                wobble, taper, minTaper, offset = jn * misregister,
            )
        }
    }
}

/** 开放笔画：一笔画完，两端可顺切线方向冒头 [overshoot]。 */
internal fun DrawScope.crayonStroke(
    path: Path,
    width: Float,
    color: Color,
    seed: Int,
    overshoot: Float = 0f,
    wobble: Float = 0.5.dp.toPx(),
    taper: Float = 4.5.dp.toPx(),
    minTaper: Float = 0.4f,
    offset: Float = 0f,
    blendMode: BlendMode = BlendMode.SrcOver,
) {
    val spacing = 0.9.dp.toPx()
    for (contour in path.flatContours(0.5.dp.toPx())) {
        val total = contour.length
        var pts = contour.sampleArc(0f, total, spacing)
        if (overshoot > 0f) {
            val head = FloatArray(4)
            val tail = FloatArray(4)
            contour.pos(0f, head)
            contour.pos(total, tail)
            val ext = FloatArray(pts.size + 12)
            for (k in 3 downTo 1) {
                val idx = (3 - k) * 2
                ext[idx] = head[0] - head[2] * overshoot * k / 3f
                ext[idx + 1] = head[1] - head[3] * overshoot * k / 3f
            }
            pts.copyInto(ext, 6)
            for (k in 1..3) {
                val idx = 6 + pts.size + (k - 1) * 2
                ext[idx] = tail[0] + tail[2] * overshoot * k / 3f
                ext[idx + 1] = tail[1] + tail[3] * overshoot * k / 3f
            }
            pts = ext
        }
        crayonRibbon(pts, width, color, seed, wobble, taper, minTaper, offset, blendMode)
    }
}

/** 多边形按边分笔，每条边两头各冒出一点（手绘交角）。[corners] = x0,y0,x1,y1…。 */
internal fun DrawScope.crayonPolygonSides(
    corners: FloatArray,
    width: Float,
    color: Color,
    seed: Int,
    overshoot: Float = 1.1.dp.toPx(),
    wobble: Float = 0.3.dp.toPx(),
) {
    val n = corners.size / 2
    for (i in 0 until n) {
        val j = (i + 1) % n
        val side = Path().apply {
            moveTo(corners[2 * i], corners[2 * i + 1])
            lineTo(corners[2 * j], corners[2 * j + 1])
        }
        crayonStroke(side, width, color, seed + i * 7, overshoot, wobble, taper = 2.5.dp.toPx())
    }
}

// ══════════════════════════════════════════════════════════
//  来回涂色
// ══════════════════════════════════════════════════════════

/**
 * 来回涂色时让整片笔触随大尺度噪声一起上下起伏（海面涌浪）：
 * 振幅自上而下由 [ampTop] 渐变到 [ampBottom]，[scaleU] / [scaleV] 是起伏沿笔势 / 垂直笔势方向的尺度。
 */
internal class ScribbleSwell(val ampTop: Float, val ampBottom: Float, val scaleU: Float, val scaleV: Float)

/**
 * 在 [shape] 内按 [angleDeg] 方向来回涂色：扫描线与轮廓求交得到每一行的起止，
 * 端点按噪声出界或留白，相邻两行首尾相接成之字形；每一来回单独落笔、压力（不透明度）不同。
 *
 * @param bandSide 只涂靠一侧的一条（1 = 右侧，-1 = 左侧，0 = 整行），用来压暗背光面。
 * @param skip 随机跳过若干行的比例，露出纸面。
 * @param swell 非空时笔触整片随涌浪起伏。
 */
internal fun DrawScope.crayonScribbleFill(
    shape: Path,
    color: Color,
    angleDeg: Float,
    spacing: Float,
    width: Float,
    seed: Int,
    extend: Float = 1.1.dp.toPx(),
    wobble: Float = 0.4.dp.toPx(),
    passAlphaMin: Float = 1f,
    passAlphaMax: Float = 1f,
    bandSide: Int = 0,
    bandFraction: Float = 0f,
    skip: Float = 0f,
    swell: ScribbleSwell? = null,
) {
    val contour = shape.flatContours(0.6.dp.toPx()).firstOrNull() ?: return
    val count = contour.pointCount
    if (count < 3) return
    var minX = Float.MAX_VALUE
    var maxX = -Float.MAX_VALUE
    var minY = Float.MAX_VALUE
    var maxY = -Float.MAX_VALUE
    for (i in 0 until count) {
        minX = min(minX, contour.x(i))
        maxX = max(maxX, contour.x(i))
        minY = min(minY, contour.y(i))
        maxY = max(maxY, contour.y(i))
    }
    val cx = (minX + maxX) / 2f
    val cy = (minY + maxY) / 2f
    val rad = angleDeg * PI.toFloat() / 180f
    val ca = cos(rad)
    val sa = sin(rad)
    val us = FloatArray(count)
    val vs = FloatArray(count)
    var vMin = Float.MAX_VALUE
    var vMax = -Float.MAX_VALUE
    for (i in 0 until count) {
        val dx = contour.x(i) - cx
        val dy = contour.y(i) - cy
        us[i] = dx * ca + dy * sa
        vs[i] = -dx * sa + dy * ca
        vMin = min(vMin, vs[i])
        vMax = max(vMax, vs[i])
    }
    val stepU = 5.dp.toPx()
    val wobbleFreq = 1f / 9.dp.toPx()
    val crossings = FloatArray(16)
    var prevEndU = Float.NaN
    var prevEndV = 0f
    var row = 0
    var passIndex = 0
    var v = vMin + spacing * (0.35f + 0.3f * unitNoise(seed * 0.7f, 0.2f, seed))
    while (v < vMax) {
        var hits = 0
        for (i in 0 until count - 1) {
            val v0 = vs[i]
            val v1 = vs[i + 1]
            if ((v0 <= v && v < v1) || (v1 <= v && v < v0)) {
                if (hits < crossings.size) crossings[hits++] = us[i] + (v - v0) * (us[i + 1] - us[i]) / (v1 - v0)
            }
        }
        crossings.sort(0, hits)
        val segments = hits / 2
        val skipRow = skip > 0f && CrayonNoise.sample(row * 0.93f + 0.4f, seed * 0.11f, seed + 29) > 1f - skip * 2f
        if (segments != 1 || skipRow) prevEndU = Float.NaN
        if (!skipRow) {
            for (si in 0 until segments) {
                var u0 = crossings[si * 2]
                var u1 = crossings[si * 2 + 1]
                u0 -= extend * CrayonNoise.sample(row * 1.37f + si, seed * 0.17f, seed + 3) * 1.15f
                u1 += extend * CrayonNoise.sample(row * 1.11f + si + 7.3f, seed * 0.23f, seed + 5) * 1.15f
                if (bandSide != 0) {
                    val span = (u1 - u0) * bandFraction * (0.82f + 0.36f * unitNoise(row * 0.71f, seed * 0.3f, seed + 9))
                    if (bandSide > 0) u0 = max(u0, u1 - span) else u1 = min(u1, u0 + span)
                }
                if (u1 - u0 < 0.6.dp.toPx()) continue
                val forward = row % 2 == 0
                val su = if (forward) u0 else u1
                val eu = if (forward) u1 else u0
                val steps = max(2, ceil(abs(eu - su) / stepU).toInt())
                val joined = segments == 1 && !prevEndU.isNaN() && abs(prevEndU - su) < spacing * 4f
                val pass = Path()
                if (joined) pass.moveTo(cx + prevEndU * ca - prevEndV * sa, cy + prevEndU * sa + prevEndV * ca)
                val swellAmp = if (swell == null) {
                    0f
                } else {
                    val tv = ((v - vMin) / max(vMax - vMin, 1f)).coerceIn(0f, 1f)
                    swell.ampTop + (swell.ampBottom - swell.ampTop) * tv
                }
                var vEnd = v
                for (k in 0..steps) {
                    val uu = su + (eu - su) * k / steps
                    var vv = v + CrayonNoise.sample(uu * wobbleFreq, row * 0.61f + seed * 0.05f, seed + 13) * wobble
                    if (swell != null) vv += CrayonNoise.sample(uu / swell.scaleU, v / swell.scaleV, seed + 47) * swellAmp
                    val px = cx + uu * ca - vv * sa
                    val py = cy + uu * sa + vv * ca
                    if (k == 0 && !joined) pass.moveTo(px, py) else pass.lineTo(px, py)
                    vEnd = vv
                }
                val pressure = unitNoise(passIndex * 1.9f, seed * 0.13f, seed + 41)
                val alpha = passAlphaMin + (passAlphaMax - passAlphaMin) * unitNoise(passIndex * 0.83f + 5.1f, seed * 0.19f, seed + 43)
                drawPath(
                    path = pass,
                    color = color.copy(alpha = color.alpha * alpha),
                    style = Stroke(width = width * (0.85f + 0.3f * pressure), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
                passIndex++
                prevEndU = if (segments == 1) eu else Float.NaN
                prevEndV = vEnd
            }
        }
        v += spacing * (0.82f + 0.36f * unitNoise(row * 1.31f, seed * 0.07f, seed + 7))
        row++
    }
}

// ══════════════════════════════════════════════════════════
//  小件：色块 / 星星
// ══════════════════════════════════════════════════════════

/** 手抖的小色块（代替完美圆点）。 */
internal fun DrawScope.crayonBlob(center: Offset, radius: Float, color: Color, seed: Int) {
    val path = Path()
    val n = 9
    for (i in 0 until n) {
        val a = i.toFloat() / n * 2f * PI.toFloat()
        val r = radius * (0.78f + 0.34f * unitNoise(i * 0.9f, seed * 0.3f, seed))
        val x = center.x + cos(a) * r
        val y = center.y + sin(a) * r
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    drawPath(path, color)
}

/** 手绘五角星的轮廓（尖角长短、角度都带一点随机）。 */
internal fun crayonStarPath(cx: Float, cy: Float, radius: Float, seed: Int, points: Int = 5): Path = Path().apply {
    for (i in 0 until points * 2) {
        val a = (-PI / 2 + i * PI / points).toFloat() + CrayonNoise.sample(i * 0.7f, seed * 0.2f, seed) * 0.12f
        val r = (if (i % 2 == 0) radius else radius * 0.46f) * (0.88f + 0.24f * unitNoise(i * 1.3f, seed * 0.4f, seed + 3))
        val x = cx + cos(a) * r
        val y = cy + sin(a) * r
        if (i == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
}
