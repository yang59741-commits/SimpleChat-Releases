package com.simplechat.app.media

import com.simplechat.app.R
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp
import com.simplechat.app.ui.common.PaperGrain
import com.simplechat.app.ui.theme.LocalIsDarkTheme

/** 和文案一起洗牌，避免依赖本地化后的提示词猜画面。 */
internal enum class PostcardScene(@androidx.annotation.StringRes val caption: Int) {
    Cat(R.string.studio_caption_cat),
    Lighthouse(R.string.studio_caption_lighthouse),
    Forest(R.string.studio_caption_forest),
    Bookshop(R.string.studio_caption_bookshop),
    Cocoa(R.string.studio_caption_cocoa),
    Photo(R.string.studio_caption_photo),
    Cover(R.string.studio_caption_cover),
}

@Composable
internal fun InspirationPostcard(scene: PostcardScene, tiltedLeft: Boolean) {
    val dark = LocalIsDarkTheme.current
    Canvas(Modifier.size(72.dp, 54.dp).rotate(if (tiltedLeft) -3.5f else 3f)) {
        scale(size.width / 96f, pivot = Offset.Zero) {
            rect(Color(0x304A2E1B), 2, 3, 96, 72)
            rect(if (dark) Color(0xFFBCA58B) else Color(0xFFFFFDF6), 0, 0, 96, 72)
            clipRect(4f, 4f, 92f, 64f) {
                when (scene) {
                    PostcardScene.Cat -> rainyCat()
                    PostcardScene.Cocoa -> cocoa()
                    PostcardScene.Bookshop -> bookshop()
                    PostcardScene.Lighthouse -> lighthouse()
                    else -> hillside(scene)
                }
                if (dark) rect(Color(0x352A190F), 4, 4, 88, 60)
            }
            rect(Color(0xB9EAC68A), 33, -3, 31, 10)
        }
        drawRect(PaperGrain.brush(dark, density))
    }
}

private val cream = Color(0xFFFFE7B2)
private val ink = Color(0xFF493644)
private val red = Color(0xFFC05843)
private val fir = Color(0xFF32625B)
private val honey = Color(0xFFFFAF50)
private fun DrawScope.rect(c: Color, x: Int, y: Int, w: Int, h: Int) =
    drawRect(c, Offset(x.toFloat(), y.toFloat()), Size(w.toFloat(), h.toFloat()))

private fun DrawScope.shape(c: Color, vararg xy: Int) {
    val shape = Path()
    shape.moveTo(xy[0].toFloat(), xy[1].toFloat())
    for (i in 2 until xy.size step 2) shape.lineTo(xy[i].toFloat(), xy[i + 1].toFloat())
    shape.close()
    drawPath(shape, c)
}

private fun DrawScope.rain() {
    repeat(22) {
        val from = Offset((it * 37 % 95).toFloat(), (it * 23 % 59).toFloat())
        drawLine(Color(0x91CCE6F8), from, from + Offset(-3f, 6f), 1.4f, StrokeCap.Round)
    }
}

private fun DrawScope.rainyCat() {
    rect(Color(0xFF515D83), 0, 0, 96, 72)
    repeat(8) {
        val x = it * 14
        val y = 15 + it * 13 % 22
        rect(ink, x, y, 11, 39)
        rect(if (it % 2 == 0) honey else Color(0xFFF29FA6), x + 3, y + 3, 5, 9)
    }
    rect(Color(0xFF7B78A2), 0, 52, 96, 16)
    rain()
    drawLine(cream, Offset(58f, 26f), Offset(59f, 56f), 2.4f)
    drawPath(Path().apply {
        moveTo(18f, 34f)
        cubicTo(24f, 3f, 73f, 2f, 81f, 31f)
        quadraticTo(65f, 26f, 60f, 32f)
        quadraticTo(48f, 27f, 38f, 33f)
        quadraticTo(28f, 29f, 18f, 34f)
    }, Color(0xFFD47575))
    drawArc(cream, 186f, 168f, false, Offset(19f, 11f), Size(61f, 47f), style = Stroke(2f))
    drawCircle(honey, 10f, Offset(44f, 54f))
    shape(honey, 33, 33, 40, 38, 48, 38, 54, 32, 54, 46, 44, 50, 34, 46)
    drawCircle(ink, 1.6f, Offset(39f, 42f))
    drawCircle(ink, 1.6f, Offset(49f, 42f))
    drawCircle(cream, 4.6f, Offset(44f, 54f))
    drawArc(honey, 0f, 155f, false, Offset(48f, 45f), Size(19f, 15f), style = Stroke(5f, cap = StrokeCap.Round))
}

