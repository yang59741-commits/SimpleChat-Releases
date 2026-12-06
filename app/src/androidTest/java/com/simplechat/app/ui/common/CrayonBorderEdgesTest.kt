package com.simplechat.app.ui.common

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CrayonBorderEdgesTest {
    @Test fun growingAndShrinkingKeepsCornersAndFullSideSegmentsInPlace() {
        val cap = CrayonCapGeometry.from(
            RoundRect(0f, 0f, 200f, 420f, CornerRadius(8f, 9f), CornerRadius(22f, 18f),
                CornerRadius(17f, 23f), CornerRadius(19f, 20f)),
        )
        val stroke = CrayonStroke(2f, 3f, 1.1f, 1f / 22f, 7)
        val edges = CrayonBorderMasks.edges(cap, 256, stroke)
        assertTrue(edges.bytes < 200 * 420 * 4 / 3)
        fun render(height: Int, color: Int = Color.BLACK): Bitmap {
            val bitmap = Bitmap.createBitmap(208, height + 8, Bitmap.Config.ARGB_8888)
            edges.draw(Canvas(bitmap), 4f, 4f, height.toFloat(), CrayonInk(color))
            return bitmap
        }
        val short = render(420)
        val tall = render(740)
        for (x in 0 until short.width) {
            for (y in 0 until 260) assertEquals(short.getPixel(x, y), tall.getPixel(x, y))
            for (y in 0 until 19) assertEquals(short.getPixel(x, short.height - 1 - y), tall.getPixel(x, tall.height - 1 - y))
        }
        for (y in 35..710) {
            assertTrue("left seam at $y", (1..7).any { tall.getPixel(it, y) != 0 })
            assertTrue("right seam at $y", (201..207).any { tall.getPixel(it, y) != 0 })
            assertEquals(0, tall.getPixel(100, y))
        }
        assertTrue(short.sameAs(render(420)))
        assertSame(edges, CrayonBorderMasks.edges(cap, 256, stroke))
        assertFalse(tall.sameAs(render(740, Color.WHITE)))
        val repeat = render(1220)
        for (y in 45 until 295) for (x in 0 until 9) {
            assertEquals("tile phase at ($x,$y)", repeat.getPixel(x,y), repeat.getPixel(x,y+256))
        }
    }

    @Test fun fillMaskReusesGeometryAndKeepsTintInsideTranslatedBounds() {
        val size = Size(80f, 40f)
        val outline = RoundRect(0f, 0f, size.width, size.height, CornerRadius(8f))
        val mask = requireNotNull(CrayonBorderMasks.fill(outline, size) { Path().apply { addRoundRect(outline) } })
        assertSame(mask, CrayonBorderMasks.fill(outline, size) { error("unexpected rasterization") })
        val image = Bitmap.createBitmap(100, 60, Bitmap.Config.ARGB_8888)
        image.density = 480
        mask.draw(Canvas(image), 8f, 6f, CrayonInk(0x807700FF.toInt()))
        assertEquals(128, Color.alpha(image.getPixel(48, 26)))
        assertEquals(255, Color.blue(image.getPixel(48, 26)))
        assertEquals(0, image.getPixel(8, 6))
        assertEquals(0, image.getPixel(88, 26))
        assertEquals(0, image.getPixel(48, 46))
        assertTrue(CrayonBorderMasks.fill(outline, Size(2048f, 2048f)) { error("oversized mask") } == null)
    }

    @Test fun shortMaskIsReusableAcrossThemeColorsAndKeepsTransparentCenter() {
        val size = Size(80f, 40f)
        val stroke = CrayonStroke(2f, 3f, 1.1f, 1f / 22f, 456)
        val outline = RoundRect(0f, 0f, size.width, size.height, CornerRadius(8f))
        fun path() = jitterContours(Path().apply { addRoundRect(outline) }, stroke.step, stroke.amplitude,
            stroke.frequency, stroke.seed).toJitteredPath()
        val mask = requireNotNull(CrayonBorderMasks.small(outline, size, 2f, stroke, ::path))
        assertSame(mask, CrayonBorderMasks.small(outline, size, 2f, stroke) { error("cache miss") })
        val bm = Bitmap.createBitmap(88, 48, Bitmap.Config.ARGB_8888)
        mask.draw(Canvas(bm), 4f, 4f, CrayonInk(0x80E08030.toInt()))
        assertEquals(0, bm.getPixel(44, 24))
        val solid = (0 until 12).map { bm.getPixel(it, 18) }.maxBy { Color.alpha(it) }
        assertEquals(128, Color.alpha(solid))
        assertTrue(Color.red(solid) > Color.green(solid) && Color.green(solid) > Color.blue(solid))
    }
}
