package com.simplechat.app.ui.common

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.PathMeasure
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.toPath
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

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

// ══════════════════════════════════════════════════════
//  修饰符
// ══════════════════════════════════════════════════════

/** 轮廓 → 路径。Rectangle / Rounded / Generic 三种都转成同一种 Path，后面统一抖。 */
private fun Outline.asPath(): Path = when (this) {
    is Outline.Generic -> path
    is Outline.Rounded -> Path().apply { addRoundRect(roundRect) }
    is Outline.Rectangle -> Path().apply { addRect(rect) }
}

/**
 * 蜡笔描边：画在内容**上面**（对应 demo 的 `.sk::before` 叠层），线条向内收半个线宽，不溢出边界。
 *
 * 参数对应 demo 的 `#crayon` 滤镜：起伏周期约 22dp，偏移约 1.1dp。
 * 只在尺寸或形状变化时重新取点（`drawWithCache`），滚动、重组都不重算。
 *
 * @param seed 换一个种子，相邻的同尺寸卡片就不会抖得一模一样。
 * @param wobble 起伏幅度的倍数：1 = demo 的原样，越小线越规整，0 = 笔直。
 */
@Composable
fun Modifier.crayonBorder(
    shape: Shape,
    color: Color = LocalChatColors.current.crayonLine,
    width: Dp = 2.dp,
    seed: Int = 7,
    wobble: Float = 1f,
    growing: Boolean = false,
): Modifier {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val growingRef = remember { booleanArrayOf(growing) }
    growingRef[0] = growing
    val border = remember(shape, color, width, seed, wobble, density, direction) {
        val ink = CrayonInk(color.toArgb())
        var edges: CrayonBorderEdges? = null
        Modifier.drawWithCache {
            val stroke = width.toPx()
            val inset = stroke / 2f + 0.5.dp.toPx()
            val inner = Size(max(0f, size.width - 2 * inset), max(0f, size.height - 2 * inset))
            val segmented = growingRef[0] || edges != null || size.height > 160.dp.toPx()
            // Outline.Rounded allocates an asymmetric corner path that the edge masks never use.
            val sketchRound = if (segmented && shape is SketchShape) shape.roundRect(inner, direction, density) else null
            val outline = if (sketchRound == null) shape.createOutline(inner, direction, density) else null
            val round = sketchRound ?: when (outline) {
                is Outline.Rounded -> outline.roundRect
                is Outline.Rectangle -> RoundRect(outline.rect)
                is Outline.Generic, null -> null
            }
            val style = CrayonStroke(stroke, 3.dp.toPx(), 1.1.dp.toPx() * wobble, 1f / 22.dp.toPx(), seed)
            if (round != null && segmented && round.width > 0 && round.height > 0) {
                val cap = CrayonCapGeometry.from(round)
                val parts = edges?.takeIf { it.cap == cap } ?: CrayonBorderMasks.edges(
                    cap, 256.dp.roundToPx().coerceAtLeast(1), style,
                ).also { edges = it }
                onDrawWithContent {
                    drawContent()
                    drawIntoCanvas {
                        parts.draw(it.nativeCanvas, inset + round.left, inset + round.top, round.height, ink)
                    }
                }
            } else {
                val fullOutline = outline ?: shape.createOutline(inner, direction, density)
                val key = when (fullOutline) {
                    is Outline.Rounded -> fullOutline.roundRect
                    is Outline.Rectangle -> fullOutline.rect
                    is Outline.Generic -> fullOutline.path
                }
                fun jitteredPath() = jitterContours(
                    fullOutline.asPath(), max(style.step, 2f * (inner.width + inner.height) / MaxBorderPoints),
                    style.amplitude, style.frequency, seed, noiseOrigin = Offset(inset, inset),
                ).toJitteredPath()
                val mask = CrayonBorderMasks.small(key, inner, inset, style, ::jitteredPath)
                if (mask != null) {
                    onDrawWithContent {
                        drawContent()
                        drawIntoCanvas { mask.draw(it.nativeCanvas, inset, inset, ink) }
                    }
                } else {
                    // 巨大的自定义 Generic 路径无法按矩形边拆分，避免分配整幅像素缓冲区。
                    val path = jitteredPath()
                    val line = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    onDrawWithContent {
                        drawContent()
                        translate(inset, inset) { drawPath(path, color, style = line) }
                    }
                }
            }
        }
    }
    return then(border)
}

