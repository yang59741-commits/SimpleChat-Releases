package com.simplechat.benchmark

import android.os.SystemClock
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test

class ChatProfile {
    @get:Rule val rule = BaselineProfileRule()

    /** Cold startup profile for R8 DEX layout optimization (`src/main/baselineProfiles/startup-prof.txt`). */
    @Test fun generateStartup() {
        fixtureServer().use { server ->
            rule.collect(
                packageName = Target,
                maxIterations = 3,
                stableIterations = 2,
                includeInStartupProfile = true,
                filterPredicate = { !it.contains("Lcom/simplechat/app/benchmark/") },
            ) {
                seed(server.port)
                awaitChatReady()
                // Give ART ProfileSaver enough wall time after cold launch to record startup classes/methods.
                SystemClock.sleep(2_500L)
            }
        }
    }

    @Test fun generate() {
        fixtureServer().use { server ->
            rule.collect(
                packageName = Target,
                maxIterations = 3,
                stableIterations = 2,
                filterPredicate = { !it.contains("Lcom/simplechat/app/benchmark/") },
            ) {
                seed(server.port)
                openConversation()
                exerciseDiagramPreview()
                scrollConversation()
                toggleIme(cycles = 1, typeSample = true)
                exerciseInputPanels()
                stagePrompt(TextPrompt)
                sendAndAwait("TEXT_COMPLETE")
                stagePrompt(CodePrompt)
                sendAndAwait("CODE_COMPLETE")
                stagePrompt(MixedPrompt)
                sendAndAwait("MIXED_COMPLETE")
                visitTabsAndReturn(includeZineSubTab = true)
            }
        }
    }

    /** The seeded diagrams at messages 75 and 67 have identical content and viewport width. */
    private fun MacrobenchmarkScope.exerciseDiagramPreview() {
        val preview = By.desc("Diagram")
        val code = By.text("Code")
        val tail = By.textContains("Fixture tail")
        val x = device.displayWidth / 2
        val top = device.displayHeight * 4 / 10
        val bottom = device.displayHeight * 6 / 10
        fun awaitDiagram() {
            for (attempt in 0 until 16) {
                if (device.wait(Until.hasObject(preview), if (device.hasObject(code)) 4_000 else 250)) {
                    return
                }
                device.swipe(x, top, x, bottom, 80)
                device.waitForIdle()
            }
            error("The fixture diagram did not settle into a rasterized preview")
        }
        awaitDiagram()
        val earlier = By.textContains("Reading notes 69")
        for (attempt in 0 until 20) {
            if (device.hasObject(earlier)) break
            device.swipe(x, top, x, bottom, 80)
            device.waitForIdle()
        }
        check(device.hasObject(earlier)) { "Earlier fixture messages did not enter the viewport" }
        awaitDiagram()
        for (attempt in 0 until 24) {
            if (device.hasObject(tail)) return
            device.swipe(x, bottom, x, top, 20)
            device.waitForIdle()
        }
        error("The fixture tail did not return")
    }
}
