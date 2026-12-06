package com.simplechat.app.ui.chat

import android.content.Intent
import android.os.SystemClock
import android.view.ViewTreeObserver
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.MainActivity
import com.simplechat.app.R
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.WebSource
import com.simplechat.app.ui.common.LocalMotionEnabled
import com.simplechat.app.ui.theme.SimpleChatTheme
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 在真实 Compose 宿主上回放四类搜索小纸条场景 + 历史消息 / 滚回不重播 / 关闭系统动画的 UI 回归测试。
 */
class SearchSlipPlaybackUiTest {
    private val instrument = InstrumentationRegistry.getInstrumentation()

    private fun webSource(site: String, page: Int = 1): WebSource = WebSource(
        url = "https://${site.lowercase()}.example.test/page-$page",
        title = "$site Page $page",
        siteName = site,
    )

    private fun messageOf(
        id: String,
        blocks: List<ReplyBlock>,
        streaming: Boolean,
    ): UiMessage {
        val view = buildTimelineView(blocks, streaming = streaming)
        return UiMessage(
            id = id,
            role = MessageRole.ASSISTANT,
            content = view.answer,
            status = if (streaming) MessageStatus.STREAMING else MessageStatus.DONE,
            timeline = blocks,
        )
    }

    private fun await(timeoutMs: Long = 5_000L, details: () -> String = { "" }, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return
            SystemClock.sleep(15L)
        }
        assertTrue("Condition timed out after ${timeoutMs}ms. ${details()}", condition())
    }

    @Test
    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    @Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")
    fun firstSearchAtCompletionAndOverlappingRoundsDrawEachNewSiteOnce() {
        val activity = instrument.startActivitySync(
            Intent(instrument.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val draft = ReplyBlock.Text("DRAFT")
        val message = mutableStateOf(messageOf("live", listOf(draft), streaming = true))
        val firstSites = listOf("A", "B", "C", "D")
        val allSites = firstSites + listOf("E", "F")
        fun tool(id: String) = ReplyBlock.ToolUse(id, "web_search", "web_search", "search", listOf(id))
        fun result(id: String, sites: List<String>) = ReplyBlock.SearchResult(
            id, "web_search", sites.map { webSource("Site-$it") },
        )
        val firstRound = listOf(tool("one"), result("one", firstSites))
        val bothRounds = firstRound + listOf(tool("two"), result("two", listOf("E", "F")))
        val summary6 = activity.getString(R.string.search_read_many, 6)
        val visibleText = AtomicReference(emptySet<String>())
        val entries = CopyOnWriteArrayList<List<String>>()
        try {
            instrument.runOnMainSync {
                activity.setContent {
                    val view = LocalView.current
                    DisposableEffect(view) {
                        val root = view as RootForTest
                        var previousSites = emptySet<String>()
                        val listener = ViewTreeObserver.OnDrawListener {
                            val labels = mutableSetOf<String>()
                            fun visit(node: SemanticsNode) {
                                val bounds = node.boundsInWindow
                                if (node.layoutInfo.isPlaced && !node.isTransparent && !bounds.isEmpty &&
                                    bounds.left < view.width && bounds.top < view.height &&
                                    bounds.right > 0 && bounds.bottom > 0
                                ) {
                                    node.config.getOrNull(SemanticsProperties.Text)?.forEach { labels.add(it.text) }
                                }
                                node.children.forEach(::visit)
                            }
                            visit(root.semanticsOwner.unmergedRootSemanticsNode)
                            val sites = labels.filter { it.startsWith("Site-") }.map { it.removePrefix("Site-") }.toSet()
                            val appeared = sites - previousSites
                            if (appeared.isNotEmpty()) entries.add(appeared.toList())
                            previousSites = sites
                            visibleText.set(labels)
                            activity.window.decorView.postInvalidateOnAnimation()
                        }
                        view.viewTreeObserver.addOnDrawListener(listener)
                        activity.window.decorView.postInvalidateOnAnimation()
                        onDispose { view.viewTreeObserver.removeOnDrawListener(listener) }
                    }
                    SimpleChatTheme {
                        CompositionLocalProvider(LocalMotionEnabled provides true) {
                            MessageList(messages = listOf(message.value))
                        }
                    }
                }
            }
            fun diagnostics() = "Visible text: ${visibleText.get()}; slip appearances by frame: $entries"
            fun awaitText(expected: String) {
                await(details = { "Expected text containing '$expected'. ${diagnostics()}" }) {
                    visibleText.get().any { expected in it }
                }
            }
            fun expectDraws(expected: List<String>) {
                await(details = { "Expected slips $expected. ${diagnostics()}" }) {
                    entries.sumOf { it.size } >= expected.size
                }
                // A distinct draw for each label also catches all cards appearing in one frame.
                assertEquals(expected.map { listOf(it) }, entries.toList())
            }

            awaitText("DRAFT")
            instrument.runOnMainSync {
                message.value = messageOf("live", listOf(draft) + firstRound, streaming = false)
            }
            expectDraws(firstSites)
            await(details = { "Expected the first four slips to leave the screen. ${diagnostics()}" }) {
                visibleText.get().none { it.startsWith("Site-") }
            }

            instrument.runOnMainSync {
                entries.clear()
                message.value = messageOf("overlap", firstRound, streaming = true)
            }
            expectDraws(firstSites)
            instrument.runOnMainSync {
                assertTrue("Second batch must arrive while D is still on screen", "Site-D" in visibleText.get())
                message.value = messageOf("overlap", bothRounds, streaming = true)
            }
            expectDraws(allSites)
            awaitText(summary6)

            val emptyRound = listOf(tool("empty"), result("empty", emptyList()), ReplyBlock.Text("FINISHED"))
            instrument.runOnMainSync {
                message.value = messageOf("overlap", bothRounds + emptyRound, streaming = false)
            }
            awaitText("FINISHED")
            // Give an incorrect replay enough time to reveal every slip and return to summary.
            SystemClock.sleep(totalRevealDurationMs(4) + SearchHoldBeforeGatherMs + gatherPhaseDurationMs(4))
            assertEquals(allSites.map { listOf(it) }, entries.toList())
            assertTrue(summary6 in visibleText.get())
        } finally {
            instrument.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun replaysAllFourScenariosAndPreservesHistoricalScrollBackAndReducedMotion() {
        val activity = instrument.startActivitySync(
            Intent(instrument.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val memory = SearchPlaybackMemory()
        val popped = Collections.synchronizedList(mutableListOf<String>())
        val visible = mutableStateOf(true)
        val motion = mutableStateOf(true)

        val t1 = ReplyBlock.ToolUse("call-1", "web_search", "web_search", "search", listOf("q1"))
        val r1 = ReplyBlock.SearchResult(
            "call-1",
            "web_search",
            listOf(webSource("A"), webSource("B"), webSource("C"), webSource("D")),
        )
        val message = mutableStateOf(
            messageOf(
                id = "s1",
                blocks = listOf(t1, r1, ReplyBlock.Text("第一段正文")),
                streaming = true,
            ),
        )
        try {
            instrument.runOnMainSync {
                activity.setContent {
                    SimpleChatTheme {
                        val holder = rememberSaveableStateHolder()
                        CompositionLocalProvider(
                            LocalMotionEnabled provides motion.value,
                            LocalSearchPlaybackMemory provides memory,
                            LocalSearchSlipObserver provides { _, source ->
                                popped += resolvedSiteLabel(source)
                            },
                        ) {
                            Column(Modifier.statusBarsPadding()) {
                                if (visible.value) {
                                    key(message.value.id) {
                                        holder.SaveableStateProvider(message.value.id) {
                                            AssistantBlock(message = message.value)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ① 同帧到达来源与首段正文：A -> B -> C -> D 逐张弹出
            await { popped.size >= 4 }
            assertEquals(listOf("A", "B", "C", "D"), popped.take(4))

            // 等收拢后滚出再滚回：不重播
            SystemClock.sleep(700L)
            instrument.runOnMainSync { visible.value = false }
            instrument.waitForIdleSync()
            instrument.runOnMainSync { visible.value = true }
            instrument.waitForIdleSync()
            SystemClock.sleep(300L)
            assertEquals(listOf("A", "B", "C", "D"), popped.toList())

            // ②a 搜索成功与回复结束同帧到达：仍播完 A -> B -> C -> D
            val before2a = popped.size
            instrument.runOnMainSync {
                message.value = messageOf("s2a", listOf(t1), streaming = true)
            }
            instrument.waitForIdleSync()
            SystemClock.sleep(32L)
            instrument.runOnMainSync {
                message.value = messageOf("s2a", listOf(t1, r1, ReplyBlock.Text("完成")), streaming = false)
            }
            await { popped.size >= before2a + 4 }
            assertEquals(listOf("A", "B", "C", "D"), popped.drop(before2a))

            // ②b 第 1 张出正文、第 2 张结束回复，第 3/4 张继续出现
            val before2b = popped.size
            instrument.runOnMainSync {
                message.value = messageOf("s2b", listOf(t1), streaming = true)
            }
            instrument.waitForIdleSync()
            instrument.runOnMainSync {
                message.value = messageOf("s2b", listOf(t1, r1), streaming = true)
            }
            await { popped.size >= before2b + 1 }
            instrument.runOnMainSync {
                message.value = messageOf("s2b", listOf(t1, r1, ReplyBlock.Text("正文开始")), streaming = true)
            }
            await { popped.size >= before2b + 2 }
            instrument.runOnMainSync {
                message.value = messageOf("s2b", listOf(t1, r1, ReplyBlock.Text("正文结束")), streaming = false)
            }
            await { popped.size >= before2b + 4 }
            assertEquals(listOf("A", "B", "C", "D"), popped.drop(before2b))

            // ③ 首轮收拢后，第二轮开始与 E、F 同帧到达：依次弹出 E -> F
            val before3 = popped.size
            instrument.runOnMainSync {
                message.value = messageOf("s3", listOf(t1), streaming = true)
            }
            instrument.waitForIdleSync()
            instrument.runOnMainSync {
                message.value = messageOf("s3", listOf(t1, r1), streaming = true)
            }
            await { popped.size >= before3 + 4 }
            SystemClock.sleep(700L)
            val before3r2 = popped.size
            val t2 = ReplyBlock.ToolUse("call-2", "web_search", "web_search", "search", listOf("q2"))
            val r2ef = ReplyBlock.SearchResult("call-2", "web_search", listOf(webSource("E"), webSource("F")))
            instrument.runOnMainSync {
                message.value = messageOf("s3", listOf(t1, r1, t2, r2ef), streaming = true)
            }
            await { popped.size >= before3r2 + 2 }
            assertEquals(listOf("E", "F"), popped.drop(before3r2))

            // ④ 首轮 A..D 收拢后，第二轮先 WIP，再返回 A2..D2 与全新站点 E1：优先弹出 E -> A -> B -> C
            val before4 = popped.size
            instrument.runOnMainSync {
                message.value = messageOf("s4", listOf(t1), streaming = true)
            }
            instrument.waitForIdleSync()
            instrument.runOnMainSync {
                message.value = messageOf("s4", listOf(t1, r1), streaming = true)
            }
            await { popped.size >= before4 + 4 }
            SystemClock.sleep(700L)
            val before4r2 = popped.size
            instrument.runOnMainSync {
                message.value = messageOf("s4", listOf(t1, r1, t2), streaming = true)
            }
            instrument.waitForIdleSync()
            SystemClock.sleep(32L)
            val r2mixed = ReplyBlock.SearchResult(
                "call-2",
                "web_search",
                listOf(webSource("A", 2), webSource("B", 2), webSource("C", 2), webSource("D", 2), webSource("E", 1)),
            )
            instrument.runOnMainSync {
                message.value = messageOf("s4", listOf(t1, r1, t2, r2mixed), streaming = true)
            }
            await { popped.size >= before4r2 + 4 }
            assertEquals(listOf("E", "A", "B", "C"), popped.drop(before4r2))

            // 历史消息与关闭系统动画：直接显示摘要，不弹出纸条
            val beforeSkipped = popped.size
            instrument.runOnMainSync {
                message.value = messageOf("hist", listOf(t1, r1), streaming = false)
            }
            instrument.waitForIdleSync()
            SystemClock.sleep(250L)
            assertEquals(beforeSkipped, popped.size)

            instrument.runOnMainSync {
                motion.value = false
                message.value = messageOf("reduced", listOf(t1, r1), streaming = true)
            }
            instrument.waitForIdleSync()
            SystemClock.sleep(250L)
            assertEquals(beforeSkipped, popped.size)
        } finally {
            instrument.runOnMainSync { activity.finish() }
        }
    }
}