/** 一圈蜡笔描边最多取这么多个点。 */
private const val MaxBorderPoints = 1600f

/** 与高度无关的上下边几何。按 Skia 的圆角缩放规则处理窄气泡、百分比圆角及 RTL。 */
internal data class CrayonCapGeometry(
    val width: Float, val tl: CornerRadius, val tr: CornerRadius, val bl: CornerRadius, val br: CornerRadius,
) {
    companion object {
        fun from(rect: RoundRect): CrayonCapGeometry {
            fun corner(r: CornerRadius) = if (r.x > 0f && r.y > 0f) r else CornerRadius.Zero
            val tl = corner(rect.topLeftCornerRadius)
            val tr = corner(rect.topRightCornerRadius)
            val bl = corner(rect.bottomLeftCornerRadius)
            val br = corner(rect.bottomRightCornerRadius)
            var factor = 1f
            fun fit(space: Float, sum: Float) { if (sum > space) factor = min(factor, space / sum) }
            fit(rect.width, tl.x + tr.x)
            fit(rect.width, bl.x + br.x)
            fit(rect.height, tl.y + bl.y)
            fit(rect.height, tr.y + br.y)
            return CrayonCapGeometry(rect.width, tl * factor, tr * factor, bl * factor, br * factor)
        }
    }
}

/**
 * 手账风的按下反馈（demo 的 `:active{transform:translate(2px,2px)}`）：
 * 按下时整块往右下压 2dp、投影跟着缩短，像把纸片按进纸面；不铺水波纹。
 *
 * 一并画好 投影 → 底色 → 蜡笔描边，调用方只管内容：
 * `Box(Modifier.size(44.dp).crayonPressable(CircleShape, card, onClick)) { Icon(...) }`
 *
 * @param shadow 是否带硬投影。
 * @param borderWidth 0 = 不描边。
 */
@Composable
fun Modifier.crayonPressable(
    shape: Shape,
    background: Color,
    onClick: () -> Unit,
    shadow: Boolean = true,
    borderWidth: Dp = 2.dp,
    borderColor: Color = LocalChatColors.current.crayonLine,
    seed: Int = 7,
    enabled: Boolean = true,
    role: Role = Role.Button,
    onClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    shadowX: Dp = 3.dp,
    shadowY: Dp = 4.dp,
    wobble: Float = 1f,
): Modifier {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val nudge by animateDpAsState(
        targetValue = if (pressed) 2.dp else 0.dp,
        animationSpec = tween(90),
        label = "crayonPress",
    )
    val base = this
        .offset { IntOffset(nudge.roundToPx(), nudge.roundToPx()) }
        .then(
            if (shadow) {
                Modifier.hardShadow(
                    shape = shape,
                    offset = {
                        val pressedPx = nudge.roundToPx()
                        IntOffset(
                            x = (shadowX.roundToPx() - pressedPx).coerceAtLeast(0),
                            y = (shadowY.roundToPx() - pressedPx).coerceAtLeast(0),
                        )
                    },
                )
            } else {
                Modifier
            },
        )
        .then(
            if (background != Color.Transparent) Modifier.crayonFill(background, shape) else Modifier,
        )
        .then(if (borderWidth > 0.dp) Modifier.crayonBorder(shape, borderColor, borderWidth, seed, wobble) else Modifier)
    return if (onLongClick != null) {
        base.combinedClickable(
            interactionSource = interaction,
            indication = null,
            enabled = enabled,
            role = role,
            onClickLabel = onClickLabel,
            onLongClick = onLongClick,
            onClick = onClick,
        )
    } else {
        base.clickable(
            interactionSource = interaction,
            indication = null,
            enabled = enabled,
            role = role,
            onClickLabel = onClickLabel,
            onClick = onClick,
        )
    }
}

