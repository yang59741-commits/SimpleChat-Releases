package com.simplechat.app.media

import android.content.res.Configuration
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import com.simplechat.app.ui.theme.SimpleChatTheme

private const val PAINTING_VW = 920f
private const val PAINTING_VH = 276f

/**
 * 生图页空态手绘 2D 立体字标「Painting」（与主聊天页 `Chat with me` 同一套手账圆润描边质感）：
 * - 首尾 `P`、`g` 随主题蜡笔色；
 * - `a` 是一块暖白微亮于纸面的调色画板，带右下角 `a` 形收尾缺口与红/黄/蓝/绿常用颜料点；
 * - 第一个 `i` 是一支竖立的木柄画笔，笔尖蘸着当前主题色；
 * - 第二个 `i` 上方延续小狼三趾兽爪圆点。
 */
@Composable
internal fun PaintingHero(modifier: Modifier = Modifier) {
    val isDark = LocalIsDarkTheme.current
    val primary = MaterialTheme.colorScheme.primary

    val outlineColor = if (isDark) Color(0xFF3E3228) else Color(0xFF44362C)
    val heroFill = if (isDark) lerp(Color(0xFF3A2D24), primary, 0.72f) else lerp(Color(0xFFFFF8EE), primary, 0.52f)
    val heroHighlight = if (isDark) lerp(heroFill, Color(0xFFFFE8D6), 0.30f).copy(alpha = 0.28f)
    else lerp(heroFill, Color(0xFFFFFAF2), 0.55f).copy(alpha = 0.38f)
    val heroShade = if (isDark) lerp(heroFill, Color(0xFF2B180E), 0.45f).copy(alpha = 0.36f)
    else lerp(heroFill, Color(0xFF8C4620), 0.35f).copy(alpha = 0.30f)

    val midFill = if (isDark) lerp(Color(0xFFD6C2A8), primary, 0.08f) else lerp(Color(0xFFFDF3E3), primary, 0.12f)
    val midHighlight = if (isDark) Color(0x3AF4E8D6) else Color(0x58FFFAF2)
    val pawFill = if (isDark) lerp(Color(0xFFFFE0C4), primary, 0.78f) else lerp(Color(0xFFFFF0E0), primary, 0.85f)
    val shadowColor = if (isDark) Color(0x960A0806) else Color(0x2844362C)
    val darkRimColor = if (isDark) Color(0x48BEA88E) else Color.Transparent

    // 画板（a）：贴近纸面但更偏白的暖瓷白，中央留白透出纸面质感
    val paletteFill = if (isDark) Color(0xFFE3D7C5) else Color(0xFFFFFEFA)
    val paletteShade = if (isDark) Color(0x389A846B) else Color(0x55EADFC9)
    val paletteHighlight = if (isDark) Color(0x45FFF9EE) else Color(0x99FFFFFF)

    // 常用美术颜料四色（日夜均保持柔和不刺眼的蜡笔水粉饱和度）
    val paintRed = if (isDark) Color(0xFFE9705A) else Color(0xFFE25A44)
    val paintYellow = if (isDark) Color(0xFFF2C45A) else Color(0xFFF2BC42)
    val paintBlue = if (isDark) Color(0xFF6AA4D6) else Color(0xFF4F8EC2)
    val paintGreen = if (isDark) Color(0xFF86BA72) else Color(0xFF6CA258)

    // 画笔（第一个 i）：暖木柄 + 浅锡笔箍 + 蘸满主题色的水滴笔尖
    val brushWood = if (isDark) Color(0xFFCFA87A) else Color(0xFFE9C797)
    val brushWoodShade = if (isDark) Color(0x455E3D1E) else Color(0x389A6838)
    val brushFerrule = if (isDark) Color(0xFFC2BAAF) else Color(0xFFDCD6CA)
    val brushTipBase = if (isDark) Color(0xFF6E574A) else Color(0xFF634E42)
    val brushTipPaint = if (isDark) lerp(Color(0xFFFFE0C4), primary, 0.84f) else lerp(Color(0xFFFFEFE0), primary, 0.90f)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 420.dp)
            .aspectRatio(PAINTING_VW / PAINTING_VH)
            .semantics { contentDescription = "Painting" },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val s = size.width / PAINTING_VW
            fun p(x: Float, y: Float) = Offset(x * s, y * s)

            // ── 1. 首字母 P（主题色立体手绘描边）────────────────────
            val pPath = Path().apply {
                moveTo(64f * s, 64f * s)
                cubicTo(63f * s, 112f * s, 63f * s, 158f * s, 64f * s, 202f * s)
                moveTo(65f * s, 66f * s)
                cubicTo(116f * s, 60f * s, 148f * s, 72f * s, 146f * s, 104f * s)
                cubicTo(144f * s, 136f * s, 110f * s, 142f * s, 66f * s, 138f * s)
            }
            drawBubbleLetter(
                path = pPath,
                outerWidth = 34f * s,
                innerWidth = 21f * s,
                outlineColor = outlineColor,
                fillColor = heroFill,
                highlightColor = heroHighlight,
                shadeColor = heroShade,
                shadowColor = shadowColor,
                rimColor = darkRimColor,
                shadowOffset = Offset(3f * s, 5f * s),
                scale = s,
            )

            // ── 2. 字母 a = 调色画板（暖偏白底 + 右下角 a 形收尾缺口 + 四色颜料点）──
            val palettePath = Path().apply {
                // 从顶部出发，顺时针勾出圆润画板，右下角带类似小写 a 的微翘收尾与内凹缺口
                moveTo(234f * s, 102f * s)
                cubicTo(278f * s, 101f * s, 302f * s, 125f * s, 300f * s, 162f * s)
                cubicTo(299f * s, 181f * s, 304f * s, 195f * s, 307f * s, 201f * s)
                cubicTo(302f * s, 210f * s, 289f * s, 209f * s, 282f * s, 199f * s)
                // 右下角内凹缺口（画板拇指槽）过渡回圆润下腹
                cubicTo(275f * s, 189f * s, 267f * s, 187f * s, 258f * s, 196f * s)
                cubicTo(246f * s, 208f * s, 219f * s, 212f * s, 196f * s, 201f * s)
                cubicTo(171f * s, 189f * s, 166f * s, 155f * s, 179f * s, 128f * s)
                cubicTo(190f * s, 109f * s, 211f * s, 102f * s, 234f * s, 102f * s)
                close()
            }
            val paletteOutlineStroke = Stroke(width = 7.2f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
            translate(3f * s, 5f * s) {
                drawPath(palettePath, color = shadowColor, style = Fill)
                drawPath(palettePath, color = shadowColor, style = paletteOutlineStroke)
            }
            if (darkRimColor.alpha > 0f) {
                drawPath(
                    palettePath,
                    color = darkRimColor,
                    style = Stroke(width = 11.5f * s, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }
            drawPath(palettePath, color = paletteFill, style = Fill)
            // 下沿柔润浅影，衬出暖白画板的立体厚度
            val paletteBottomArc = Path().apply {
                moveTo(186f * s, 186f * s)
                cubicTo(208f * s, 204f * s, 240f * s, 204f * s, 258f * s, 188f * s)
            }
            drawPath(paletteBottomArc, color = paletteShade, style = Stroke(width = 8f * s, cap = StrokeCap.Round))
            // 左上柔光高光
            val paletteTopArc = Path().apply {
                moveTo(192f * s, 124f * s)
                cubicTo(208f * s, 111f * s, 232f * s, 107f * s, 254f * s, 111f * s)
            }
            drawPath(paletteTopArc, color = paletteHighlight, style = Stroke(width = 5f * s, cap = StrokeCap.Round))
            drawPath(palettePath, color = outlineColor, style = paletteOutlineStroke)

            // 美术常用四色颜料点（沿画板左上到右上的弧线分布，中央留白干净）
            drawPaintBlob(p(195f, 172f), 11.8f * s, 10.2f * s, paintRed, outlineColor, s)
            drawPaintBlob(p(197f, 138f), 11.4f * s, 10.6f * s, paintYellow, outlineColor, s)
            drawPaintBlob(p(228f, 121f), 11.8f * s, 10.0f * s, paintBlue, outlineColor, s)
            drawPaintBlob(p(264f, 129f), 11.2f * s, 10.0f * s, paintGreen, outlineColor, s)

            // ── 3. 第一个 i = 竖立画笔（木柄在下，笔箍居中，笔尖朝上）────
            val handlePath = Path().apply {
                moveTo(347f * s, 124f * s)
                lineTo(375f * s, 124f * s)
                cubicTo(377f * s, 152f * s, 373f * s, 198f * s, 361f * s, 207f * s)
                cubicTo(349f * s, 198f * s, 345f * s, 152f * s, 347f * s, 124f * s)
                close()
            }
            val ferrulePath = Path().apply {
                moveTo(346f * s, 102f * s)
                lineTo(376f * s, 102f * s)
                lineTo(375f * s, 125f * s)
                lineTo(347f * s, 125f * s)
                close()
            }
            val tipPath = Path().apply {
                moveTo(346f * s, 102f * s)
                cubicTo(340f * s, 83f * s, 349f * s, 68f * s, 366f * s, 51f * s)
                cubicTo(368f * s, 66f * s, 383f * s, 79f * s, 376f * s, 102f * s)
                close()
            }
            val brushOutline = Stroke(width = 6.6f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
            // 整支画笔先铺一层统一落影与夜间轮廓浅边
            translate(3f * s, 5f * s) {
                drawPath(handlePath, color = shadowColor, style = Fill)
                drawPath(handlePath, color = shadowColor, style = brushOutline)
                drawPath(ferrulePath, color = shadowColor, style = Fill)
                drawPath(ferrulePath, color = shadowColor, style = brushOutline)
                drawPath(tipPath, color = shadowColor, style = Fill)
                drawPath(tipPath, color = shadowColor, style = brushOutline)
            }
            if (darkRimColor.alpha > 0f) {
                val rimStroke = Stroke(width = 10.8f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
                drawPath(handlePath, color = darkRimColor, style = rimStroke)
                drawPath(ferrulePath, color = darkRimColor, style = rimStroke)
                drawPath(tipPath, color = darkRimColor, style = rimStroke)
            }
            // 木柄填色 + 右侧暗部 + 左侧高光
            drawPath(handlePath, color = brushWood, style = Fill)
            drawLine(
                color = brushWoodShade,
                start = p(368f, 132f),
                end = p(365f, 194f),
                strokeWidth = 5.5f * s,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = Color.White.copy(alpha = if (isDark) 0.20f else 0.42f),
                start = p(354f, 133f),
                end = p(356f, 186f),
                strokeWidth = 3.6f * s,
                cap = StrokeCap.Round,
            )
            drawPath(handlePath, color = outlineColor, style = brushOutline)

            // 笔尖毛刷底色 + 上半截蘸取的主题色颜料 + 高光
            drawPath(tipPath, color = brushTipBase, style = Fill)
            val paintDippedPath = Path().apply {
                moveTo(347f * s, 84f * s)
                cubicTo(349f * s, 70f * s, 356f * s, 60f * s, 366f * s, 51f * s)
                cubicTo(368f * s, 64f * s, 379f * s, 74f * s, 377f * s, 87f * s)
                cubicTo(368f * s, 81f * s, 357f * s, 89f * s, 347f * s, 84f * s)
                close()
            }
            drawPath(paintDippedPath, color = brushTipPaint, style = Fill)
            drawLine(
                color = Color.White.copy(alpha = if (isDark) 0.30f else 0.58f),
                start = p(355f, 76f),
                end = p(362f, 62f),
                strokeWidth = 3.2f * s,
                cap = StrokeCap.Round,
            )
            drawPath(tipPath, color = outlineColor, style = brushOutline)

            // 金属笔箍 + 两道横纹
            drawPath(ferrulePath, color = brushFerrule, style = Fill)
            drawPath(ferrulePath, color = outlineColor, style = brushOutline)
            drawLine(
                color = outlineColor,
                start = p(348f, 111f),
                end = p(374f, 111f),
                strokeWidth = 3.4f * s,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = outlineColor,
                start = p(348f, 118f),
                end = p(374f, 118f),
                strokeWidth = 3.4f * s,
                cap = StrokeCap.Round,
            )

            // ── 4. 中段暖纸色手绘字母：n  t  i(竖笔)  n ──────────────
            val midPath = Path().apply {
                // n (422..486)
                moveTo(424f * s, 122f * s)
                cubicTo(423f * s, 152f * s, 423f * s, 178f * s, 424f * s, 202f * s)
                moveTo(424f * s, 146f * s)
                cubicTo(432f * s, 119f * s, 479f * s, 117f * s, 483f * s, 148f * s)
                cubicTo(485f * s, 171f * s, 485f * s, 185f * s, 486f * s, 202f * s)

                // t (518..574)
                moveTo(540f * s, 86f * s)
                cubicTo(539f * s, 128f * s, 538f * s, 171f * s, 543f * s, 192f * s)
                cubicTo(547f * s, 204f * s, 562f * s, 205f * s, 572f * s, 196f * s)
                moveTo(519f * s, 126f * s)
                cubicTo(535f * s, 125f * s, 551f * s, 125f * s, 566f * s, 126f * s)

                // 第二个 i 竖笔 (616)
                moveTo(616f * s, 128f * s)
                cubicTo(616f * s, 154f * s, 616f * s, 178f * s, 617f * s, 202f * s)

                // n (662..726)
                moveTo(664f * s, 122f * s)
                cubicTo(663f * s, 152f * s, 663f * s, 178f * s, 664f * s, 202f * s)
                moveTo(664f * s, 146f * s)
                cubicTo(672f * s, 119f * s, 719f * s, 117f * s, 723f * s, 148f * s)
                cubicTo(725f * s, 171f * s, 725f * s, 185f * s, 726f * s, 202f * s)
            }
            drawBubbleLetter(
                path = midPath,
                outerWidth = 24f * s,
                innerWidth = 13f * s,
                outlineColor = outlineColor,
                fillColor = midFill,
                highlightColor = midHighlight,
                shadeColor = Color.Transparent,
                shadowColor = shadowColor,
                rimColor = darkRimColor,
                shadowOffset = Offset(3f * s, 5f * s),
                scale = s,
            )

            // 第二个 i 上方的三趾小兽爪圆点（呼应 Chat with me）
            drawHeroPawDot(p(616f, 97f), 10.6f * s, 8.2f * s, outlineColor, pawFill, shadowColor, darkRimColor, s)
            drawHeroPawDot(p(602f, 79f), 4.6f * s, 5.2f * s, outlineColor, pawFill, shadowColor, darkRimColor, s)
            drawHeroPawDot(p(616f, 73f), 4.9f * s, 5.5f * s, outlineColor, pawFill, shadowColor, darkRimColor, s)
            drawHeroPawDot(p(630f, 79f), 4.6f * s, 5.2f * s, outlineColor, pawFill, shadowColor, darkRimColor, s)

            // ── 5. 尾字母 g（主题色收尾，与首字母 P 呼应平衡）─────────
            val gPath = Path().apply {
                // 圆润字腹
                moveTo(834f * s, 140f * s)
                cubicTo(824f * s, 118f * s, 774f * s, 118f * s, 769f * s, 160f * s)
                cubicTo(765f * s, 200f * s, 818f * s, 206f * s, 834f * s, 178f * s)
                // 下垂勾尾
                moveTo(836f * s, 126f * s)
                cubicTo(837f * s, 162f * s, 837f * s, 198f * s, 832f * s, 224f * s)
                cubicTo(825f * s, 248f * s, 788f * s, 252f * s, 768f * s, 236f * s)
            }
            drawBubbleLetter(
                path = gPath,
                outerWidth = 28f * s,
                innerWidth = 16f * s,
                outlineColor = outlineColor,
                fillColor = heroFill,
                highlightColor = heroHighlight,
                shadeColor = heroShade,
                shadowColor = shadowColor,
                rimColor = darkRimColor,
                shadowOffset = Offset(3f * s, 5f * s),
                scale = s,
            )
        }
    }
}

private fun DrawScope.drawPaintBlob(
    center: Offset,
    rx: Float,
    ry: Float,
    fill: Color,
    outline: Color,
    scale: Float,
) {
    val stroke = 3.2f * scale
    drawOval(
        color = outline,
        topLeft = Offset(center.x - rx - stroke * 0.5f, center.y - ry - stroke * 0.5f),
        size = Size((rx + stroke * 0.5f) * 2f, (ry + stroke * 0.5f) * 2f),
    )
    drawOval(
        color = fill,
        topLeft = Offset(center.x - rx, center.y - ry),
        size = Size(rx * 2f, ry * 2f),
    )
    // 湿润颜料小高光
    drawOval(
        color = Color.White.copy(alpha = 0.58f),
        topLeft = Offset(center.x - rx * 0.55f, center.y - ry * 0.55f),
        size = Size(rx * 0.52f, ry * 0.36f),
    )
}

private fun DrawScope.drawBubbleLetter(
    path: Path,
    outerWidth: Float,
    innerWidth: Float,
    outlineColor: Color,
    fillColor: Color,
    highlightColor: Color,
    shadeColor: Color,
    shadowColor: Color,
    rimColor: Color,
    shadowOffset: Offset,
    scale: Float,
) {
    val outerStroke = Stroke(width = outerWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val innerStroke = Stroke(width = innerWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
    translate(shadowOffset.x, shadowOffset.y) {
        drawPath(path, color = shadowColor, style = outerStroke)
    }
    if (rimColor.alpha > 0f) {
        drawPath(
            path,
            color = rimColor,
            style = Stroke(width = outerWidth + 4f * scale, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
    drawPath(path, color = outlineColor, style = outerStroke)
    drawPath(path, color = fillColor, style = innerStroke)
    if (shadeColor.alpha > 0f) {
        translate(0f, 2.2f * scale) {
            drawPath(path, color = shadeColor, style = Stroke(width = innerWidth * 0.48f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
    if (highlightColor.alpha > 0f) {
        translate(-0.8f * scale, -2.0f * scale) {
            drawPath(path, color = highlightColor, style = Stroke(width = innerWidth * 0.34f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

private fun DrawScope.drawHeroPawDot(
    center: Offset,
    rx: Float,
    ry: Float,
    outlineColor: Color,
    fillColor: Color,
    shadowColor: Color,
    rimColor: Color,
    scale: Float,
) {
    val outlinePad = 2.6f * scale
    drawOval(
        color = shadowColor,
        topLeft = Offset(center.x - rx + 2f * scale, center.y - ry + 3f * scale),
        size = Size(rx * 2f, ry * 2f),
    )
    if (rimColor.alpha > 0f) {
        val rimPad = 4.2f * scale
        drawOval(
            color = rimColor,
            topLeft = Offset(center.x - rx - rimPad, center.y - ry - rimPad),
            size = Size((rx + rimPad) * 2f, (ry + rimPad) * 2f),
        )
    }
    drawOval(
        color = outlineColor,
        topLeft = Offset(center.x - rx - outlinePad, center.y - ry - outlinePad),
        size = Size((rx + outlinePad) * 2f, (ry + outlinePad) * 2f),
    )
    drawOval(
        color = fillColor,
        topLeft = Offset(center.x - rx, center.y - ry),
        size = Size(rx * 2f, ry * 2f),
    )
}

@Preview(name = "Painting hero · day", locale = "zh", widthDp = 390)
@Preview(name = "Painting hero · night", locale = "zh", widthDp = 390, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun PaintingHeroPreview() {
    SimpleChatTheme {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .paper()
                .padding(horizontal = 16.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            PaintingHero()
        }
    }
}
