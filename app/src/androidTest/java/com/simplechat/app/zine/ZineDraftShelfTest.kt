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
            val automatic = english.getString(R.string.zine_empty_desc, settings.value.deliveryTime)
            val scheduleTag = english.getString(R.string.zine_empty_tag_sunday, settings.value.deliveryTime)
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

        val activity = instrument.startActivitySync(
            Intent(target, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val localized = LocaleHelper.localizedContext(activity)
        fun text(id: Int, vararg args: Any) = localized.getString(id, *args)
        fun label(value: String) = awaitVisible(value) {
            it.text?.toString() == value || it.contentDescription?.toString() == value
        }
        fun dismissWithBack() = instrument.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        fun awaitConfirm() {
            label(text(R.string.zine_generate_confirm_title))
            label(text(R.string.zine_generate_confirm_message))
        }
        val generate = text(R.string.zine_generate_now)
        val settingsTitle = text(R.string.zine_settings_title)
        val weekId = ZineCompiler.weekWindow(LocalDate.now()).id
        val started = System.currentTimeMillis()
        try {
            tap(label(text(R.string.tab_memory)))
            tap(label(text(R.string.memory_seg_zine, 0)))
            label(text(R.string.zine_empty_title))
            tap(awaitVisible(settingsTitle) { it.contentDescription?.toString() == settingsTitle })
            awaitVisible(settingsTitle) { it.text?.toString() == settingsTitle }
            dismissWithBack()
            label(text(R.string.zine_empty_title))
            if (findVisible { it.text?.toString() == generate } == null) {
                val scrollDown = AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id
                findVisible { node -> node.actionList.any { it.id == scrollDown } }?.performAction(scrollDown)
            }
            label(generate)
            assertNull(findVisible { it.text?.toString() in setOf("周刊设置", "Zine settings") })

            for (useBack in listOf(false, true)) {
                tap(label(generate))
                awaitConfirm()
                assertEquals(ZineGenStage.IDLE, generator.progress.value.stage)
                assertTrue(store.read().issues.isEmpty())
                if (useBack) dismissWithBack() else tap(label(text(R.string.action_cancel)))
                label(generate)
                assertEquals(ZineGenStage.IDLE, generator.progress.value.stage)
                assertTrue(store.read().issues.isEmpty())
            }

            tap(label(generate))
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
            awaitConfirm()
            tap(label(text(R.string.action_cancel)))
            label(bind)
            assertEquals(generated, store.read().issues.single())
        } finally {
            instrument.runOnMainSync { activity.finish() }
            // Also remove our result if a UI assertion failed while local binding was finishing.
            if (generator.progress.value.isRunning) runBlocking {
                withTimeout(15_000L) { generator.progress.first { !it.isRunning } }
            }
            val owned = store.read().issues.singleOrNull { it.id == weekId && !it.autoBound && it.createdAt >= started }
            if (owned != null && generator.progress.value.resultIssueId == owned.id) {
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