/**
 * 手绘的"微微不圆"的圆（demo `.circ` 的 `border-radius: 50% 46% 52% 48% / 48% 52% 46% 50%`）。
 * 用在顶栏圆钮、头像这类本该是正圆的地方 —— 正圆太工整，和蜡笔线放在一起像贴上去的。
 */
val WobblyCircleShape: Shape = object : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val w = size.width
        val h = size.height
        return Outline.Rounded(
            RoundRect(
                left = 0f, top = 0f, right = w, bottom = h,
                topLeftCornerRadius = CornerRadius(w * 0.50f, h * 0.48f),
                topRightCornerRadius = CornerRadius(w * 0.46f, h * 0.52f),
                bottomRightCornerRadius = CornerRadius(w * 0.52f, h * 0.46f),
                bottomLeftCornerRadius = CornerRadius(w * 0.48f, h * 0.50f),
            ),
        )
    }
}

/**
 * 虚线描边（demo 的 `border: 1.8px dashed var(--ink)`，快捷回复、建议按钮）。
 * 虚线本身已经够"手画"，不再抖动。
 */
fun Modifier.dashedBorder(shape: Shape, color: Color, width: Dp = 1.8.dp, dash: Dp = 5.dp, gap: Dp = 4.dp): Modifier =
    drawWithCache {
        val stroke = width.toPx()
        val inset = stroke / 2f
        val inner = Size(max(0f, size.width - stroke), max(0f, size.height - stroke))
        val path = shape.createOutline(inner, layoutDirection, this).asPath()
        path.translate(Offset(inset, inset))
        val style = Stroke(
            width = stroke,
            cap = StrokeCap.Round,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash.toPx(), gap.toPx())),
        )
        onDrawWithContent {
            drawContent()
            drawPath(path, color, style = style)
        }
    }

/**
 * 横向虚线分隔（demo 的 `border-top: 2px dashed var(--line)`）。
 *
 * 直接以等距圆角胶囊绘制，避免 `PathEffect.dashPathEffect` 每帧在 Skia 里生成大量路径段。
 */
@Composable
fun DashedDivider(
    modifier: Modifier = Modifier,
    color: Color = LocalChatColors.current.outline,
    width: Dp = 2.dp,
) {
    androidx.compose.foundation.Canvas(modifier.fillMaxWidth().height(width)) {
        val dashPx = 6.dp.toPx()
        val gapPx = 4.dp.toPx()
        val step = dashPx + gapPx
        val r = CornerRadius(size.height / 2f, size.height / 2f)
        var x = 0f
        while (x < size.width) {
            val w = min(dashPx, size.width - x)
            drawRoundRect(
                color = color,
                topLeft = Offset(x, 0f),
                size = Size(w, size.height),
                cornerRadius = r,
            )
            x += step
        }
    }
}

/**
 * 为 [SketchShape] 复用分段/整框 `ALPHA_8` 遮罩填充，避免不对称四角圆角每帧触发 `PathStencilCoverOp`；
 * 普通形状退回标准 [background]。
 */
