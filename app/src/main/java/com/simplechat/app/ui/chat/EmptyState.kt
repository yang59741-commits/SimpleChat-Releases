package com.simplechat.app.ui.chat

import com.simplechat.app.ui.common.lampGlow
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.simplechat.app.ui.common.CapsuleButton
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme

private const val HERO_VW = 1040f
private const val HERO_VH = 340f

private val EmptyWolfNightFilter = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            .91f, .03f, .01f, 0f, 2f,
            .01f, .91f, .01f, 0f, 2f,
            .01f, .02f, .87f, 0f, 2f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)

/**
 * 聊天空态：纯居中展示 2D 手绘立体分层「Chat with me」字标：
 * - 远侧遮挡层（C 的跨腿远侧脚 + e 的背后尾巴）位于字母后方；
 * - 中间为带柔和纸面明暗与接触阴影的「Chat with me」（i 上方为小兽爪）；
 * - 前景层为斜靠跨坐在 C 与双手撑底端坐在 e 上（双膝靠拢、双脚内八）的小狼。
 */
@Composable
fun EmptyState(
    @Suppress("UNUSED_PARAMETER") assistantName: String,
    onSuggestion: (String) -> Unit = {},
    modifier: Modifier = Modifier,
    showSuggestions: Boolean = true,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .padding(bottom = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ChatWithMeHero(
            modifier = Modifier
                .lampGlow()
                .fillMaxWidth()
                .widthIn(max = 420.dp),
        )
        if (showSuggestions) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                listOf(R.string.chat_start_plan, R.string.chat_start_reflect).forEach { id ->
                    val suggestion = stringResource(id)
                    CapsuleButton(suggestion, onClick = { onSuggestion(suggestion) })
                }
            }
        }
    }
}

