package com.simplechat.app.media

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StickerCutoutTest {
    private val width = 288
    private val height = 256
    private val black = 0xFF000000.toInt()
    private val white = 0xFFFFFFFF.toInt()
    private val ink = 0xFF231915.toInt()
    private val pink = 0xFFFF8099.toInt()

    private fun index(x: Int, y: Int) = y * width + x

    private fun IntArray.rect(xs: IntRange, ys: IntRange, color: Int) {
        for (y in ys) fill(color, index(xs.first, y), index(xs.last, y) + 1)
    }

    private fun IntArray.drawFace() {
        rect(80..207, 64..191, ink)
        rect(88..199, 72..183, white)
        rect(110..121, 112..135, black)
        rect(166..177, 112..135, black)
    }

    @Test fun blackBackgroundClearsAroundSteppedWhiteBorderButKeepsBlackEyes() {
        val pixels = IntArray(width * height) { black }
        pixels.rect(68..219, 52..203, white)
        pixels.rect(80..207, 44..211, white)
        pixels.drawFace()

        assertTrue(cutOutStickerBackground(pixels, width, height))
        assertEquals(0, pixels.first() ushr 24)
        assertEquals(0, pixels[index(73, 47)] ushr 24)
        assertEquals(white, pixels[index(92, 47)])
        assertEquals(white, pixels[index(73, 128)])
        assertEquals(ink, pixels[index(84, 128)])
        assertEquals(black, pixels[index(115, 124)])
    }

    @Test fun narrowSteppedJpegRimIsSmoothedWithoutTrimmingTheCrayonLine() {
        val pixels = IntArray(width * height) { black }
        pixels.rect(76..211, 60..195, white)
        pixels.rect(100..135, 55..68, white)
        pixels.drawFace()
        assertTrue(cutOutStickerBackground(pixels, width, height))
        assertEquals(0, pixels[index(120, 55)] ushr 24)
        assertEquals(255, pixels[index(120, 62)] ushr 24)
        assertEquals(ink, pixels[index(120, 64)])
        assertTrue(pixels.any { it ushr 24 in 1..254 })
    }

    @Test fun darkCrayonLineOnBlackPaperRetainsItsOriginalWidth() {
        val pixels = IntArray(width * height) { black }.apply { drawFace() }
        assertTrue(cutOutStickerBackground(pixels, width, height))
        assertEquals(0, pixels[index(79, 128)] ushr 24)
        assertEquals(ink, pixels[index(80, 128)])
        assertEquals(white, pixels[index(144, 128)])
    }

    @Test fun whiteBackgroundClearsBetweenFaceAndDetachedAccentButKeepsWhiteFur() {
        val pixels = IntArray(width * height) { white }
        pixels.drawFace()
        pixels.rect(228..241, 78..91, pink)

        assertTrue(cutOutStickerBackground(pixels, width, height))
        assertEquals(0, pixels.last() ushr 24)
        assertEquals(0, pixels[index(218, 85)] ushr 24)
        assertEquals(pink, pixels[index(235, 85)])
        assertEquals(ink, pixels[index(204, 128)])
        assertEquals(white, pixels[index(144, 128)])
    }

    private fun assertUnchanged(pixels: IntArray) {
        val original = pixels.copyOf()
        assertFalse(cutOutStickerBackground(pixels, width, height))
        assertArrayEquals(original, pixels)
    }

    @Test fun alreadyTransparentStickerIsUntouched() {
        assertUnchanged(IntArray(width * height).apply { drawFace() })
    }

    @Test fun conflictingEdgesAndColoredBackgroundAreUntouched() {
        assertUnchanged(IntArray(width * height) { if (it % width < width / 2) black else white }.apply {
            drawFace()
        })
        assertUnchanged(IntArray(width * height) { pink }.apply { drawFace() })
        assertUnchanged(IntArray(width * height) { white }.apply {
            drawFace()
            rect(0..88, 112..135, ink)
        })
    }

    @Test fun extractionRequestsUseWhitePaperForModelsWithoutAlphaSupport() {
        val ark = MediaConfig(imageModel = Seedream55Model)
        assertTrue(ark.stickerExtractionOptions().transparent)
        assertTrue("纯透明" in stickerExtractionPrompt(true))
        val compatible = ark.copy(imageBaseUrl = "https://example.com/v1", imageModel = "nano-banana-3")
        assertFalse(compatible.stickerExtractionOptions().transparent)
        assertFalse(compatible.copy(imageModel = "qwen-image-3.0").stickerExtractionOptions().transparent)
        assertFalse(ark.copy(imageModel = "doubao-seedream-5-0-pro").stickerExtractionOptions().transparent)
        assertTrue("纯白背景" in stickerExtractionPrompt(false))
    }

    @Test fun blankImageIsNeverErased() {
        assertUnchanged(IntArray(width * height) { black })
        assertUnchanged(IntArray(width * height) { white })
    }
}