internal fun Modifier.crayonFill(color: Color, shape: Shape): Modifier {
    if (shape !is SketchShape) return background(color, shape)
    return drawWithCache {
        val ink = CrayonInk(color.toArgb())
        val round = shape.roundRect(size, layoutDirection, this)
        val cap = CrayonCapGeometry.from(round)
        val edges = CrayonBorderMasks.fillEdges(cap, round.height)
        if (edges != null) {
            onDrawBehind {
                drawIntoCanvas { edges.draw(it.nativeCanvas, 0f, 0f, round.height, ink) }
            }
        } else {
            val mask = CrayonBorderMasks.fill(round, size) { Path().apply { addRoundRect(round) } }
            if (mask != null) {
                onDrawBehind {
                    drawIntoCanvas { mask.draw(it.nativeCanvas, 0f, 0f, ink) }
                }
            } else {
                val outline = Outline.Rounded(round)
                onDrawBehind { drawOutline(outline, color) }
            }
        }
    }
}

/**
 * 硬投影：同形状往右下错开一点、不模糊（demo 的 `--shadow: 3px 4px 0`）。
 *
 * 要放在背景**之前**：`.hardShadow(shape).background(card, shape).crayonBorder(shape)`。
 */
@Composable
fun Modifier.hardShadow(
    shape: Shape,
    color: Color = LocalChatColors.current.hardShadow,
    offsetX: Dp = 3.dp,
    offsetY: Dp = 4.dp,
    cacheMask: Boolean = true,
): Modifier {
    val localEdgesRef = remember(shape) { arrayOfNulls<CrayonFillEdges>(1) }
    return drawWithCache {
        val dx = offsetX.toPx()
        val dy = offsetY.toPx()
        if (shape is SketchShape) {
            val round = shape.roundRect(size, layoutDirection, this)
            val cap = CrayonCapGeometry.from(round)
            val edges = if (CrayonFillEdges.canSegment(cap, round.height)) {
                if (cacheMask) {
                    CrayonBorderMasks.fillEdges(cap, round.height)
                } else {
                    localEdgesRef[0]?.takeIf { it.matches(cap) }
                        ?: CrayonFillEdges.create(cap)?.also { localEdgesRef[0] = it }
                }
            } else null
            if (edges != null) {
                val ink = CrayonInk(color.toArgb())
                onDrawBehind {
                    drawIntoCanvas { edges.draw(it.nativeCanvas, dx, dy, round.height, ink) }
                }
            } else {
                val mask = if (cacheMask) {
                    CrayonBorderMasks.fill(round, size) { Path().apply { addRoundRect(round) } }
                } else null
                if (mask != null) {
                    val ink = CrayonInk(color.toArgb())
                    onDrawBehind {
                        drawIntoCanvas { mask.draw(it.nativeCanvas, dx, dy, ink) }
                    }
                } else {
                    val outline = Outline.Rounded(round)
                    onDrawBehind {
                        translate(dx, dy) { drawOutline(outline, color) }
                    }
                }
            }
        } else {
            val outline = shape.createOutline(size, layoutDirection, this)
            onDrawBehind {
                translate(dx, dy) { drawOutline(outline, color) }
            }
        }
    }
}

/** 延迟到绘制阶段读取偏移的硬投影，避免按压动画逐帧触发 `drawWithCache` 重建 Outline。 */
@Composable
internal fun Modifier.hardShadow(
    shape: Shape,
    color: Color = LocalChatColors.current.hardShadow,
    offset: Density.() -> IntOffset,
): Modifier = drawWithCache {
    if (shape is SketchShape) {
        val round = shape.roundRect(size, layoutDirection, this)
        val cap = CrayonCapGeometry.from(round)
        val edges = CrayonBorderMasks.fillEdges(cap, round.height)
        if (edges != null) {
            val ink = CrayonInk(color.toArgb())
            onDrawBehind {
                val delta = offset()
                if (delta.x != 0 || delta.y != 0) {
                    drawIntoCanvas { edges.draw(it.nativeCanvas, delta.x.toFloat(), delta.y.toFloat(), round.height, ink) }
                }
            }
        } else {
            val mask = CrayonBorderMasks.fill(round, size) { Path().apply { addRoundRect(round) } }
            if (mask != null) {
                val ink = CrayonInk(color.toArgb())
                onDrawBehind {
                    val delta = offset()
                    if (delta.x != 0 || delta.y != 0) {
                        drawIntoCanvas { mask.draw(it.nativeCanvas, delta.x.toFloat(), delta.y.toFloat(), ink) }
                    }
                }
            } else {
                val outline = Outline.Rounded(round)
                onDrawBehind {
                    val delta = offset()
                    if (delta.x != 0 || delta.y != 0) {
                        translate(delta.x.toFloat(), delta.y.toFloat()) { drawOutline(outline, color) }
                    }
                }
            }
        }
    } else {
        val outline = shape.createOutline(size, layoutDirection, this)
        onDrawBehind {
            val delta = offset()
            if (delta.x != 0 || delta.y != 0) {
                translate(delta.x.toFloat(), delta.y.toFloat()) { drawOutline(outline, color) }
            }
        }
    }
}

