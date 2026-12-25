package com.simplechat.app.zine

import com.simplechat.app.R
import com.simplechat.app.media.MediaConfig
import com.simplechat.app.media.MonetwlCoverConfig
import com.simplechat.app.media.MonetwlCoverRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZineCoverModelDraftTest {
    private val route = MonetwlCoverRoute("cat", "猫猫站", "https://cat.example.test/v1")
    private val saved = MonetwlCoverConfig("sk-old-1111", MonetwlCoverConfig.DEFAULT_MODEL, route.profileId, route.baseUrl)
    private val ark = MediaConfig(imageApiKey = "ark-test")

    @Test
    fun journalCanOnlyFetchModelsFromTheBoundSiteWhileServicesCanManageAllSites() {
        val alternatives = listOf(
            route.copy(profileId = "other"),
            route.copy(baseUrl = "https://changed.example.test/v1"),
        )
        val routes = alternatives + route
        assertTrue(routes.coverModelRoutes(null, manageConnections = false).isEmpty())
        assertTrue(alternatives.coverModelRoutes(saved, manageConnections = false).isEmpty())
        assertEquals(listOf(route), routes.coverModelRoutes(saved, manageConnections = false))
        assertEquals(routes, routes.coverModelRoutes(null, manageConnections = true))
        assertEquals(routes, routes.coverModelRoutes(saved, manageConnections = true))
    }

    @Test
    fun soleReplacementCanBeSelectedWithoutInheritingSavedKey() {
        for (replacement in listOf(
            route.copy(baseUrl = "https://new.example.test/v1"),
            route.copy(profileId = "another"),
        )) {
            val routes = listOf(replacement)
            val pending = CoverConnectionDraft(routes, saved, null, "")
            assertTrue(pending.showRoutePicker)
            assertFalse(pending.changed)
            assertNull(pending.maskedKey)

            val selected = CoverConnectionDraft(routes, saved, replacement, "")
            assertFalse(selected.showRoutePicker)
            assertFalse(selected.sameRoute)
            assertEquals("", selected.key)
            assertNull(selected.maskedKey)
            assertTrue(selected.changed)
        }
    }

    @Test
    fun keySummaryTracksEffectiveKeyAndUnsavedChanges() {
        val other = route.copy(profileId = "second", baseUrl = "https://second.example.test/v1")
        val routes = listOf(route, other)
        val unchanged = CoverConnectionDraft(routes, saved, route, "   ")
        assertTrue(unchanged.showRoutePicker)
        assertEquals(saved.apiKey, unchanged.key)
        assertEquals("sk-o••••1111", unchanged.maskedKey)
        assertFalse(unchanged.changed)

        val updated = CoverConnectionDraft(routes, saved, route, "  sk-new-2222  ")
        assertEquals("sk-new-2222", updated.key)
        assertEquals("sk-n••••2222", updated.maskedKey)
        assertTrue(updated.changed)

        val switched = CoverConnectionDraft(routes, saved, other, saved.apiKey)
        assertTrue(switched.changed)
        assertNull(CoverConnectionDraft(routes, saved, route, "invalid").maskedKey)
    }

    @Test
    fun firstModelWithArkNeedsExplicitFallback() {
        val initial = CoverChannelSelection(ark, modelReady = false, hasSavedRoute = false, remove = false, seedreamChoice = null)
        assertEquals(R.string.zine_cover_save_off, initial.summaryRes)

        val ready = CoverChannelSelection(ark, modelReady = true, hasSavedRoute = false, remove = false, seedreamChoice = null)
        assertFalse(ready.useSeedream)
        assertTrue(ready.hasPrimary)
        assertEquals(R.string.zine_cover_save_monetwl, ready.summaryRes)

        val disabled = CoverChannelSelection(ark, modelReady = true, hasSavedRoute = false, remove = false, seedreamChoice = false)
        assertFalse(disabled.useSeedream)
        assertEquals(R.string.zine_cover_save_monetwl, disabled.summaryRes)
    }

    @Test
    fun missingArkAccountDoesNotCountAsAnAvailableFallback() {
        val fresh = CoverChannelSelection(MediaConfig(), modelReady = true, hasSavedRoute = false, remove = false, seedreamChoice = null)
        assertFalse(fresh.useSeedream)
        assertEquals(R.string.zine_cover_save_monetwl, fresh.summaryRes)

        val legacy = CoverChannelSelection(
            MediaConfig(monetwlCover = saved), modelReady = false, hasSavedRoute = true, remove = false, seedreamChoice = null,
        )
        assertEquals(R.string.zine_cover_save_monetwl, legacy.summaryRes)
        val pending = CoverChannelSelection(MediaConfig(), modelReady = false, hasSavedRoute = false, remove = false, seedreamChoice = true)
        assertEquals(R.string.zine_cover_save_seedream_pending, pending.summaryRes)
    }

    @Test
    fun removedMissingOrUnsupportedPrimaryLeavesOnlyArk() {
        val both = ark.copy(monetwlCover = saved, seedreamMagazineCover = true)
        val removed = CoverChannelSelection(both, modelReady = true, hasSavedRoute = true, remove = true, seedreamChoice = null)
        val missing = CoverChannelSelection(both, modelReady = false, hasSavedRoute = false, remove = false, seedreamChoice = null)
        val unsupported = CoverChannelSelection(
            both.copy(monetwlCover = saved.copy(model = "retired")),
            modelReady = false, hasSavedRoute = true, remove = false, seedreamChoice = null,
        )
        for (selection in listOf(removed, missing, unsupported)) {
            assertFalse(selection.hasPrimary)
            assertEquals(R.string.zine_cover_save_seedream, selection.summaryRes)
        }
        val off = CoverChannelSelection(both, modelReady = false, hasSavedRoute = true, remove = true, seedreamChoice = false)
        assertEquals(R.string.zine_cover_save_off, off.summaryRes)
    }
}