@Composable
private fun ChatWithMeHero(modifier: Modifier = Modifier) {
    val colors = LocalChatColors.current
    val isDark = LocalIsDarkTheme.current
    val primary = MaterialTheme.colorScheme.primary

    val outlineColor = if (isDark) Color(0xFF3E3228) else Color(0xFF44362C)
    val heroFill = if (isDark) lerp(Color(0xFF3A2D24), primary, 0.72f) else lerp(Color(0xFFFFF8EE), primary, 0.50f)
    val heroHighlight = if (isDark) lerp(heroFill, Color(0xFFFFE8D6), 0.30f).copy(alpha = 0.28f)
    else lerp(heroFill, Color(0xFFFFFAF2), 0.55f).copy(alpha = 0.36f)
    val heroShade = if (isDark) lerp(heroFill, Color(0xFF2B180E), 0.45f).copy(alpha = 0.36f)
    else lerp(heroFill, Color(0xFF8C4620), 0.35f).copy(alpha = 0.32f)
    val midFill = if (isDark) lerp(Color(0xFFD6C2A8), primary, 0.08f) else lerp(Color(0xFFFDF3E3), primary, 0.14f)
    val midHighlight = if (isDark) Color(0x3AF4E8D6) else Color(0x55FFFAF2)
    val pawFill = if (isDark) lerp(Color(0xFFFFE0C4), primary, 0.78f) else lerp(Color(0xFFFFF0E0), primary, 0.85f)
    val shadowColor = if (isDark) Color(0x960A0806) else Color(0x2844362C)
    val darkRimColor = if (isDark) Color(0x48BEA88E) else Color.Transparent
    val appearance = com.simplechat.app.ui.common.rememberCharacterOverride(256)
    val contactShadowColor = when {
        appearance != null -> Color.Transparent
        isDark -> Color(0x7822140C)
        else -> Color(0x66562E18)
    }

    val wolfShadowFilter = remember(colors.hardShadow) { ColorFilter.tint(colors.hardShadow) }
    val wolfFilter = if (isDark) EmptyWolfNightFilter else null

    val wolfCBackPainter = painterResource(R.drawable.empty_chat_wolf_c_back)
    val wolfCFrontPainter = painterResource(R.drawable.empty_chat_wolf_c_front)
    val wolfEBackPainter = painterResource(R.drawable.empty_chat_wolf_e_back)
    val wolfEFrontPainter = painterResource(R.drawable.empty_chat_wolf_e_front)

    BoxWithConstraints(
        modifier = modifier
            .aspectRatio(HERO_VW / HERO_VH)
            .semantics { contentDescription = "Chat with me" },
    ) {
        val unit = maxWidth / HERO_VW

        // ── 第 1 层：远侧遮挡部位（C 跨到字母另一边的远侧腿 + e 背后的小尾巴） ──
        if (appearance == null) {
            Image(
                painter = wolfCBackPainter,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                colorFilter = wolfFilter,
                modifier = Modifier
                    .offset(x = unit * 44f, y = unit * 96f)
                    .size(width = unit * 186f, height = unit * 195f),
            )
            Image(
                painter = wolfEBackPainter,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                colorFilter = wolfFilter,
                modifier = Modifier
                    .offset(x = unit * 848f, y = unit * 130f)
                    .size(width = unit * 148f, height = unit * 174f),
            )
        }

        // ── 第 2 层：手绘 2D 字标「Chat with me」（含柔和字身明暗与角色接触阴影） ──
        Canvas(modifier = Modifier.fillMaxSize()) {
            val s = size.width / HERO_VW
            fun p(x: Float, y: Float) = Offset(x * s, y * s)

            // 1. 彩色圆润大字母 C：与 e 同款柔和圆角笔触，右下弧自然穿过双腿之间，零穿模衔接
            val cPath = Path().apply {
                moveTo(188f * s, 78f * s)
                cubicTo(126f * s, 34f * s, 42f * s, 68f * s, 40f * s, 166f * s)
                cubicTo(38f * s, 264f * s, 128f * s, 290f * s, 190f * s, 224f * s)
            }
            val cContactArc = Path().apply {
                moveTo(52f * s, 174f * s)
                cubicTo(56f * s, 240f * s, 118f * s, 266f * s, 174f * s, 236f * s)
            }
            drawBubbleStrokeLetter(
                path = cPath,
                outerWidth = 40f * s,
                innerWidth = 25f * s,
                outlineColor = outlineColor,
                fillColor = heroFill,
                highlightColor = heroHighlight,
                shadeColor = heroShade,
                shadowColor = shadowColor,
                rimColor = darkRimColor,
                shadowOffset = Offset(3f * s, 5f * s),
                scale = s,
            )
            // 背部与臀部压在 C 内壁的柔化接触阴影
            drawPath(
                cContactArc,
                color = contactShadowColor.copy(alpha = contactShadowColor.alpha * 0.42f),
                style = Stroke(width = 20f * s, cap = StrokeCap.Round),
            )
            drawPath(
                cContactArc,
                color = contactShadowColor.copy(alpha = contactShadowColor.alpha * 0.85f),
                style = Stroke(width = 11f * s, cap = StrokeCap.Round),
            )

            // 2. 中间手绘字母：h a t   w i t h   m
            val midPath = Path().apply {
                // h (256..294)
                moveTo(256f * s, 110f * s)
                cubicTo(255f * s, 155f * s, 255f * s, 195f * s, 256f * s, 224f * s)
                moveTo(256f * s, 170f * s)
                cubicTo(262f * s, 149f * s, 290f * s, 149f * s, 292f * s, 174f * s)
                cubicTo(293f * s, 196f * s, 293f * s, 208f * s, 294f * s, 224f * s)

                // a (314..357)
                moveTo(353f * s, 162f * s)
                cubicTo(344f * s, 148f * s, 315f * s, 152f * s, 314f * s, 188f * s)
                cubicTo(313f * s, 226f * s, 345f * s, 229f * s, 353f * s, 206f * s)
                moveTo(355f * s, 156f * s)
                cubicTo(355f * s, 184f * s, 355f * s, 206f * s, 357f * s, 224f * s)

                // t (376..414)
                moveTo(390f * s, 122f * s)
                cubicTo(389f * s, 162f * s, 388f * s, 198f * s, 392f * s, 215f * s)
                cubicTo(396f * s, 226f * s, 407f * s, 225f * s, 414f * s, 218f * s)
                moveTo(376f * s, 156f * s)
                cubicTo(388f * s, 155f * s, 400f * s, 155f * s, 411f * s, 156f * s)

                // w (456..522)
                moveTo(456f * s, 156f * s)
                cubicTo(460f * s, 188f * s, 465f * s, 222f * s, 475f * s, 222f * s)
                cubicTo(483f * s, 222f * s, 486f * s, 190f * s, 489f * s, 170f * s)
                cubicTo(492f * s, 191f * s, 496f * s, 222f * s, 505f * s, 222f * s)
                cubicTo(514f * s, 222f * s, 518f * s, 188f * s, 522f * s, 156f * s)

                // i 竖笔 (546)
                moveTo(546f * s, 159f * s)
                cubicTo(546f * s, 182f * s, 546f * s, 203f * s, 547f * s, 224f * s)

                // t (568..606)
                moveTo(582f * s, 122f * s)
                cubicTo(581f * s, 162f * s, 580f * s, 198f * s, 584f * s, 215f * s)
                cubicTo(588f * s, 226f * s, 599f * s, 225f * s, 606f * s, 218f * s)
                moveTo(568f * s, 156f * s)
                cubicTo(580f * s, 155f * s, 592f * s, 155f * s, 603f * s, 156f * s)

                // h (626..664)
                moveTo(626f * s, 110f * s)
                cubicTo(625f * s, 155f * s, 625f * s, 195f * s, 626f * s, 224f * s)
                moveTo(626f * s, 170f * s)
                cubicTo(632f * s, 149f * s, 660f * s, 149f * s, 662f * s, 174f * s)
                cubicTo(663f * s, 196f * s, 663f * s, 208f * s, 664f * s, 224f * s)

                // m (714..778)
                moveTo(714f * s, 156f * s)
                cubicTo(714f * s, 182f * s, 714f * s, 204f * s, 714f * s, 224f * s)
                moveTo(714f * s, 171f * s)
                cubicTo(719f * s, 150f * s, 743f * s, 150f * s, 745f * s, 173f * s)
                cubicTo(746f * s, 196f * s, 746f * s, 208f * s, 746f * s, 224f * s)
                moveTo(745f * s, 171f * s)
                cubicTo(750f * s, 150f * s, 774f * s, 150f * s, 776f * s, 173f * s)
                cubicTo(777f * s, 196f * s, 777f * s, 208f * s, 778f * s, 224f * s)
            }
            drawBubbleStrokeLetter(
                path = midPath,
                outerWidth = 21f * s,
                innerWidth = 11f * s,
                outlineColor = outlineColor,
                fillColor = midFill,
                highlightColor = midHighlight,
                shadeColor = Color.Transparent,
                shadowColor = shadowColor,
                rimColor = darkRimColor,
                shadowOffset = Offset(3f * s, 5f * s),
                scale = s,
            )

            // 字母 i 上方的三趾小兽爪点
            drawPawDot(p(546f, 130f), 9.2f * s, 7.2f * s, outlineColor, pawFill, shadowColor, darkRimColor, s)
            drawPawDot(p(534f, 114f), 4.0f * s, 4.6f * s, outlineColor, pawFill, shadowColor, darkRimColor, s)
            drawPawDot(p(546f, 109f), 4.2f * s, 4.8f * s, outlineColor, pawFill, shadowColor, darkRimColor, s)
            drawPawDot(p(558f, 114f), 4.0f * s, 4.6f * s, outlineColor, pawFill, shadowColor, darkRimColor, s)

            // 3. 彩色大字母 e：上方圆拱护顶，下方宽厚长凳托住臀部与撑地双爪
            val ePath = Path().apply {
                moveTo(826f * s, 124f * s)
                cubicTo(882f * s, 126f * s, 982f * s, 118f * s, 990f * s, 82f * s)
                cubicTo(996f * s, 36f * s, 924f * s, 24f * s, 874f * s, 50f * s)
                cubicTo(818f * s, 78f * s, 810f * s, 184f * s, 840f * s, 242f * s)
                cubicTo(866f * s, 274f * s, 944f * s, 274f * s, 1012f * s, 266f * s)
            }
            drawBubbleStrokeLetter(
                path = ePath,
                outerWidth = 30f * s,
                innerWidth = 17f * s,
                outlineColor = outlineColor,
                fillColor = heroFill,
                highlightColor = heroHighlight,
                shadeColor = heroShade,
                shadowColor = shadowColor,
                rimColor = darkRimColor,
                shadowOffset = Offset(3f * s, 5f * s),
                scale = s,
            )

            // 臀部与双撑爪落在 e 底部横栏表面的接触阴影
            drawOval(
                brush = Brush.radialGradient(
                    colors = listOf(contactShadowColor, Color.Transparent),
                    center = Offset(920f * s, 267f * s),
                    radius = 74f * s,
                ),
                topLeft = Offset(850f * s, 258f * s),
                size = Size(140f * s, 18f * s),
            )
        }

        if (appearance != null) {
            Image(
                bitmap = appearance,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.offset(x = unit * 78f, y = unit * 109f).size(unit * 128f)
                    .clip(CircleShape).border(unit * 6f, outlineColor, CircleShape),
            )
            return@BoxWithConstraints
        }

        // ── 第 3 层：前景角色（C 弯躺主体与前垂腿 + e 撑手端坐主体与内八垂腿） ──
        Image(
            painter = wolfCFrontPainter,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            colorFilter = wolfShadowFilter,
            modifier = Modifier
                .offset(x = unit * 46f, y = unit * 98.5f)
                .size(width = unit * 186f, height = unit * 195f)
                .alpha(0.18f),
        )
        Image(
            painter = wolfCFrontPainter,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            colorFilter = wolfFilter,
            modifier = Modifier
                .offset(x = unit * 44f, y = unit * 96f)
                .size(width = unit * 186f, height = unit * 195f),
        )

        Image(
            painter = wolfEFrontPainter,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            colorFilter = wolfShadowFilter,
            modifier = Modifier
                .offset(x = unit * 850f, y = unit * 132.5f)
                .size(width = unit * 148f, height = unit * 174f)
                .alpha(0.18f),
        )
        Image(
            painter = wolfEFrontPainter,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            colorFilter = wolfFilter,
            modifier = Modifier
                .offset(x = unit * 848f, y = unit * 130f)
                .size(width = unit * 148f, height = unit * 174f),
        )
    }
}

private fun DrawScope.drawBubbleStrokeLetter(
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
        translate(0f, 2.3f * scale) {
            drawPath(path, color = shadeColor, style = Stroke(width = innerWidth * 0.48f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
    if (highlightColor.alpha > 0f) {
        translate(-0.8f * scale, -2.1f * scale) {
            drawPath(path, color = highlightColor, style = Stroke(width = innerWidth * 0.34f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

private fun DrawScope.drawPawDot(
    center: Offset,
    rx: Float,
    ry: Float,
    outlineColor: Color,
    fillColor: Color,
    shadowColor: Color,
    rimColor: Color,
    scale: Float,
) {
    val outlinePad = 2.5f * scale
    drawOval(
        color = shadowColor,
        topLeft = Offset(center.x - rx + 2f * scale, center.y - ry + 3f * scale),
        size = Size(rx * 2f, ry * 2f),
    )
    if (rimColor.alpha > 0f) {
        val rimPad = 4f * scale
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
