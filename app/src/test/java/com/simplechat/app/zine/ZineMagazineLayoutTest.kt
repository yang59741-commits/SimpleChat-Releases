package com.simplechat.app.zine

import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZineMagazineLayoutTest {

    @Test fun centerCropRectPreservesAspectAcrossSlotsAndDegenerateInputs() {
        // Exact 2:3 match
        assertEquals(listOf(0, 0, 1024, 1536), centerCropRect(1024, 1536, 1000f, 1500f).toList())

        // Tall Slot 2 (h=1829): crops horizontally, keeps full height
        val tall = centerCropRect(1024, 1536, 1000f, 1829f)
        assertEquals(0, tall[1])
        assertEquals(1536, tall[3])
        assertTrue(tall[0] > 0 && tall[2] < 1024)
        val tallAspect = (tall[2] - tall[0]).toFloat() / (tall[3] - tall[1]).toFloat()
        assertEquals(1000f / 1829f, tallAspect, 0.01f)

        // Wide tablet (h=730): crops vertically, keeps full width
        val wide = centerCropRect(1024, 1536, 1000f, 730f)
        assertEquals(0, wide[0])
        assertEquals(1024, wide[2])
        assertTrue(wide[1] > 0 && wide[3] < 1536)
        val wideAspect = (wide[2] - wide[0]).toFloat() / (wide[3] - wide[1]).toFloat()
        assertEquals(1000f / 730f, wideAspect, 0.01f)

        // Landscape 4:3 artwork into square-ish and narrow areas
        val artInTall = centerCropRect(1600, 1200, 882f, 838f)
        assertEquals(0, artInTall[1])
        assertEquals(1200, artInTall[3])
        assertTrue(artInTall[0] > 0 && artInTall[2] < 1600)

        // Square and extreme 1px inputs always stay non-empty and in-bounds
        assertEquals(listOf(0, 0, 1, 1), centerCropRect(1, 1, 1000f, 1500f).toList())
        val sliver = centerCropRect(1, 1000, 882f, 334f)
        assertTrue(sliver[0] in 0 until sliver[2] && sliver[2] <= 1)
        assertTrue(sliver[1] in 0 until sliver[3] && sliver[3] <= 1000)

        // Degenerate zero/negative dimensions never crash or divide by zero
        assertEquals(listOf(0, 0, 0, 0), centerCropRect(0, 0, 1000f, 1500f).toList())
        assertEquals(listOf(0, 0, 100, 100), centerCropRect(100, 100, 0f, -10f).toList())
    }

    @Test fun computeMagazineGeometryHasZeroVerticalOverlapsAcrossAllSlotRatios() {
        val rad = Math.toRadians(1.3)
        val sinTilt = sin(rad).toFloat()
        val cosTilt = cos(rad).toFloat()

        for (h in listOf(730f, 1182f, 1248f, 1500f, 1829f, 2200f)) {
            val g = computeMagazineGeometry(h)
            assertTrue("h=$h topBar valid", g.topBarTop > 0f && g.topBarTop < g.topBarBottom)
            assertTrue("h=$h topBar -> masthead gap", g.topBarBottom < g.mastheadTop)
            assertTrue("h=$h masthead valid", g.mastheadTop < g.mastheadBottom)
            assertTrue("h=$h masthead fits with outline", g.mastheadTextSize * 1.30f <= (g.mastheadBottom - g.mastheadTop) + 0.01f)
            assertTrue("h=$h masthead capped", g.mastheadTextSize <= 195f)

            val actualRotatedFrameTop = g.polaroidPivotY + (g.frameTop - g.polaroidPivotY) * cosTilt - 458f * sinTilt
            val actualRotatedShadowBottom = g.polaroidPivotY + (g.shadowBottom - g.polaroidPivotY) * cosTilt + 471f * sinTilt

            assertTrue("h=$h masthead -> rotated frame gap", g.mastheadBottom < actualRotatedFrameTop)
            assertTrue("h=$h frame -> art ordering", g.frameTop < g.artTop && g.artTop < g.artBottom && g.artBottom < g.frameBottom)
            assertTrue("h=$h frame -> shadow ordering", g.frameTop < g.shadowTop && g.frameBottom < g.shadowBottom)
            assertTrue("h=$h rotated shadow -> headline gap", actualRotatedShadowBottom < g.headlineTop)
            assertTrue("h=$h headline -> date gap", g.headlineTop < g.headlineBottom && g.headlineBottom < g.dateTop)
            assertTrue("h=$h date inside canvas", g.dateTop < g.dateBottom && g.dateBottom < g.height)
        }
    }

    @Test fun layoutHeadlineLinesHandlesEmptyShortAndWordSafeWrapping() {
        assertEquals(emptyList<String>(), layoutHeadlineLines(""))
        assertEquals(emptyList<String>(), layoutHeadlineLines("   \n\t  "))

        assertEquals(listOf("安静翻过的一周手账"), layoutHeadlineLines("安静翻过的一周手账"))
        assertEquals(listOf("十个汉字正好放在一行"), layoutHeadlineLines("十个汉字正好放在一行"))

        // Short proportional Latin stays on 1 line instead of mid-word breaking
        assertEquals(listOf("Cozy Weekend"), layoutHeadlineLines("Cozy Weekend"))

        // Multi-word English splits on space boundaries, never mid-word
        val english = layoutHeadlineLines("Quiet Autumn Journal")
        assertEquals(2, english.size)
        assertEquals("Quiet Autumn Journal", english.joinToString(" "))
        assertFalse(english[0].endsWith(" "))
        assertFalse(english[1].startsWith(" "))

        // CJK closing punctuation is never stranded at the start of line 2
        val cjkPunct = layoutHeadlineLines("满勤这一周，和「咖啡馆」")
        assertEquals(2, cjkPunct.size)
        assertEquals("满勤这一周，", cjkPunct[0])
        assertEquals("和「咖啡馆」", cjkPunct[1])

        val cjkExclaim = layoutHeadlineLines("这一周真好，谢谢陪伴！")
        assertEquals(2, cjkExclaim.size)
        assertFalse("line 2 starts with punctuation: ${cjkExclaim[1]}", cjkExclaim[1].first() in "，。、！？：；）」》】")
    }

    @Test fun layoutHeadlineLinesPreservesEmojiSurrogatesAndZwjSequences() {
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67" // 👨‍👩‍👧
        val sun = "\u2600\uFE0F" // ☀️
        val thumb = "\uD83D\uDC4D\uD83C\uDFFD" // 👍🏽
        val flag = "\uD83C\uDDE8\uD83C\uDDF3" // 🇨🇳

        assertEquals(listOf(family), splitGraphemes(family))
        assertEquals(listOf(sun), splitGraphemes(sun))
        assertEquals(listOf(thumb), splitGraphemes(thumb))
        assertEquals(listOf(flag), splitGraphemes(flag))

        // Emoji straddling UTF-16 index 27-28 never produces unpaired surrogates
        val atBoundary27 = "a".repeat(27) + "🌸" + "bc"
        val truncated27 = layoutHeadlineLines(atBoundary27)
        val joined27 = truncated27.joinToString("")
        assertTrue(joined27.endsWith("…"))
        assertTrue(splitGraphemes(joined27).size <= 28)
        assertNoUnpairedSurrogates(truncated27)

        // Emoji at grapheme index 26 stays intact before ellipsis
        val atBoundary26 = "a".repeat(26) + "🌸" + "bc"
        val truncated26 = layoutHeadlineLines(atBoundary26)
        val joined26 = truncated26.joinToString("")
        assertTrue(joined26.contains("🌸…"))
        assertNoUnpairedSurrogates(truncated26)

        // ZWJ family emoji in the middle of a 2-line CJK headline stays intact on one line
        val zwjMid = "一二三四五${family}七八九十十一"
        val zwjLines = layoutHeadlineLines(zwjMid)
        assertEquals(2, zwjLines.size)
        assertTrue("ZWJ sequence must stay intact", zwjLines.any { it.contains(family) })
        assertNoUnpairedSurrogates(zwjLines)

        // ZWJ sequence at truncation boundary stays intact
        val zwjTrunc = layoutHeadlineLines("一".repeat(26) + family + "二三")
        assertTrue(zwjTrunc.joinToString("").contains("$family…"))
        assertNoUnpairedSurrogates(zwjTrunc)
    }

    @Test fun imageCacheBucketingSampleSizeAndJvmEvictionAreSafe() {
        assertEquals(480, bucketMaxEdge(-10))
        assertEquals(480, bucketMaxEdge(0))
        assertEquals(480, bucketMaxEdge(240))
        assertEquals(480, bucketMaxEdge(360))
        assertEquals(480, bucketMaxEdge(420))
        assertEquals(480, bucketMaxEdge(480))
        assertEquals(1200, bucketMaxEdge(481))
        assertEquals(1200, bucketMaxEdge(1100))
        assertEquals(1200, bucketMaxEdge(1200))
        assertEquals(1920, bucketMaxEdge(1201))
        assertEquals(1920, bucketMaxEdge(1500))
        assertEquals(1920, bucketMaxEdge(1920))

        assertEquals(0, computeSampleSize(0, 100, 480))
        assertEquals(0, computeSampleSize(100, 0, 480))
        assertEquals(0, computeSampleSize(-10, 100, 480))
        assertEquals(2, computeSampleSize(1024, 1536, 480))
        assertEquals(1, computeSampleSize(1024, 1536, 1200))
        assertEquals(2, computeSampleSize(1600, 1200, 480))
        assertEquals(4, computeSampleSize(3200, 2400, 480))

        // maxEdge <= 0 must terminate cleanly and return a valid power-of-2 sample size
        val zeroTarget = computeSampleSize(1600, 1200, 0)
        val negTarget = computeSampleSize(1600, 1200, -50)
        assertTrue(zeroTarget >= 1 && (zeroTarget and (zeroTarget - 1)) == 0)
        assertEquals(zeroTarget, negTarget)

        // Pure JVM invocation without Robolectric must safely no-op
        evictZineImage("cover-2026-W50-123.jpg")
        evictZineImage("")
        clearZineImageCache()
    }

    @Test fun magazineContentDescriptionSanitizesTitleAndOmitsBlankParts() {
        assertEquals(
            "VOL.04 · 12.01 — 12.07 秋日 手账 最新",
            magazineContentDescription("VOL.04 · 12.01 — 12.07", "秋日\n手账[[sticker:alie_happy]]", "最新"),
        )
        assertEquals(
            "VOL.04 · 12.01 — 12.07 秋日手账",
            magazineContentDescription("VOL.04 · 12.01 — 12.07", "秋日手账", ""),
        )
        assertEquals(
            "VOL.04 · 12.01 — 12.07 待拆封",
            magazineContentDescription("VOL.04 · 12.01 — 12.07", "   ", "待拆封"),
        )
    }

    private fun assertNoUnpairedSurrogates(lines: List<String>) {
        for (line in lines) {
            var i = 0
            while (i < line.length) {
                val c = line[i]
                if (Character.isHighSurrogate(c)) {
                    assertTrue("Unpaired high surrogate in '$line'", i + 1 < line.length && Character.isLowSurrogate(line[i + 1]))
                    i += 2
                } else {
                    assertFalse("Unpaired low surrogate in '$line'", Character.isLowSurrogate(c))
                    i++
                }
            }
        }
    }
}
