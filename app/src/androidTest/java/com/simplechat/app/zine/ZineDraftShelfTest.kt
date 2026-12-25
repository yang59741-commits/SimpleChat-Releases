package com.simplechat.app.zine

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.App
import com.simplechat.app.BuildConfig
import com.simplechat.app.MainActivity
import com.simplechat.app.R
import com.simplechat.app.data.LocaleHelper
import com.simplechat.app.ui.guide.TourCompleted
import com.simplechat.app.db.ZineMessageRow
import com.simplechat.app.medication.MedicationRecord
import com.simplechat.app.medication.MedicationState
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.ui.theme.SimpleChatTheme
import com.simplechat.app.ui.theme.ThemeMode
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class ZineDraftShelfTest {
    private val instrument = InstrumentationRegistry.getInstrumentation()

    @Test
    fun manualShelfShowsEnglishDayAndActivitiesAfterTappingItsStamp() {
        val activity = instrument.startActivitySync(
            Intent(instrument.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        try {
            val today = LocalDate.of(2026, 12, 3)
            val settings = mutableStateOf(ZineSettings(autoBind = false))
            val noon = today.atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
            val progress = ZineCompiler.draftProgress(
                today = today,
                messages = listOf(ZineMessageRow("m1", "c1", "user", "Example turn", null, noon)),
                memoryState = MemoryState(),
                medicationState = MedicationState(records = mapOf(today to MedicationRecord(noon, "fixture.webp"))),
                zone = ZoneOffset.UTC,
            )
            val config = Configuration(activity.resources.configuration).apply { setLocale(Locale.US) }
            val english = activity.createConfigurationContext(config)
            instrument.runOnMainSync {
                activity.setContent {
                    CompositionLocalProvider(
                        LocalConfiguration provides config,
                        LocalContext provides english,
                        LocalResources provides english.resources,
                    ) {
                        SimpleChatTheme(themeMode = ThemeMode.LIGHT) {
                            Box(Modifier.statusBarsPadding().width(280.dp)) {
                                ZineShelfContent(
                                    zineState = ZineState(settings = settings.value),
                                    draftProgress = progress,
                                    memoryCount = 0,
                                    onOpenIssue = {}, onOpenGenerate = {},
                                )
                            }
                        }
                    }
                }
            }

            val manual = english.getString(R.string.zine_empty_desc_manual)
            awaitVisible(manual) { it.text?.toString() == manual }
            val schedule = english.getString(R.string.zine_delivery_sun_time_short, settings.value.deliveryTime)
            val automatic = english.getString(R.string.zine_empty_desc_schedule, schedule)
            val scheduleTag = english.getString(R.string.zine_empty_tag_schedule, schedule)
            assertNull(findVisible { it.text?.toString() == automatic })
            assertNull(findVisible { it.text?.toString() == scheduleTag })
            val detail = "Chatted · Checked in"
            assertNull(findVisible { it.text?.toString() == detail })
            val dateLabel = "Thu 12.03"
            val day = awaitVisible(dateLabel) { it.contentDescription?.contains(dateLabel) == true }
            tap(day)
            awaitVisible(dateLabel) { it.text?.toString() == dateLabel }
            awaitVisible(detail) { it.text?.toString() == detail }

            instrument.runOnMainSync { settings.value = settings.value.copy(autoBind = true) }
            awaitVisible(automatic) { it.text?.toString() == automatic }
            awaitVisible(scheduleTag) { it.text?.toString() == scheduleTag }
            assertNull(findVisible { it.text?.toString() == manual })
        } finally {
            instrument.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun manualGenerationConfirmsFromBothShelvesAndBindsOneLocalIssue() {
        val target = instrument.targetContext
        assumeTrue("Requires the isolated debug emulator", BuildConfig.DEBUG &&
            target.packageName == "com.simplechat.app.publicedition.debug" && Build.HARDWARE in setOf("goldfish", "ranchu"))
        val container = (target.applicationContext as App).container
        val store = container.zineStore
        val generator = container.zineGenerator
        assumeTrue("Requires an empty shelf and idle generator",
            store.read().issues.isEmpty() && generator.progress.value.stage == ZineGenStage.IDLE)
        assumeTrue("Requires an unconfigured local-only fixture", runBlocking {
            val settings = container.settingsStore.flow.first()
            !settings.hasKey && settings.providerId != ProviderKind.OPENCODE_GO.name &&
                container.mediaConfigStore.flow.first().imageApiKey.isBlank()
        })
        assumeTrue("Requires empty local source data", runBlocking {
            val noMessages = container.database.openHelper.readableDatabase
                .query("SELECT EXISTS(SELECT 1 FROM messages)").use { it.moveToFirst() && it.getInt(0) == 0 }
            noMessages && container.memoryStore.read().entries.isEmpty() &&
                container.medicationStore.read().records.isEmpty() && container.rewardStore.read().images.isEmpty()
        })

        // The shelf is behind the first-run and page tours on a fresh public-edition install.
        val prefs = target.journalPrefs()
        val old = prefs.all
        val pages = listOf("tour.page.LIBRARY", "tour.page.ZINE")
        prefs.edit().apply {
            putBoolean("met", true)
            pages.forEach { putInt(it, TourCompleted) }
        }.apply()
        try {
            checkManualShelfFlow(store, generator)
        } finally {
            prefs.edit().apply {
                if ("met" in old) putBoolean("met", old["met"] as Boolean) else remove("met")
                pages.forEach { if (it in old) putInt(it, old[it] as Int) else remove(it) }
            }.apply()
        }
    }

    private fun checkManualShelfFlow(store: ZineStore, generator: ZineGenerator) {
        val activity = instrument.startActivitySync(
            Intent(instrument.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val localized = LocaleHelper.localizedContext(activity)
        fun text(id: Int, vararg args: Any) = localized.getString(id, *args)
        fun AccessibilityNodeInfo.hasLabel(value: String) =
            text?.toString() == value || contentDescription?.toString() == value
        fun label(value: String) = awaitVisible(value) { it.hasLabel(value) }
        fun scrollToShelfLabel(value: String): AccessibilityNodeInfo {
            if (findVisible { it.hasLabel(value) } == null) {
                val scrollDown = AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id
                findVisible { node -> node.actionList.any { it.id == scrollDown } }?.performAction(scrollDown)
            }
            return label(value)
        }
        fun dismissWithBack() {
            // The underlying screen can appear in the accessibility tree before the dialog releases focus.
            instrument.uiAutomation.waitForIdle(100, 5_000)
            instrument.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        }
        fun awaitConfirm() {
            label(text(R.string.zine_generate_confirm_title))
            label(text(R.string.zine_generate_confirm_message) + "\n\n" + text(R.string.zine_sticky_manual_notice))
        }
        val generate = text(R.string.zine_generate_now)
        val settingsTitle = text(R.string.zine_settings_title)
        val sample = text(R.string.journal_sample)
        val preview = text(R.string.journal_preview)
        val weekId = ZineCompiler.weekWindow(LocalDate.now()).id
        val started = System.currentTimeMillis()
        try {
            tap(label(text(R.string.tab_memory)))
            tap(label(text(R.string.memory_seg_zine, 0)))
            label(text(R.string.zine_empty_title))
            tap(awaitVisible(settingsTitle) { it.contentDescription?.toString() == settingsTitle })
            awaitVisible(settingsTitle) { it.text?.toString() == settingsTitle }
            tap(label(sample))
            label(text(R.string.sample_zine_label))
            dismissWithBack()
            awaitVisible(settingsTitle) { it.text?.toString() == settingsTitle }
            dismissWithBack()
            val titleBounds = Rect().also(label(text(R.string.zine_empty_title))::getBoundsInScreen)
            // Center the whole button, including the book icon to the left of its label.
            val sampleButton = generateSequence(scrollToShelfLabel(sample)) { it.parent }.first { it.isClickable }
            val sampleBounds = Rect().also(sampleButton::getBoundsInScreen)
            val generateBounds = Rect().also(label(generate)::getBoundsInScreen)
            assertEquals(titleBounds.exactCenterX(), sampleBounds.exactCenterX(), 1f)
            assertTrue(sampleBounds.top >= generateBounds.bottom)
            tap(sampleButton)
            label(text(R.string.sample_zine_label))
            dismissWithBack()
            label(preview)
            label(generate)
            assertNull(findVisible { it.text?.toString() in setOf("周刊设置", "Zine settings") })

            for (useBack in listOf(false, true)) {
                tap(label(generate))
                tap(label(text(R.string.zine_gen_start_btn)))
                awaitConfirm()
                assertEquals(ZineGenStage.IDLE, generator.progress.value.stage)
                assertTrue(store.read().issues.isEmpty())
                if (useBack) dismissWithBack() else tap(label(text(R.string.action_cancel)))
                label(text(R.string.zine_gen_start_btn))
                dismissWithBack()
                label(generate)
                assertEquals(ZineGenStage.IDLE, generator.progress.value.stage)
                assertTrue(store.read().issues.isEmpty())
            }

            tap(label(generate))
            tap(label(text(R.string.zine_gen_start_btn)))
            awaitConfirm()
            tap(label(text(R.string.zine_generate_confirm_start)))
            label(text(R.string.zine_gen_title))
            val finished = runBlocking {
                withTimeout(15_000L) {
                    generator.progress.first { it.stage == ZineGenStage.DONE || it.stage == ZineGenStage.ERROR }
                }
            }
            assertEquals(ZineGenStage.DONE, finished.stage)
            assertEquals(weekId, finished.resultIssueId)
            assertEquals(text(R.string.zine_model_local_fallback), finished.usedModelLabel)
            val generated = store.read().issues.single()
            assertEquals(weekId, generated.id)
            dismissWithBack()
            val bind = text(R.string.zine_bind_this_week)
            tap(label(bind))
            tap(label(text(R.string.zine_gen_start_btn)))
            awaitConfirm()
            tap(label(text(R.string.action_cancel)))
            label(text(R.string.zine_gen_start_btn))
            dismissWithBack()
            label(bind)
            assertEquals(generated, store.read().issues.single())
            scrollToShelfLabel(preview)
            assertNull(findVisible { it.hasLabel(sample) })
        } finally {
            instrument.runOnMainSync { activity.finish() }
            // Also remove our result if a UI assertion failed while local binding was finishing.
            if (generator.progress.value.isRunning) runBlocking {
                withTimeout(15_000L) { generator.progress.first { !it.isRunning } }
            }
            val owned = store.read().issues.singleOrNull { it.id == weekId && !it.autoBound && it.createdAt >= started }
            if (owned != null) {
                store.deleteIssue(owned.id)
                generator.resetProgress()
            }
        }
    }

    private fun tap(node: AccessibilityNodeInfo) {
        val bounds = Rect().also(node::getBoundsInScreen)
        assertTrue("Control has no tappable area: $bounds", !bounds.isEmpty)
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, bounds.exactCenterX(), bounds.exactCenterY(), 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try { instrument.sendPointerSync(event) } finally { event.recycle() }
        }
    }

    private fun findVisible(matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        fun visit(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.isVisibleToUser && matches(node)) return node
            for (i in 0 until node.childCount) visit(node.getChild(i))?.let { return it }
            return null
        }
        return visit(instrument.uiAutomation.rootInActiveWindow)
    }

    private fun awaitVisible(label: String, matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
        val deadline = SystemClock.uptimeMillis() + 5_000
        do {
            instrument.waitForIdleSync()
            findVisible(matches)?.let { return it }
            SystemClock.sleep(25L)
        } while (SystemClock.uptimeMillis() < deadline)
        throw AssertionError("Shelf did not show $label")
    }
}
