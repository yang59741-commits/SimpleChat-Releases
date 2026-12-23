package com.simplechat.app.memory

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import com.simplechat.app.ui.theme.CardDark
import com.simplechat.app.ui.theme.CardLight
import java.util.Locale
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryBrainZonesTest {

    @Test
    fun `rle hit mask decodes to exact 96x75 grid with all six brain lobes populated`() {
        val mask = MemoryZone.hitMask
        assertEquals(MemoryZone.HIT_MASK_WIDTH * MemoryZone.HIT_MASK_HEIGHT, mask.size)
        assertEquals(7_200, mask.size)

        val counts = IntArray(7)
        for (cell in mask) {
            val id = cell.toInt()
            assertTrue("Unexpected mask id: $id", id in 0..6)
            counts[id]++
        }
        assertTrue("Background transparent cells should exist", counts[0] > 0)
        for (zone in MemoryZone.BRAIN_DRAW_ORDER) {
            assertTrue("Zone ${zone.id} should be a brain lobe", zone.isBrainLobe)
            assertTrue("Zone ${zone.id} mask cells should be non-empty", counts[zone.maskId] > 0)
        }
        assertFalse(MemoryZone.WAREHOUSE.isBrainLobe)
    }

    @Test
    fun `hitTestBrain matches every brain lobe at its anchor coordinate`() {
        val lobes = listOf(
            MemoryZone.GOAL,
            MemoryZone.AGREEMENT,
            MemoryZone.PROFILE,
            MemoryZone.PREFERENCE,
            MemoryZone.DAILY,
            MemoryZone.PINNED,
        )
        for (zone in lobes) {
            assertEquals(
                "Anchor (${zone.anchorX}, ${zone.anchorY}) should hit ${zone.id}",
                zone,
                MemoryZone.hitTestBrain(zone.anchorX, zone.anchorY),
            )
        }
    }

    @Test
    fun `hitTestBrain returns null for outer corners and out-of-bounds coordinates`() {
        assertNull(MemoryZone.hitTestBrain(0f, 0f))
        assertNull(MemoryZone.hitTestBrain(0.99f, 0.99f))
        assertNull(MemoryZone.hitTestBrain(0f, 0.99f))
        assertNull(MemoryZone.hitTestBrain(0.99f, 0f))
        assertNull(MemoryZone.hitTestBrain(-0.1f, 0.5f))
        assertNull(MemoryZone.hitTestBrain(0.5f, -0.01f))
        assertNull(MemoryZone.hitTestBrain(1.01f, 0.5f))
        assertNull(MemoryZone.hitTestBrain(0.5f, 1.2f))
        assertNull(MemoryZone.hitTestBrain(Float.NaN, 0.5f))
        assertNull(MemoryZone.hitTestBrain(0.5f, Float.NaN))
    }

    @Test
    fun `lifted pinned edge takes precedence over daily only when visually covered`() {
        val liftRatio = 14f / (320f / MemoryZone.BRAIN_ASPECT_RATIO)
        fun edgeAt(progress: Float) =
            MemoryZone.hitTestDisplayedBrain(0.891f, 0.719f, liftRatio, MemoryZone.PINNED) {
                if (it == MemoryZone.PINNED) progress else 0f
            }

        assertEquals(MemoryZone.DAILY, edgeAt(0.25f))
        assertEquals(MemoryZone.PINNED, edgeAt(1f))
    }

    @Test
    fun `switching zones hits visible headroom and ignores the vacated pinned footprint`() {
        val liftRatio = 14f / (320f / MemoryZone.BRAIN_ASPECT_RATIO)
        fun hit(x: Float, y: Float) = MemoryZone.hitTestDisplayedBrain(x, y, liftRatio, MemoryZone.GOAL) {
            when (it) {
                MemoryZone.GOAL -> 0.75f
                MemoryZone.PINNED -> 0.25f
                else -> 0f
            }
        }

        assertEquals(MemoryZone.GOAL, hit(0.45f, -0.01f))
        assertEquals(MemoryZone.PINNED, MemoryZone.hitTestBrain(0.74f, 0.965f))
        assertNull(hit(0.74f, 0.965f))
    }

    @Test
    fun `new entries use storable categories and appear in the originating zone`() {
        assertEquals("", MemoryZone.DAILY.newEntryCategory)
        for (zone in MemoryZone.BRAIN_DRAW_ORDER.filterNot { it == MemoryZone.PINNED }) {
            val entry = MemoryEntry(id = zone.id, content = "A new note", category = zone.newEntryCategory)
            assertTrue(entry.category.isEmpty() || entry.category in MemoryRules.CATEGORIES)
            assertEquals(listOf(entry), MemoryZone.entriesFor(zone, listOf(entry)))
        }
    }

    @Test
    fun `smallest half-open brain keeps long labels separate even when a lower lobe rises`() {
        val width = 211
        val height = 164
        for (selected in MemoryZone.BRAIN_DRAW_ORDER) {
            val labels = mutableMapOf<MemoryZone, Rect>()
            for (zone in MemoryZone.BRAIN_DRAW_ORDER) {
                val lift = if (zone == selected) 1f else 0f
                val transform = zone.labelTransform(width, height, 96, 34, lift, 14f)
                val x = width * zone.anchorX
                val y = height * zone.anchorY - transform.rise
                val dx = 48f * transform.scale
                val dy = 17f * transform.scale
                val bounds = Rect(x - dx, y - dy, x + dx, y + dy)
                assertFalse(bounds.isEmpty)
                assertTrue(bounds.left >= 0 && bounds.top >= 0 && bounds.right <= width && bounds.bottom <= height)
                labels.forEach { (other, previous) ->
                    assertFalse("$selected selected: $zone overlaps $other", bounds.overlaps(previous))
                }
                labels[zone] = bounds
            }
        }
    }

    @Test
    fun `short viewport reveals the selected lobe above the minimum drawer height`() {
        val visible = 320.dp - memoryZoneHalfHeight(320.dp)
        val height = 164.dp
        for (zone in MemoryZone.BRAIN_DRAW_ORDER) {
            val offset = zone.brainScrollOffset(height, visible)
            val anchor = 18.dp + height * zone.anchorY - offset
            assertTrue("$zone must stay visible throughout lift", anchor - 14.dp >= 12.dp && anchor + 12.dp <= visible)
            assertEquals(0.dp, zone.brainScrollOffset(height, 240.dp))
        }
    }

    @Test
    fun `entriesFor and countFor cover all categories catch legacy entries in daily and count warehouse`() {
        val entries = listOf(
            MemoryEntry(id = "g1", content = "Finish marathon", category = "goal", pinned = true),
            MemoryEntry(id = "a1", content = "Keep replies concise", category = "agreement"),
            MemoryEntry(id = "p1", content = "Lives in Shanghai", category = "profile"),
            MemoryEntry(id = "pr1", content = "Likes iced latte", category = "preference", pinned = true),
            MemoryEntry(id = "d1", content = "Walked in the park", category = "daily"),
            MemoryEntry(id = "legacy-blank", content = "Old entry without category", category = ""),
            MemoryEntry(id = "legacy-other", content = "Old custom tag", category = "misc"),
        )
        val warehouseState = MemoryWarehouseState(
            entries = listOf(
                WarehouseEntry(entry = MemoryEntry(id = "w1", content = "Archived note"), archivedAt = 1_000L),
                WarehouseEntry(entry = MemoryEntry(id = "w2", content = "Archived note 2"), archivedAt = 2_000L),
            ),
            pending = listOf(
                WarehouseEntry(entry = MemoryEntry(id = "wp1", content = "Pending distill"), archivedAt = 3_000L),
            ),
            clusters = listOf(
                CompressedCluster(
                    id = "wc1",
                    topic = "Travel",
                    category = "daily",
                    summary = "Past trips",
                    compressedAt = 4_000L,
                ),
            ),
        )

        assertEquals(listOf("g1"), MemoryZone.entriesFor(MemoryZone.GOAL, entries).map { it.id })
        assertEquals(listOf("a1"), MemoryZone.entriesFor(MemoryZone.AGREEMENT, entries).map { it.id })
        assertEquals(listOf("p1"), MemoryZone.entriesFor(MemoryZone.PROFILE, entries).map { it.id })
        assertEquals(listOf("pr1"), MemoryZone.entriesFor(MemoryZone.PREFERENCE, entries).map { it.id })
        assertEquals(
            listOf("d1", "legacy-blank", "legacy-other"),
            MemoryZone.entriesFor(MemoryZone.DAILY, entries).map { it.id },
        )
        assertEquals(listOf("g1", "pr1"), MemoryZone.entriesFor(MemoryZone.PINNED, entries).map { it.id })
        assertTrue(MemoryZone.entriesFor(MemoryZone.WAREHOUSE, entries).isEmpty())

        assertEquals(1, MemoryZone.countFor(MemoryZone.GOAL, entries, warehouseState))
        assertEquals(1, MemoryZone.countFor(MemoryZone.AGREEMENT, entries, warehouseState))
        assertEquals(1, MemoryZone.countFor(MemoryZone.PROFILE, entries, warehouseState))
        assertEquals(1, MemoryZone.countFor(MemoryZone.PREFERENCE, entries, warehouseState))
        assertEquals(3, MemoryZone.countFor(MemoryZone.DAILY, entries, warehouseState))
        assertEquals(2, MemoryZone.countFor(MemoryZone.PINNED, entries, warehouseState))
        assertEquals(4, MemoryZone.countFor(MemoryZone.WAREHOUSE, entries, warehouseState))
    }

    @Test
    fun `zoneForMemoryId resolves active entries pending archived clusters and missing ids`() {
        val entries = listOf(
            MemoryEntry(id = "g1", content = "Goal", category = "goal", pinned = true),
            MemoryEntry(id = "a1", content = "Agreement", category = "agreement"),
            MemoryEntry(id = "p1", content = "Profile", category = "profile"),
            MemoryEntry(id = "pr1", content = "Preference", category = "preference"),
            MemoryEntry(id = "d1", content = "Daily", category = "daily"),
            MemoryEntry(id = "legacy", content = "Legacy", category = ""),
        )
        val warehouseState = MemoryWarehouseState(
            entries = listOf(
                WarehouseEntry(entry = MemoryEntry(id = "w-archived", content = "Archived"), archivedAt = 1_000L),
            ),
            pending = listOf(
                WarehouseEntry(entry = MemoryEntry(id = "w-pending", content = "Pending"), archivedAt = 2_000L),
            ),
            clusters = listOf(
                CompressedCluster(
                    id = "w-cluster",
                    topic = "Books",
                    category = "preference",
                    summary = "Book notes",
                    compressedAt = 3_000L,
                ),
            ),
        )

        assertEquals(MemoryZone.GOAL, MemoryZone.zoneForMemoryId("g1", entries, warehouseState))
        assertEquals(MemoryZone.AGREEMENT, MemoryZone.zoneForMemoryId("a1", entries, warehouseState))
        assertEquals(MemoryZone.PROFILE, MemoryZone.zoneForMemoryId("p1", entries, warehouseState))
        assertEquals(MemoryZone.PREFERENCE, MemoryZone.zoneForMemoryId("pr1", entries, warehouseState))
        assertEquals(MemoryZone.DAILY, MemoryZone.zoneForMemoryId("d1", entries, warehouseState))
        assertEquals(MemoryZone.DAILY, MemoryZone.zoneForMemoryId("legacy", entries, warehouseState))
        assertEquals(MemoryZone.WAREHOUSE, MemoryZone.zoneForMemoryId("w-archived", entries, warehouseState))
        assertEquals(MemoryZone.WAREHOUSE, MemoryZone.zoneForMemoryId("w-pending", entries, warehouseState))
        assertEquals(MemoryZone.WAREHOUSE, MemoryZone.zoneForMemoryId("w-cluster", entries, warehouseState))
        assertNull(MemoryZone.zoneForMemoryId("missing-id", entries, warehouseState))
        assertNull(MemoryZone.zoneForMemoryId("", entries, warehouseState))
    }

    @Test
    fun `pillBorderColor composites each zone pieceColor at 55 percent over light and dark card`() {
        val spec = mapOf(
            MemoryZone.GOAL to ("#F9DDB5" to "#997A52"),
            MemoryZone.PROFILE to ("#C4DBE3" to "#637881"),
            MemoryZone.DAILY to ("#DECEE4" to "#7E6B81"),
            MemoryZone.AGREEMENT to ("#D2E1BF" to "#727E5D"),
            MemoryZone.PREFERENCE to ("#F7C5B4" to "#966251"),
            MemoryZone.PINNED to ("#F1DEC6" to "#917B64"),
            MemoryZone.WAREHOUSE to ("#E4CCB4" to "#846A51"),
        )
        assertEquals(MemoryZone.entries.size, spec.size)

        for ((zone, expectedPair) in spec) {
            val (lightHex, darkHex) = expectedPair
            val lightActual = zone.pillBorderColor(CardLight)
            val darkActual = zone.pillBorderColor(CardDark)

            assertEquals(zone.pieceColor.copy(alpha = 0.55f).compositeOver(CardLight), lightActual)
            assertEquals(zone.pieceColor.copy(alpha = 0.55f).compositeOver(CardDark), darkActual)
            assertRgbWithin("${zone.id} light pill border", lightHex, lightActual, maxChannelDelta = 1)
            assertRgbWithin("${zone.id} dark pill border", darkHex, darkActual, maxChannelDelta = 1)
        }
    }

    @Test
    fun `memoryTimelineHeight follows branch aspect ratio on phone and capped tablet widths`() {
        val branchAspect = 840f / 289f

        // Phone width (384dp screen minus 6dp right padding = 378dp): branchW = stageW + 10dp = 388dp.
        val phoneEmpty = memoryTimelineHeight(count = 0, stageWidth = 378.dp)
        val phoneFilled = memoryTimelineHeight(count = 3, stageWidth = 378.dp)
        val expectedPhoneBranchH = 388f / branchAspect
        assertEquals(expectedPhoneBranchH + 22f, phoneEmpty.value, 0.01f)
        assertEquals(expectedPhoneBranchH + 40f, phoneFilled.value, 0.01f)
        assertEquals(18f, (phoneFilled - phoneEmpty).value, 0.01f)

        // Wider phone grows taller monotonically.
        val widerPhoneFilled = memoryTimelineHeight(count = 1, stageWidth = 412.dp)
        assertTrue(widerPhoneFilled > phoneFilled)

        // Tablet/landscape at 448dp cap minus 6dp padding (442dp): keeps feathered cutoff, branchW = stageW - 6dp = 436dp.
        val cappedEmpty = memoryTimelineHeight(count = 0, stageWidth = 442.dp)
        val cappedFilled = memoryTimelineHeight(count = 2, stageWidth = 442.dp)
        val expectedCappedBranchH = 436f / branchAspect
        assertEquals(expectedCappedBranchH + 22f, cappedEmpty.value, 0.01f)
        assertEquals(expectedCappedBranchH + 40f, cappedFilled.value, 0.01f)

        // Narrow stage clamps branch width to 180dp minimum.
        val minBranchH = 180f / branchAspect
        assertEquals(minBranchH + 22f, memoryTimelineHeight(count = 0, stageWidth = 100.dp).value, 0.01f)
        assertEquals(minBranchH + 40f, memoryTimelineHeight(count = 1, stageWidth = 100.dp).value, 0.01f)
    }

    @Test
    fun `applyMemoryNightDim is identity in day mode and uniformly dims while preserving leaf age hierarchy`() {
        val freshGreen = Color(0xFF9BE063)
        val branchLeaf = Color(0xFF7EB458)
        val autumnDrawer = Color(0xFFAD7D50)

        assertEquals(freshGreen, freshGreen.applyMemoryNightDim(dark = false))
        assertEquals(branchLeaf, branchLeaf.applyMemoryNightDim(dark = false))
        assertEquals(autumnDrawer, autumnDrawer.applyMemoryNightDim(dark = false))
        assertNull(memoryNightArtworkFilter(dark = false))
        assertEquals(MemoryNightArtworkFilter, memoryNightArtworkFilter(dark = true))

        val dimWhite = Color.White.applyMemoryNightDim(dark = true)
        assertEquals(0.78f, dimWhite.red, 0.01f)
        assertEquals(0.76f, dimWhite.green, 0.01f)
        assertEquals(0.73f, dimWhite.blue, 0.01f)
        assertEquals(1f, dimWhite.alpha, 0.001f)

        val dimFresh = freshGreen.applyMemoryNightDim(dark = true)
        val dimBranch = branchLeaf.applyMemoryNightDim(dark = true)
        val dimAutumn = autumnDrawer.applyMemoryNightDim(dark = true)

        assertTrue(dimFresh.luminance() < freshGreen.luminance())
        assertTrue(dimBranch.luminance() < branchLeaf.luminance())
        assertTrue(dimAutumn.luminance() < autumnDrawer.luminance())
        assertTrue(
            "Night dimming must preserve leaf-age brightness hierarchy (fresh > branch > autumn)",
            dimFresh.luminance() > dimBranch.luminance() && dimBranch.luminance() > dimAutumn.luminance(),
        )
    }

    private fun assertRgbWithin(message: String, expectedHex: String, actual: Color, maxChannelDelta: Int) {
        val argb = actual.toArgb()
        assertEquals("$message must be opaque", 0xFF, argb ushr 24)
        val expectedRgb = expectedHex.removePrefix("#").toInt(16)
        val actualRgb = argb and 0x00FFFFFF
        val actualHex = String.format(Locale.ROOT, "#%06X", actualRgb)
        for (shift in intArrayOf(16, 8, 0)) {
            val e = (expectedRgb ushr shift) and 0xFF
            val a = (actualRgb ushr shift) and 0xFF
            assertTrue("$message expected=$expectedHex actual=$actualHex", abs(e - a) <= maxChannelDelta)
        }
    }
}
