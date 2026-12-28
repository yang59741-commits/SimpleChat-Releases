package com.simplechat.app.zine

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

internal enum class DriftBottleShape { CLASSIC, PLUMP, SLENDER, POTION, TEARDROP, JAR }
internal enum class DriftBottlePattern { SCROLL_RIBBON, STAR_DOTS, TWINE_STRIPES, WAX_FLOWER, WAVE_SCALLOP, LATTICE_MOON }

internal data class DriftBottleStyle(
    val shape: DriftBottleShape,
    val pattern: DriftBottlePattern,
    val glassLight: Color,
    val glassDeep: Color,
    val accent: Color,
    val tagTint: Color,
)

/** 命名牌四周给手绘边线冒头留的余量。 */
private val TagBleed = 3.dp

/** 漂浮摆动的相位曲线：每只瓶子错开一点，此起彼伏。 */
private fun bobWave(phase: Float, index: Int): Float = sin(((phase + index * 0.27f) * PI).toFloat())

@Composable
internal fun DriftBottleItem(
    keyword: String,
    pinned: Boolean,
    style: DriftBottleStyle,
    seed: Int,
    isDark: Boolean,
    baseTiltDeg: Float,
    bobPhase: State<Float>?,
    bobIndex: Int,
    tagOnRight: Boolean,
    contentDesc: String,
    onClick: (mouthOnScreen: Offset) -> Unit,
    modifier: Modifier = Modifier,
) {
    val ink = if (isDark) BottleInkNight else BottleInkDay
    val tagAnchorDp = 30.dp
    val bottleCoordinates = remember { mutableStateOf<LayoutCoordinates?>(null) }

    Box(
        modifier = modifier
            .graphicsLayer {
                translationY = if (bobPhase == null) 0f else bobWave(bobPhase.value, bobIndex) * 2.5.dp.toPx()
            }
            .semantics { contentDescription = contentDesc }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = {
                    // 瓶口在 64×92 画布的 (32, 21)，点击时再换算，计入此刻的旋转和浮动。
                    val mouth = bottleCoordinates.value?.takeIf { it.isAttached }?.let {
                        it.localToScreen(Offset(it.size.width / 2f, it.size.height * 21f / 92f))
                    }
                    onClick(mouth ?: Offset.Unspecified)
                },
            ),
    ) {
        // 瓶身只画一次，摆动时只改旋转角。
        ZineCrayonCanvas(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .offset(x = if (tagOnRight) (-20).dp else 20.dp, y = (-2).dp)
                .size(width = 56.dp, height = 80.dp)
                .graphicsLayer {
                    rotationZ = baseTiltDeg + if (bobPhase == null) 0f else bobWave(bobPhase.value, bobIndex) * 2.1f
                }
                .onGloballyPositioned { bottleCoordinates.value = it },
        ) {
            drawCrayonDriftBottle(style = style, seed = seed, ink = ink, isDark = isDark)
        }

        // 瓶口系向命名牌穿绳孔的麻绳：一笔带压力起伏的蜡笔线，中段微微下垂
        Canvas(modifier = Modifier.fillMaxSize()) {
            val neckX = if (tagOnRight) size.width * 0.5f - 18.dp.toPx() else size.width * 0.5f + 18.dp.toPx()
            val neckY = size.height - 58.dp.toPx()
            val eyeletX = if (tagOnRight) {
                tagAnchorDp.toPx() + 4.6.dp.toPx()
            } else {
                size.width - tagAnchorDp.toPx() - 4.6.dp.toPx()
            }
            val eyeletY = 17.dp.toPx()
            val sag = if (tagOnRight) (-3).dp.toPx() else 3.dp.toPx()
            val cord = Path().apply {
                moveTo(neckX, neckY)
                quadraticTo((neckX + eyeletX) * 0.5f + sag, neckY + 2.dp.toPx(), eyeletX, eyeletY)
            }
            crayonStroke(
                cord, 1.3.dp.toPx(), ink.twine, seed + 5,
                wobble = 0.45.dp.toPx(), taper = 3.dp.toPx(), minTaper = 0.45f,
            )
        }

        // 瓶口手绘纸质命名牌（纯名词）
        BottleNeckTag(
            keyword = keyword,
            pinned = pinned,
            seed = seed + 13,
            ink = ink,
            isDark = isDark,
            eyeletOnLeft = tagOnRight,
            modifier = Modifier
                .align(if (tagOnRight) Alignment.TopStart else Alignment.TopEnd)
                .offset(
                    x = if (tagOnRight) tagAnchorDp - TagBleed else -tagAnchorDp + TagBleed,
                    y = 6.dp - TagBleed,
                )
                .rotate(if (tagOnRight) -5f else 5f),
        )
    }
}

