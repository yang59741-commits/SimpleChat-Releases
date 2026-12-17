package com.simplechat.app.ui.guide

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TourPlaybackTest {
    private fun TourChapter.positionOf(link: TourLink): Int =
        steps.indexOfFirst { it.link == link }.also {
            assertTrue("$name must offer $link", it >= 0)
        }

    @Test
    fun `an unfinished page resumes at the saved step and allows moving both ways`() {
        val chapter = TourChapter.ROOT
        val position = chapter.positionOf(TourLink.API)
        val tour = TourPlayback(chapter, replay = false, saved = position)
        assertEquals(TourLink.API, tour.step.link)
        tour.next()
        assertEquals(position + 1, tour.index)
        tour.back()
        assertEquals(position, tour.index)
        assertNull(tour.exit)
    }

    @Test
    fun `closing a page keeps it completed until explicitly replayed`() {
        val chapter = TourChapter.API
        val tour = TourPlayback(chapter, replay = false, saved = chapter.positionOf(TourLink.KEYS))
        tour.close()
        assertEquals(TourExit(TourCompleted, null), tour.exit)
        val saved = requireNotNull(tour.exit).checkpoint
        val completed = TourPlayback(chapter, replay = false, saved = saved)
        completed.next()
        completed.followLink()
        completed.back()
        assertEquals(TourCompleted, completed.index)
        assertNull(completed.exit)

        val replay = TourPlayback(chapter, replay = true, saved = saved)
        assertEquals(0, replay.index)
        replay.goTo(chapter.positionOf(TourLink.KEYS))
        replay.followLink()
        assertEquals(TourExit(TourCompleted, TourLink.KEYS), replay.exit)
    }

    @Test
    fun `core replay skips the greeting and back at its first step closes it`() {
        val core = TourChapter.CORE
        assertEquals(0, TourPlayback(core, replay = false, saved = 0).index)
        val replay = TourPlayback(core, replay = true, saved = core.steps.lastIndex)
        assertEquals(1, replay.index)
        replay.goTo(0)
        assertEquals(1, replay.index)
        replay.back()
        assertEquals(TourExit(TourCompleted, null), replay.exit)
    }

    @Test
    fun `returning from keys resumes api and then root after their respective links`() {
        val rootPosition = TourChapter.ROOT.positionOf(TourLink.API)
        val root = TourPlayback(TourChapter.ROOT, replay = false, saved = rootPosition)
        root.followLink()
        val rootExit = requireNotNull(root.exit)
        assertEquals(TourLink.API, rootExit.link)

        val apiPosition = TourChapter.API.positionOf(TourLink.KEYS)
        val api = TourPlayback(TourChapter.API, replay = false, saved = 0)
        api.goTo(apiPosition)
        api.followLink()
        val apiExit = requireNotNull(api.exit)
        assertEquals(TourLink.KEYS, apiExit.link)

        val keys = TourPlayback(TourChapter.KEYS, replay = false, saved = 0)
        keys.close()
        assertEquals(TourExit(TourCompleted, null), keys.exit)
        val resumedApi = TourPlayback(api.chapter, replay = false, saved = apiExit.checkpoint)
        val resumedRoot = TourPlayback(root.chapter, replay = false, saved = rootExit.checkpoint)
        assertEquals(apiPosition + 1, resumedApi.index)
        assertEquals(rootPosition + 1, resumedRoot.index)
    }

    @Test
    fun `last step completes the page and only an explicit tap follows its link`() {
        val chapter = TourChapter.QUICK
        val tour = TourPlayback(chapter, replay = false, saved = chapter.steps.lastIndex)
        tour.next()
        assertEquals(TourExit(TourCompleted, null), tour.exit)
        val linked = TourPlayback(chapter, replay = false, saved = chapter.steps.lastIndex)
        linked.followLink()
        assertEquals(TourExit(TourCompleted, TourLink.API), linked.exit)
    }

    @Test
    fun `leaving core via an early link completes the opening tour`() {
        val core = TourChapter.CORE
        val tour = TourPlayback(core, replay = false, saved = core.positionOf(TourLink.MORE))
        tour.followLink()
        assertEquals(TourExit(TourCompleted, TourLink.MORE), tour.exit)
    }

    @Test
    fun `repeated taps during exit cannot change the step or replace the first request`() {
        val chapter = TourChapter.ROOT
        val position = chapter.positionOf(TourLink.API)
        val tour = TourPlayback(chapter, replay = false, saved = position)
        tour.followLink()
        tour.followLink()
        tour.next()
        assertEquals(position, tour.index)
        tour.back()
        tour.close()
        assertEquals(position, tour.index)
        assertEquals(TourExit(position + 1, TourLink.API), tour.exit)

        val closed = TourPlayback(chapter, replay = false, saved = position)
        closed.close()
        closed.followLink()
        assertEquals(TourExit(TourCompleted, null), closed.exit)
    }

    @Test
    fun `invalid saved positions restart while invalid jumps and absent links do nothing`() {
        val chapter = TourChapter.ROOT
        for (invalid in listOf(-2, chapter.steps.size)) {
            val tour = TourPlayback(chapter, replay = false, saved = invalid)
            assertEquals(0, tour.index)
            tour.followLink()
            tour.next()
            tour.goTo(invalid)
            assertEquals(1, tour.index)
            assertNull(tour.exit)
        }
    }

    @Test
    fun `every step has two action images unique across all chapters`() {
        val used = mutableSetOf<Int>()
        for (chapter in TourChapter.entries) {
            chapter.steps.forEachIndexed { index, step ->
                for (image in listOf(step.start, step.finish)) {
                    assertTrue("Missing image at $chapter step $index", image != 0)
                    assertTrue("Reused image at $chapter step $index", used.add(image))
                }
            }
        }
    }
}
