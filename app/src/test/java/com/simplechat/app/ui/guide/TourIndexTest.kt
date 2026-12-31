package com.simplechat.app.ui.guide

import com.simplechat.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TourIndexTest {
    private val words = mapOf(
        R.string.tour_chapter_navigation to "Navigation",
        R.string.tour_text_tools to "Swipe left for branches",
        R.string.tour_text_trip_tree to "Adventure paths",
        R.string.tour_title_private_flame to "三击火苗",
        R.string.tour_text_private_flame to "打卡保护",
    )

    private fun results(query: String = "", filter: TourFilter = TourFilter.ALL, protect: Boolean = false) =
        tourResults(query, filter, protect) { words[it].orEmpty() }.values.flatten()

    @Test
    fun everyChapterHasOneHomeAndEveryStepCanBeOpened() {
        val all = results()
        assertEquals(TourChapter.entries.size, all.size)
        assertEquals(TourChapter.entries.toSet(), all.map { it.chapter }.toSet())
        assertEquals(updatedTours, results(filter = TourFilter.UPDATED).map { it.chapter }.toSet())
        assertTrue(results(filter = TourFilter.GESTURES).all { it.position in it.chapter.steps.indices })
        val gestures = results("  NAVIGATION swipe   ", TourFilter.GESTURES).single()
        assertEquals(TourChapter.NAVIGATION, gestures.chapter)
        assertEquals(R.string.tour_text_tools, gestures.chapter.steps[gestures.position].body)
        assertEquals(TourChapter.STORY, results("adventure paths", TourFilter.UPDATED).single().chapter)
    }

    @Test
    fun protectedSearchAndDirectoryDoNotRevealTheHiddenGesture() {
        assertEquals(TourChapter.SHORTCUTS, results("三击火苗").single().chapter)
        for (filter in TourFilter.entries) {
            assertTrue(results("三击", filter, protect = true).isEmpty())
            assertTrue(results("打卡保护", filter, protect = true).isEmpty())
            assertFalse(results(filter = filter, protect = true).any { "三击" in it.detail || "三击" in it.heading })
        }
        val checkIn = TourChapter.PLACES.steps.single { it.target == GuideTarget.CheckIn }
        assertEquals(R.string.guide_private_check_body, checkIn.visibleBody(true))
    }

    @Test
    fun setupReturnsToFirstMessageAndManualPreviewDoesNotNavigate() {
        val core = TourChapter.CORE
        assertTrue(core.steps.size in 6..8)
        val connect = core.steps.indexOfFirst { it.link == TourLink.QUICK }
        val intro = TourPlayback(core, replay = false, saved = connect)
        intro.followLink()
        val afterSetup = TourPlayback(core, replay = false, saved = requireNotNull(intro.exit).checkpoint)
        assertEquals(GuideTarget.Composer, afterSetup.step.target)
        val preview = TourPlayback(core, replay = true, saved = 0, preview = true)
        preview.goTo(connect)
        preview.followLink()
        assertNull(preview.exit)
        assertEquals(connect, preview.index)
        assertEquals(0, preview.first)
    }

    @Test
    fun openingBrainMapFinishesTheLibraryWithoutStackingTheNextTip() {
        val library = TourChapter.LIBRARY
        val step = library.steps.indexOfFirst { it.link == TourLink.BRAIN }
        val player = TourPlayback(library, replay = false, saved = step)
        player.followLink()
        assertEquals(TourExit(TourCompleted, TourLink.BRAIN), player.exit)
    }
}