@Composable
private fun BottleNeckTag(
    keyword: String,
    pinned: Boolean,
    seed: Int,
    ink: BottleInk,
    isDark: Boolean,
    eyeletOnLeft: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        // 只缓存蜡笔底纸；字留在图层外，随牌子旋转时仍按矢量字形绘制，不被重采样糊掉
        ZineCrayonCanvas(modifier = Modifier.matchParentSize()) {
            drawCrayonNameTag(pinned = pinned, seed = seed, ink = ink, isDark = isDark, eyeletOnLeft = eyeletOnLeft)
        }

        Row(
            modifier = Modifier
                .padding(TagBleed)
                .padding(
                    start = if (eyeletOnLeft) 10.dp else 6.dp,
                    end = if (eyeletOnLeft) 6.dp else 10.dp,
                    top = 3.dp,
                    bottom = 3.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (pinned) {
                // 珍藏星画在底下的蜡笔画布里，这里只占位
                Spacer(Modifier.size(8.dp))
                Spacer(Modifier.width(2.dp))
            }
            Text(
                text = keyword,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 12.sp,
                ),
                color = ink.tagInk,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private class BottleInk(
    val outline: Color,
    val scroll: Color,
    val scrollLine: Color,
    val script: Color,
    val corkLight: Color,
    val corkDeep: Color,
    val twine: Color,
    val tagBg: Color,
    val tagLine: Color,
    val tagInk: Color,
    val pin: Color,
)

private val BottleInkDay = BottleInk(
    outline = Color(0xFF4A3427),
    scroll = Color(0xFFFFF6DF),
    scrollLine = Color(0xFFB98F62),
    script = Color(0xFF9A7A5A),
    corkLight = Color(0xFFE0B47E),
    corkDeep = Color(0xFFB07A45),
    twine = Color(0xFF8A6744),
    tagBg = Color(0xFFFFF6E2),
    tagLine = Color(0xFF4A3427),
    tagInk = Color(0xFF3D2E23),
    pin = Color(0xFFD68D24),
)

/** 夜间是深色纸上的浅色蜡笔：轮廓改用米白描线，像在黑卡纸上画画。 */
private val BottleInkNight = BottleInk(
    outline = Color(0xFFE8DCC6),
    scroll = Color(0xFFEADCBF),
    scrollLine = Color(0xFFB08A62),
    script = Color(0xFF8A6A4C),
    corkLight = Color(0xFFC99A66),
    corkDeep = Color(0xFF8E6238),
    twine = Color(0xFFD7BD94),
    tagBg = Color(0xFF3A3029),
    tagLine = Color(0xFFE8DCC6),
    tagInk = Color(0xFFF6ECDD),
    pin = Color(0xFFF0BE62),
)

/** 卷轴上的三行"字迹"：x0, y, x1（瓶身 64×92 网格）。 */
private val ScrollScript = arrayOf(floatArrayOf(28f, 50.5f, 36f), floatArrayOf(28f, 54.5f, 34.5f), floatArrayOf(28f, 66f, 35.5f))

/** 瓶颈两圈麻绳：左端 y、右端 y。 */
private val TwineWraps = arrayOf(floatArrayOf(27.2f, 26.6f), floatArrayOf(30.2f, 29.9f))

/** 软木塞上的小凹点。 */
private val CorkPits = arrayOf(floatArrayOf(29f, 12f), floatArrayOf(34.5f, 11f), floatArrayOf(31.5f, 16.5f), floatArrayOf(35.5f, 16f))

// ══════════════════════════════════════════════════════════
//  漂流瓶与命名牌
// ══════════════════════════════════════════════════════════

/**
 * 一只蜡笔漂流瓶（64×92 网格按画布等比缩放），分四层：
 * 颜色（玻璃来回涂、背光面压暗、擦出高光留白、卷轴与木塞）→ 细节（卷轴描边与字迹、花纹、麻绳）
 * → 轮廓（瓶身三笔错位复描、木塞逐边冒头）→ 白蜡笔反光。
 */
private fun DrawScope.drawCrayonDriftBottle(
    style: DriftBottleStyle,
    seed: Int,
    ink: BottleInk,
    isDark: Boolean,
) {
    val sx = size.width / 64f
    val sy = size.height / 92f
    val body = buildBottleBodyPath(style.shape, sx, sy)
    val corkCorners = floatArrayOf(25.4f * sx, 8.6f * sy, 38.6f * sx, 8.1f * sy, 37.3f * sx, 19.8f * sy, 26.6f * sx, 20.1f * sy)
    val cork = polylinePath(corkCorners, close = true)
    val lip = Path().apply {
        addRoundRect(RoundRect(22.8f * sx, 18.6f * sy, 41.2f * sx, 24f * sy, CornerRadius(2.6f * sx, 2.6f * sx)))
    }
    val scroll = Path().apply {
        moveTo(25.5f * sx, 45f * sy)
        quadraticTo(32f * sx, 43.6f * sy, 38.8f * sx, 45.2f * sy)
        lineTo(39.4f * sx, 71f * sy)
        quadraticTo(32f * sx, 72.6f * sy, 24.8f * sx, 71.2f * sy)
        close()
    }
    val sheen = Path().apply {
        moveTo(19.5f * sx, 46f * sy)
        quadraticTo(17.6f * sx, 57f * sy, 19.6f * sx, 69f * sy)
    }
    val glassLight = style.glassLight.copy(alpha = 1f)
    val glassDeep = style.glassDeep.copy(alpha = 1f)

    // 1. 颜色：玻璃来回涂 → 背光一侧压暗 → 擦出高光留白 → 卷轴纸、软木塞、瓶口
    crayonLayer(CrayonTooth.Light.onPaper(isDark), alpha = if (isDark) 0.9f else 0.92f, grainAngle = -32f) {
        crayonScribbleFill(
            body, glassLight, angleDeg = -32f, spacing = 2.2f * sx, width = 2.6f * sx, seed = seed + 1,
            extend = 1.4f * sx, wobble = 0.45f * sx, passAlphaMin = 0.7f,
        )
        crayonScribbleFill(
            body, glassDeep, angleDeg = -64f, spacing = 2.1f * sx, width = 2.4f * sx, seed = seed + 2,
            extend = 1f * sx, passAlphaMin = 0.75f, bandSide = 1, bandFraction = 0.4f,
        )
        crayonStroke(
            sheen, 3.8f * sx, Color.Black, seed + 3,
            wobble = 0.5f * sx, taper = 4f * sx, minTaper = 0.25f, blendMode = BlendMode.DstOut,
        )
        crayonScribbleFill(
            scroll, ink.scroll, angleDeg = 82f, spacing = 1.9f * sx, width = 2.3f * sx, seed = seed + 4,
            extend = 0.7f * sx, wobble = 0.3f * sx,
        )
        crayonScribbleFill(cork, ink.corkLight, angleDeg = -58f, spacing = 1.7f * sx, width = 2.1f * sx, seed = seed + 5, extend = 0.6f * sx)
        crayonScribbleFill(
            cork, ink.corkDeep, angleDeg = -58f, spacing = 1.8f * sx, width = 1.9f * sx, seed = seed + 6,
            extend = 0.4f * sx, bandSide = 1, bandFraction = 0.4f,
        )
        crayonScribbleFill(lip, glassLight, angleDeg = 0f, spacing = 1.7f * sx, width = 2f * sx, seed = seed + 7, extend = 0.5f * sx)
    }

    // 2. 细节：卷轴描边与字迹、专属花纹、瓶颈两圈麻绳、木塞凹点
    crayonLayer(CrayonTooth.Medium.onPaper(isDark), alpha = 0.95f) {
        crayonClosedOutline(scroll, 1.05f * sx, ink.scrollLine, seed + 11, strokes = 2, misregister = 0.4f * sx)
        ScrollScript.forEachIndexed { i, line ->
            val script = Path().apply {
                moveTo(line[0] * sx, line[1] * sy)
                quadraticTo((line[0] + line[2]) / 2f * sx, (line[1] - 1.1f) * sy, line[2] * sx, (line[1] + 0.4f) * sy)
            }
            crayonStroke(script, 0.95f * sx, ink.script, seed + 12 + i, wobble = 0.35f * sx, taper = 1.2f * sx, minTaper = 0.4f)
        }
        drawBottlePattern(style.pattern, style.accent.copy(alpha = 1f), seed + 23, sx, sy)
        TwineWraps.forEachIndexed { i, wrap ->
            val twine = Path().apply {
                moveTo(23.6f * sx, wrap[0] * sy)
                quadraticTo(32f * sx, (wrap[0] + 2.2f) * sy, 40.4f * sx, wrap[1] * sy)
            }
            crayonStroke(
                twine, 1.5f * sx, ink.twine, seed + 27 + i,
                overshoot = 0.8f * sx, wobble = 0.25f * sx, taper = 1.6f * sx, minTaper = 0.45f,
            )
        }
        CorkPits.forEachIndexed { i, pit ->
            crayonBlob(Offset(pit[0] * sx, pit[1] * sy), 0.55f * sx, ink.corkDeep, seed + 40 + i)
        }
    }

    // 3. 轮廓：瓶身分三笔错位复描，瓶口两笔，木塞逐边冒头
    crayonLayer(CrayonTooth.Heavy.onPaper(isDark), alpha = 0.96f) {
        crayonClosedOutline(body, 2.45f * sx, ink.outline, seed + 31, strokes = 3, misregister = 0.75f * sx, wobble = 0.55f * sx)
        crayonClosedOutline(lip, 1.75f * sx, ink.outline, seed + 37, strokes = 2, misregister = 0.45f * sx)
        crayonPolygonSides(corkCorners, 1.7f * sx, ink.outline, seed + 41, overshoot = 1f * sx, wobble = 0.3f * sx)
    }

    // 4. 白蜡笔反光：高光留白里再补一小笔，瓶底一点闪光
    crayonLayer(CrayonTooth.Medium.onPaper(isDark), alpha = if (isDark) 0.7f else 0.95f) {
        val glint = Path().apply {
            moveTo(19.8f * sx, 49f * sy)
            quadraticTo(18.6f * sx, 55f * sy, 19.4f * sx, 61f * sy)
        }
        crayonStroke(glint, 1.5f * sx, Color.White, seed + 51, wobble = 0.2f * sx, taper = 2.5f * sx, minTaper = 0.2f)
        val tick = Path().apply {
            moveTo(21.5f * sx, 75f * sy)
            lineTo(22.6f * sx, 78.5f * sy)
        }
        crayonStroke(tick, 1.2f * sx, Color.White, seed + 53, taper = 1f * sx, minTaper = 0.3f)
    }
}

/** 瓶口纸质命名牌：牛皮纸来回涂底、五条边各自落笔并在交角冒头、手绘穿绳孔，珍藏时添一颗蜡笔星。 */
private fun DrawScope.drawCrayonNameTag(
    pinned: Boolean,
    seed: Int,
    ink: BottleInk,
    isDark: Boolean,
    eyeletOnLeft: Boolean,
) {
    val bleed = TagBleed.toPx()
    val w = size.width - bleed * 2f
    val h = size.height - bleed * 2f
    if (w <= 0f || h <= 0f) return
    val tip = min(7.dp.toPx(), w * 0.24f)
    val corners = if (eyeletOnLeft) {
        floatArrayOf(tip, 0.3.dp.toPx(), w - 0.6.dp.toPx(), 0f, w, h - 0.4.dp.toPx(), tip + 0.3.dp.toPx(), h, 0f, h * 0.52f)
    } else {
        floatArrayOf(0.4.dp.toPx(), 0f, w - tip, 0.3.dp.toPx(), w, h * 0.48f, w - tip - 0.2.dp.toPx(), h, 0f, h - 0.3.dp.toPx())
    }
    for (i in corners.indices) corners[i] += bleed
    val shape = polylinePath(corners, close = true)

    crayonLayer(CrayonTooth.Light.onPaper(isDark), alpha = 0.97f, grainAngle = -14f) {
        crayonScribbleFill(
            shape, ink.tagBg, angleDeg = -14f, spacing = 1.9.dp.toPx(), width = 2.4.dp.toPx(), seed = seed + 1,
            extend = 0.6.dp.toPx(), wobble = 0.3.dp.toPx(),
        )
    }
    crayonLayer(CrayonTooth.Heavy.onPaper(isDark), alpha = 0.92f) {
        crayonPolygonSides(corners, 1.25.dp.toPx(), ink.tagLine, seed + 3, overshoot = 1.dp.toPx(), wobble = 0.25.dp.toPx())
        val ex = bleed + if (eyeletOnLeft) tip * 0.78f else w - tip * 0.78f
        val ey = bleed + h * 0.5f
        val ring = FloatArray(22)
        for (i in 0..10) {
            val a = i / 10f * PI.toFloat() * 2.15f
            val r = 1.7.dp.toPx() * (0.9f + 0.2f * unitNoise(i * 0.8f, seed * 0.3f, seed + 9))
            ring[2 * i] = ex + cos(a) * r
            ring[2 * i + 1] = ey + sin(a) * r
        }
        crayonStroke(polylinePath(ring), 0.9.dp.toPx(), ink.twine, seed + 11, wobble = 0.1.dp.toPx(), taper = 1.dp.toPx(), minTaper = 0.5f)
        if (pinned) {
            val starX = bleed + (if (eyeletOnLeft) 10.dp.toPx() else 6.dp.toPx()) + 3.6.dp.toPx()
            val star = crayonStarPath(starX, bleed + h / 2f, 3.6.dp.toPx(), seed + 13)
            drawPath(star, ink.pin)
            crayonClosedOutline(star, 0.7.dp.toPx(), ink.pin, seed + 15, strokes = 1, misregister = 0f)
        }
    }
}

internal fun driftBottleStyleFor(index: Int, isDark: Boolean): DriftBottleStyle = when (index % 6) {
    0 -> if (isDark) {
        DriftBottleStyle(DriftBottleShape.CLASSIC, DriftBottlePattern.SCROLL_RIBBON, Color(0xE07CCAB9), Color(0xE0367B6E), Color(0xFFE98967), Color(0xFF352C24))
    } else {
        DriftBottleStyle(DriftBottleShape.CLASSIC, DriftBottlePattern.SCROLL_RIBBON, Color(0xE6C6EFE3), Color(0xE664B3A2), Color(0xFFDF6F49), Color(0xFFFFF8E8))
    }
    1 -> if (isDark) {
        DriftBottleStyle(DriftBottleShape.PLUMP, DriftBottlePattern.STAR_DOTS, Color(0xE0E4BA6C), Color(0xE0926624), Color(0xFFFFF0B8), Color(0xFF352C24))
    } else {
        DriftBottleStyle(DriftBottleShape.PLUMP, DriftBottlePattern.STAR_DOTS, Color(0xE6FDE8B4), Color(0xE6CFA042), Color(0xFFFFF8D6), Color(0xFFFFF6E0))
    }
    2 -> if (isDark) {
        DriftBottleStyle(DriftBottleShape.SLENDER, DriftBottlePattern.TWINE_STRIPES, Color(0xE080BAE0), Color(0xE0396F94), Color(0xFFE7D0A4), Color(0xFF352C24))
    } else {
        DriftBottleStyle(DriftBottleShape.SLENDER, DriftBottlePattern.TWINE_STRIPES, Color(0xE6C9E8FA), Color(0xE65FA0CA), Color(0xFFB38754), Color(0xFFFDF8EC))
    }
    3 -> if (isDark) {
        DriftBottleStyle(DriftBottleShape.POTION, DriftBottlePattern.WAX_FLOWER, Color(0xE0BA9EE2), Color(0xE0684C92), Color(0xFFF09878), Color(0xFF352C24))
    } else {
        DriftBottleStyle(DriftBottleShape.POTION, DriftBottlePattern.WAX_FLOWER, Color(0xE6E6D7FA), Color(0xE69A7AC9), Color(0xFFE37859), Color(0xFFFAF4FF))
    }
    4 -> if (isDark) {
        DriftBottleStyle(DriftBottleShape.TEARDROP, DriftBottlePattern.WAVE_SCALLOP, Color(0xE0E49B80), Color(0xE0924E37), Color(0xFFFFE5CC), Color(0xFF352C24))
    } else {
        DriftBottleStyle(DriftBottleShape.TEARDROP, DriftBottlePattern.WAVE_SCALLOP, Color(0xE6FBD5C4), Color(0xE6D37E5F), Color(0xFFFFF4E6), Color(0xFFFFF5EB))
    }
    else -> if (isDark) {
        DriftBottleStyle(DriftBottleShape.JAR, DriftBottlePattern.LATTICE_MOON, Color(0xE091B0DC), Color(0xE0466494), Color(0xFFE8D3A8), Color(0xFF352C24))
    } else {
        DriftBottleStyle(DriftBottleShape.JAR, DriftBottlePattern.LATTICE_MOON, Color(0xE6D1E2FA), Color(0xE67093C6), Color(0xFF9C7B52), Color(0xFFF6F8FF))
    }
}
