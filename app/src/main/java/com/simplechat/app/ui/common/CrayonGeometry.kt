package com.simplechat.app.ui.common

import android.graphics.PathMeasure
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.toPath
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

/*
 * V3 蜡笔手账的外观零件（见 design/REDESIGN.md「视觉语言」）。
 *
 * demo 里靠 SVG 的 feTurbulence + feDisplacementMap 把线条"抖"成蜡笔：
 * 先生成一张平滑噪声，再按噪声把每个像素推开一点。Android 上同样的效果要 RenderEffect（API 31+），
 * 而本项目 minSdk 26，所以这里换一种做法 —— **不推像素，推轮廓上的点**：
 * 沿形状轮廓每隔一小段取一个点，用同一类平滑噪声把点挪开，再连成折线描出来。
 * 结果和 demo 一样是"低频、轻微的起伏"，而且噪声种子固定，同一个形状每次画出来一模一样，不会闪。
 */

// ══════════════════════════════════════════════════════
//  噪声
// ══════════════════════════════════════════════════════

/**
 * 二维值噪声（两个八度叠加），返回约 [-1, 1]。
 *
 * 纯函数、无状态，同样的 (x, y, seed) 永远得到同样的值 —— 蜡笔线不会随重组抖动。
 */
internal object CrayonNoise {

    fun sample(x: Float, y: Float, seed: Int): Float =
        octave(x, y, seed) * 0.7f + octave(x * 2.03f + 17.1f, y * 2.03f - 5.3f, seed + 101) * 0.3f

    /**
     * 周期为 [period] 个格的单八度噪声：格点下标取模，平铺时左右、上下无缝接上。
     * 只给纸面颗粒那张小图用。
     */
    fun periodic(x: Float, y: Float, period: Int, seed: Int): Float = octave(x, y, seed, period)

    private fun octave(x: Float, y: Float, seed: Int, period: Int = 0): Float {
        // 漂流瓶种子放大到第二层时会超过 Int。先取浮点小数部分，避免插值越界导致涂色扫描线不再前进。
        val cellX = floor(x)
        val cellY = floor(y)
        val fx = smooth(x - cellX)
        val fy = smooth(y - cellY)
        val x0 = cellX.toLong().toInt()
        val y0 = cellY.toLong().toInt()
        fun w(i: Int) = if (period > 0) Math.floorMod(i, period) else i
        val a = lattice(w(x0), w(y0), seed)
        val b = lattice(w(x0 + 1), w(y0), seed)
        val c = lattice(w(x0), w(y0 + 1), seed)
        val d = lattice(w(x0 + 1), w(y0 + 1), seed)
        val top = a + (b - a) * fx
        val bottom = c + (d - c) * fx
        return top + (bottom - top) * fy
    }

    private fun smooth(t: Float) = t * t * (3f - 2f * t)

    /** 格点上的伪随机值，[-1, 1]。整数哈希，不依赖 Random，跨平台结果一致。 */
    private fun lattice(x: Int, y: Int, seed: Int): Float {
        var h = x * 374761393 + y * 668265263 + seed * 1442695041
        h = (h xor (h ushr 13)) * 1274126177
        h = h xor (h ushr 16)
        return (h and 0xFFFF) / 32767.5f - 1f
    }
}

/** 抖动后的一段轮廓：顶点坐标 x0,y0,x1,y1…，以及是否闭合。 */
internal class JitteredContour(val points: FloatArray, val closed: Boolean)

/**
 * 把一条路径"抖"成蜡笔线：沿每段轮廓按 [step] 取点，按噪声偏移后作为折线顶点。
 *
 * @param step 取点间距（与路径同一坐标系）。
 * @param amplitude 最大偏移量。
 * @param frequency 噪声频率（每单位长度多少个起伏周期的量级）。
 */
