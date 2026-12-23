package com.simplechat.app.ui.chat

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import com.simplechat.app.ui.common.PaperGrain
import com.simplechat.app.ui.common.jitterContours
import com.simplechat.app.ui.common.toJitteredPath

// 浅色主题用暖银灰纸面和暖白爪尖，深色主题用深银褐纸面和柔粉肉垫。
private val SilverBookmarkPaperLight = Color(0xFFE3E0DB)
private val SilverBookmarkPaperDark = Color(0xFF484543)
private val SilverBookmarkToeLight = Color(0xFFECE8E2)
private val SilverBookmarkToeDark = Color(0xFF534F4C)
private val PawFoldShadow = Color(0xFF2D2119)
private val SilverBookmarkPadLight = Color(0xFF4E4641)
private val SilverBookmarkPadDark = Color(0xFFE6A4AD)
private val SilverBookmarkOpenClawLight = Color(0xFF4E4641)
private val SilverBookmarkOpenClawDark = Color(0xFFCBBBA5)
private val SilverBookmarkFrontClawLight = Color(0xFFF6F1E7)
private val SilverBookmarkFrontClawDark = Color(0xFFEDE3D3)

internal fun readingPawSmoothstep(edge0: Float, edge1: Float, x: Float): Float {
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/** 中间两趾率先向下蜷握，形成有生命的错峰跟随动作（2D 动画重叠规律）。 */
internal fun readingPawMiddleToeCurl(grip: Float): Float =
    readingPawSmoothstep(0.0f, 0.88f, grip.coerceIn(0f, 1f))

/** 两侧外趾稍慢半拍斜向内抱拢，贴合真实犬科/狼爪放射式蜷爪节奏。 */
internal fun readingPawOuterToeCurl(grip: Float): Float =
    readingPawSmoothstep(0.12f, 1.0f, grip.coerceIn(0f, 1f))

/** 顶部张开态小爪甲顺着趾顶翻过视野边缘的淡出曲线（`grip` 0→0.36 时自然转入前方）。 */
internal fun readingPawOpenDetailAlpha(grip: Float): Float =
    (1f - grip.coerceIn(0f, 1f) / 0.36f).coerceIn(0f, 1f)

/** 蜷爪过程中四趾毛垫向前下方翻折遮盖的整体进场进度（`grip` 0.14→0.96）。 */
internal fun readingPawCurledFingerAlpha(grip: Float): Float =
    readingPawSmoothstep(0.14f, 0.96f, grip.coerceIn(0f, 1f))

/** 趾豆在毛垫向下物理覆盖前保持实心，仅在完全收进趾下末段（0.68→0.90）淡出，避免中段半透明重影。 */
internal fun readingPawToeBeanAlpha(toeCurl: Float): Float =
    (1f - readingPawSmoothstep(0.68f, 0.90f, toeCurl.coerceIn(0f, 1f))).coerceIn(0f, 1f)

/** 趾尖快贴到掌垫时才露出藏在毛里的短爪甲。 */
internal fun readingPawFrontClawProgress(toeCurl: Float): Float =
    readingPawSmoothstep(0.48f, 0.96f, toeCurl.coerceIn(0f, 1f))

/**
 * 绘制暖银灰一体狼爪书签及其「张开 ↔ 放射蜷爪」连续变形：
 * 静态路径与可复用 [Path] 缓存在 [drawWithCache] 内，蜷爪期间只更新绘制层。
 */
internal fun Modifier.drawReadingBookmarkPaw(
    mode: ReadingBookmarkMode,
    dark: Boolean,
    pawHeightPx: Float,
    drawnStripBottomFromCollarPx: Float,
    strokeColor: Color,
    textColor: Color,
    shadowColor: Color,
    pressedProvider: () -> Boolean,
    pressNudgeDpProvider: () -> Float,
    gripProvider: () -> Float,
): Modifier = drawWithCache {
    val s = 1.dp.toPx()
    val stripBottomDp = (drawnStripBottomFromCollarPx / s).coerceAtLeast(18f)
    val openOutline = Path().also { writeMorphedWolfPawBookmarkPath(it, stripBottomDp, s, grip = 0f) }
    val openJitteredOutline = jitterContours(
        source = openOutline,
        step = 2.8f * s,
        amplitude = 0.52f * s,
        frequency = 1f / (20f * s),
        seed = 53,
    ).toJitteredPath()
    val outerOpenClaws = buildOuterWolfClawNubsPath(s)
    val innerOpenClaws = buildInnerWolfClawNubsPath(s)
    val palmPad = jitterContours(
        source = buildWolfPalmPadPath(s),
        step = 2.0f * s,
        amplitude = 0.24f * s,
        frequency = 1f / (16f * s),
        seed = 71,
    ).toJitteredPath()
    val compactArrow = if (mode == ReadingBookmarkMode.COMPACT) {
        Path().apply {
            moveTo(-4.0f * s, 10.2f * s)
            lineTo(0f, 6.0f * s)
            lineTo(4.0f * s, 10.2f * s)
            moveTo(0f, 6.6f * s)
            lineTo(0f, 13.0f * s)
        }
    } else null

    val morphOutlineScratch = Path()
    val hoodFillScratch = Path()
    val lipStrokeScratch = Path()
    val creasesScratch = Path()
    val nail = Path().apply {
        moveTo(-0.9f * s, -0.4f * s)
        quadraticTo(-0.15f * s, -0.05f * s, 0.9f * s, -0.4f * s)
        quadraticTo(0.64f * s, 0.52f * s, 0f, 0.9f * s)
        quadraticTo(-0.64f * s, 0.52f * s, -0.9f * s, -0.4f * s)
        close()
    }

    val basePaper = if (dark) SilverBookmarkPaperDark else SilverBookmarkPaperLight
    val baseToeFill = if (dark) SilverBookmarkToeDark else SilverBookmarkToeLight
    val padColor = if (dark) SilverBookmarkPadDark else SilverBookmarkPadLight
    val openClawColor = if (dark) SilverBookmarkOpenClawDark else SilverBookmarkOpenClawLight
    val frontClawColor = if (dark) SilverBookmarkFrontClawDark else SilverBookmarkFrontClawLight

    val grainBrush = PaperGrain.brush(dark, this.density)
    val openClawStroke = Stroke(width = 1.25f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val frontClawStroke = Stroke(width = 0.5f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val borderStroke = Stroke(width = 1.65f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val lipStrokeStyle = Stroke(width = 1.35f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val creaseStroke = Stroke(width = 1.15f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val arrowStroke = Stroke(width = 1.85f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)

    onDrawBehind {
        val grip = gripProvider().coerceIn(0f, 1f)
        val pressed = pressedProvider()
        val pressFraction = if (dark) 0.14f else 0.08f
        val paperFill = if (pressed) lerp(basePaper, strokeColor, pressFraction) else basePaper
        val toeFill = if (pressed) lerp(baseToeFill, strokeColor, pressFraction) else baseToeFill

        val gMid = readingPawMiddleToeCurl(grip)
        val gOut = readingPawOuterToeCurl(grip)
        val collarCenterX = size.width / 2f
        val collarCenterY = pawHeightPx
        val currentOutline = if (grip <= 0.001f) {
            openOutline
        } else {
            writeMorphedWolfPawBookmarkPath(morphOutlineScratch, stripBottomDp, s, grip)
            morphOutlineScratch
        }
        val currentStrokeOutline = if (grip <= 0.001f) openJitteredOutline else currentOutline

        val nudge = (pressNudgeDpProvider() + grip * 1.2f).coerceAtMost(2.5f)
        val shadowDx = (2.2f - nudge * 0.45f).coerceAtLeast(0.6f) * s
        val shadowDy = (2.8f - nudge * 0.45f).coerceAtLeast(0.9f) * s
        val openClawAlpha = readingPawOpenDetailAlpha(grip)
        val foldMid = readingPawCurledFingerAlpha(gMid)
        val foldOut = readingPawCurledFingerAlpha(gOut)

        translate(collarCenterX, collarCenterY) {
            // 1. 硬投影（与长按纸片书签一致）
            translate(shadowDx, shadowDy) {
                drawPath(currentOutline, shadowColor)
            }
            // 2. 张开态顶部柔和微尖小狼爪甲（蜷爪起势时随中趾/外趾错峰向后翻隐）
            if (openClawAlpha > 0.01f) {
                val openFill = openClawColor.copy(alpha = openClawColor.alpha * openClawAlpha)
                val openLine = strokeColor.copy(alpha = strokeColor.alpha * openClawAlpha)
                translate(0f, gOut * 4.2f * s) {
                    drawPath(outerOpenClaws, openFill)
                    drawPath(outerOpenClaws, openLine, style = openClawStroke)
                }
                translate(0f, gMid * 6.0f * s) {
                    drawPath(innerOpenClaws, openFill)
                    drawPath(innerOpenClaws, openLine, style = openClawStroke)
                }
            }
            // 3. 暖银灰手账纸 + 标志性三瓣掌垫 + 放射蜷爪毛垫 + 内弯小狼爪（统一裁切于外轮廓内）
            clipPath(currentOutline) {
                drawPath(currentOutline, paperFill)
                drawRect(
                    brush = grainBrush,
                    topLeft = Offset(-22f * s, -34f * s),
                    size = Size(44f * s, (stripBottomDp + 38f) * s),
                )
                // 掌根基本不动，趾腹从上方覆住掌垫，保留掌垫下沿的弧度。
                translate(0f, 0.34f * grip * s) {
                    scale(1f - 0.09f * grip, 1f - 0.11f * grip, pivot = Offset(0f, -3.5f * s)) {
                        drawPath(palmPad, padColor)
                    }
                }
                drawMorphedWolfToePads(
                    color = padColor,
                    s = s,
                    gMid = gMid,
                    gOut = gOut,
                )
                if (foldMid > 0.01f || foldOut > 0.01f) {
                    writePawFold(lipStrokeScratch, hoodFillScratch, creasesScratch, foldMid, foldOut, s)
                    translate(0f, 1.2f * s) {
                        drawPath(hoodFillScratch, PawFoldShadow, alpha = 0.18f * readingPawSmoothstep(0.25f, 0.74f, grip))
                    }
                    drawPath(hoodFillScratch, toeFill, alpha = readingPawSmoothstep(0.125f, 0.39f, grip))
                    drawPath(lipStrokeScratch, strokeColor, alpha = readingPawSmoothstep(0.23f, 0.55f, grip), style = lipStrokeStyle)
                    drawPath(creasesScratch, strokeColor, alpha = readingPawSmoothstep(0.36f, 0.80f, grip), style = creaseStroke)

                    // 爪尖贴在卷起的毛边内侧，两侧随外趾转向掌心。
                    drawNailPair(nail, 3.55f, lerpFloat(-23.7f, -10.25f, foldMid), 8f, foldMid, s,
                        frontClawColor, strokeColor, frontClawStroke)
                    drawNailPair(nail, 10.1f, lerpFloat(-19.7f, -9.95f, foldOut), 36f, foldOut, s,
                        frontClawColor, strokeColor, frontClawStroke)
                }
            }
            // 4. 紧凑降级态：爪下保留清晰 ↑ 指向，避免沦为看不懂的装饰
            if (compactArrow != null) {
                drawPath(path = compactArrow, color = textColor.copy(alpha = 0.90f), style = arrowStroke)
            }
            // 5. 蜡笔手绘外描边
            drawPath(path = currentStrokeOutline, color = strokeColor, style = borderStroke)
        }
    }
}

private fun lerpFloat(a: Float, b: Float, t: Float): Float = a + (b - a) * t

// 张开态（grip=0）与兽爪蜷握态（grip=1）的一一对应 10 段三次贝塞尔轮廓（保持犬科放射扇拱与饱满掌颊，避免人手方拳感）
private val OpenPawCubics = floatArrayOf(
    -11.5f, -2.4f, -14.2f, -4.0f, -16.2f, -7.0f,
    -18.8f, -10.8f, -19.2f, -16.6f, -16.4f, -19.6f,
    -14.5f, -21.6f, -11.6f, -21.2f, -10.0f, -19.0f,
    -11.2f, -23.0f, -9.8f, -28.6f, -5.8f, -29.6f,
    -2.6f, -30.4f, -0.6f, -27.8f, 0.0f, -24.4f,
    0.6f, -27.8f, 2.6f, -30.4f, 5.8f, -29.6f,
    9.8f, -28.6f, 11.2f, -23.0f, 10.0f, -19.0f,
    11.6f, -21.2f, 14.5f, -21.6f, 16.4f, -19.6f,
    19.2f, -16.6f, 18.8f, -10.8f, 16.2f, -7.0f,
    14.2f, -4.0f, 11.5f, -2.4f, 11.5f, 1.0f,
)

private val ClosedPawCubics = floatArrayOf(
    -11.5f, -1.6f, -14.6f, -2.8f, -15.45f, -7.8f,
    -16.4f, -11.7f, -15.6f, -16.6f, -12.7f, -18.2f,
    -11.0f, -19.4f, -9.4f, -19.5f, -8.0f, -18.8f,
    -7.3f, -21.1f, -5.7f, -22.3f, -3.8f, -22.5f,
    -2.2f, -22.7f, -0.75f, -22.25f, 0.0f, -21.2f,
    0.75f, -22.2f, 2.3f, -22.4f, 3.9f, -22.2f,
    5.9f, -22.0f, 7.4f, -20.7f, 8.1f, -18.6f,
    9.75f, -19.25f, 11.2f, -19.0f, 12.8f, -17.8f,
    15.8f, -15.9f, 16.3f, -11.7f, 15.45f, -7.8f,
    14.6f, -2.8f, 11.5f, -1.6f, 11.5f, 1.0f,
)

/** 23dp 纸条与顶部狼爪。中间两趾和外侧两趾错峰收拢。 */
private fun writeMorphedWolfPawBookmarkPath(target: Path, stripBottomDp: Float, s: Float, grip: Float) {
    val gMid = readingPawMiddleToeCurl(grip)
    val gOut = readingPawOuterToeCurl(grip)
    target.reset()
    target.moveTo(-11.5f * s, stripBottomDp * s)
    target.lineTo(-11.5f * s, 1.0f * s)
    for (seg in 0 until 10) {
        val i = seg * 6
        val t = if (seg in 3..6) gMid else gOut
        target.cubicTo(
            lerpFloat(OpenPawCubics[i], ClosedPawCubics[i], t) * s,
            lerpFloat(OpenPawCubics[i + 1], ClosedPawCubics[i + 1], t) * s,
            lerpFloat(OpenPawCubics[i + 2], ClosedPawCubics[i + 2], t) * s,
            lerpFloat(OpenPawCubics[i + 3], ClosedPawCubics[i + 3], t) * s,
            lerpFloat(OpenPawCubics[i + 4], ClosedPawCubics[i + 4], t) * s,
            lerpFloat(OpenPawCubics[i + 5], ClosedPawCubics[i + 5], t) * s,
        )
    }
    target.lineTo(11.5f * s, stripBottomDp * s)
    target.close()
}

/** 两侧外趾顶部的柔和微尖小狼爪甲。 */
private fun buildOuterWolfClawNubsPath(s: Float): Path = Path().apply {
    moveTo(-16.4f * s, -19.5f * s)
    cubicTo(-17.3f * s, -20.8f * s, -17.3f * s, -22.0f * s, -16.2f * s, -22.2f * s)
    cubicTo(-15.3f * s, -22.2f * s, -14.6f * s, -21.1f * s, -14.2f * s, -20.1f * s)
    close()
    moveTo(14.2f * s, -20.1f * s)
    cubicTo(14.6f * s, -21.1f * s, 15.3f * s, -22.2f * s, 16.2f * s, -22.2f * s)
    cubicTo(17.3f * s, -22.0f * s, 17.3f * s, -20.8f * s, 16.4f * s, -19.5f * s)
    close()
}

/** 中间两趾顶部的柔和微尖小狼爪甲。 */
private fun buildInnerWolfClawNubsPath(s: Float): Path = Path().apply {
    moveTo(-7.3f * s, -29.1f * s)
    cubicTo(-7.0f * s, -30.8f * s, -6.4f * s, -31.9f * s, -5.5f * s, -32.0f * s)
    cubicTo(-4.6f * s, -31.9f * s, -4.1f * s, -30.7f * s, -4.0f * s, -29.2f * s)
    close()
    moveTo(4.0f * s, -29.2f * s)
    cubicTo(4.1f * s, -30.7f * s, 4.6f * s, -31.9f * s, 5.5f * s, -32.0f * s)
    cubicTo(6.4f * s, -31.9f * s, 7.0f * s, -30.8f * s, 7.3f * s, -29.1f * s)
    close()
}

/** 饱满三瓣主掌垫（呼应 `stamp_alie_paw.webp`）。 */
private fun buildWolfPalmPadPath(s: Float): Path = Path().apply {
    moveTo(0.0f, -15.2f * s)
    cubicTo(3.1f * s, -15.2f * s, 5.0f * s, -13.4f * s, 5.9f * s, -11.2f * s)
    cubicTo(7.9f * s, -11.0f * s, 10.2f * s, -9.2f * s, 10.1f * s, -6.4f * s)
    cubicTo(10.0f * s, -3.9f * s, 7.9f * s, -2.5f * s, 5.3f * s, -2.6f * s)
    cubicTo(3.3f * s, -2.7f * s, 1.8f * s, -3.7f * s, 0.0f, -3.7f * s)
    cubicTo(-1.8f * s, -3.7f * s, -3.3f * s, -2.7f * s, -5.3f * s, -2.6f * s)
    cubicTo(-7.9f * s, -2.5f * s, -10.0f * s, -3.9f * s, -10.1f * s, -6.4f * s)
    cubicTo(-10.2f * s, -9.2f * s, -7.9f * s, -11.0f * s, -5.9f * s, -11.2f * s)
    cubicTo(-5.0f * s, -13.4f * s, -3.1f * s, -15.2f * s, 0.0f, -15.2f * s)
    close()
}

/** 同一条前缘用于毛色填充、投影和描线，四趾卷起时不会在掌垫上留下缝隙。 */
private fun writePawFold(edge: Path, fill: Path, creases: Path, mid: Float, outer: Float, s: Float) {
    fun center(from: Float, to: Float) = lerpFloat(from, to, mid) * s
    fun side(from: Float, to: Float) = lerpFloat(from, to, outer) * s

    // 两个趾缝由相邻的趾共同带动。只画靠近前缘的短褶，趾背连成一团。
    val join = outer * 0.72f + mid * 0.28f
    val leftX = lerpFloat(-9.8f, -7.2f, join) * s
    val leftY = lerpFloat(-20.2f, -10.8f, join) * s
    val middleX = center(-0.2f, -0.25f)
    val middleY = center(-26f, -10.8f)
    val rightX = lerpFloat(9.8f, 7.15f, join) * s
    val rightY = lerpFloat(-20.2f, -10.6f, join) * s

    edge.reset()
    edge.moveTo(side(-19f, -16f), side(-20f, -11.4f))
    edge.cubicTo(side(-16f, -14.8f), side(-17.4f, -7f), side(-12f, -10.2f), side(-16.8f, -5.8f), leftX, leftY)
    edge.cubicTo(center(-9f, -5.7f), center(-21f, -7.8f), center(-4.3f, -1.6f), center(-23f, -7.7f), middleX, middleY)
    edge.cubicTo(center(4f, 1.3f), center(-23f, -7.4f), center(9f, 5.35f), center(-21f, -7.55f), rightX, rightY)
    edge.cubicTo(side(12f, 10.25f), side(-16.8f, -5.65f), side(16f, 14.45f), side(-17.4f, -7.3f),
        side(19f, 16f), side(-20f, -11.25f))

    fill.reset()
    fill.addPath(edge)
    fill.lineTo(20f * s, -34f * s)
    fill.lineTo(-20f * s, -34f * s)
    fill.close()

    creases.reset()
    creases.moveTo(leftX, leftY)
    creases.relativeCubicTo(-0.6f * s, -1.4f * s, -0.5f * s, -2.75f * s, -0.3f * s, -3.4f * s)
    creases.moveTo(middleX, middleY)
    creases.relativeCubicTo(-0.3f * s, -1.05f * s, -0.35f * s, -2f * s, 0.1f * s, -3.25f * s)
    creases.moveTo(rightX, rightY)
    creases.relativeCubicTo(0.6f * s, -1.45f * s, 0.75f * s, -2.45f * s, 0.4f * s, -3.25f * s)
}

private fun DrawScope.drawNailPair(
    nail: Path, x: Float, y: Float, angle: Float, curl: Float, s: Float,
    fill: Color, ink: Color, stroke: Stroke,
) {
    val alpha = 0.85f * readingPawFrontClawProgress(curl)
    if (alpha < 0.01f) return
    for (side in -1..1 step 2) {
        translate(side * x * s, y * s) {
            rotate(side * angle, pivot = Offset.Zero) {
                drawPath(nail, fill, alpha = alpha)
                drawPath(nail, ink, alpha = alpha, style = stroke)
            }
        }
    }
}

private fun DrawScope.drawMorphedWolfToePads(color: Color, s: Float, gMid: Float, gOut: Float) {
    fun toe(
        openCx: Float,
        closedCx: Float,
        openCy: Float,
        closedCy: Float,
        openRx: Float,
        closedRx: Float,
        openRy: Float,
        closedRy: Float,
        openDeg: Float,
        closedDeg: Float,
        t: Float,
    ) {
        val alpha = readingPawToeBeanAlpha(t)
        if (alpha <= 0.01f) return
        val cx = lerpFloat(openCx, closedCx, t)
        val cy = lerpFloat(openCy, closedCy, t)
        val rx = lerpFloat(openRx, closedRx, t)
        val ry = lerpFloat(openRy, closedRy, t)
        val deg = lerpFloat(openDeg, closedDeg, t)
        val center = Offset(cx * s, cy * s)
        rotate(degrees = deg, pivot = center) {
            drawOval(
                color = color.copy(alpha = color.alpha * alpha),
                topLeft = Offset((cx - rx) * s, (cy - ry) * s),
                size = Size(rx * 2f * s, ry * 2f * s),
            )
        }
    }
    toe(-13.1f, -9.0f, -14.4f, -10.4f, 2.85f, 2.1f, 3.9f, 1.8f, -24f, -49f, gOut)
    toe(-5.2f, -4.0f, -22.4f, -12.0f, 3.20f, 2.1f, 4.4f, 1.8f, -8f, -10f, gMid)
    toe(5.2f, 4.0f, -22.4f, -12.0f, 3.20f, 2.1f, 4.4f, 1.8f, 8f, 10f, gMid)
    toe(13.1f, 9.0f, -14.4f, -10.4f, 2.85f, 2.1f, 3.9f, 1.8f, 24f, 49f, gOut)
}
