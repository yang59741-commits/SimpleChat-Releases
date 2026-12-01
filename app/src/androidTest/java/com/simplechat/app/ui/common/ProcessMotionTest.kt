package com.simplechat.app.ui.common

import android.content.Intent
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.runtime.SideEffect
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.MainActivity
import com.simplechat.app.ui.theme.SimpleChatTheme
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Test

class ProcessMotionTest {
    @Test fun systemScaleChangesReachExistingReaders() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(
            instrument.uiAutomation.executeShellCommand(command),
        ).bufferedReader().use { it.readText().trim() }
        val key = "global animator_duration_scale"
        val original = shell("settings get $key")
        val activity = instrument.startActivitySync(Intent(instrument.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val observed = AtomicReference<Boolean>()
        try {
            instrument.runOnMainSync {
                activity.setContent {
                    SimpleChatTheme {
                        val enabled = rememberMotionEnabled()
                        SideEffect { observed.set(enabled) }
                    }
                }
            }
            for (enabled in listOf(false, true, false)) {
                shell("settings put $key ${if (enabled) 1 else 0}")
                val start = SystemClock.uptimeMillis()
                while (observed.get() != enabled && SystemClock.uptimeMillis() - start < 3_000) {
                    instrument.waitForIdleSync()
                    SystemClock.sleep(20)
                }
                assertEquals(enabled, observed.get())
            }
        } finally {
            if (original == "null") shell("settings delete $key") else shell("settings put $key $original")
            instrument.runOnMainSync { activity.finish() }
        }
    }
}