internal fun jitterContours(
    source: Path,
    step: Float,
    amplitude: Float,
    frequency: Float,
    seed: Int,
    noiseOrigin: Offset = Offset.Zero,
    pinEnds: Boolean = false,
): List<JitteredContour> {
    val contours = ArrayList<JitteredContour>()
    val measure = PathMeasure(source.asAndroidPath(), false)
    val pos = FloatArray(2)
    do {
        val length = measure.length
        if (length <= 0f) continue
        val count = max(2, ceil(length / step).toInt() + 1)
        val closed = measure.isClosed
        // 闭合轮廓的终点与起点重合，不再单独取 —— 交给 close() 接回去，接缝处不会多出一个疙瘩
        val taken = if (closed) count - 1 else count
        val points = FloatArray(taken * 2)
        for (i in 0 until taken) {
            measure.getPosTan(length * i / (count - 1), pos, null)
            if (pinEnds && !closed && (i == 0 || i == taken - 1)) {
                points[i * 2] = pos[0]
                points[i * 2 + 1] = pos[1]
                continue
            }
            val nx = (pos[0] + noiseOrigin.x) * frequency
            val ny = (pos[1] + noiseOrigin.y) * frequency
            points[i * 2] = pos[0] + CrayonNoise.sample(nx, ny, seed) * amplitude
            points[i * 2 + 1] = pos[1] + CrayonNoise.sample(nx + 31.7f, ny - 12.9f, seed + 7) * amplitude
        }
        contours += JitteredContour(points, closed)
    } while (measure.nextContour())
    return contours
}

internal fun List<JitteredContour>.toJitteredPath(): Path = Path().also { path ->
    for (c in this) {
        path.moveTo(c.points[0], c.points[1])
        for (i in 1 until c.points.size / 2) path.lineTo(c.points[i * 2], c.points[i * 2 + 1])
        if (c.closed) path.close()
    }
}

private fun List<JitteredContour>.toPathNodes(): List<PathNode> = buildList {
    for (c in this@toPathNodes) {
        add(PathNode.MoveTo(c.points[0], c.points[1]))
        for (i in 1 until c.points.size / 2) add(PathNode.LineTo(c.points[i * 2], c.points[i * 2 + 1]))
        if (c.closed) add(PathNode.Close)
    }
}

// ══════════════════════════════════════════════════════
//  蜡笔图标
// ══════════════════════════════════════════════════════

/** 图标线宽相对 Lucide 原版的倍率：demo 里是 2.1 / 24，比原版的 2 略粗，蜡笔感才出得来。 */
private const val IconStrokeScale = 1.05f

/**
 * 把一个 24×24 的图标转成蜡笔描边版：每条路径都换成抖动过的折线，线宽略加粗。
 *
 * 参数对应 demo 的 `#crayon-s` 滤镜（频率 0.09/px、位移 1.3px，按 22px 图标换算到 24 格）。
 * 填充路径（实心图标）同样抖边，只是不加粗。
 */
internal fun ImageVector.crayonized(seed: Int = 3): ImageVector {
    val builder = ImageVector.Builder(
        name = name,
        defaultWidth = defaultWidth,
        defaultHeight = defaultHeight,
        viewportWidth = viewportWidth,
        viewportHeight = viewportHeight,
        tintColor = tintColor,
        tintBlendMode = tintBlendMode,
        autoMirror = autoMirror,
    )
    fun addAll(group: VectorGroup) {
        for (node in group) {
            when (node) {
                is VectorGroup -> {
                    builder.addGroup(
                        name = node.name,
                        rotate = node.rotation,
                        pivotX = node.pivotX,
                        pivotY = node.pivotY,
                        scaleX = node.scaleX,
                        scaleY = node.scaleY,
                        translationX = node.translationX,
                        translationY = node.translationY,
                        clipPathData = node.clipPathData,
                    )
                    addAll(node)
                    builder.clearGroup()
                }

                is VectorPath -> {
                    val jittered = jitterContours(
                        source = node.pathData.toPath(),
                        step = 0.7f,
                        amplitude = 0.42f,
                        frequency = 0.11f,
                        seed = seed,
                    )
                    builder.addPath(
                        pathData = jittered.toPathNodes(),
                        pathFillType = node.pathFillType,
                        name = node.name,
                        fill = node.fill,
                        fillAlpha = node.fillAlpha,
                        stroke = node.stroke,
                        strokeAlpha = node.strokeAlpha,
                        strokeLineWidth = if (node.stroke != null) node.strokeLineWidth * IconStrokeScale else node.strokeLineWidth,
                        strokeLineCap = StrokeCap.Round,
                        strokeLineJoin = StrokeJoin.Round,
                        strokeLineMiter = node.strokeLineMiter,
                    )
                }
            }
        }
    }
    addAll(root)
    return builder.build()
}