private fun DrawScope.lighthouse() {
    rect(Color(0xFFA6D2DA), 0, 0, 96, 72)
    drawCircle(cream, 11f, Offset(27f, 23f))
    rect(Color(0xFF5797AC), 0, 41, 96, 31)
    repeat(9) { rect(Color(0xB5E0F0E6), 6 + it * 11 % 83, 43 + it * 7 % 18, 12, 2) }
    shape(fir, 26, 65, 51, 48, 70, 47, 96, 54, 96, 65)
    shape(cream, 52, 51, 57, 22, 68, 22, 72, 51)
    shape(red, 55, 32, 69, 32, 70, 39, 54, 39)
    rect(ink, 54, 16, 17, 9)
    rect(honey, 58, 18, 9, 5)
    shape(red, 51, 16, 62, 8, 74, 16)
    rect(ink, 61, 44, 5, 7)
}

private fun DrawScope.bookshop() {
    rect(Color(0xFF465B70), 0, 0, 96, 72)
    rect(ink, 16, 17, 65, 45)
    rect(honey, 22, 28, 51, 28)
    repeat(2) { row ->
        repeat(7) { i ->
            val h = 5 + i * 3 % 6
            rect(when (i % 3) { 0 -> fir; 1 -> red; else -> cream }, 24 + i * 4, 40 + row * 12 - h, 3, h)
        }
        rect(ink, 21, 40 + row * 12, 32, 2)
    }
    rect(ink, 52, 27, 4, 30)
    rect(red, 59, 44, 13, 13)
    shape(red, 16, 15, 80, 15, 87, 28, 10, 28)
    repeat(5) { rect(cream, 17 + it * 14, 16, 5, 12) }
    rain()
}

private fun DrawScope.cocoa() {
    rect(Color(0xFF7A4B42), 0, 0, 96, 72)
    rect(Color(0xFF495679), 9, 8, 46, 39)
    rect(ink, 29, 7, 4, 40)
    rect(ink, 8, 23, 47, 4)
    drawCircle(cream, 5f, Offset(43f, 16f))
    rect(honey, 0, 49, 96, 20)
    rect(ink, 73, 20, 4, 33)
    shape(Color(0x4AFFCB72), 59, 29, 89, 29, 95, 56, 28, 56)
    shape(honey, 56, 29, 66, 12, 81, 12, 90, 29)
    drawCircle(cream, 7f, Offset(53f, 47f), style = Stroke(4f))
    shape(cream, 25, 36, 52, 36, 49, 57, 29, 57)
    drawOval(ink, Offset(27f, 34f), Size(23f, 5f))
    drawCircle(red, 4f, Offset(39f, 47f))
    drawArc(cream, 105f, 117f, false, Offset(38f, 21f), Size(7f, 10f), style = Stroke(2f))
}

private fun DrawScope.hillside(scene: PostcardScene) {
    val photo = scene == PostcardScene.Photo
    rect(if (photo) Color(0xFFEDAF9B) else Color(0xFFC1D6BC), 0, 0, 96, 72)
    drawCircle(cream, 13f, Offset(55f, 23f))
    shape(Color(0xFF759C87), 0, 35, 31, 22, 68, 46, 96, 22, 96, 72, 0, 72)
    shape(fir, 0, 43, 29, 52, 96, 31, 96, 72, 0, 72)
    if (photo) {
        shape(cream, 43, 40, 49, 40, 73, 68, 33, 68, 54, 57)
        repeat(15) { drawCircle(honey, 1.8f, Offset((it * 17 % 95).toFloat(), (45 + it * 7 % 20).toFloat())) }
    } else {
        for (x in listOf(9, 20, 32, 73, 84, 94)) {
            val top = 8 + x * 11 % 18
            shape(Color(0xFF234F49), x - 13, 58, x, top, x + 13, 58)
        }
        if (scene == PostcardScene.Cover) {
            rect(Color(0xFFAD6050), 34, 36, 33, 22)
            shape(ink, 26, 38, 50, 21, 74, 38)
            rect(cream, 39, 41, 9, 9)
            rect(honey, 54, 42, 8, 16)
        } else {
            shape(Color(0x65FFF7B8), 52, 6, 62, 6, 30, 67, 4, 67)
            shape(Color(0x45FFF7B8), 69, 6, 74, 6, 57, 67, 42, 67)
        }
    }
}
