package com.simplechat.app.ui.guide

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import com.simplechat.app.settings.catalog.SettingsCatalogRegistry.Keys
import com.simplechat.app.ui.settings.SettingsPage
import com.simplechat.app.ui.settings.opensRewardSettings
import com.simplechat.app.ui.settings.settingsPage
import com.simplechat.app.ui.settings.tour
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TourHandoffTest {
    private fun player(page: SettingsPage) = TourPlayback(page.tour, replay = false, saved = 0)

    @Test
    fun actualSettingsPagesHaveDistinctChaptersAndNestedLinksReachTheRightPage() {
        val pages = SettingsPage.entries.filterNot { it == SettingsPage.MEMORY }
        assertEquals(pages.size, pages.map { it.tour }.distinct().size)
        for (page in pages) {
            val links = page.tour.steps.mapNotNull { it.link }
            for (link in links) {
                val destination = requireNotNull(link.settingsPage())
                assertTrue(destination != page)
                assertEquals(link.name, destination.tour.name)
            }
        }
        assertEquals(SettingsPage.API, TourLink.API.settingsPage())
        assertEquals(SettingsPage.API_KEYS, TourLink.KEYS.settingsPage())
        assertEquals(SettingsPage.API_MODELS, TourLink.MODELS.settingsPage())
    }

    @Test
    fun birthdayOpensItsOwnTourAndReturnsAfterTheEntry() {
        val parent = player(SettingsPage.ROOT)
        val start = parent.chapter.steps.indexOfFirst { it.target == GuideTarget.SettingsBirthday }
        assertTrue(start >= 0)
        parent.goTo(start)
        parent.followLink()
        val exit = requireNotNull(parent.exit)
        val destination = requireNotNull(exit.link?.settingsPage())
        assertEquals(SettingsPage.BIRTHDAY, destination)

        val birthday = player(destination)
        assertEquals(GuideTarget.BirthdayPick, birthday.step.target)
        birthday.next()
        assertEquals(GuideTarget.BirthdayPreview, birthday.step.target)
        birthday.next()
        assertEquals(TourCompleted, birthday.exit?.checkpoint)
        val resumed = TourPlayback(parent.chapter, replay = false, saved = exit.checkpoint)
        assertEquals(start + 1, resumed.index)
    }

    @Test
    fun rewardLinksBypassTheDailyPageButRemindersOpenIt() {
        assertTrue(opensRewardSettings(Keys.REWARD_WATERMARK))
        assertTrue(opensRewardSettings(Keys.REWARD_VISUAL_REFS_AND_PLACE))
        assertFalse(opensRewardSettings(Keys.MEDICATION_REMINDER_TIME))
        assertFalse(opensRewardSettings(null))
    }

    @Test
    fun nextPageWaitsForBothWindowFocusAndPreviousRelease() = runBlocking {
        val host = GuideHost()
        val api = player(SettingsPage.API)
        val keys = player(SettingsPage.API_KEYS)
        val focused = mutableStateOf(true)
        host.acquire(api) { focused.value }
        val incoming = launch(start = CoroutineStart.UNDISPATCHED) { host.acquire(keys) { focused.value } }
        assertFalse(incoming.isCompleted)
        assertSame(api, host.owner)
        focused.value = false
        host.release(api)
        Snapshot.sendApplyNotifications()
        kotlinx.coroutines.yield()
        assertNull(host.owner)
        focused.value = true
        Snapshot.sendApplyNotifications()
        withTimeout(2000) { incoming.join() }
        assertSame(keys, host.owner)
        host.release(api)
        assertSame(keys, host.owner)
        host.release(keys)
        assertNull(host.owner)
    }

    @Test
    fun disposedIntermediatePageCannotReappearAfterRapidNavigation() = runBlocking {
        val host = GuideHost()
        val root = player(SettingsPage.ROOT)
        val intermediate = player(SettingsPage.API)
        val models = player(SettingsPage.API_MODELS)
        host.acquire(root) { true }
        val leaving = launch(start = CoroutineStart.UNDISPATCHED) { host.acquire(intermediate) { true } }
        leaving.cancelAndJoin()
        host.release(root)
        Snapshot.sendApplyNotifications()
        withTimeout(2000) { host.acquire(models) { true } }
        assertSame(models, host.owner)
        host.release(models)
    }
}
