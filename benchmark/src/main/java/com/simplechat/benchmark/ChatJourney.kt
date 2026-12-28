package com.simplechat.benchmark

import android.content.ComponentName
import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.json.JSONObject

internal const val Target = "com.simplechat.app.publicedition.benchmark"
internal const val TextPrompt = "PERF_TEXT"
internal const val MixedPrompt = "PERF_MIXED"
internal const val CodePrompt = "PERF_CODE"
private const val Timeout = 30_000L

internal fun fixtureServer() = MockWebServer().apply {
    val prose = (1..40).joinToString("\n\n") { i ->
        "第 ${i} 段。" + "晚风掠过书页，我们沿河岸慢慢走回家。".repeat(5)
    }
    val code = "```kotlin\n" + (1..200).joinToString("\n") { "val line$it = $it" } + "\n```"
    val mixed = (1..10).joinToString("\n\n") { i ->
        "## Section $i\n\n" + "**Layout** with `inline code` and a longer paragraph. ".repeat(6) +
            "\n\n| Item | Value | Notes |\n| --- | ---: | --- |\n" +
            (1..6).joinToString("\n") { "| Row $it | ${i * it} | **Measured** value |" } +
            "\n\n```kotlin\nval results = (1..$i).map { it * it }\n```"
    }
    fun stream(content: String, marker: String): MockResponse {
        val body = buildString {
            (content + "\n\n" + marker).chunked(6).forEach { chunk ->
                append("data: {\"choices\":[{\"delta\":{\"content\":")
                append(JSONObject.quote(chunk))
                append("}}]}\n\n")
            }
            append("data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")
        }
        return MockResponse.Builder().addHeader("Content-Type", "text/event-stream")
            .body(body).throttleBody(160, 16, TimeUnit.MILLISECONDS).build()
    }
    dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            if (request.url.encodedPath.endsWith("/models")) {
                return MockResponse.Builder().body("""{"data":[{"id":"fixture"}]}""").build()
            }
            val body = request.body?.utf8()?.let(::JSONObject)
            val messages = body?.optJSONArray("messages")
            val last = messages?.let { it.optJSONObject(it.length() - 1)?.optString("content") }.orEmpty()
            return when {
                body?.optBoolean("stream") != true -> MockResponse.Builder().body(
                    """{"choices":[{"message":{"role":"assistant","content":"Fixture"}}]}"""
                ).build()
                last.contains(MixedPrompt) -> stream(mixed, "MIXED_COMPLETE")
                last.contains(CodePrompt) -> stream(code, "CODE_COMPLETE")
                last.contains(TextPrompt) -> stream(prose, "TEXT_COMPLETE")
                else -> MockResponse.Builder().code(400).body("Unexpected fixture request").build()
            }
        }
    }
    start(InetAddress.getByName("127.0.0.1"), 0)
}

private fun UiDevice.requireObject(selector: BySelector, timeout: Long = Timeout) =
    checkNotNull(wait(Until.findObject(selector), timeout)) { "Missing benchmark UI: $selector" }

private fun waitForCondition(timeoutMs: Long, stepMs: Long = 50L, condition: () -> Boolean): Boolean {
    val deadline = SystemClock.uptimeMillis() + timeoutMs
    while (SystemClock.uptimeMillis() < deadline) {
        if (condition()) return true
        SystemClock.sleep(stepMs)
    }
    return condition()
}

internal fun MacrobenchmarkScope.awaitChatReady() {
    device.requireObject(By.desc("Chat history").pkg(Target))
    device.requireObject(By.clazz("android.widget.EditText").pkg(Target))
    device.waitForIdle()
}

internal fun MacrobenchmarkScope.seed(port: Int) {
    // Each measured iteration starts from an identical branch in a separate package.
    device.executeShellCommand("am start -S -n $Target/com.simplechat.app.benchmark.SeedActivity --ei port $port")
    device.requireObject(By.text("Fixture ready"))
    killProcess()
    startActivityAndWait(Intent(Intent.ACTION_MAIN).apply {
        component = ComponentName(Target, "com.simplechat.app.MainActivity")
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    })
}

