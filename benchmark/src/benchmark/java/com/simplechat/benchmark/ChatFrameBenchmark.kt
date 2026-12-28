package com.simplechat.benchmark

import android.os.Bundle
import android.os.SystemClock
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket

class ChatFrameBenchmark {
    @get:Rule val rule = MacrobenchmarkRule()
    private lateinit var server: mockwebserver3.MockWebServer

    @Before fun startFixture() { server = fixtureServer() }
    @After fun stopFixture() { server.close() }

    @Test fun open() = measure(setup = {}) { openConversation() }

    @Test fun scroll() = measure(setup = { openConversation() }) { scrollConversation() }

    /** Diagnostic companion to the first-scroll measurement. HWUI's shader cache is process-local. */
    @Test fun scrollAfterWarmup() = measure(setup = {
        openConversation()
        scrollConversation()
        returnToFixtureTail()
    }) { scrollConversation() }

    @Test fun streamText() = measure(setup = {
        openConversation()
        stagePrompt(TextPrompt)
    }) { sendAndAwait("TEXT_COMPLETE") }

    @Test fun streamCode() = measure(setup = {
        openConversation()
        stagePrompt(CodePrompt)
    }) { sendAndAwait("CODE_COMPLETE") }

    @Test fun streamMixed() = measure(setup = {
        openConversation()
        stagePrompt(MixedPrompt)
    }) { sendAndAwait("MIXED_COMPLETE") }

    @Test fun imeToggle() = measure(setup = {
        openConversation()
    }) { toggleIme(cycles = 2, typeSample = false) }

    @Test fun tabSwitch() = measure(setup = {
        openConversation()
    }) { visitTabsAndReturn(includeZineSubTab = false) }

    private fun measure(setup: MacrobenchmarkScope.() -> Unit, journey: MacrobenchmarkScope.() -> Unit) =
        rule.measureRepeated(
            packageName = Target, metrics = listOf(FrameTimingMetric()),
            iterations = InstrumentationRegistry.getArguments().getString("fixtureIterations")?.toInt() ?: 5,
            setupBlock = {
                seed(server.port)
                setup()
                InstrumentationRegistry.getArguments().getString("fixtureHostWarmupPort")?.let { port ->
                    Socket().use { socket ->
                        socket.connect(InetSocketAddress("127.0.0.1", port.toInt()), 5_000)
                        socket.soTimeout = 15_000
                        check(socket.getInputStream().read() == 1) { "Host GPU warm-up did not finish" }
                        // Pair the host receipt with Perfetto's device boot clock for clock sampling.
                        DataOutputStream(socket.getOutputStream()).writeLong(SystemClock.elapsedRealtimeNanos())
                    }
                }
            },
            measureBlock = {
                journey()
                InstrumentationRegistry.getArguments().getString("fixtureCompletionToken")?.let { token ->
                    InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply {
                        putString("simplechatCompletedJourney", token)
                    })
                }
            },
        )
}
