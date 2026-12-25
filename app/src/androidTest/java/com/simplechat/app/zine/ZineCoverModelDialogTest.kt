package com.simplechat.app.zine

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.MainActivity
import com.simplechat.app.R
import com.simplechat.app.media.MediaConfig
import com.simplechat.app.media.MonetwlCoverConfig
import com.simplechat.app.media.MonetwlCoverRoute
import com.simplechat.app.ui.theme.SimpleChatTheme
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZineCoverModelDialogTest {
    private val device = InstrumentationRegistry.getInstrumentation()
    private val original = MonetwlCoverRoute("a", "Monetwl A", "https://a.example.test/v1")
    private val replacement = MonetwlCoverRoute("b", "Monetwl B", "https://b.example.test/v1")
    private val saved = MonetwlCoverConfig("sk-old-1111", MonetwlCoverConfig.DEFAULT_MODEL, original.profileId, original.baseUrl)
    private val configured = MediaConfig(monetwlCover = saved, seedreamMagazineCover = false)
    private val requests = LinkedBlockingQueue<Pair<String, String>>()
    private val saves = LinkedBlockingQueue<Pair<MonetwlCoverConfig?, Boolean>>()
    private lateinit var activity: MainActivity

    @Test fun soleReplacementRequiresSelectionAndItsOwnKey() {
        val moved = original.copy(baseUrl = replacement.baseUrl)
        withDialog(configured, listOf(moved)) {
            click(moved.name)
            await("empty key field") { find { it.isEditable } }
            val fetchLabel = text(R.string.zine_cover_model_fetch)
            await(fetchLabel) { label(fetchLabel) }
            assertFalse(button(fetchLabel)?.isEnabled == true)
            enterKey()
            fetch(moved)
            saveAndCheck(moved, useSeedream = false)
        }
    }

    @Test fun collapsedConnectionMatchesTheRequestAndSave() {
        withDialog(configured, listOf(original, replacement)) {
            click(text(R.string.action_edit))
            click(replacement.name)
            await("route changed") { label(text(R.string.zine_cover_status_unsaved)) }
            enterKey()
            click(text(R.string.zine_cover_action_collapse))
            // The route picker remains in the accessibility tree during its exit animation.
            await("collapsed connection") {
                label("sk-n••••2222")?.takeIf { label(original.name) == null && find { it.isEditable } == null }
            }
            await("draft route") { label(replacement.name) }
            await("unsaved status") { label(text(R.string.zine_cover_status_unsaved)) }
            assertNull(label("sk-o••••1111"))
            fetch(replacement)
            saveAndCheck(replacement, useSeedream = false)
        }
    }

    @Test fun paidFallbackIsVisibleBesideSaveWithoutScrollingPastTheModels() {
        withDialog(MediaConfig(imageApiKey = "ark-test", seedreamMagazineCover = true), listOf(original)) {
            enterKey()
            fetch(original)
            val summary = await("paid fallback notice") { label(text(R.string.zine_cover_save_both)) }
            assertFalse(generateSequence(summary) { it.parent }.any { it.isScrollable })
            saveAndCheck(original, useSeedream = true)
        }
    }

    @Test fun weeklySettingsChangeOnlyTheModelOnTheSavedConnection() {
        val alternative = "gpt-image-2-official"
        withDialog(configured, listOf(original), manageConnections = false, catalog = listOf(saved.model, alternative)) {
            await("bound route") { label(original.name) }
            assertNull(find { it.isEditable })
            assertNull(button(text(R.string.action_edit)))
            assertNull(button(text(R.string.zine_cover_action_remove)))
            click(text(R.string.zine_cover_model_fetch))
            assertEquals(original.baseUrl to saved.apiKey, requests.poll(5, TimeUnit.SECONDS))
            await("two supported models") { label(activity.getString(R.string.zine_cover_models_loaded, 2)) }
            assertFalse(button(text(R.string.action_save))?.isEnabled == true)
            click(formatCoverModelLabel(alternative).title)
            click(text(R.string.action_save))
            assertEquals(saved.copy(model = alternative) to false, saves.poll(5, TimeUnit.SECONDS))
        }
    }

    private fun withDialog(
        config: MediaConfig,
        routes: List<MonetwlCoverRoute>,
        manageConnections: Boolean = true,
        catalog: List<String>? = null,
        check: () -> Unit,
    ) {
        activity = device.startActivitySync(
            Intent(device.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val models = buildList {
            for (version in listOf("2.6", "2.5")) for (variant in listOf("sunburst", "flare")) {
                for (host in listOf("official", "azure")) add("gpt-image-$version-$variant-$host")
            }
            add("gpt-image-2-official")
            add("unrelated-chat-model")
            add(MonetwlCoverConfig.DEFAULT_MODEL)
        }
        try {
            device.runOnMainSync {
                activity.setContent {
                    SimpleChatTheme {
                        CoverModelDialog(
                            config = config,
                            manageConnections = manageConnections,
                            routes = routes,
                            savedRoute = routes.firstOrNull { it.matchesCover(config.monetwlCover) },
                            fetchModels = { url, key ->
                                requests.add(url to key)
                                Result.success(catalog ?: models)
                            },
                            saveCover = { cover, seedream -> saves.add(cover to seedream) },
                            onDismiss = {},
                        )
                    }
                }
            }
            await("cover settings") { label(text(R.string.zine_cover_model_title)) }
            check()
        } finally {
            device.runOnMainSync { activity.finish() }
        }
    }

    private fun enterKey() {
        val editor = await("key field") { find { it.isEditable && it.isEnabled } }
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "sk-new-2222")
        }
        assertTrue(editor.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
    }

    private fun fetch(route: MonetwlCoverRoute) {
        click(text(R.string.zine_cover_model_fetch))
        assertEquals(route.baseUrl to "sk-new-2222", requests.poll(5, TimeUnit.SECONDS))
        await("count only distinct supported cover models") {
            label(activity.getString(R.string.zine_cover_models_loaded, 9))
        }
    }

    private fun saveAndCheck(route: MonetwlCoverRoute, useSeedream: Boolean) {
        click(text(R.string.action_save))
        val expected = saved.copy(apiKey = "sk-new-2222", profileId = route.profileId, baseUrl = route.baseUrl)
        assertEquals(expected to useSeedream, saves.poll(5, TimeUnit.SECONDS))
    }

    private fun text(id: Int) = activity.getString(id)

    private fun label(value: String) = find { it.text?.toString() == value }

    private fun button(value: String) = generateSequence(label(value)) { it.parent }.firstOrNull { it.isClickable }

    private fun click(value: String) {
        val button = await(value) { button(value)?.takeIf { it.isEnabled } }
        assertTrue("Cannot click $value", button.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    private fun find(matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        fun visit(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.isVisibleToUser && matches(node)) return node
            for (index in 0 until node.childCount) node.getChild(index)?.let(::visit)?.let { return it }
            return null
        }
        return device.uiAutomation.rootInActiveWindow?.let(::visit)
    }

    private fun await(label: String, query: () -> AccessibilityNodeInfo?): AccessibilityNodeInfo {
        val deadline = SystemClock.uptimeMillis() + 5_000
        do {
            device.waitForIdleSync()
            query()?.let { return it }
            SystemClock.sleep(25)
        } while (SystemClock.uptimeMillis() < deadline)
        throw AssertionError("Timed out waiting for $label")
    }
}