internal fun MacrobenchmarkScope.openConversation() {
    device.requireObject(By.desc("Chat history")).click()
    device.requireObject(By.text("Performance fixture"))
    val window = InstrumentationRegistry.getInstrumentation().uiAutomation.rootInActiveWindow
    fun findTitle(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.packageName == Target && node.text?.toString() == "Performance fixture") return node
        return (0 until node.childCount).firstNotNullOfOrNull { node.getChild(it)?.let(::findTitle) }
    }
    val title = checkNotNull(findTitle(window)) { "Missing accessible conversation title" }
    val row = generateSequence(title) { it.parent }.first { it.isClickable && it.isLongClickable }
    check(row.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { "Conversation row rejected click" }
    device.requireObject(By.textContains("Fixture tail"))
}

internal fun MacrobenchmarkScope.scrollConversation() {
    val x = device.displayWidth / 2
    val top = device.displayHeight * 3 / 10
    val bottom = device.displayHeight * 7 / 10
    repeat(4) { device.swipe(x, top, x, bottom, 20) }
    check(device.wait(Until.gone(By.textContains("Fixture tail")), 5_000)) { "History did not scroll" }
    repeat(4) { device.swipe(x, bottom, x, top, 20) }
    device.waitForIdle()
}

internal fun MacrobenchmarkScope.stagePrompt(prompt: String) {
    device.findObject(By.desc("Scroll to bottom"))?.click()
    device.requireObject(By.clazz("android.widget.EditText")).text = prompt
    device.requireObject(By.desc("Send"))
}

internal fun MacrobenchmarkScope.returnToFixtureTail() {
    val tail = By.textContains("Fixture tail")
    val detached = By.desc("Scroll to bottom")
    val x = device.displayWidth / 2
    val h = device.displayHeight
    // The return button can leave the semantics tree between finding it and tapping it.
    // A gesture also finishes positioning when only the top of the last row is visible.
    repeat(16) {
        device.waitForIdle()
        if (device.hasObject(tail) && !device.hasObject(detached)) return
        device.swipe(x, h * 7 / 10, x, h * 3 / 10, 20)
    }
    error("Warm scroll did not return to the fixture tail")
}

internal fun MacrobenchmarkScope.sendAndAwait(marker: String) {
    device.requireObject(By.desc("Send")).click()
    device.wait(Until.hasObject(By.desc("Stop generating")), 5_000)
    check(device.wait(Until.gone(By.desc("Stop generating")), 60_000))
    device.findObject(By.desc("Scroll to bottom"))?.click()
    device.requireObject(By.textContains(marker))
}

private fun MacrobenchmarkScope.clickBottomTab(label: String) {
    val selector = By.desc(label).pkg(Target)
    device.requireObject(selector)
    // A message can also expose a More button. Choose the visible item in the bottom bar.
    val bounds = device.findObjects(selector).map { it.visibleBounds }
        .filter { !it.isEmpty && it.centerY() > device.displayHeight * 3 / 4 }
        .maxByOrNull { it.centerY() }
    checkNotNull(bounds) { "Missing bottom tab: $label" }
    check(device.click(bounds.centerX(), bounds.centerY()))
}

/** Focuses the composer EditText to raise the IME, optionally types sample text, then dismisses it cleanly. */
internal fun MacrobenchmarkScope.toggleIme(cycles: Int = 2, typeSample: Boolean = false) {
    val editorSelector = By.clazz("android.widget.EditText").pkg(Target)
    val initialEditor = device.requireObject(editorSelector)
    val initialBottom = initialEditor.visibleBounds.bottom
    repeat(cycles) { cycle ->
        device.requireObject(editorSelector).click()
        val imeRaised = waitForCondition(timeoutMs = 1_500L) {
            device.findObject(editorSelector)?.visibleBounds?.let { it.bottom < initialBottom - 80 } == true
        }
        device.waitForIdle(500L)
        if (typeSample && cycle == 0) {
            device.executeShellCommand("input text hello")
            device.waitForIdle(300L)
            device.findObject(editorSelector)?.text = ""
            device.waitForIdle(300L)
        }
        if (imeRaised) {
            device.pressBack()
            waitForCondition(timeoutMs = 1_500L) {
                device.findObject(editorSelector)?.visibleBounds?.let { it.bottom >= initialBottom - 40 } == true
            }
            device.waitForIdle(500L)
        }
    }
}

