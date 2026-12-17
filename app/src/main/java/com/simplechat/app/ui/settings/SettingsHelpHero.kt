package com.simplechat.app.ui.settings

import android.content.res.Configuration
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.geometry.CornerRadius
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
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import com.simplechat.app.ui.theme.SimpleChatTheme

private const val HELP_VW = 840f
private const val HELP_VH = 310f

/** 与主聊天页 `EmptyWolfNightFilter` 同款夜间柔和暖调滤镜，使角色融入暗褐手账。 */
private val HelpWolfNightFilter = ColorFilter.colorMatrix(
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
 * 设置助手首页 2D 手绘立体字标「Help」（对齐主聊天 `Chat with me` 与生图页 `Painting` 视觉体系）：
 * - `H`：竖立的钢灰色双头开口扳手；
 * - `e`：主题色手绘立体字母，按草图拉长下腹空间，容纳全身穿工地装的「阿烈」背对屏幕一手扶横杠、一手拿扳手检修；
 * - `l`：经典红杆钢爪工地撬棍；
 * - `p`：工程安全黄钢桁架塔吊（带驾驶室、斜拉支撑臂与悬吊铁钩）。
 */
@Composable
internal fun SettingsHelpHero(modifier: Modifier = Modifier) {
    val colors = LocalChatColors.current
    val isDark = LocalIsDarkTheme.current
    val primary = MaterialTheme.colorScheme.primary

    val outlineColor = if (isDark) Color(0xFF3A2E25) else Color(0xFF44362C)
    val shadowColor = if (isDark) Color(0x960A0806) else Color(0x2844362C)
    val darkRimColor = if (isDark) Color(0x48BEA88E) else Color.Transparent
    val contactShadowColor = if (isDark) Color(0x7822140C) else Color(0x5E562E18)

    // 1. 扳手（H）：冷润拉丝钢灰
    val steelFill = if (isDark) Color(0xFFA7B3BE) else Color(0xFFD5DDE4)
    val steelShade = if (isDark) Color(0x4846515D) else Color(0x4879899A)
    val steelHighlight = if (isDark) Color(0x45F2F6FA) else Color(0x99FFFFFF)
    val steelGroove = if (isDark) Color(0xFF7B8793) else Color(0xFFAEBAC6)

    // 2. 字母 e：随主题蜡笔色，圆润手绘立体描边
    val eFill = if (isDark) lerp(Color(0xFF3A2D24), primary, 0.72f) else lerp(Color(0xFFFFF8EE), primary, 0.54f)
    val eHighlight = if (isDark) {
        lerp(eFill, Color(0xFFFFE8D6), 0.30f).copy(alpha = 0.28f)
    } else {
        lerp(eFill, Color(0xFFFFFAF2), 0.56f).copy(alpha = 0.38f)
    }
    val eShade = if (isDark) {
        lerp(eFill, Color(0xFF2B180E), 0.45f).copy(alpha = 0.36f)
    } else {
        lerp(eFill, Color(0xFF8C4620), 0.35f).copy(alpha = 0.30f)
    }

    // 3. 撬棍（l）：经典工程朱红涂漆杆 + 金属钢端/撬爪
    val crowbarRed = if (isDark) Color(0xFFCD5B4A) else Color(0xFFD95342)
    val crowbarRedShade = if (isDark) Color(0x524A1610) else Color(0x388A2418)
    val crowbarTipSteel = if (isDark) Color(0xFFB5BFC8) else Color(0xFFD9E0E6)

    // 4. 塔吊（p）：经典安全工程黄桁架 + 浅蓝驾驶室 + 深灰铁钩
    val craneYellow = if (isDark) Color(0xFFDBA73E) else Color(0xFFF2BE46)
    val craneYellowShade = if (isDark) Color(0x4A63420D) else Color(0x36A87318)
    val craneCabGlass = if (isDark) Color(0xFF76A8CF) else Color(0xFF9AC9EA)
    val craneHookSteel = if (isDark) Color(0xFF959FA8) else Color(0xFF7C8792)
    val craneLoadBox = if (isDark) Color(0xFFC98C4B) else Color(0xFFE0A458)

    val wolfShadowFilter = remember(colors.hardShadow) { ColorFilter.tint(colors.hardShadow) }
    val wolfFilter = if (isDark) HelpWolfNightFilter else null
    val wolfRepairPainter = painterResource(R.drawable.help_hero_wolf_repair)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 390.dp)
            .aspectRatio(HELP_VW / HELP_VH)
            .semantics { contentDescription = "Help" },
    ) {
        val unit = maxWidth / HELP_VW

        // ── 第 1 层：手绘 2D 立体「Help」主体（双头扳手 H / 延长下腹 e / 撬棍 l / 塔吊 p）──
        Canvas(modifier = Modifier.fillMaxSize()) {
            val s = size.width / HELP_VW
            fun p(x: Float, y: Float) = Offset(x * s, y * s)

            // ── 1. H = 竖立双头开口扳手 (x = 58..204, y = 42..276) ──
            // 外侧保持近乎竖直的刚朗轮廓（强化大写 H 识别度），上下开口为经典双头扳手 U 颚
            val wrenchPath = Path().apply {
                moveTo(64f * s, 54f * s)
                cubicTo(65f * s, 43f * s, 91f * s, 43f * s, 95f * s, 56f * s)
                // 上口内 U 槽
                lineTo(96f * s, 114f * s)
                cubicTo(96f * s, 134f * s, 164f * s, 134f * s, 164f * s, 114f * s)
                lineTo(165f * s, 56f * s)
                cubicTo(169f * s, 43f * s, 195f * s, 43f * s, 196f * s, 54f * s)
                // 右侧竖直外轮廓（中段仅微收出扳手颈部倒角，不收成 X 形）
                lineTo(197f * s, 134f * s)
                cubicTo(197f * s, 144f * s, 187f * s, 150f * s, 187f * s, 161f * s)
                cubicTo(187f * s, 172f * s, 197f * s, 178f * s, 197f * s, 188f * s)
                lineTo(196f * s, 266f * s)
                cubicTo(195f * s, 277f * s, 169f * s, 277f * s, 165f * s, 264f * s)
                // 下口倒 U 槽
                lineTo(164f * s, 206f * s)
                cubicTo(164f * s, 186f * s, 96f * s, 186f * s, 96f * s, 206f * s)
                lineTo(95f * s, 264f * s)
                cubicTo(91f * s, 277f * s, 65f * s, 277f * s, 64f * s, 266f * s)
                // 左侧竖直外轮廓
                lineTo(63f * s, 188f * s)
                cubicTo(63f * s, 178f * s, 73f * s, 172f * s, 73f * s, 161f * s)
                cubicTo(73f * s, 150f * s, 63f * s, 144f * s, 63f * s, 134f * s)
                close()
            }
            val objOutline = Stroke(width = 6.8f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawCraftedShape(
                path = wrenchPath,
                fillColor = steelFill,
                outlineColor = outlineColor,
                shadowColor = shadowColor,
                rimColor = darkRimColor,
                outlineStroke = objOutline,
                scale = s,
            )
            // 扳手金属暗部与高光 + 中间横槽装饰（强化 H 的横杠读感）
            drawLine(
                color = steelHighlight,
                start = p(76f, 64f),
                end = p(75f, 126f),
                strokeWidth = 5.0f * s,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = steelHighlight,
                start = p(76f, 198f),
                end = p(75f, 256f),
                strokeWidth = 5.0f * s,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = steelShade,
                start = p(184f, 68f),
                end = p(185f, 128f),
                strokeWidth = 6.5f * s,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = steelShade,
                start = p(184f, 196f),
                end = p(185f, 256f),
                strokeWidth = 6.5f * s,
                cap = StrokeCap.Round,
            )
            // 中间凹槽钢梁（宽横梁强化 H 的水平横杠）
            drawRoundRect(
                color = steelGroove,
                topLeft = p(94f, 152f),
                size = Size(72f * s, 18f * s),
                cornerRadius = CornerRadius(9f * s, 9f * s),
            )
            drawRoundRect(
                color = outlineColor.copy(alpha = 0.72f),
                topLeft = p(94f, 152f),
                size = Size(72f * s, 18f * s),
                cornerRadius = CornerRadius(9f * s, 9f * s),
                style = Stroke(width = 3.2f * s, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            drawPath(wrenchPath, color = outlineColor, style = objOutline)

            // ── 2. e = 上穹紧凑、下腹拉长的手绘立体 e (x = 246..452, y = 36..278) ──
            // 横杠中心 y ≈ 116，底栏中心 y ≈ 274，净高 ~158 足够全身工地阿烈站立检修
            val ePath = Path().apply {
                moveTo(266f * s, 118f * s)
                // 横杠（"e" 中间那个"杠"，供阿烈左手扶住、右手拿扳手检修）
                cubicTo(322f * s, 118f * s, 424f * s, 114f * s, 434f * s, 84f * s)
                // 上方紧凑圆拱
                cubicTo(440f * s, 38f * s, 358f * s, 26f * s, 304f * s, 48f * s)
                // 左侧修长竖弧向下延展（按图二拉长下腹空间）
                cubicTo(250f * s, 70f * s, 246f * s, 186f * s, 268f * s, 244f * s)
                // 底部稳固宽栏，托住阿烈双靴
                cubicTo(286f * s, 276f * s, 370f * s, 278f * s, 444f * s, 270f * s)
            }
            drawHelpBubbleLetter(
                path = ePath,
                outerWidth = 30f * s,
                innerWidth = 17f * s,
                outlineColor = outlineColor,
                fillColor = eFill,
                highlightColor = eHighlight,
                shadeColor = eShade,
                shadowColor = shadowColor,
                rimColor = darkRimColor,
                shadowOffset = Offset(3f * s, 5f * s),
                scale = s,
            )
            // 阿烈双靴踏在 e 底栏上的柔和接触阴影
            drawOval(
                brush = Brush.radialGradient(
                    colors = listOf(contactShadowColor, Color.Transparent),
                    center = Offset(352f * s, 268f * s),
                    radius = 58f * s,
                ),
                topLeft = Offset(296f * s, 259f * s),
                size = Size(112f * s, 18f * s),
            )

            // ── 3. l = 工地撬棍 (x = 492..574, y = 44..276) ──
            val crowbarBodyPath = Path().apply {
                // 顶部圆润扁钢头 → 竖直红杆 → 底部向右翘起的分叉起钉撬爪（清晰读作小写 l）
                moveTo(504f * s, 52f * s)
                cubicTo(506f * s, 42f * s, 532f * s, 42f * s, 534f * s, 52f * s)
                cubicTo(536f * s, 118f * s, 534f * s, 184f * s, 536f * s, 234f * s)
                cubicTo(537f * s, 248f * s, 550f * s, 250f * s, 566f * s, 246f * s)
                cubicTo(575f * s, 244f * s, 578f * s, 259f * s, 568f * s, 264f * s)
                // 分叉 V 槽小豁口（撬棍灵魂特征）
                lineTo(548f * s, 264f * s)
                lineTo(564f * s, 272f * s)
                cubicTo(552f * s, 278f * s, 514f * s, 278f * s, 504f * s, 260f * s)
                cubicTo(498f * s, 246f * s, 502f * s, 132f * s, 504f * s, 52f * s)
                close()
            }
            val crowbarTopSteelPath = Path().apply {
                moveTo(504f * s, 52f * s)
                cubicTo(506f * s, 42f * s, 532f * s, 42f * s, 534f * s, 52f * s)
                lineTo(534f * s, 82f * s)
                lineTo(503f * s, 82f * s)
                close()
            }
            val crowbarClawSteelPath = Path().apply {
                moveTo(502f * s, 224f * s)
                lineTo(536f * s, 224f * s)
                lineTo(536f * s, 234f * s)
                cubicTo(537f * s, 248f * s, 550f * s, 250f * s, 566f * s, 246f * s)
                cubicTo(575f * s, 244f * s, 578f * s, 259f * s, 568f * s, 264f * s)
                lineTo(548f * s, 264f * s)
                lineTo(564f * s, 272f * s)
                cubicTo(552f * s, 278f * s, 514f * s, 278f * s, 504f * s, 260f * s)
                cubicTo(501f * s, 252f * s, 502f * s, 238f * s, 502f * s, 224f * s)
                close()
            }
            drawCraftedShape(
                path = crowbarBodyPath,
                fillColor = crowbarRed,
                outlineColor = outlineColor,
                shadowColor = shadowColor,
                rimColor = darkRimColor,
                outlineStroke = objOutline,
                scale = s,
            )
            // 撬棍上下两端裸金属钢头 + 杆身光泽与暗部
            drawPath(crowbarTopSteelPath, color = crowbarTipSteel, style = Fill)
            drawPath(crowbarClawSteelPath, color = crowbarTipSteel, style = Fill)
            drawLine(
                color = crowbarRedShade,
                start = p(526f, 88f),
                end = p(527f, 218f),
                strokeWidth = 6.5f * s,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = Color.White.copy(alpha = if (isDark) 0.22f else 0.44f),
                start = p(512f, 88f),
                end = p(511f, 216f),
                strokeWidth = 4.0f * s,
                cap = StrokeCap.Round,
            )
            // 涂漆与裸钢分界线
            drawLine(outlineColor, p(504f, 82f), p(534f, 82f), strokeWidth = 3.8f * s, cap = StrokeCap.Round)
            drawLine(outlineColor, p(502f, 224f), p(536f, 224f), strokeWidth = 3.8f * s, cap = StrokeCap.Round)
            drawPath(crowbarBodyPath, color = outlineColor, style = objOutline)

            // ── 4. p = 工程黄钢桁架塔吊 (x = 608..792, y = 52..282) ──
            val mastLeft = 626f
            val mastRight = 664f
            val mastTop = 62f
            val mastBottom = 276f
            val mastPath = Path().apply {
                moveTo(mastLeft * s, mastTop * s)
                lineTo(mastRight * s, mastTop * s)
                lineTo(mastRight * s, mastBottom * s)
                lineTo(mastLeft * s, mastBottom * s)
                close()
            }
            // 顶部起重横臂 + 左侧配重尾端
            val jibPath = Path().apply {
                moveTo(608f * s, 60f * s)
                lineTo(784f * s, 62f * s)
                cubicTo(790f * s, 62f * s, 792f * s, 84f * s, 782f * s, 86f * s)
                lineTo(608f * s, 84f * s)
                cubicTo(601f * s, 84f * s, 601f * s, 60f * s, 608f * s, 60f * s)
                close()
            }
            // 塔吊斜撑杆（从塔身中部斜拉到起重臂前端，视觉清晰构成字母 P 的圆弧/三角闭环）
            val bracePath = Path().apply {
                moveTo(664f * s, 168f * s)
                lineTo(762f * s, 84f * s)
                lineTo(778f * s, 86f * s)
                lineTo(664f * s, 186f * s)
                close()
            }
            val craneStroke = Stroke(width = 5.8f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)

            // 统一铺塔吊落影与暗色外描边
            translate(3f * s, 5f * s) {
                drawPath(mastPath, color = shadowColor, style = Fill)
                drawPath(mastPath, color = shadowColor, style = craneStroke)
                drawPath(jibPath, color = shadowColor, style = Fill)
                drawPath(jibPath, color = shadowColor, style = craneStroke)
                drawPath(bracePath, color = shadowColor, style = Fill)
                drawPath(bracePath, color = shadowColor, style = craneStroke)
            }
            if (darkRimColor.alpha > 0f) {
                val rim = Stroke(width = 10.2f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
                drawPath(mastPath, color = darkRimColor, style = rim)
                drawPath(jibPath, color = darkRimColor, style = rim)
                drawPath(bracePath, color = darkRimColor, style = rim)
            }

            // 塔身底座横脚（站稳地面）
            drawLine(
                color = outlineColor,
                start = p(614f, 276f),
                end = p(676f, 276f),
                strokeWidth = 7.2f * s,
                cap = StrokeCap.Round,
            )

            // 塔身桁架（通透镂空结构：两条竖主梁 + 6 节 X 交叉斜撑，清晰呈现塔吊骨架）
            drawPath(mastPath, color = craneYellow.copy(alpha = if (isDark) 0.24f else 0.30f), style = Fill)
            val sections = 5
            val secTop = 86f
            val secH = (mastBottom - secTop) / sections
            for (i in 0 until sections) {
                val y0 = secTop + i * secH
                val y1 = y0 + secH
                drawLine(craneYellow, p(mastLeft + 3f, y0), p(mastRight - 3f, y1), strokeWidth = 6.2f * s, cap = StrokeCap.Round)
                drawLine(craneYellow, p(mastRight - 3f, y0), p(mastLeft + 3f, y1), strokeWidth = 6.2f * s, cap = StrokeCap.Round)
                drawLine(outlineColor, p(mastLeft + 2f, y0), p(mastRight - 2f, y1), strokeWidth = 3.2f * s, cap = StrokeCap.Round)
                drawLine(outlineColor, p(mastRight - 2f, y0), p(mastLeft + 2f, y1), strokeWidth = 3.2f * s, cap = StrokeCap.Round)
                if (i > 0) {
                    drawLine(outlineColor, p(mastLeft, y0), p(mastRight, y0), strokeWidth = 3.8f * s, cap = StrokeCap.Round)
                }
            }
            // 左右主竖钢柱加粗工程黄填色
            drawLine(craneYellow, p(mastLeft, mastTop), p(mastLeft, mastBottom), strokeWidth = 8.4f * s, cap = StrokeCap.Round)
            drawLine(craneYellow, p(mastRight, mastTop), p(mastRight, mastBottom), strokeWidth = 8.4f * s, cap = StrokeCap.Round)
            drawPath(mastPath, color = outlineColor, style = craneStroke)

            // 斜撑杆 + 起重横臂
            drawPath(bracePath, color = craneYellow, style = Fill)
            drawPath(bracePath, color = outlineColor, style = craneStroke)

            drawPath(jibPath, color = craneYellow, style = Fill)
            drawLine(
                color = craneYellowShade,
                start = p(614f, 80f),
                end = p(778f, 81f),
                strokeWidth = 4.6f * s,
                cap = StrokeCap.Round,
            )
            // 横臂上的桁架折线
            for (k in 0..3) {
                val x0 = 670f + k * 27f
                drawLine(outlineColor.copy(alpha = 0.72f), p(x0, 64f), p(x0 + 13f, 83f), strokeWidth = 2.8f * s, cap = StrokeCap.Round)
                drawLine(outlineColor.copy(alpha = 0.72f), p(x0 + 13f, 83f), p(x0 + 26f, 64f), strokeWidth = 2.8f * s, cap = StrokeCap.Round)
            }
            drawPath(jibPath, color = outlineColor, style = craneStroke)

            // 小驾驶室（带浅蓝玻璃窗，挂在塔身与横臂交界处）
            val cabLeft = 656f
            val cabTop = 86f
            drawRoundRect(
                color = craneYellow,
                topLeft = p(cabLeft, cabTop),
                size = Size(28f * s, 26f * s),
                cornerRadius = CornerRadius(6f * s, 6f * s),
            )
            drawRoundRect(
                color = craneCabGlass,
                topLeft = p(cabLeft + 5f, cabTop + 5f),
                size = Size(17f * s, 12f * s),
                cornerRadius = CornerRadius(3f * s, 3f * s),
            )
            drawRoundRect(
                color = outlineColor,
                topLeft = p(cabLeft, cabTop),
                size = Size(28f * s, 26f * s),
                cornerRadius = CornerRadius(6f * s, 6f * s),
                style = Stroke(width = 4.4f * s, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )

            // 吊臂末端钢索 + 滑轮吊钩 + 小重物块
            val cableX = 768f
            drawLine(
                color = outlineColor,
                start = p(cableX, 86f),
                end = p(cableX, 134f),
                strokeWidth = 3.8f * s,
                cap = StrokeCap.Round,
            )
            // 钢钩滑轮小方盒
            drawRoundRect(
                color = craneLoadBox,
                topLeft = p(cableX - 13f, 132f),
                size = Size(26f * s, 20f * s),
                cornerRadius = CornerRadius(5f * s, 5f * s),
            )
            drawRoundRect(
                color = outlineColor,
                topLeft = p(cableX - 13f, 132f),
                size = Size(26f * s, 20f * s),
                cornerRadius = CornerRadius(5f * s, 5f * s),
                style = Stroke(width = 4.2f * s, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            // 弯曲小铁钩
            val hookPath = Path().apply {
                moveTo(cableX * s, 152f * s)
                lineTo(cableX * s, 162f * s)
                cubicTo(cableX * s, 174f * s, (cableX + 14f) * s, 174f * s, (cableX + 12f) * s, 162f * s)
            }
            drawPath(hookPath, color = craneHookSteel, style = Stroke(width = 6.2f * s, cap = StrokeCap.Round))
            drawPath(hookPath, color = outlineColor, style = Stroke(width = 3.6f * s, cap = StrokeCap.Round))
        }

        // ── 第 2 层：前景全身工地阿烈（站在 e 的底栏上，左手扶住 e 的横杠、右手举扳手检修）──
        val wolfWidth = unit * 106f
        val wolfHeight = unit * 168f
        val wolfX = unit * 304f
        val wolfY = unit * 103f

        Image(
            painter = wolfRepairPainter,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            colorFilter = wolfShadowFilter,
            modifier = Modifier
                .offset(x = wolfX + unit * 2.5f, y = wolfY + unit * 3f)
                .size(width = wolfWidth, height = wolfHeight)
                .alpha(0.16f),
        )
        Image(
            painter = wolfRepairPainter,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            colorFilter = wolfFilter,
            modifier = Modifier
                .offset(x = wolfX, y = wolfY)
                .size(width = wolfWidth, height = wolfHeight),
        )
    }
}

private fun DrawScope.drawCraftedShape(
    path: Path,
    fillColor: Color,
    outlineColor: Color,
    shadowColor: Color,
    rimColor: Color,
    outlineStroke: Stroke,
    scale: Float,
) {
    translate(3f * scale, 5f * scale) {
        drawPath(path, color = shadowColor, style = Fill)
        drawPath(path, color = shadowColor, style = outlineStroke)
    }
    if (rimColor.alpha > 0f) {
        drawPath(
            path,
            color = rimColor,
            style = Stroke(width = outlineStroke.width + 4.2f * scale, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
    drawPath(path, color = fillColor, style = Fill)
    drawPath(path, color = outlineColor, style = outlineStroke)
}

private fun DrawScope.drawHelpBubbleLetter(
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
            style = Stroke(width = outerWidth + 5f * scale, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
    drawPath(path, color = outlineColor, style = outerStroke)
    drawPath(path, color = fillColor, style = innerStroke)
    if (shadeColor.alpha > 0f) {
        translate(1.2f * scale, 2.2f * scale) {
            drawPath(
                path,
                color = shadeColor,
                style = Stroke(width = innerWidth * 0.56f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
    }
    if (highlightColor.alpha > 0f) {
        translate(-1.3f * scale, -1.8f * scale) {
            drawPath(
                path,
                color = highlightColor,
                style = Stroke(width = innerWidth * 0.36f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
    }
}

@Preview(name = "Help hero · day", locale = "zh", widthDp = 390)
@Preview(name = "Help hero · night", locale = "zh", widthDp = 390, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun SettingsHelpHeroPreview() {
    SimpleChatTheme {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .paper()
                .padding(horizontal = 16.dp, vertical = 20.dp),
            contentAlignment = Alignment.Center,
        ) {
            SettingsHelpHero()
        }
    }
}