/**
 * 纸面：底色 + 一层很淡的颗粒（demo 的 `--paper`）。
 *
 * 颗粒是程序生成的一小块平铺图（不打包图片资源），白天是淡褐色的纤维点，夜间是浅色的粉尘点。
 */
@Composable
fun Modifier.paper(color: Color = LocalChatColors.current.pageBackground): Modifier {
    val dark = LocalIsDarkTheme.current
    return drawWithCache {
        val brush = PaperGrain.brush(dark, density)
        onDrawBehind {
            drawRect(color)
            drawRect(brush)
        }
    }
}

/** 纸面颗粒：两张（白天 / 夜间）各生成一次，之后所有页面共用。 */
internal object PaperGrain {
    private const val TileSize = 96
    private var light: Bitmap? = null
    private var dark: Bitmap? = null
    private val brushes = HashMap<Pair<Boolean, Float>, ShaderBrush>(4)

    /** 启动后在后台线程预生成日夜两张纸纹小图，避免首次切换深浅色时在主线程同步算噪声。 */
    fun warmAll() {
        tile(dark = false)
        tile(dark = true)
    }

    @Synchronized
    fun brush(dark: Boolean, density: Float): ShaderBrush {
        val key = dark to density
        brushes[key]?.let { return it }
        val bitmap = tile(dark)
        val shader = BitmapShader(bitmap, android.graphics.Shader.TileMode.REPEAT, android.graphics.Shader.TileMode.REPEAT).apply {
            // 一个颗粒约 1/1.5 dp：设备像素级的颗粒在高分屏上细得看不见
            setLocalMatrix(Matrix().apply { setScale(density / 1.5f, density / 1.5f) })
        }
        return object : ShaderBrush() {
            override fun createShader(size: Size): Shader = shader
        }.also { brushes[key] = it }
    }

    @Synchronized
    private fun tile(dark: Boolean): Bitmap {
        val cached = if (dark) this.dark else light
        if (cached != null) return cached
        val tint = if (dark) Color(0xFFEDE3D3) else Color(0xFF8C7352)
        val maxAlpha = if (dark) 8 else 20
        val pixels = IntArray(TileSize * TileSize)
        for (y in 0 until TileSize) {
            for (x in 0 until TileSize) {
                // 高频噪声做颗粒，叠一点低频让纸面有轻微的明暗起伏；两层都按格取模，平铺无缝
                val fine = CrayonNoise.periodic(x.toFloat(), y.toFloat(), TileSize, 41)
                val broad = CrayonNoise.periodic(x / 16f, y / 16f, TileSize / 16, 43)
                val v = min(1f, max(0f, fine * 0.8f + broad * 0.35f))
                pixels[y * TileSize + x] = tint.copy(alpha = v * maxAlpha / 255f).toArgb()
            }
        }
        val bitmap = Bitmap.createBitmap(pixels, TileSize, TileSize, Bitmap.Config.ARGB_8888)
        if (dark) this.dark = bitmap else light = bitmap
        return bitmap
    }

}
