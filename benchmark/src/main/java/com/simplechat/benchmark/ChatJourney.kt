package com.simplechat.benchmark

import android.content.ComponentName
import android.content.Intent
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
internal const val CodePrompt = "PERF_CODE"
private const val Timeout = 30_000L

internal fun fixtureServer() = MockWebServer().apply {
    val prose = (1..40).joinToString("\n\n") { i ->
        "第 ${i} 段。" + "晚风掠过书页，我们沿河岸慢慢走回家。".repeat(5)
    }
    val code = "```kotlin\n" + (1..200).joinToString("\n") { "val line$it = $it" } + "\n```"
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
