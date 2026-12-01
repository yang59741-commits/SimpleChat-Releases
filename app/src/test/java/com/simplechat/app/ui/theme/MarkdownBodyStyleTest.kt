package com.simplechat.app.ui.theme

import androidx.compose.ui.text.style.TextAlign
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * 正文对齐的回归。
 *
 * Compose 的 `TextAlign.Justify` 只拉伸空格：中文里中英文 / 数字交界处的空格会被撑成一大块空白，
 * 末字还可能被截断（真机截图、模拟器对照见 tools/device-repro/layout-*.png）。
 * 中西文正文都必须是左对齐，谁把 Justify 改回来，这里就会红。
 */
class MarkdownBodyStyleTest {

    @Test
    fun `中文正文不用两端对齐`() {
        assertNotEquals(TextAlign.Justify, markdownBodyStyle(cjk = true).textAlign)
        assertEquals(TextAlign.Start, markdownBodyStyle(cjk = true).textAlign)
    }

    @Test
    fun `西文正文左对齐`() {
        assertEquals(TextAlign.Start, markdownBodyStyle(cjk = false).textAlign)
    }
}
