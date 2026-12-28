package com.simplechat.app.ui.theme

import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** V3 只留几支蜡笔色：旧版本存下的主题色一律迁到默认的柿子橙。 */
class AccentColorTest {

    @Test
    fun `默认是柿子橙`() {
        assertEquals(AccentColor.PERSIMMON, AccentColor.Default)
        assertEquals(AccentColor.Default, AccentColor.fromId(null))
    }

    @Test
    fun `旧主题色回落到默认`() {
        for (old in listOf("BLUE", "GREEN", "RED", "PINK", "PURPLE", "BROWN", "GRAY", "", "garbage")) {
            assertEquals(old, AccentColor.Default, AccentColor.fromId(old))
        }
    }

    @Test
    fun `新主题色原样读回`() {
        for (c in AccentColor.entries) assertEquals(c, AccentColor.fromId(c.name))
    }

    @Test
    fun `强调和选中态跟随主题色，纸面气泡和功能色保持不变`() {
        for (dark in listOf(false, true)) {
            val palettes = AccentColor.entries.map { chatColors(dark, it) }
            assertEquals("sayText dark=$dark", palettes.size, palettes.distinctBy { it.sayText }.size)
            assertEquals("emphasisHighlight dark=$dark", palettes.size, palettes.distinctBy { it.emphasisHighlight }.size)
            assertEquals("capsuleSelected dark=$dark", palettes.size, palettes.distinctBy { it.capsuleSelected }.size)

            val fixedColors = palettes.map {
                listOf(
                    it.pageBackground, it.card, it.aiBubble, it.userBubble, it.onUserBubble, it.userBubbleLine,
                    it.warning, it.warningText, it.danger, it.dangerText,
                )
            }
            assertEquals("dark=$dark", 1, fixedColors.distinct().size)
        }
    }

    @Test
    fun `日夜各主题的强调文字在气泡和选中底色上均清晰可读`() {
        for (dark in listOf(false, true)) for (accent in AccentColor.entries) {
            val colors = chatColors(dark, accent)
            val ink = colors.sayText.luminance()
            for ((name, surface) in listOf("aiBubble" to colors.aiBubble, "capsuleSelected" to colors.capsuleSelected)) {
                val bg = surface.luminance()
                val contrast = (maxOf(ink, bg) + 0.05f) / (minOf(ink, bg) + 0.05f)
                assertTrue("$accent dark=$dark sayText/$name contrast=$contrast", contrast >= 4.5f)
            }
        }
    }

    @Test
    fun `日间次要文字和状态文字在浅色背景上满足普通正文对比度`() {
        for (accent in AccentColor.entries) {
            val colors = chatColors(false, accent)
            val surfaces = listOf(
                colors.card, colors.pageBackground, colors.settingsBackground,
                colors.fieldBackground, colors.aiBubble, colors.userBubble,
            )
            val inks = listOf(
                colors.processText, colors.placeholder, colors.actionText, colors.inactiveTab,
                colors.warningText, colors.dangerText, colors.sayText,
            )
            for (surface in surfaces) for (ink in inks) {
                val contrast = (surface.luminance() + 0.05f) / (ink.luminance() + 0.05f)
                assertTrue("$accent $ink on $surface contrast=$contrast", contrast >= 4.5f)
            }
        }
    }
}