// ══════════════════════════════════════════════════════
//  形状：不对称圆角
// ══════════════════════════════════════════════════════

/**
 * 四角各自带椭圆圆角的形状，对应 CSS 的 `border-radius: a b c d / e f g h`。
 *
 * 手画的框不会四角一样圆 —— 每个角横竖两个半径都略有出入，框才像是"画出来的"。
 * 半径超过边长一半时由画布按比例收小，窄的胶囊也不会画坏。
 */
@Immutable
class SketchShape(
    private val topLeft: Pair<Dp, Dp>,
    private val topRight: Pair<Dp, Dp>,
    private val bottomRight: Pair<Dp, Dp>,
    private val bottomLeft: Pair<Dp, Dp>,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rounded(roundRect(size, layoutDirection, density))

    internal fun roundRect(size: Size, layoutDirection: LayoutDirection, density: Density): RoundRect =
        with(density) {
            fun r(p: Pair<Dp, Dp>) = CornerRadius(p.first.toPx(), p.second.toPx())
            // 从右往左排时左右镜像，和 RoundedCornerShape 的 start / end 语义一致
            val ltr = layoutDirection == LayoutDirection.Ltr
            RoundRect(
                left = 0f,
                top = 0f,
                right = size.width,
                bottom = size.height,
                topLeftCornerRadius = r(if (ltr) topLeft else topRight),
                topRightCornerRadius = r(if (ltr) topRight else topLeft),
                bottomRightCornerRadius = r(if (ltr) bottomRight else bottomLeft),
                bottomLeftCornerRadius = r(if (ltr) bottomLeft else bottomRight),
            )
        }

    override fun equals(other: Any?): Boolean =
        other is SketchShape && topLeft == other.topLeft && topRight == other.topRight &&
            bottomRight == other.bottomRight && bottomLeft == other.bottomLeft

    override fun hashCode(): Int =
        ((topLeft.hashCode() * 31 + topRight.hashCode()) * 31 + bottomRight.hashCode()) * 31 + bottomLeft.hashCode()
}

private fun corner(h: Int, v: Int) = h.dp to v.dp

/** demo 里的几档手绘形状，数值照搬 style.css。 */
object SketchShapes {
    /** 卡片、弹层、AI 以外的大块面板（`--r`）。 */
    val Card = SketchShape(corner(18, 22), corner(22, 16), corner(16, 24), corner(24, 18))

    /** 用户气泡：右下角收尖，指向说话的人。 */
    val UserBubble = SketchShape(corner(22, 20), corner(20, 22), corner(8, 8), corner(22, 20))

    /** AI 气泡：左上角收尖。 */
    val AiBubble = SketchShape(corner(8, 8), corner(22, 20), corner(20, 22), corner(22, 20))

    /** 输入胶囊、底部大按钮。 */
    val Pill = SketchShape(corner(26, 28), corner(30, 26), corner(25, 30), corner(29, 26))

    /** 输入胶囊的整齐版：四角半径只差一两 dp，配合小幅度的线条起伏（`wobble`）—— 手绘感还在，但不凌乱。 */
    val PillNeat = SketchShape(corner(27, 28), corner(29, 27), corner(28, 29), corner(29, 28))

    /** 卡片按钮的整齐版（新建对话等）。 */
    val CardNeat = SketchShape(corner(16, 17), corner(17, 16), corner(16, 17), corner(17, 16))

    /** 小胶囊、标签、快捷回复。 */
    val Chip = SketchShape(corner(14, 14), corner(16, 16), corner(13, 13), corner(17, 17))

    /** 小按钮、图标底。 */
    val Small = SketchShape(corner(10, 10), corner(12, 12), corner(9, 9), corner(13, 13))
}
