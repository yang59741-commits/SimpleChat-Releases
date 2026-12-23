package com.simplechat.app.ui.common

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import com.simplechat.app.ui.theme.AccentColor
import com.simplechat.app.ui.theme.chatColors
import com.simplechat.app.ui.theme.primary
import java.util.Locale
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 描边颜色规则校验：核对实心按钮、危险按钮、设置线与选中浅底的混色结果。 */
class OutlineColorsTest {

    @Test
    fun `实心按钮浅边在四种主题色的日夜间均符合参考色表`() {
        // 规格表（CSS sRGB color-mix 参考值）
        val specTable = mapOf(
            (AccentColor.PERSIMMON to false) to "#F1C2AC",
            (AccentColor.PERSIMMON to true) to "#F4B897",
            (AccentColor.SKY to false) to "#B0C8D8",
            (AccentColor.SKY to true) to "#ACCCE2",
            (AccentColor.MOSS to false) to "#BCCCAC",
            (AccentColor.MOSS to true) to "#B8D1A7",
            (AccentColor.GRAPE to false) to "#C4B7D3",
            (AccentColor.GRAPE to true) to "#C5B6DD",
        )
        // Compose sRGB Color.copy(alpha = 0.35f) 将 alpha 量化为 8-bit（89/255 ≈ 0.3490），
        // 柿子橙夜间绿通道从 183.5（#B8）落到 183.39（#B7），其余七项与规格表逐字节一致。
        val expectedCompose = specTable + ((AccentColor.PERSIMMON to true) to "#F4B797")

        for (accent in AccentColor.entries) {
            for (dark in listOf(false, true)) {
                val colors = chatColors(dark, accent)
                val actual = colors.solidEdge(accent.primary(dark), dark)
                assertEquals(
                    "solidEdge $accent dark=$dark",
                    expectedCompose.getValue(accent to dark),
                    actual.toHexRgb(),
                )
                assertRgbWithin(
                    message = "solidEdge spec drift $accent dark=$dark",
                    expectedHex = specTable.getValue(accent to dark),
                    actual = actual,
                    maxChannelDelta = 1,
                )
            }
        }
    }

    @Test
    fun `危险按钮浅边在日夜间匹配参考色且不随主题色变化`() {
        for (accent in AccentColor.entries) {
            assertEquals(
                "dangerEdge light $accent",
                "#E9B4AC",
                chatColors(dark = false, accent = accent).dangerEdge.toHexRgb(),
            )
            assertEquals(
                "dangerEdge dark $accent",
                "#77453D",
                chatColors(dark = true, accent = accent).dangerEdge.toHexRgb(),
            )
        }
    }

    @Test
    fun `设置线使用墨色半透明与统一粗细`() {
        assertEquals(1.35.dp, SoftLineWidth)
        for (dark in listOf(false, true)) {
            val colors = chatColors(dark, AccentColor.Default)
            val soft = colors.softLine
            assertEquals("softLine dark=$dark", colors.crayonLine.copy(alpha = 0.50f), soft)
            assertEquals("softLine alpha dark=$dark", 0.50f, soft.alpha, 1f / 255f)
            assertEquals(
                "softLine rgb dark=$dark",
                colors.crayonLine.toArgb() and 0x00FFFFFF,
                soft.toArgb() and 0x00FFFFFF,
            )
        }
    }

    @Test
    fun `选中状态的边框将半透明主题色叠在 capsuleSelected 上`() {
        for (accent in AccentColor.entries) {
            for (dark in listOf(false, true)) {
                val colors = chatColors(dark, accent)
                val primary = accent.primary(dark)
                val expected = primary.copy(alpha = 0.35f).compositeOver(colors.capsuleSelected)
                val actual = colors.selectedEdge(primary)
                assertEquals("selectedEdge $accent dark=$dark", expected, actual)
                assertEquals("selectedEdge opaque $accent dark=$dark", 0xFF, actual.toArgb() ushr 24)
            }
        }
    }

    private fun Color.toHexRgb(): String {
        val argb = toArgb()
        assertEquals("Expected opaque color", 0xFF, argb ushr 24)
        return String.format(Locale.ROOT, "#%06X", argb and 0x00FFFFFF)
    }

    private fun assertRgbWithin(message: String, expectedHex: String, actual: Color, maxChannelDelta: Int) {
        val expectedRgb = expectedHex.removePrefix("#").toInt(16)
        val actualRgb = actual.toArgb() and 0x00FFFFFF
        for (shift in intArrayOf(16, 8, 0)) {
            val e = (expectedRgb ushr shift) and 0xFF
            val a = (actualRgb ushr shift) and 0xFF
            assertTrue("$message expected=$expectedHex actual=${actual.toHexRgb()}", abs(e - a) <= maxChannelDelta)
        }
    }
}