/** Expands and collapses the main composer panels (thinking, stats, attachments, stickers) with fault tolerance. */
internal fun MacrobenchmarkScope.exerciseInputPanels() {
    fun toggleOptionalPanel(
        openSelector: BySelector,
        closeSelector: BySelector = openSelector,
        settleSelector: BySelector? = null,
        extraAction: (() -> Unit)? = null,
    ) {
        val openButton = device.wait(Until.findObject(openSelector), 2_000L) ?: return
        openButton.click()
        if (settleSelector != null) {
            device.wait(Until.hasObject(settleSelector), 2_000L)
        }
        device.waitForIdle(500L)
        extraAction?.invoke()
        device.wait(Until.findObject(closeSelector), 2_000L)?.click()
        device.waitForIdle(500L)
    }

    toggleOptionalPanel(
        openSelector = By.textStartsWith("Think ·").pkg(Target),
        settleSelector = By.text("Thinking level").pkg(Target),
    )
    toggleOptionalPanel(
        openSelector = By.desc("Context usage").pkg(Target),
    )
    toggleOptionalPanel(
        openSelector = By.desc("More options (attachments and settings)").pkg(Target),
        closeSelector = By.desc("Collapse more options").pkg(Target),
    )
    toggleOptionalPanel(
        openSelector = By.desc("Character stickers").pkg(Target),
        settleSelector = By.text("Assistant stickers").pkg(Target),
        extraAction = {
            device.findObject(By.text("Recent").pkg(Target))?.let {
                it.click()
                device.waitForIdle(300L)
            }
            device.findObject(By.textStartsWith("Character stickers").pkg(Target))?.let {
                it.click()
                device.waitForIdle(300L)
            }
        },
    )
}

internal fun MacrobenchmarkScope.visitMoreAndReturn() {
    val chat = By.desc("Chat history").pkg(Target)
    val settings = By.text("Models & services").pkg(Target)
    clickBottomTab("More")
    device.requireObject(settings)
    check(device.wait(Until.gone(chat), Timeout))
    clickBottomTab("Chat")
    device.requireObject(chat)
    check(device.wait(Until.gone(settings), Timeout))
}

/** Exercises all bottom navigation tabs (Memory, Check-in, More) and returns to Chat. */
internal fun MacrobenchmarkScope.visitTabsAndReturn(includeZineSubTab: Boolean = false) {
    val chat = By.desc("Chat history").pkg(Target)
    val memory = By.text("Long-term memory").pkg(Target)
    val checkIn = By.text("Daily check-in").pkg(Target)
    val settings = By.text("Models & services").pkg(Target)

    clickBottomTab("Memory")
    device.requireObject(memory)
    device.wait(Until.gone(chat), 3_000L)
    if (includeZineSubTab) {
        device.requireObject(By.textStartsWith("Weekly (").pkg(Target)).click()
        device.requireObject(By.text("Weekly Journal").pkg(Target))
        device.requireObject(By.textStartsWith("Memories (").pkg(Target)).click()
        device.requireObject(memory)
    }

    clickBottomTab("Check-in")
    device.requireObject(checkIn)
    device.wait(Until.gone(memory), 3_000L)

    clickBottomTab("More")
    device.requireObject(settings)
    device.wait(Until.gone(checkIn), 3_000L)

    clickBottomTab("Chat")
    device.requireObject(chat)
    device.wait(Until.gone(settings), 3_000L)
    device.waitForIdle(500L)
}
